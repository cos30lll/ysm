package org.ysm.bedrock;

import android.content.Context;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** 为作者骨骼通道中的函数采集当前玩家帧输入，使装备和姿势使用同一组变量。 */
final class BoneFunctionSamples {
    private static final String file = "presentation/bone-functions.json";
    private static final String number = "[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d+)?";
    private static final Pattern call =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|\\bfn\\.([a-z_][a-z0-9_]*)(?:\\s*\\(\\s*((?:"
                            + number
                            + "(?:\\s*,\\s*"
                            + number
                            + ")*)?)\\s*\\))?",
                    Pattern.CASE_INSENSITIVE);
    private static volatile Context context;
    private static Class<?> runtime;
    private final Object programs;
    private final Method evaluate;
    private final float[] values;
    private final int ticket;
    private float previousTime = Float.NaN, previousFood = Float.NaN;
    private int previousShoulders = -1, previousEquipmentFlags = -1;

    static void attach(Context game) {
        context = game.getApplicationContext();
    }

    static synchronized Class<?> runtime() throws Exception {
        if (runtime == null) {
            ClassLoader loader = BoneFunctionSamples.class.getClassLoader();
            if (context != null) loader = AuthorMxcRuntime.loader(context);
            runtime = loader.loadClass("org.ysm.creator.PlayerPrograms");
        }
        return runtime;
    }

    private BoneFunctionSamples(JSONObject declaration, String[] calls, int ticket)
            throws Exception {
        JSONArray names = declaration.getJSONArray("names"),
                bodies = declaration.getJSONArray("bodies");
        Class<?> type = runtime();
        programs =
                type.getConstructor(String[].class, String[].class, String[].class)
                        .newInstance(strings(names), strings(bodies), calls);
        evaluate =
                type.getMethod(
                        "sample", float.class, float.class, int.class, int.class, float[].class);
        values = new float[calls.length];
        this.ticket = ticket;
    }

    private void close() throws Exception {
        programs.getClass().getMethod("close").invoke(programs);
    }

    // Called after the local actor and the active pack generation have been checked in native code.

    private static Throwable cause(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null)
            failure = failure.getCause();
        return failure;
    }

    private static String[] strings(JSONArray list) throws JSONException {
        String[] result = new String[list.length()];
        for (int i = 0; i < result.length; i++) result[i] = list.getString(i);
        return result;
    }

    private static void sources(Directory root, String folder, JSONArray names, JSONArray bodies)
            throws Exception {
        for (String file : root.listFiles(folder)) {
            if (!file.endsWith(".molang") || file.contains("@")) continue;
            names.put(file.substring(0, file.length() - 7));
            bodies.put(
                    new String(root.getFile(folder + "/" + file), StandardCharsets.UTF_8)
                            .replace("\uFEFF", ""));
        }
        for (String child : root.listDirectories(folder))
            sources(root, folder + "/" + child, names, bodies);
    }

    static void bind(
            Directory root,
            JSONObject manifest,
            JSONObject clips,
            JSONObject scripts,
            Map<String, byte[]> files)
            throws Exception {
        if (!clips.toString().toLowerCase(Locale.ROOT).contains("fn.")) return;
        JSONObject meta = manifest.getJSONObject("metadata");
        JSONArray issues = meta.optJSONArray("ysm_function_issues");
        if (issues == null) {
            issues = new JSONArray();
            meta.put("ysm_function_issues", issues);
        }
        String folder = manifest.getJSONObject("files").optString("function_path", "functions");
        JSONArray names = new JSONArray(), bodies = new JSONArray();
        sources(root, folder.isEmpty() ? "functions" : folder, names, bodies);
        JSONObject declaration = new JSONObject().put("names", names).put("bodies", bodies);
        Plan plan = new Plan(declaration);
        for (Iterator<String> ids = clips.keys(); ids.hasNext(); ) {
            String id = ids.next();
            JSONObject bones = clips.getJSONObject(id).optJSONObject("bones");
            if (bones == null) continue;
            for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
                String bone = it.next();
                JSONObject curves = bones.optJSONObject(bone);
                if (curves == null) continue;
                for (Iterator<String> keys = curves.keys(); keys.hasNext(); ) {
                    String channel = keys.next();
                    Object curve = curves.get(channel);
                    if (!curve.toString().toLowerCase(Locale.ROOT).contains("fn.")) continue;
                    try {
                        curves.put(channel, plan.rewrite(curve));
                    } catch (Exception | LinkageError e) {
                        keys.remove();
                        issues.put(id + " · " + bone + "." + channel + " · " + cause(e).toString());
                    }
                }
            }
        }
        if (plan.slots.isEmpty()) return;
        JSONArray calls = new JSONArray(plan.slots.keySet());
        declaration.put("calls", calls);
        files.put(
                BoneFunctionSamples.file, declaration.toString().getBytes(StandardCharsets.UTF_8));
        meta.put("ysm_bone_functions", calls);
        for (int i = issues.length() - 1; i >= 0; i--) {
            String path = issues.getString(i).split(" · ", 2)[0];
            String file = path.substring(path.lastIndexOf('/') + 1);
            if (plan.bound.contains(file.toLowerCase(Locale.ROOT))) issues.remove(i);
        }
        JSONArray pre = scripts.getJSONArray("pre_animation");
        for (int i = 0; i < calls.length(); i++) {
            pre.put("variable.ysm_function_sample = " + (i + 1) + ";");
            pre.put("variable.ysm_fn_" + i + " = variable.ysm_function_sample;");
        }
    }

    private static final class Plan {
        final JSONObject declaration;
        final Map<String, Integer> slots = new LinkedHashMap<>();
        final Set<String> bound = new HashSet<>();
        final Map<String, String> failures = new HashMap<>();

        Plan(JSONObject declaration) {
            this.declaration = declaration;
        }

        Object rewrite(Object node) throws Exception {
            if (node instanceof JSONObject) {
                JSONObject source = (JSONObject) node, copy = new JSONObject();
                for (Iterator<String> it = source.keys(); it.hasNext(); ) {
                    String key = it.next();
                    copy.put(key, rewrite(source.get(key)));
                }
                return copy;
            }
            if (node instanceof JSONArray) {
                JSONArray source = (JSONArray) node, copy = new JSONArray();
                for (int i = 0; i < source.length(); i++) copy.put(rewrite(source.get(i)));
                return copy;
            }
            if (!(node instanceof String)) return node;
            Matcher matcher = BoneFunctionSamples.call.matcher((String) node);
            StringBuffer output = new StringBuffer();
            while (matcher.find()) {
                if (matcher.group(1) == null) continue; // quoted author text
                if (matcher.group(2) == null)
                    throw new IllegalArgumentException("需要动态实参的 " + matcher.group());
                String call = matcher.group().toLowerCase(Locale.ROOT);
                Integer slot = slots.get(call);
                if (slot == null) {
                    if (failures.containsKey(call))
                        throw new IllegalArgumentException(failures.get(call));
                    try {
                        new BoneFunctionSamples(declaration, new String[] {call}, 0).close();
                    } catch (Exception | LinkageError e) {
                        String message = call + " · " + cause(e);
                        failures.put(call, message);
                        throw new IllegalArgumentException(message);
                    }
                    slot = slots.size();
                    slots.put(call, slot);
                    bound.add(matcher.group(1).toLowerCase(Locale.ROOT) + ".molang");
                }
                matcher.appendReplacement(output, "variable.ysm_fn_" + slot);
            }
            return matcher.appendTail(output).toString();
        }
    }
}
