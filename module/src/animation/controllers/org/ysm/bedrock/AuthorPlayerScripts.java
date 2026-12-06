package org.ysm.bedrock;

import android.content.Context;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者 player_init、player_update 中有序的数值语句绑定到玩家执行阶段。 */
final class AuthorPlayerScripts {
    private static volatile Context context;
    private static Method compiler;
    private static final Pattern assign =
            Pattern.compile(
                    "((?:v|variable)\\.[a-zA-Z_][a-zA-Z_0-9]*)\\s*=(?!=)\\s*(.+)", Pattern.DOTALL);

    static void attach(Context game) {
        context = game.getApplicationContext();
    }

    static void bind(
            Directory root,
            JSONObject files,
            JSONObject scripts,
            JSONObject metadata,
            AuthorBoneRotations bones)
            throws Exception {
        String folder = files.optString("function_path", "functions");
        if (folder.isEmpty()) folder = "functions";
        JSONArray issues = new JSONArray(), handlers = new JSONArray();
        java.util.LinkedHashMap<String, String> opacity = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, String> colors = new java.util.LinkedHashMap<>();
        JSONObject opacityHandlers = new JSONObject(), colorHandlers = new JSONObject();
        visit(
                root,
                folder,
                scripts,
                issues,
                handlers,
                bones,
                opacity,
                opacityHandlers,
                colors,
                colorHandlers);
        if (opacityHandlers.length() > 0)
            metadata.put(BoneTransparencyUpgrade.handlers, opacityHandlers);
        if (colorHandlers.length() > 0)
            metadata.put(BoneTransparencyUpgrade.colorHandlers, colorHandlers);
        if (!colors.isEmpty()) metadata.put("ysm_bone_color", new JSONObject(colors));
        if (!opacity.isEmpty()) metadata.put("ysm_bone_transparency", new JSONObject(opacity));
        if (!opacity.isEmpty() || !colors.isEmpty()) {
            JSONArray ordered = new JSONArray();
            for (String field : colors.values()) ordered.put(field + " = 0;");
            for (String field : opacity.values()) ordered.put(field + " = 0;");
            JSONArray initial = scripts.optJSONArray("initialize");
            for (int i = 0; initial != null && i < initial.length(); i++)
                ordered.put(initial.get(i));
            scripts.put("initialize", ordered);
        }
        RoamingAnimationInputs.bindPlayer(scripts, metadata, issues);
        if (issues.length() > 0) metadata.put("ysm_function_issues", issues);
        if (handlers.length() > 0) metadata.put("ysm_player_handlers", handlers);
    }

    private static void visit(
            Directory root,
            String folder,
            JSONObject scripts,
            JSONArray issues,
            JSONArray handlers,
            AuthorBoneRotations bones,
            java.util.LinkedHashMap<String, String> opacity,
            JSONObject opacityHandlers,
            java.util.LinkedHashMap<String, String> colors,
            JSONObject colorHandlers)
            throws Exception {
        for (String name : root.listFiles(folder)) {
            if (!name.endsWith(".molang")) continue;
            String path = folder + "/" + name;
            boolean initialize = name.endsWith("@player_init.molang");
            if (!initialize && !name.endsWith("@player_update.molang")) {
                issues.put(path + " · 此函数需要作者脚本运行时");
                continue;
            }
            byte[] bytes = root.getFile(path);
            String body = new String(bytes, StandardCharsets.UTF_8).replace("\uFEFF", "");
            JSONArray staged = new JSONArray();
            try {
                Method method = compiler();
                if (method == null) {
                    // The lightweight desktop importer can still process standalone scalar sources.
                    for (String statement : body.replaceAll("(?m)//[^\\r\\n]*", "").split(";")) {
                        String line = statement.trim();
                        if (!line.isEmpty()) appendStatement(staged, line);
                    }
                } else {
                    BiFunction<String, String, String> bone =
                            (key, axis) -> {
                                if (bones == null) throw new IllegalArgumentException("骨骼查询缺少模型几何");
                                return bones.read(key, axis);
                            };
                    Function<String, String[]> spring = AuthorPlayerScripts::spring;
                    java.util.LinkedHashMap<String, String> stagedOpacity =
                            new java.util.LinkedHashMap<>(opacity);
                    boolean[] changesOpacity = {false};
                    Function<String, String> alpha =
                            key -> {
                                if (bones == null || !bones.hasBone(key)) return null;
                                changesOpacity[0] = true;
                                return stagedOpacity.computeIfAbsent(
                                        key, k -> "variable.ysm_bone_fade_" + stagedOpacity.size());
                            };
                    java.util.LinkedHashMap<String, String> stagedColors =
                            new java.util.LinkedHashMap<>(colors);
                    boolean[] changesColor = {false};
                    Function<String, String> color =
                            key -> {
                                if (bones == null || !bones.hasBone(key)) return null;
                                changesColor[0] = true;
                                return stagedColors.computeIfAbsent(
                                        key, k -> "variable.ysm_bone_color_" + stagedColors.size());
                            };
                    String[] result =
                            (String[]) method.invoke(null, body, path, spring, bone, alpha, color);
                    if (changesColor[0])
                        colorHandlers.put(path, BoneTransparencyUpgrade.digest(bytes));
                    colors.putAll(stagedColors);
                    if (changesOpacity[0])
                        opacityHandlers.put(path, BoneTransparencyUpgrade.digest(bytes));
                    opacity.putAll(stagedOpacity);
                    for (String statement : result) staged.put(statement.trim());
                }
            } catch (Exception error) {
                Throwable cause =
                        error instanceof InvocationTargetException ? error.getCause() : error;
                if (cause instanceof Error) throw (Error) cause;
                issues.put(path + " · " + cause.getMessage());
                continue;
            }
            String stage = initialize ? "initialize" : "pre_animation";
            JSONArray target = scripts.optJSONArray(stage);
            if (target == null) {
                target = new JSONArray();
                scripts.put(stage, target);
            }
            if (staged.toString().contains("v.ysm_frames_per_second")
                    && !target.toString().contains("variable.ysm_frames_per_second = 0;"))
                target.put("variable.ysm_frames_per_second = 0;");
            for (int i = 0; i < staged.length(); i++) target.put(staged.get(i));
            handlers.put(path);
        }
        for (String child : root.listDirectories(folder))
            visit(
                    root,
                    folder + "/" + child,
                    scripts,
                    issues,
                    handlers,
                    bones,
                    opacity,
                    opacityHandlers,
                    colors,
                    colorHandlers);
    }

    private static synchronized Method compiler() throws Exception {
        if (compiler != null) return compiler;
        ClassLoader loader =
                context == null
                        ? AuthorPlayerScripts.class.getClassLoader()
                        : AuthorMxcRuntime.loader(context);
        try {
            compiler =
                    loader.loadClass("org.ysm.creator.PlayerHandlerCompiler")
                            .getMethod(
                                    "compile",
                                    String.class,
                                    String.class,
                                    Function.class,
                                    BiFunction.class,
                                    Function.class,
                                    Function.class);
            return compiler;
        } catch (ClassNotFoundException missing) {
            if (context != null) throw missing;
            return null;
        }
    }

    private static String[] spring(String expression) {
        BedrockActionRuntime.Bindings bindings = new BedrockActionRuntime.Bindings();
        String value = bindings.translate(expression);
        JSONArray pre = new JSONArray();
        bindings.appendTo(pre, true);
        String[] result = new String[pre.length() + 1];
        for (int i = 0; i < pre.length(); i++) result[i] = pre.optString(i);
        result[pre.length()] = value;
        return result;
    }

    private static void appendStatement(JSONArray output, String line) {
        Matcher assignment = assign.matcher(line);
        boolean writes = assignment.matches();
        String raw = writes ? assignment.group(2) : line;
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        String rhs =
                springs.translate(raw)
                        .replace("ysm.head_yaw", "query.target_y_rotation")
                        .replace("ysm.head_pitch", "query.target_x_rotation")
                        .replace("ysm.is_close_eyes", "variable.is_blinking");
        if (!writes && rhs.equals(raw)) throw new IllegalArgumentException("未适配的语句");
        PreviewExpression.compile(
                rhs,
                name -> {
                    if (name.matches("(?:v|variable)\\.[a-z_][a-z0-9_]*")) return (t, e) -> 0;
                    if (name.matches(
                            "(?:q|query)\\.(?:vertical_speed|ground_speed|yaw_speed|target_x_rotation|target_y_rotation|delta_time|is_on_ground|is_moving)"))
                        return (t, e) -> 0;
                    return null;
                });
        springs.appendTo(output);
        if (writes)
            output.put(assignment.group(1) + " = " + BedrockExpressions.lower(rhs, true) + ";");
    }
}
