package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;

/** 识别作者四阶段盾牌使用程序，绑定每阶段选择的动作与声音。 */
final class ShieldCombo {
    private static final String defaultShieldClip =
            "animation.ysm.player.equipment_use_offhand_shield";
    static final String card = "ysm_shield_combo", checked = "ysm_shield_combo_inspected";
    static final String input = "variable.ysm_shield_combo_input";
    static final String[] hit = {"PefectDef", "PefectDef2", "PefectDef3", "PefectDef4"};
    static final String[] ready = {"Def2", "Def3", "Def4"};
    static final String inspectedSources = "ysm_shield_use_sources";
    static final int current = 3;
    private static final String partialParticles = " 部分作者粒子指令尚未适配。";
    private static final String hitRequirement = " · 命中连段需要副手持盾，并由游戏报告盾牌正在冷却。";

    static java.util.List<String> usePaths(JSONObject meta) {
        java.util.List<String> found = new java.util.ArrayList<>();
        JSONArray issues = meta.optJSONArray("ysm_function_issues");
        for (int i = 0; issues != null && i < issues.length(); i++) {
            String path = issues.optString(i).split(" · ", 2)[0];
            if (ShieldUsePattern.slot(path)) found.add(path);
        }
        return found;
    }

    static boolean missing(JSONObject meta) {
        return !meta.has(ShieldCombo.card)
                && meta.optInt(checked) < current
                && !usePaths(meta).isEmpty();
    }

    static JSONObject sourceDigests(java.util.List<String> paths, Directory root) throws Exception {
        JSONObject hashes = new JSONObject();
        for (String path : paths) {
            if (!root.hasFile(path)) return null;
            hashes.put(path, BoneTransparencyUpgrade.digest(ModelSourceFiles.readFile(root, path)));
        }
        return hashes;
    }

    // Previously imported packs already contain the original timeline in their presentation data.

    static void bind(
            Directory root,
            JSONObject manifest,
            JSONObject desc,
            JSONObject source,
            JSONObject converted,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject meta = manifest.getJSONObject("metadata");
        if (!missing(meta)) return;
        java.util.List<String> paths = usePaths(meta);
        meta.put(checked, current);
        JSONObject hashes = sourceDigests(paths, root);
        if (hashes == null) return;
        meta.put(inspectedSources, hashes);
        JSONArray issues = meta.getJSONArray("ysm_function_issues");
        int which = -1;
        String path = "";
        for (int i = 0; i < issues.length(); i++) {
            String name = issues.getString(i).split(" · ", 2)[0];
            if (!ShieldUsePattern.slot(name)) continue;
            if (which >= 0) return;
            which = i;
            path = name;
        }
        if (which < 0) return;
        ShieldUsePattern roles =
                ShieldUsePattern.parse(
                        new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8));
        if (roles == null) return;
        JSONObject defaultShield = converted.optJSONObject(defaultShieldClip);
        if (defaultShield == null || defaultShield.optJSONObject("bones") == null) return;
        JSONObject stages = new JSONObject();
        LinkedHashSet<String> names = new LinkedHashSet<>(Arrays.asList(roles.hit));
        names.addAll(Arrays.asList(roles.ready));
        if (names.contains(defaultShieldClip)) return;
        boolean knownParticleTracks = true;
        for (String name : names) {
            JSONObject clip = source.optJSONObject(name);
            if (clip == null
                    || clip.optJSONObject("bones") == null
                    || !(clip.optDouble("animation_length", 0) > 0)) return;
            if (ShieldParticleTrack.readIfSupported(clip, roles.state) == null)
                knownParticleTracks = false;
            JSONObject timeline = clip.optJSONObject("timeline");
            if (timeline == null) return;
            JSONObject stage = null;
            for (java.util.Iterator<String> times = timeline.keys(); times.hasNext(); ) {
                String t = times.next();
                Object value = timeline.get(t);
                JSONArray lines =
                        value instanceof JSONArray ? (JSONArray) value : new JSONArray().put(value);
                for (int i = 0; i < lines.length(); i++) {
                    String line = lines.getString(i).trim();
                    int next = ShieldUsePattern.advance(line, roles.state);
                    if (next >= 0) {
                        if (stage != null) return;
                        double time = Double.parseDouble(t);
                        if (!Double.isFinite(time) || time < 0) return;
                        stage = new JSONObject().put("time", time).put("next", next);
                    } else if (!ShieldParticleTrack.effectInstruction(line, roles.state)) return;
                }
            }
            if (stage == null) return;
            stages.put(name, stage);
        }
        Map<String, String> sounds =
                ModelAudio.register(
                        root,
                        manifest.getJSONObject("files"),
                        new LinkedHashSet<>(Arrays.asList(roles.sounds)),
                        files);
        if (!sounds.keySet().containsAll(Arrays.asList(roles.sounds))) return;
        meta.put(
                ShieldCombo.card,
                new JSONObject()
                        .put("clips", stages)
                        .put("sounds", new JSONObject(sounds))
                        .put("hit", new JSONArray(Arrays.asList(roles.hit)))
                        .put("ready", new JSONArray(Arrays.asList(roles.ready)))
                        .put("soundEvents", new JSONArray(Arrays.asList(roles.sounds)))
                        .put("soundKeys", new JSONArray(Arrays.asList(roles.keys)))
                        .put("stageVariable", roles.state));
        desc.getJSONObject("scripts").getJSONArray("initialize").put(input + " = 0;");
        issues.put(which, path + hitRequirement + (knownParticleTracks ? "" : partialParticles));
    }
}
