package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** 为作者剑击剪辑绑定持续音效与分段更新，保持一次挥击内的时间顺序。 */
final class CodedSwingAnimation {
    private static final Pattern event =
            Pattern.compile(
                    "(?:v|variable)\\.([a-z_][a-z0-9_]*)\\s*=\\s*([-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+))\\s*;?",
                    Pattern.CASE_INSENSITIVE);
    private static final String active = "variable.ysm_swing_active";
    private static final String pick = "variable.ysm_swing_choice";
    private static final String alias = "ysm_coded_swing";
    private final String path;
    private String error;
    private String[][] stages;
    private final JSONObject clips = new JSONObject(), aliases = new JSONObject();
    private final BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
    private final Set<String> stageVars = new LinkedHashSet<>();

    private CodedSwingAnimation(String path) {
        this.path = path;
    }

    static CodedSwingAnimation read(Directory root, JSONObject manifest, JSONObject source)
            throws Exception {
        JSONObject files = manifest.getJSONObject("files");
        String folder = files.optString("function_path", "functions");
        String path = find(root, folder.isEmpty() ? "functions" : folder);
        if (path == null) return null;
        CodedSwingAnimation result = new CodedSwingAnimation(path);
        try {
            String body =
                    new String(root.getFile(path), StandardCharsets.UTF_8).replace("\uFEFF", "");
            result.stages =
                    (String[][])
                            BoneFunctionSamples.runtime()
                                    .getMethod("vanillaSwordSwing", String.class, String.class)
                                    .invoke(null, body, path);
            String dir =
                    files.optString(
                            "sound_path",
                            files.getJSONObject("player").optString("sound_path", "sounds"));
            for (int i = 1; i < result.stages.length; i++)
                result.readClip(root, dir.isEmpty() ? "sounds" : dir, i, source);
        } catch (Exception | LinkageError problem) {
            Throwable cause = problem.getCause() != null ? problem.getCause() : problem;
            result.error = cause.toString();
        }
        return result;
    }

    private static String find(Directory root, String directory) throws Exception {
        for (String file : root.listFiles(directory))
            if (file.endsWith("@player_ctrl_swing.molang")) return directory + "/" + file;
        for (String folder : root.listDirectories(directory)) {
            String found = find(root, directory + "/" + folder);
            if (found != null) return found;
        }
        return null;
    }

    private void readClip(Directory root, String folder, int index, JSONObject source)
            throws Exception {
        String[] stage = stages[index];
        JSONObject clip = PlayerClipBindings.translatedClip(source, stage[1], springs);
        if (clip == null
                || clip.has("anim_time_update")
                || clip.optBoolean("loop")
                || clip.optDouble("animation_length", 0) <= 0)
            throw new IOException("缺少可用的单次动作 " + stage[1]);
        if (!stage[2].matches("[a-zA-Z0-9_-]+") || !stage[3].matches("[a-zA-Z0-9_-]+"))
            throw new IOException("挥动音效需要可识别的名称");
        boolean hasSound = false;
        for (String file : root.listFiles(folder)) {
            int ext = file.lastIndexOf('.');
            if (ext > 0 && file.substring(0, ext).equals(stage[3])) hasSound = true;
        }
        if (!hasSound) throw new IOException("缺少挥动音效 " + stage[3]);
        JSONObject sounds = clip.optJSONObject("sound_effects");
        if (sounds == null) {
            sounds = new JSONObject();
            clip.put("sound_effects", sounds);
        }
        JSONArray zero =
                new JSONArray()
                        .put(
                                new JSONObject()
                                        .put("effect", stage[3])
                                        .put("ysm_play_once_id", stage[2]));
        Object previous = sounds.opt("0.0");
        if (previous instanceof JSONArray) {
            JSONArray events = (JSONArray) previous;
            for (int i = 0; i < events.length(); i++) zero.put(events.get(i));
        } else if (previous != null) zero.put(previous);
        sounds.put("0.0", zero);
        JSONObject timeline = clip.optJSONObject("timeline");
        if (timeline != null) {
            TreeMap<Double, List<String[]>> writes = new TreeMap<>();
            for (Iterator<String> times = timeline.keys(); times.hasNext(); ) {
                String key = times.next();
                double at = Double.parseDouble(key);
                if (!Double.isFinite(at) || at <= 0 || at > clip.getDouble("animation_length"))
                    throw new IOException("挥动时间线需要动作内的正数时间");
                Object raw = timeline.get(key);
                JSONArray events =
                        raw instanceof JSONArray ? (JSONArray) raw : new JSONArray().put(raw);
                List<String[]> group = writes.computeIfAbsent(at, ignored -> new ArrayList<>());
                for (int n = 0; n < events.length(); n++) {
                    Matcher m = event.matcher(events.getString(n).trim());
                    if (!m.matches()) throw new IOException("未适配的挥动时间线 " + events.getString(n));
                    String variable = "variable." + m.group(1).toLowerCase(Locale.ROOT);
                    if (!Arrays.deepToString(stages).contains(variable))
                        throw new IOException("时间线写入控制器以外的变量 " + variable);
                    stageVars.add(variable);
                    group.add(new String[] {variable, m.group(2)});
                }
            }
            StringBuilder clock =
                    new StringBuilder("t.ysm_next = query.anim_time + query.delta_time; ");
            for (Map.Entry<Double, List<String[]>> entry : writes.entrySet()) {
                String gate =
                        "("
                                + CodedSwingAnimation.active
                                + " == "
                                + index
                                + " && query.anim_time < "
                                + entry.getKey()
                                + " && t.ysm_next >= "
                                + entry.getKey()
                                + ")";
                for (String[] write : entry.getValue())
                    clock.append(write[0])
                            .append(" = ")
                            .append(gate)
                            .append(" ? ")
                            .append(write[1])
                            .append(" : ")
                            .append(write[0])
                            .append("; ");
            }
            clip.remove("timeline");
            clip.put("anim_time_update", clock.append("return t.ysm_next;").toString());
        }
        String alias = CodedSwingAnimation.alias + "_clip_" + index,
                id = "animation.ysm.coded.swing." + index;
        aliases.put(alias, id);
        clips.put(id, clip);
    }

    boolean ready() {
        return error == null;
    }

    void bind(JSONObject desc, JSONObject hostClips, JSONObject meta, Map<String, byte[]> files)
            throws Exception {
        JSONArray issues = meta.getJSONArray("ysm_function_issues");
        int slot = -1;
        for (int i = 0; i < issues.length(); i++)
            if (issues.getString(i).split(" · ", 2)[0].equals(path)) {
                slot = i;
                break;
            }
        if (slot < 0) return;
        if (!ready()) {
            issues.put(slot, path + " · " + error);
            return;
        }
        JSONObject scripts = desc.getJSONObject("scripts"),
                preNames = meta.optJSONObject("ysm_controllers");
        if (preNames == null) {
            preNames = new JSONObject();
            meta.put("ysm_controllers", preNames);
        }
        int id = preNames.length() + 1;
        if (id >= 4096) throw new IOException("挥动控制器索引溢出");
        JSONArray pre = scripts.getJSONArray("pre_animation"),
                init = scripts.optJSONArray("initialize");
        if (init == null) {
            init = new JSONArray();
            scripts.put("initialize", init);
        }
        for (String variable : stageVars) init.put(variable + " = 0;");
        init.put(CodedSwingAnimation.active + " = 0;").put(pick + " = 0;");
        pre.put(pick + " = 0;");
        String sword = EquipmentAnimations.item("mainhand", ":sword");
        String swinging = "variable.ysm_sword_swinging";
        pre.put(swinging + " = variable.attack_time > 0 && !query.is_sleeping && " + sword + ";");
        for (int i = 1; i < stages.length; i++)
            pre.put(
                    pick
                            + " = ("
                            + swinging
                            + " && "
                            + pick
                            + " == 0 && "
                            + stages[i][0]
                            + ") ? "
                            + i
                            + " : "
                            + pick
                            + ";");
        JSONObject states = new JSONObject(), labels = new JSONObject().put("1", "default");
        double blend = Double.parseDouble(stages[0][0]);
        for (int i = 0; i < stages.length; i++) {
            JSONArray transitions = new JSONArray();
            for (int j = 1; j < stages.length; j++)
                if (i != j) transitions.put(new JSONObject().put("swing_" + j, pick + " == " + j));
            JSONObject state =
                    new JSONObject()
                            .put("transitions", transitions)
                            .put("blend_transition", blend)
                            .put(
                                    "on_entry",
                                    new JSONArray()
                                            .put(CodedSwingAnimation.active + " = " + i + ";")
                                            .put(
                                                    "variable.ysm_controller_state = "
                                                            + (id * 4096 + i + 1)
                                                            + ";"));
            if (i > 0) {
                labels.put(Integer.toString(i + 1), stages[i][1]);
                transitions.put(
                        new JSONObject()
                                .put(
                                        "default",
                                        pick
                                                + " == 0 && (query.all_animations_finished || variable.attack_time > 0 || query.is_sleeping)"));
                state.put(
                        "animations",
                        new JSONArray().put(CodedSwingAnimation.alias + "_clip_" + i));
            }
            states.put(i == 0 ? "default" : "swing_" + i, state);
        }
        JSONObject controllers =
                files.containsKey(AuthorControllers.path)
                        ? new JSONObject(
                                new String(
                                        files.get(AuthorControllers.path), StandardCharsets.UTF_8))
                        : new JSONObject()
                                .put("format_version", "1.10.0")
                                .put("animation_controllers", new JSONObject());
        String controller = "controller.animation." + CodedSwingAnimation.alias;
        controllers
                .getJSONObject("animation_controllers")
                .put(controller, new JSONObject().put("states", states));
        aliases.put(CodedSwingAnimation.alias, controller);
        for (Iterator<String> it = aliases.keys(); it.hasNext(); ) {
            String name = it.next();
            desc.getJSONObject("animations").put(name, aliases.get(name));
        }
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            String name = it.next();
            hostClips.put(name, clips.get(name));
        }
        JSONArray active = scripts.getJSONArray("animate");
        for (int i = 0; i < active.length(); i++) {
            JSONObject entry = active.optJSONObject(i);
            if (entry != null && entry.has("ysm_swing_hand"))
                entry.put(
                        "ysm_swing_hand",
                        "(" + entry.getString("ysm_swing_hand") + ") && !" + sword);
        }
        active.put(new JSONObject().put(CodedSwingAnimation.alias, ActionBindings.view));
        springs.appendTo(pre);
        preNames.put(
                Integer.toString(id),
                new JSONObject().put("name", "player_ctrl_swing").put("states", labels));
        files.put(AuthorControllers.path, controllers.toString().getBytes(StandardCharsets.UTF_8));
        issues.remove(slot);
    }
}
