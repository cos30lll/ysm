package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** 将物品使用控制器绑定到装备动画层，使世界人物和 HUD 读取相同的状态。 */
final class CodedUseAnimation {
    static final String inspected = "ysm_use_program_sources";
    static final String audio = "audio/use-controller.json";
    private static final String prefix = "variable.ysm_use_program_";
    private static final String state = prefix + "state",
            clip = prefix + "clip",
            clock = prefix + "clock",
            run = prefix + "run";
    private static final String cue = prefix + "sound";

    static boolean missing(JSONObject card) {
        return !card.has(inspected)
                && !card.has(ShieldCombo.card)
                && !ShieldCombo.usePaths(card).isEmpty();
    }

    static void bind(
            Directory root,
            JSONObject manifest,
            JSONObject desc,
            JSONObject source,
            JSONObject clips,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject meta = manifest.getJSONObject("metadata");
        if (!missing(meta)) return;
        List<String> paths = ShieldCombo.usePaths(meta);
        JSONObject hashes = ShieldCombo.sourceDigests(paths, root);
        if (hashes == null) return;
        meta.put(inspected, hashes);
        if (paths.size() != 1) return;
        String path = paths.get(0);
        String body =
                new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8)
                        .replace("\uFEFF", "");
        String[][] rows;
        try {
            rows =
                    (String[][])
                            BoneFunctionSamples.runtime()
                                    .getMethod("useController", String.class, String.class)
                                    .invoke(null, body, path);
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return;
        }
        List<String> initial = new ArrayList<>(),
                inputs = new ArrayList<>(),
                program = new ArrayList<>();
        initial.add(clock + " = -1;");
        initial.add(clip + " = 0;");
        initial.add(state + " = 5;");
        Map<String, Integer> indices = new LinkedHashMap<>();
        Map<String, JSONObject> motions = new LinkedHashMap<>();
        List<String[]> sounds = new ArrayList<>();
        Set<String> cues = new LinkedHashSet<>();
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (String[] row : rows) {
            String guard = "(" + run + " && " + state + " == 0 && " + row[1] + ")";
            switch (row[0]) {
                case "variable":
                    initial.add(row[1] + " = 0;");
                    if (row[1].startsWith(prefix + "local_")) inputs.add(row[1] + " = 0;");
                    break;
                case "item":
                    String item = EquipmentAnimations.item(row[2], row[3]);
                    if (item == null || row[3].equals(":empty")) return;
                    inputs.add(
                            row[1]
                                    + " = query.is_using_item && !query.is_sleeping && ("
                                    + item
                                    + ");");
                    break;
                case "branch":
                    program.add(row[2] + " = " + guard + " && (" + row[3] + ");");
                    break;
                case "write":
                    program.add(row[2] + " = " + guard + " ? " + row[3] + " : " + row[2] + ";");
                    break;
                case "clip":
                    String name = row[2];
                    if (!indices.containsKey(name)) {
                        JSONObject raw = source.optJSONObject(name);
                        if (raw == null
                                || raw.has("timeline")
                                || raw.has("sound_effects")
                                || raw.has("particle_effects")
                                || raw.has("anim_time_update")) return;
                        JSONObject motion =
                                PlayerClipBindings.translatedClip(source, name, springs);
                        if (motion == null) return;
                        indices.put(name, indices.size() + 1);
                        motions.put(name, motion);
                    }
                    program.add(
                            clip + " = " + guard + " ? " + indices.get(name) + " : " + clip + ";");
                    break;
                case "sound":
                    cues.add(row[3]);
                    sounds.add(row);
                    program.add(cue + " = " + guard + " ? " + sounds.size() + " : 0;");
                    break;
                case "return":
                    program.add(state + " = " + guard + " ? " + row[2] + " : " + state + ";");
                    break;
                default:
                    throw new IllegalArgumentException("Unknown use-controller instruction");
            }
        }
        Map<String, byte[]> audio = new LinkedHashMap<>();
        if (!sounds.isEmpty()) {
            Map<String, String> registered =
                    ModelAudio.register(root, manifest.getJSONObject("files"), cues, audio);
            if (!registered.keySet().containsAll(cues)) return;
            JSONArray events = new JSONArray();
            for (String[] row : sounds)
                events.put(
                        new JSONArray()
                                .put(row[2])
                                .put(registered.get(row[3]))
                                .put(Integer.parseInt(row[4])));
            audio.put(
                    CodedUseAnimation.audio,
                    new JSONObject()
                            .put("events", events)
                            .toString()
                            .getBytes(StandardCharsets.UTF_8));
        }
        JSONObject scripts = desc.getJSONObject("scripts"),
                aliases = desc.getJSONObject("animations");
        JSONArray animate = scripts.getJSONArray("animate"),
                pre = scripts.getJSONArray("pre_animation");
        JSONArray init = new JSONArray(initial), authorInit = scripts.optJSONArray("initialize");
        for (int i = 0; authorInit != null && i < authorInit.length(); i++)
            init.put(authorInit.get(i));
        scripts.put("initialize", init);
        pre.put(run + " = query.life_time != " + clock + ";");
        pre.put(clock + " = query.life_time;");
        pre.put(state + " = " + run + " ? 0 : " + state + ";");
        for (String input : inputs) pre.put(input);
        for (String line : program) pre.put(line);
        springs.appendTo(pre);
        for (int i = 0; i < animate.length(); i++) {
            JSONObject binding = animate.optJSONObject(i);
            if (binding == null) continue;
            String alias = binding.keys().next();
            if (BowReleaseSound.isUseLayer(aliases.optString(alias)))
                binding.put(alias, "(" + binding.getString(alias) + ") && " + state + " == 5");
        }
        for (Map.Entry<String, Integer> entry : indices.entrySet()) {
            int index = entry.getValue();
            PlayerClipBindings.bindClip(
                    aliases,
                    animate,
                    clips,
                    motions.get(entry.getKey()),
                    "equipment_coded_use_" + index,
                    ActionBindings.view + " && " + state + " == 2 && " + clip + " == " + index);
        }
        files.putAll(audio);
        JSONArray issues = meta.getJSONArray("ysm_function_issues");
        for (int i = 0; i < issues.length(); i++)
            if (issues.getString(i).split(" · ", 2)[0].equals(path)) {
                issues.remove(i);
                break;
            }
    }
}
