package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 生成玩家普通姿势的混合控制器。轮盘动作只接管有关键帧的骨骼，其余骨骼延续步态和骑乘动画。 */
final class PoseTransitions {
    private static final String poseVariable = "variable.ysm_pose";
    private static final Pattern poseBinding =
            Pattern.compile("variable\\.ysm_pose\\s*==\\s*([0-9]+)");
    private static final String world = "ysm_motion_world";
    private static final String portrait = "ysm_motion_portrait";
    private static final String wheelPrefix = "animation.ysm.player.extra_";
    private static final String movingQuery = "math.abs(query.modified_move_speed) > 0.05";

    private PoseTransitions() {}

    static void prepare(File stage) throws Exception {
        File entityFile = new File(stage, "entity/player.entity.json");
        JSONObject entity = new JSONObject(ResourcePackStore.read(entityFile));
        JSONObject player =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject aliases = player.getJSONObject("animations");
        JSONObject scripts = player.getJSONObject("scripts");
        File controllersFile = new File(stage, "animation_controllers/ysm_player.controllers.json");
        JSONObject controllers =
                controllersFile.isFile()
                        ? new JSONObject(ResourcePackStore.read(controllersFile))
                        : new JSONObject()
                                .put("format_version", "1.10.0")
                                .put("animation_controllers", new JSONObject());
        JSONObject definitions = controllers.getJSONObject("animation_controllers");
        boolean blended = blend(scripts, "animate", aliases, definitions);
        // 带脚本的主控制器维护自己的状态，普通姿势列表位于它的默认回退分支。
        JSONObject coded = definitions.optJSONObject("controller.animation.ysm_coded_main");
        if (!blended && coded != null) {
            JSONObject ordinary = coded.getJSONObject("states").optJSONObject("default");
            if (ordinary != null) blended = blend(ordinary, "animations", aliases, definitions);
        }
        if (blended) {
            Files.createDirectories(controllersFile.getParentFile().toPath());
            write(controllersFile, controllers);
        }
        boolean gait = stabilizeGait(scripts);
        boolean wheel = prepareClips(stage, scripts, aliases);
        if (blended || gait || wheel) write(entityFile, entity);
    }

    private static boolean blend(
            JSONObject owner, String key, JSONObject aliases, JSONObject definitions)
            throws JSONException {
        JSONArray existing = owner.optJSONArray(key);
        if (existing == null) return false;
        Map<String, String> poses = new LinkedHashMap<>();
        JSONArray ordered = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject binding = existing.optJSONObject(i);
            String alias = binding != null && binding.length() == 1 ? binding.keys().next() : "";
            Matcher pose = poseBinding.matcher(binding == null ? "" : binding.optString(alias));
            if (!pose.matches() || !aliases.optString(alias).startsWith("animation.ysm.player.")) {
                ordered.put(existing.get(i));
                continue;
            }
            if (poses.isEmpty()) {
                ordered.put(new JSONObject().put(world, poseVariable + " > 0 && !query.is_in_ui"));
                ordered.put(
                        new JSONObject().put(portrait, poseVariable + " > 0 && query.is_in_ui"));
            }
            poses.put(alias, pose.group(1));
        }
        if (poses.size() < 2) return false;
        JSONObject body = motionController(poses);
        for (String view : new String[] {world, portrait}) {
            String id = "controller.animation." + view;
            definitions.put(id, body);
            aliases.put(view, id);
        }
        owner.put(key, ordered);
        return true;
    }

    private static JSONObject motionController(Map<String, String> poses) throws JSONException {
        JSONObject states = new JSONObject();
        Map<String, String> destinations = new LinkedHashMap<>();
        JSONArray riders = new JSONArray();
        int highestOrdinary = 0;
        String initial = null;
        for (Map.Entry<String, String> pose : poses.entrySet()) {
            String alias = pose.getKey(),
                    index = pose.getValue(),
                    condition = poseVariable + " == " + index;
            if (alias.startsWith("ysm_rider_")) {
                riders.put(new JSONObject().put(alias, condition));
                continue;
            }
            highestOrdinary = Math.max(highestOrdinary, Integer.parseInt(index));
            if (initial == null || alias.equals("ysm_idle")) initial = alias;
            destinations.put(alias, condition);
            states.put(alias, new JSONObject().put("animations", new JSONArray().put(alias)));
        }
        if (riders.length() > 0) {
            // 自定义坐骑使用普通姿势之后的连续编号，进出任意坐骑均只混合一次。
            destinations.put("custom_mount", poseVariable + " > " + highestOrdinary);
            states.put("custom_mount", new JSONObject().put("animations", riders));
        }
        for (String here : destinations.keySet()) {
            JSONArray transitions = new JSONArray();
            for (Map.Entry<String, String> target : destinations.entrySet()) {
                if (!target.getKey().equals(here))
                    transitions.put(new JSONObject().put(target.getKey(), target.getValue()));
            }
            states.getJSONObject(here)
                    .put("transitions", transitions)
                    .put("blend_transition", 0.1)
                    .put("blend_via_shortest_path", true);
        }
        return new JSONObject()
                .put("initial_state", initial == null ? "custom_mount" : initial)
                .put("states", states);
    }

    private static boolean stabilizeGait(JSONObject scripts) throws JSONException {
        JSONArray pre = scripts.getJSONArray("pre_animation");
        JSONArray result = new JSONArray();
        boolean changed = false;
        for (int i = 0; i < pre.length(); i++) {
            String line = pre.getString(i);
            if ((line.contains("variable.ysm_pose = (")
                            || line.contains("variable.ysm_ctrl_pose = ("))
                    && line.contains(movingQuery)) {
                if (!changed) {
                    // 小人可能在同一实体的两次世界采样之间求值。
                    result.put(
                            "q.is_in_ui ? {v.ysm_gait_ui = math.abs(q.modified_move_speed) > "
                                    + "((v.ysm_gait_ui ?? 0) ? 0.04 : 0.06); v.ysm_gait = v.ysm_gait_ui;}"
                                    + " : {v.ysm_gait_world = math.abs(q.modified_move_speed) > "
                                    + "((v.ysm_gait_world ?? 0) ? 0.04 : 0.06); v.ysm_gait = v.ysm_gait_world;};");
                    changed = true;
                }
                line = line.replace(movingQuery, "v.ysm_gait");
            }
            result.put(line);
        }
        if (changed) scripts.put("pre_animation", result);
        return changed;
    }

    private static boolean prepareClips(File stage, JSONObject scripts, JSONObject aliases)
            throws Exception {
        JSONArray animate = scripts.getJSONArray("animate"),
                normal = new JSONArray(),
                wheel = new JSONArray();
        File file = new File(stage, "animations/ysm_player.animation.json");
        JSONObject source = new JSONObject(ResourcePackStore.read(file));
        JSONObject clips = source.getJSONObject("animations");
        boolean changedClips = false;
        // PlayerMainPredicate 和 VehiclePredicate 规定这些内建槽循环播放，部分作者文件会省略 loop。
        for (String[] pose : PlayerClipBindings.poses) {
            String name = pose[0], clipId = "animation.ysm.player." + name;
            if (name.equals("death")
                    || name.equals("attacked")
                    || !clipId.equals(aliases.optString("ysm_" + name))) continue;
            JSONObject clip = clips.optJSONObject(clipId);
            if (clip != null && !Boolean.TRUE.equals(clip.opt("loop"))) {
                clip.put("loop", true);
                changedClips = true;
            }
        }
        for (int i = 0; i < animate.length(); i++) {
            JSONObject binding = animate.optJSONObject(i);
            String alias = binding != null && binding.length() == 1 ? binding.keys().next() : "";
            String clipId = aliases.optString(alias);
            if (!clipId.startsWith(wheelPrefix) || !alias.startsWith("ysm_extra_")) {
                normal.put(animate.get(i));
                continue;
            }
            JSONObject clip = clips.optJSONObject(clipId);
            if (clip != null && clip.has("bones") && !clip.has("override_previous_animation")) {
                clip.put("override_previous_animation", true);
                changedClips = true;
            }
            wheel.put(binding);
        }
        if (changedClips) write(file, source);
        if (wheel.length() == 0) return false;
        // 没有关键帧的骨骼继续普通轨道，例如只挥上身时保留下肢步态。
        for (int i = 0; i < wheel.length(); i++) normal.put(wheel.get(i));
        if (normal.toString().equals(animate.toString())) return false;
        scripts.put("animate", normal);
        return true;
    }

    private static void write(File file, JSONObject doc) throws Exception {
        Files.write(file.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
    }
}
