package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** 生成调试字段的帧采样程序，分别记录动画前后的玩家变量，供原生层读取。 */
final class ModelObservation {
    private ModelObservation() {}

    static void write(File stage, List<ModelDebugConsole.Field> fields) throws Exception {
        if (fields.isEmpty()) return;
        File file = new File(stage, "entity/player.entity.json");
        JSONObject player = new JSONObject(ResourcePackStore.read(file));
        JSONObject scripts =
                player.getJSONObject("minecraft:client_entity")
                        .getJSONObject("description")
                        .getJSONObject("scripts");
        JSONArray original = scripts.getJSONArray("pre_animation"), result = new JSONArray();
        // 新的世界时刻开始时，上一帧的姿势变量可能仍然可读。先提交已观察到的动画后数值，再运行动画前脚本。
        String world = AuthorVariableBindings.localPlayerQuery + " && !q.is_in_ui";
        result.put("v.ysm_rec_frame=" + world + " && (v.ysm_rec_clock ?? -1)!=q.life_time;");
        for (ModelDebugConsole.Field f : fields)
            if (f.post)
                result.put(
                        sample(
                                f,
                                "v.ysm_rec_frame && (v.ysm_rec_clock ?? -1)>=0 && q.life_time>v.ysm_rec_clock"));
        for (int i = 0; i < original.length(); i++) result.put(original.get(i));
        for (ModelDebugConsole.Field f : fields)
            if (!f.post) result.put(sample(f, "v.ysm_rec_frame"));
        result.put("v.ysm_rec_frame?{v.ysm_rec_clock=q.life_time;};");
        scripts.put("pre_animation", result);
        Files.write(file.toPath(), player.toString().getBytes(StandardCharsets.UTF_8));
        ResourceReload.clearObservations();
    }

    private static String sample(ModelDebugConsole.Field field, String condition) {
        if (field.slot < 0
                || field.slot > 255
                || !field.name.matches("variable\\.[a-z_][a-z0-9_.]*"))
            throw new IllegalArgumentException("无效的标量观察项");
        String value =
                "variable.ysm_debug_clock".equals(field.name)
                        ? (field.post ? "v.ysm_rec_clock" : "q.life_time")
                        : field.name;
        return "("
                + condition
                + ")?{q.has_any_family('ysm:observe')?{v.ysm_rec_slot=q.debug_output("
                + field.slot
                + ");v.ysm_rec_value=q.debug_output(("
                + value
                + ")??-3.4028e38);};};";
    }
}
