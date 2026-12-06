package org.ysm.bedrock;

import android.content.Context;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.regex.*;

/** 为作者骨骼通道中的函数采集当前玩家帧输入，使装备和姿势使用同一组变量。 */
final class BoneFunctionSamples {
    static final String file = "presentation/bone-functions.json";
    private static final String number = "[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d+)?";
    static final Pattern call =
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

    static String[] strings(JSONArray list) throws JSONException {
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
            JSONObject description,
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
        JSONObject scripts = description.getJSONObject("scripts");
        for (Iterator<String> ids = clips.keys(); ids.hasNext(); ) {
            String id = ids.next();
            JSONObject clip = clips.getJSONObject(id);
            JSONObject bones = clip.optJSONObject("bones");
            if (bones == null) continue;
            String guard = springLayerGuard(id, clip, description);
            for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
                String bone = it.next();
                JSONObject curves = bones.optJSONObject(bone);
                if (curves == null) continue;
                for (Iterator<String> keys = curves.keys(); keys.hasNext(); ) {
                    String channel = keys.next();
                    Object curve = curves.get(channel);
                    if (!curve.toString().toLowerCase(Locale.ROOT).contains("fn.")) continue;
                    try {
                        curves.put(channel, plan.channel(curve, guard));
                    } catch (Exception | LinkageError e) {
                        keys.remove();
                        issues.put(id + " · " + bone + "." + channel + " · " + cause(e).toString());
                    }
                }
            }
        }
        if (plan.bound.isEmpty()) return;
        JSONArray calls = new JSONArray(plan.slots.keySet());
        if (calls.length() > 0) {
            declaration.put("calls", calls);
            meta.put("ysm_bone_functions", calls);
        }
        if (!plan.motionCalls.isEmpty()) declaration.put("preview_motion", new JSONArray(plan.motionCalls));
        if (calls.length() > 0 || !plan.motionCalls.isEmpty())
            files.put(file, declaration.toString().getBytes(StandardCharsets.UTF_8));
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
        for (int i = 0; i < plan.motionStatements.size(); i++) {
            String statement = plan.motionStatements.get(i);
            Set<String> gates = plan.motionGates.get(i);
            pre.put(gates.isEmpty() ? statement : "(" + String.join(" || ", gates) + ") ? {" + statement + "};");
        }
    }

    // 前置并行动画由玩家实体上的直接别名驱动。控制器内的过渡、混合和关键帧
    // 可以改变实际采样时机，不能在 pre_animation 中无条件执行它们的有状态函数。
    private static String springLayerGuard(String id, JSONObject clip, JSONObject description)
            throws JSONException {
        final String prefix = "animation.ysm.player.";
        if (!id.matches("animation\\.ysm\\.player\\.pre_parallel[0-7]")
                || !clip.optBoolean("loop") || clip.has("blend_weight")) return null;
        String alias = "ysm_" + id.substring(prefix.length());
        if (!id.equals(description.getJSONObject("animations").optString(alias))) return null;
        JSONArray animate = description.getJSONObject("scripts").getJSONArray("animate");
        for (int i = 0; i < animate.length(); i++) {
            JSONObject entry = animate.optJSONObject(i);
            if (entry != null && entry.has(alias)) return "(" + entry.getString(alias) + ")";
            if (alias.equals(animate.opt(i))) return "1";
        }
        return null;
    }

    private static boolean constantChannel(Object curve) {
        if (curve instanceof JSONArray || curve instanceof String) return true;
        if (!(curve instanceof JSONObject)) return false;
        JSONObject keys = (JSONObject) curve;
        if (keys.length() != 1) return false;
        String time = keys.keys().next();
        if (!time.matches("0(?:\\.0+)?")) return false;
        Object at = keys.opt(time);
        if (at instanceof JSONArray) return true;
        if (!(at instanceof JSONObject)) return false;
        JSONObject frame = (JSONObject) at;
        Object pre = frame.opt("pre"), post = frame.opt("post");
        return pre == null || post == null || pre.toString().equals(post.toString());
    }

    private static final class Plan {
        final JSONObject declaration;
        final Map<String, Integer> slots = new LinkedHashMap<>();
        final Map<String, String> variables = new HashMap<>();
        final List<String> motionStatements = new ArrayList<>();
        final List<Set<String>> motionGates = new ArrayList<>();
        final Map<String, Integer> springSlots = new HashMap<>();
        final List<String> motionCalls = new ArrayList<>();
        final Set<String> bound = new HashSet<>();
        final Map<String, String> failures = new HashMap<>();

        Plan(JSONObject declaration) {
            this.declaration = declaration;
        }

        private String bindCall(String call) throws Exception {
            String[] motion;
            try {
                new BoneFunctionSamples(declaration, new String[] {call}, 0).close();
            } catch (Exception pureFailure) {
                // 离散输入继续通过解释器取样。运动查询和命名弹簧需要当前实体的
                // 连续时间与姿态，直接在导入时编译，随后由常规发布器接入求解器。
                Method compiler = runtime().getMethod("bedrockMotionExpression",
                        String[].class, String[].class, String.class, Function.class);
                Function<String, String[]> springs = BedrockActionRuntime.Bindings::boneInstructions;
                motion = (String[]) compiler.invoke(null, strings(declaration.getJSONArray("names")),
                        strings(declaration.getJSONArray("bodies")), call, springs);
                if (motion == null) throw pureFailure;
                String variable = "variable.ysm_motion_fn_" + motionStatements.size();
                if (motion[0].contains(" = variable.ysm_phy_step;")) springSlots.put(call, motionStatements.size());
                motionStatements.add(motion[0] + variable + " = " + motion[1] + ";");
                motionGates.add(new LinkedHashSet<>());
                motionCalls.add(call);
                return variable;
            }
            int slot = slots.size();
            slots.put(call, slot);
            return "variable.ysm_fn_" + slot;
        }

        Object channel(Object curve, String guard) throws Exception {
            int firstSample = slots.size(), firstMotion = motionCalls.size();
            Set<Integer> channelSprings = new LinkedHashSet<>();
            Set<String> functions = new HashSet<>();
            try {
                Object result = rewrite(curve, constantChannel(curve) ? guard : null, channelSprings, functions);
                for (int slot : channelSprings) motionGates.get(slot).add(guard);
                bound.addAll(functions);
                return result;
            } catch (Exception | LinkageError error) {
                // 同一轨道的后续轴可能失败。撤销这次新建的采样，避免删除轨道后仍写共享弹簧。
                for (Iterator<Map.Entry<String, Integer>> it = slots.entrySet().iterator(); it.hasNext();) {
                    Map.Entry<String, Integer> item = it.next();
                    if (item.getValue() >= firstSample) {
                        variables.remove(item.getKey());
                        it.remove();
                    }
                }
                while (motionCalls.size() > firstMotion) {
                    int last = motionCalls.size() - 1;
                    String call = motionCalls.remove(last);
                    variables.remove(call);
                    springSlots.remove(call);
                    motionStatements.remove(last);
                    motionGates.remove(last);
                }
                throw error;
            }
        }

        private Object rewrite(Object node, String guard, Set<Integer> channelSprings, Set<String> functions)
                throws Exception {
            if (node instanceof JSONObject) {
                JSONObject source = (JSONObject) node, copy = new JSONObject();
                for (Iterator<String> it = source.keys(); it.hasNext(); ) {
                    String key = it.next();
                    copy.put(key, rewrite(source.get(key), guard, channelSprings, functions));
                }
                return copy;
            }
            if (node instanceof JSONArray) {
                JSONArray source = (JSONArray) node, copy = new JSONArray();
                for (int i = 0; i < source.length(); i++) copy.put(rewrite(source.get(i), guard, channelSprings, functions));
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
                String variable = variables.get(call);
                if (variable == null) {
                    if (failures.containsKey(call))
                        throw new IllegalArgumentException(failures.get(call));
                    try {
                        variable = bindCall(call);
                    } catch (Exception | LinkageError e) {
                        String message = call + " · " + cause(e);
                        failures.put(call, message);
                        throw new IllegalArgumentException(message);
                    }
                    variables.put(call, variable);
                }
                Integer spring = springSlots.get(call);
                if (spring != null) {
                    String expr = (String) node;
                    if (guard == null || expr.indexOf('?') >= 0 || expr.indexOf(';') >= 0
                            || expr.contains("&&") || expr.contains("||"))
                        throw new IllegalArgumentException("弹簧函数需要可确定采样条件的骨骼通道");
                    channelSprings.add(spring);
                }
                functions.add(matcher.group(1).toLowerCase(Locale.ROOT) + ".molang");
                matcher.appendReplacement(output, variable);
            }
            return matcher.appendTail(output).toString();
        }
    }
}
