package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.*;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 独立绑定 pre_main，使主动作切换时仍按作者指定的先后顺序执行。 */
final class CodedPreMainAnimation {
    static final String alias = "ysm_coded_pre_main";
    private static final String choice = "variable.ysm_pre_main_choice";
    private static final String change = "variable.ysm_pre_main_changed";
    private static final String fade = "variable.ysm_pre_main_duration";
    private static final String start = "variable.ysm_pre_main_start";
    private static final String alpha = "variable.ysm_pre_main_alpha";
    private static final String food = "variable.ysm_food_level";
    private static final Pattern roaming =
            Pattern.compile("\\bvariable\\.__ysm_roaming_([a-z0-9_]+)\\b");

    static void bind(
            Directory root,
            JSONObject model,
            JSONObject desc,
            JSONObject clips,
            JSONObject source,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject meta = model.getJSONObject("metadata");
        JSONArray issues = meta.optJSONArray("ysm_function_issues");
        for (int i = 0; issues != null && i < issues.length(); i++) {
            String path = issues.getString(i).split(" · ", 2)[0];
            if (!path.endsWith("@player_ctrl_pre_main.molang")) continue;
            try {
                stage(root, path, issues, desc, clips, source, meta, files);
                issues.remove(i);
            } catch (Exception | LinkageError failure) {
                Throwable cause =
                        failure instanceof InvocationTargetException ? failure.getCause() : failure;
                issues.put(i, path + " · " + cause.getMessage());
            }
            return;
        }
    }

    private static void stage(
            Directory root,
            String path,
            JSONArray issues,
            JSONObject desc,
            JSONObject clips,
            JSONObject source,
            JSONObject meta,
            Map<String, byte[]> files)
            throws Exception {
        Class<?> compiler = BoneFunctionSamples.runtime();
        String[][] rows =
                (String[][])
                        compiler.getMethod("orderedController", String.class, String.class)
                                .invoke(null, body(root, path), path);
        JSONObject scripts = new JSONObject(desc.getJSONObject("scripts").toString());
        JSONArray pre = scripts.getJSONArray("pre_animation");
        JSONArray init = scripts.optJSONArray("initialize");
        if (init == null) {
            init = new JSONArray();
            scripts.put("initialize", init);
        }
        JSONObject names = meta.optJSONObject("ysm_controllers");
        int id = names == null ? 1 : names.length() + 1;
        if (id > 4095 || rows.length > 4095) throw new IOException("前置控制器状态过多");
        JSONObject definitions =
                files.containsKey(AuthorControllers.path)
                        ? new JSONObject(
                                new String(
                                        files.get(AuthorControllers.path), StandardCharsets.UTF_8))
                        : new JSONObject()
                                .put("format_version", "1.10.0")
                                .put("animation_controllers", new JSONObject());
        JSONObject controllers = definitions.getJSONObject("animation_controllers");
        JSONObject aliases = new JSONObject(), addedClips = new JSONObject();
        JSONArray springFrames = new JSONArray();
        JSONObject states = new JSONObject().put("1", "bypass");
        JSONArray durations = new JSONArray(), layer = new JSONArray(), hudClips = new JSONArray();
        if (!pre.toString().contains("variable.ysm_ctrl_pose = 0;"))
            AuthorControllers.bindPose(pre);
        String expressions = java.util.Arrays.deepToString(rows);
        if (expressions.contains(food)) pre.put(food + " = -1;");
        bindDependencies(root, issues, compiler, expressions, pre, meta);
        init.put(choice + " = 0;").put(CodedPreMainAnimation.start + " = 0;");
        String previous = "variable.ysm_pre_main_previous";
        pre.put(previous + " = " + choice + ";").put(choice + " = 0;");
        double bypass = 0;
        for (String[] row : rows) {
            switch (row[0]) {
                case "entry":
                    pre.put(row[1] + " = " + expression(row[2], meta) + ";");
                    break;
                case "continue":
                    int index = durations.length() + 1;
                    String condition = expression(row[1], meta);
                    if (condition.contains(food))
                        condition = "(" + food + " >= 0 && " + condition + ")";
                    pre.put(
                            choice
                                    + " = ("
                                    + choice
                                    + " == 0 && "
                                    + condition
                                    + ") ? "
                                    + index
                                    + " : "
                                    + choice
                                    + ";");
                    BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
                    JSONObject clip = PlayerClipBindings.translatedClip(source, row[2], springs);
                    if (clip == null) throw new IOException("缺少可播放的作者动作 " + row[2]);
                    // The author can write different inputs to the same named spring in different
                    // clips.
                    JSONArray frame = new JSONArray();
                    springs.appendTo(frame);
                    for (int j = 0; j < frame.length(); j++)
                        springFrames.put(
                                "("
                                        + choice
                                        + " == "
                                        + index
                                        + ") ? { "
                                        + frame.getString(j)
                                        + " };");
                    String alias = "ysm_pre_main_clip_" + index,
                            clipId = "animation.ysm.pre_main." + index;
                    aliases.put(alias, clipId);
                    addedClips.put(clipId, clip);
                    hudClips.put(clipId);
                    durations.put(Double.parseDouble(row[3]));
                    states.put(Integer.toString(index + 1), row[2]);
                    addLayer(index, alias, controllers, aliases, layer);
                    break;
                case "exit":
                    pre.put(
                            row[1]
                                    + " = "
                                    + choice
                                    + " == 0 ? "
                                    + expression(row[2], meta)
                                    + " : "
                                    + row[1]
                                    + ";");
                    break;
                case "bypass":
                    bypass = Double.parseDouble(row[1]);
                    break;
                default:
                    throw new IOException("未知前置控制器操作 " + row[0]);
            }
        }
        pre.put(change + " = " + choice + " != " + previous + ";");
        pre.put(
                CodedPreMainAnimation.start
                        + " = "
                        + change
                        + " ? query.life_time : "
                        + CodedPreMainAnimation.start
                        + ";");
        pre.put(fade + " = " + bypass + ";");
        for (int i = 0; i < durations.length(); i++)
            if (durations.getDouble(i) != bypass)
                pre.put(
                        fade
                                + " = "
                                + choice
                                + " == "
                                + (i + 1)
                                + " ? "
                                + durations.getDouble(i)
                                + " : "
                                + fade
                                + ";");
        pre.put(
                alpha
                        + " = "
                        + fade
                        + " > 0 ? math.clamp((query.life_time - "
                        + CodedPreMainAnimation.start
                        + ") / "
                        + fade
                        + ", 0, 1) : 1;");
        for (int i = 1; i <= durations.length(); i++) {
            String weight = weight(i), from = "variable.ysm_pre_main_from_" + i;
            init.put(weight + " = 0;").put(from + " = 0;");
            pre.put(from + " = " + change + " ? " + weight + " : " + from + ";");
            pre.put(
                    weight
                            + " = math.lerp("
                            + from
                            + ", ("
                            + choice
                            + " == "
                            + i
                            + "), "
                            + alpha
                            + ");");
        }
        pre.put("variable.ysm_controller_state = " + (id * 4096 + 1) + " + " + choice + ";");
        for (int i = 0; i < springFrames.length(); i++) pre.put(springFrames.getString(i));
        // Each leaf owns its playback clock until its outgoing blend finishes.
        // Independent weights also preserve the currently visible mixture on interruption.
        String alias = CodedPreMainAnimation.alias, controller = "controller.animation." + alias;
        aliases.put(alias, controller);
        controllers.put(
                controller,
                new JSONObject()
                        .put(
                                "states",
                                new JSONObject()
                                        .put(
                                                "default",
                                                new JSONObject().put("animations", layer))));
        JSONArray old = scripts.getJSONArray("animate"), ordered = new JSONArray();
        int index = 0;
        while (index < old.length()) {
            JSONObject item = old.optJSONObject(index);
            if (!"root".equals(old.optString(index)) && (item == null || !item.has("root"))) break;
            ordered.put(old.get(index++));
        }
        ordered.put(new JSONObject().put(alias, ActionBindings.view));
        while (index < old.length()) ordered.put(old.get(index++));
        scripts.put("animate", ordered);
        // All references, clips and expressions have been checked before publishing this event.
        merge(desc.getJSONObject("animations"), aliases);
        merge(clips, addedClips);
        merge(desc.getJSONObject("scripts"), scripts);
        if (names == null) {
            names = new JSONObject();
            meta.put("ysm_controllers", names);
        }
        names.put(
                Integer.toString(id),
                new JSONObject().put("name", "player_ctrl_pre_main").put("states", states));
        meta.put("ysm_pre_main_controller", id).put("ysm_pre_main_clips", hudClips);
        files.put(AuthorControllers.path, definitions.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void addLayer(
            int i, String clip, JSONObject controllers, JSONObject aliases, JSONArray layer)
            throws Exception {
        String alias = "ysm_pre_main_layer_" + i, controller = "controller.animation." + alias;
        String active = "(" + choice + " == " + i + " || " + weight(i) + " > 0)";
        JSONObject off =
                new JSONObject()
                        .put(
                                "transitions",
                                new JSONArray().put(new JSONObject().put("playing", active)));
        JSONObject on =
                new JSONObject()
                        .put(
                                "animations",
                                new JSONArray().put(new JSONObject().put(clip, weight(i))))
                        .put(
                                "transitions",
                                new JSONArray().put(new JSONObject().put("default", "!" + active)));
        controllers.put(
                controller,
                new JSONObject()
                        .put("states", new JSONObject().put("default", off).put("playing", on)));
        aliases.put(alias, controller);
        layer.put(alias);
    }

    private static String weight(int index) {
        return "variable.ysm_pre_main_weight_" + index;
    }

    // Bedrock 1.16 evaluates each array member as a separate expression. Keep the long
    // pre_main frame program in short, ordered batches, without merging any author temp scope.
    static boolean prepareFrame(JSONObject desc) throws JSONException {
        boolean seeded = AnimationFrameDefaults.initialize(desc);
        JSONObject aliases = desc.optJSONObject("animations");
        if (aliases == null || !aliases.has(CodedPreMainAnimation.alias)) return seeded;
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation"),
                init = scripts.getJSONArray("initialize");
        if (!init.toString().contains("variable.ysm_pre_main_initialized = 1;")) {
            init.put("variable.ysm_pre_main_initialized = 1;");
            init.put("variable.ysm_ctrl_pose = 0;").put(food + " = -1;");
            if (pre.toString().contains("variable.show_car = ")) init.put("variable.show_car = 0;");
            if (pre.toString().contains("variable.anim_ctrl = "))
                init.put("variable.anim_ctrl = 0;");
        } else {
            JSONArray split = separateFormRequests(pre);
            if (split.length() == pre.length()) return seeded;
            scripts.put("pre_animation", split);
            return true;
        }
        JSONArray early = new JSONArray(), samples = new JSONArray(), tail = new JSONArray();
        for (int i = 0; i < pre.length(); i++) {
            String s = pre.getString(i);
            if (s.equals("variable.ysm_is_local = 0.0;")
                    || s.equals("variable.ysm_debug_clock = query.life_time;")) early.put(s);
            else if (s.matches(
                    "variable\\.ysm_function_sample = [0-9]+;|variable\\.ysm_fn_[0-9]+ = variable\\.ysm_function_sample;"))
                samples.put(s);
            else tail.put(s);
        }
        for (int i = 0; i < samples.length(); i++) early.put(samples.getString(i));
        for (int i = 0; i < tail.length(); i++) early.put(tail.getString(i));
        scripts.put("pre_animation", separateFormRequests(batches(early)));
        scripts.put("initialize", batches(init));
        return true;
    }

    private static final Pattern formRequest =
            Pattern.compile(
                    "(?:^|(?<=;))\\s*variable\\.ysm_act_form_(?:key|value)\\s*=\\s*[-+]?[0-9]+(?:\\.[0-9]+)?\\s*;");

    // The stored value may be replaced while an assignment is evaluated. End the key and
    // fallback writes at expression boundaries so the next expression loads the actor map.
    // This also repairs old pre_main arrays which already have the initialization marker.
    private static JSONArray separateFormRequests(JSONArray pre) throws JSONException {
        JSONArray output = new JSONArray();
        for (int i = 0; i < pre.length(); i++) {
            String line = pre.getString(i);
            Matcher writes = formRequest.matcher(line);
            int start = 0;
            while (writes.find()) {
                output.put(line.substring(start, writes.end()).trim());
                start = writes.end();
            }
            String tail = line.substring(start).trim();
            if (!tail.isEmpty() || line.isEmpty()) output.put(tail);
        }
        return output;
    }

    private static final Pattern privateScope =
            Pattern.compile("\\b(?:temp|t)\\.|\\breturn\\b", Pattern.CASE_INSENSITIVE);

    static JSONArray batches(JSONArray lines) throws JSONException {
        JSONArray packed = new JSONArray();
        StringBuilder group = new StringBuilder();
        for (int i = 0; i < lines.length(); i++) {
            String s = lines.getString(i).trim();
            boolean isolated = !s.endsWith(";") || privateScope.matcher(s).find();
            if (group.length() > 0 && (isolated || s.length() + group.length() + 1 > 512)) {
                packed.put(group.toString());
                group.setLength(0);
            }
            if (isolated) packed.put(s);
            else {
                if (group.length() > 0) group.append(' ');
                group.append(s);
            }
        }
        if (group.length() > 0) packed.put(group.toString());
        return packed;
    }

    static String expression(String source, JSONObject meta) throws Exception {
        Matcher vars = roaming.matcher(source);
        StringBuffer output = new StringBuffer();
        while (vars.find()) {
            int key = ActionBindings.code("variable.roaming." + vars.group(1));
            JSONObject actions = meta.optJSONObject("ysm_actions");
            if (actions == null || !actions.has("default_" + key))
                throw new IOException("未绑定的轮盘变量 " + vars.group());
            vars.appendReplacement(output, "variable.ysm_form_" + key);
        }
        // These third-party Java item/carry states are absent in a vanilla single-player world.
        return AuthorControllers.expression(
                vars.appendTail(output)
                        .toString()
                        .replaceAll("\\bctrl\\.(?:tac_hold_gun|carryon_is_princess)\\b", "0"));
    }

    private static void bindDependencies(
            Directory root,
            JSONArray issues,
            Class<?> compiler,
            String expressions,
            JSONArray pre,
            JSONObject meta)
            throws Exception {
        boolean needsCar = Pattern.compile("\\bvariable\\.show_car\\b").matcher(expressions).find();
        boolean found = false;
        for (int i = 0; i < issues.length(); i++) {
            String path = issues.getString(i).split(" · ", 2)[0];
            if (!path.matches(".*@player_ctrl_parallel_[0-9]+\\.molang")) continue;
            String[] first;
            try {
                first =
                        (String[])
                                compiler.getMethod(
                                                "controllerLeadingAssignment",
                                                String.class,
                                                String.class)
                                        .invoke(null, body(root, path), path);
            } catch (InvocationTargetException unsupported) {
                continue;
            }
            if (!Pattern.compile("\\b" + Pattern.quote(first[0]) + "\\b")
                    .matcher(expressions)
                    .find()) continue;
            pre.put(first[0] + " = " + expression(first[1], meta) + ";");
            if (first[0].equals("variable.show_car")) found = true;
        }
        if (needsCar && !found) throw new IOException("缺少可解析的车辆显示条件");
    }

    private static String body(Directory root, String path) throws Exception {
        return new String(root.getFile(path), StandardCharsets.UTF_8).replace("\uFEFF", "");
    }

    private static void merge(JSONObject dest, JSONObject source) throws JSONException {
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
            String key = it.next();
            dest.put(key, source.get(key));
        }
    }
}
