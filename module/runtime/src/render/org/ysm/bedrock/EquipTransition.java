package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 记录第一人称装备身份变化，重复切回同一物品时重播下沉动作，并与引擎自身的举手动画协调。 */
final class EquipTransition {
    private static final String camera = "v.is_first_person && !v.map_face_icon && !q.is_in_ui";
    private static final String world =
            "(v.ysm_is_local || v.is_first_person) && !v.map_face_icon && !q.is_in_ui";
    private static final String alias = "ysm_first_person_equip";
    private static final String clipName = "animation.ysm.first_person.equip";
    private static final String dip =
            "math.clamp(math.min(t.phase / 0.10,(0.24 - t.phase) / 0.14),0,1)";

    private EquipTransition() {}

    static void bind(File pack, JSONObject player) throws Exception {
        JSONObject aliases = player.getJSONObject("animations");
        boolean previouslyBound = clipName.equals(aliases.optString(alias));
        if (aliases.has(alias) && !previouslyBound) return;
        JSONObject scripts = player.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        JSONObject bones = new JSONObject();
        for (String hand : new String[] {"main", "off"}) {
            String prefix = "v.ysm_equip_" + hand + "_";
            String previous = prefix + "item", start = prefix + "start", depth = prefix + "depth";
            String nativeSwap = prefix + "native";
            boolean main = hand.equals("main");
            String height = main ? "v.player_arm_height" : "c.player_offhand_arm_height";
            String slot = "'" + hand + "_hand'";
            // 原版左臂的切换轨道会跳过这两种副手物品。
            String nativeDepth =
                    main
                            ? "1 - t.height"
                            : "(t.item == 'filled_map' || t.item == 'shield' ? 0 : 1 - t.height)";
            // 两种视角都记录选择历史，手臂高度只由第一人称相机计算。
            String script =
                    world
                            + " ? {"
                            + "t.item = q.get_equipped_item_name("
                            + slot
                            + ");"
                            + HandStateBindings.frameTime(prefix + "time")
                            + "t.phase = t.now - ("
                            + start
                            + " ?? -1) - 0.10;"
                            + "t.target = t.rewind || ("
                            + nativeSwap
                            + " ?? 0) ? 0 : "
                            + dip
                            + ";"
                            + "t.changed = ("
                            + previous
                            + " ?? t.item) != t.item;"
                            + "t.rewind ? {"
                            + start
                            + " = -1;};"
                            + "t.changed ? {"
                            + start
                            + " = t.now - (t.target > 0 ? 0.10 + 0.10 * t.target : 0);"
                            + nativeSwap
                            + " = 0;};"
                            + previous
                            + " = t.item;"
                            + "v.is_first_person ? {t.height = math.clamp(("
                            + height
                            + " ?? 1),0,1);"
                            + "t.native_depth = "
                            + nativeDepth
                            + ";"
                            + "t.elapsed = t.now - ("
                            + start
                            + " ?? -1);"
                            // 原版动作先开始时保留完整回升；原版动作来得较晚时，只补齐作者下沉轨道尚未产生的位移。
                            + "t.elapsed >= 0 && t.elapsed <= 0.10 && t.native_depth > 0.01"
                            + " && math.abs(t.height - ("
                            + prefix
                            + "height ?? 1)) > 0.001 ? {"
                            + nativeSwap
                            + " = 1;};"
                            + prefix
                            + "height = t.height;"
                            + depth
                            + " = ("
                            + nativeSwap
                            + " ?? 0) ? 0 : math.max(0,t.target - t.native_depth);"
                            + "};};";
            int index = pre.length();
            if (previouslyBound) {
                for (int i = 0; i < pre.length(); i++) {
                    String existing = pre.optString(i);
                    if (existing.contains(previous + " = t.item;")) {
                        index = i;
                        break;
                    }
                }
            }
            pre.put(index, script);
            String y = "-10 * (" + depth + " ?? 0)";
            bones.put(
                    main ? "rightarm" : "leftarm",
                    new JSONObject().put("position", new JSONArray().put(0).put(y).put(0)));
        }
        aliases.put(alias, clipName);
        if (!previouslyBound)
            scripts.getJSONArray("animate")
                    .put(new JSONObject().put(alias, camera + " && !q.blocking"));
        JSONObject clip = new JSONObject().put("loop", true).put("bones", bones);
        JSONObject document =
                new JSONObject()
                        .put("format_version", "1.8.0")
                        .put("animations", new JSONObject().put(clipName, clip));
        File file = new File(pack, "animations/ysm_first_person_equip.animation.json");
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), document.toString().getBytes(StandardCharsets.UTF_8));
    }
}
