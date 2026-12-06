package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 将作者的主动作覆盖和常规姿势回退编译到同一个基岩版状态机。 */
final class CodedMainAnimation {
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
        if (issues == null) return;
        for (int i = 0; i < issues.length(); i++) {
            String path = issues.getString(i).split(" · ", 2)[0];
            if (!path.endsWith("@player_ctrl_main.molang")) continue;
            try {
                stage(root, path, desc, clips, source, meta, files);
                issues.remove(i);
            } catch (Exception | LinkageError failure) {
                Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
                issues.put(i, path + " · " + cause.getMessage());
            }
            return; // The first declared handler owns this event.
        }
    }

    private static void stage(
            Directory root,
            String path,
            JSONObject desc,
            JSONObject clips,
            JSONObject source,
            JSONObject meta,
            Map<String, byte[]> files)
            throws Exception {
        String body = new String(root.getFile(path), StandardCharsets.UTF_8).replace("\uFEFF", "");
        String[] branch =
                (String[])
                        BoneFunctionSamples.runtime()
                                .getMethod("conditionalController", String.class, String.class)
                                .invoke(null, body, path);
        String predicate = AuthorControllers.expression(branch[0]);
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray active = scripts.getJSONArray("animate"), base = new JSONArray();
        for (int i = 0; i < active.length(); i++) {
            JSONObject binding = active.optJSONObject(i);
            if (binding == null) continue;
            String key = binding.keys().next();
            if (binding.optString(key).startsWith("variable.ysm_pose ==")) base.put(binding);
        }
        if (base.length() == 0) throw new IllegalArgumentException("普通主控制器由另一组作者状态接管");
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        JSONObject clip = PlayerClipBindings.translatedClip(source, branch[1], springs);
        if (clip == null) throw new IllegalArgumentException("缺少可播放的作者动作 " + branch[1]);
        JSONObject controllers =
                files.containsKey(AuthorControllers.path)
                        ? new JSONObject(
                                new String(
                                        files.get(AuthorControllers.path), StandardCharsets.UTF_8))
                        : new JSONObject()
                                .put("format_version", "1.10.0")
                                .put("animation_controllers", new JSONObject());
        JSONObject definitions = controllers.getJSONObject("animation_controllers");
        JSONObject names = meta.optJSONObject("ysm_controllers");
        if (names == null) names = new JSONObject();
        int id = names.length() + 1;
        if (id > 4095) throw new IllegalArgumentException("控制器数量超出范围");
        String clipAlias = "ysm_coded_main_clip", clipId = "animation.ysm.coded.main";
        String controller = "controller.animation.ysm_coded_main";
        JSONObject normal =
                state(base, "author", predicate, Double.parseDouble(branch[2]), id * 4096 + 1);
        JSONObject author =
                state(
                        new JSONArray().put(clipAlias),
                        "default",
                        "!(" + predicate + ")",
                        Double.parseDouble(branch[3]),
                        id * 4096 + 2);
        definitions.put(
                controller,
                new JSONObject()
                        .put("initial_state", "default")
                        .put(
                                "states",
                                new JSONObject().put("default", normal).put("author", author)));
        JSONArray pre = scripts.getJSONArray("pre_animation");
        if (!pre.toString().contains("variable.ysm_ctrl_pose = 0;"))
            AuthorControllers.bindPose(pre);
        for (int i = active.length() - 1; i >= 0; i--) {
            JSONObject entry = active.optJSONObject(i);
            if (entry != null
                    && entry.optString(entry.keys().next()).startsWith("variable.ysm_pose =="))
                active.remove(i);
        }
        active.put(new JSONObject().put("ysm_coded_main", ActionBindings.view));
        desc.getJSONObject("animations").put("ysm_coded_main", controller).put(clipAlias, clipId);
        clips.put(clipId, clip);
        springs.appendTo(pre);
        names.put(
                Integer.toString(id),
                new JSONObject()
                        .put("name", "player_ctrl_main")
                        .put("states", new JSONObject().put("1", "default").put("2", branch[1])));
        meta.put("ysm_controllers", names)
                .put("ysm_coded_base", base)
                .put("ysm_coded_main_clip", clipId)
                .put("ysm_coded_main_controller", id);
        files.put(AuthorControllers.path, controllers.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject state(
            JSONArray clips, String target, String when, double fade, int id) throws JSONException {
        return new JSONObject()
                .put("animations", clips)
                .put("blend_transition", fade)
                .put("transitions", new JSONArray().put(new JSONObject().put(target, when)))
                .put(
                        "on_entry",
                        new JSONArray().put("variable.ysm_controller_state = " + id + ";"));
    }
}
