package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.Set;
import java.util.TreeSet;

/** 将作者箭头的纵轴变换到原版箭头坐标系，保留飞行俯仰、偏航和命中后的抖动。 */
final class ArrowFlightBinding {
    private static final String flight = "ysm_arrow_flight";
    private static final String clipName = "animation.ysm.arrow.flight";

    private ArrowFlightBinding() {}

    static void prepare(File pack) throws Exception {
        File entityFile = new File(pack, "entity/arrow.entity.json");
        if (!entityFile.isFile()) return;
        JSONObject entity = read(entityFile);
        JSONObject desc =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject aliases = desc.optJSONObject("animations");
        if (aliases == null || !"animation.arrow.move".equals(aliases.optString("move"))) return;
        JSONArray animate = desc.getJSONObject("scripts").getJSONArray("animate");
        int stockMove = 0;
        while (stockMove < animate.length() && !"move".equals(animate.opt(stockMove))) stockMove++;
        if (stockMove == animate.length()) return;

        String model = desc.getJSONObject("geometry").optString("ysm_projectile");
        if (model.isEmpty()) return;
        File meshFile = new File(pack, "models/entity/ysm_player.geo.json");
        JSONObject meshDocument = read(meshFile);
        JSONArray meshes = meshDocument.getJSONArray("minecraft:geometry");
        for (int i = 0; i < meshes.length(); i++) {
            JSONObject mesh = meshes.getJSONObject(i);
            if (!model.equals(mesh.getJSONObject("description").optString("identifier"))) continue;

            File motionFile = new File(pack, "animations/ysm_player.animation.json");
            JSONObject motion = read(motionFile);
            JSONObject clips = motion.getJSONObject("animations");
            JSONArray bones = mesh.getJSONArray("bones");
            Set<String> reserved = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (int b = 0; b < bones.length(); b++)
                reserved.add(bones.getJSONObject(b).getString("name"));
            for (Iterator<String> it = aliases.keys(); it.hasNext(); ) {
                JSONObject clip = clips.optJSONObject(aliases.getString(it.next()));
                JSONObject tracks = clip == null ? null : clip.optJSONObject("bones");
                if (tracks != null)
                    for (Iterator<String> names = tracks.keys(); names.hasNext(); )
                        reserved.add(names.next());
            }
            String frame = flight, basis = "ysm_arrow_axes";
            while (reserved.contains(frame)) frame += "_";
            while (reserved.contains(basis)) basis += "_";

            // 原版箭尖朝 -Z，作者几何的箭尖朝 -X。把静态旋转放在飞行骨骼下，俯仰与偏航仍沿原版轴向。
            JSONArray mounted =
                    new JSONArray()
                            .put(
                                    new JSONObject()
                                            .put("name", frame)
                                            .put("pivot", new JSONArray("[0,1,0]")))
                            .put(
                                    new JSONObject()
                                            .put("name", basis)
                                            .put("parent", frame)
                                            .put("pivot", new JSONArray("[0,0,0]"))
                                            .put("rotation", new JSONArray("[0,-90,0]")));
            for (int b = 0; b < bones.length(); b++) {
                JSONObject bone = bones.getJSONObject(b);
                if (bone.optString("parent").isEmpty()) bone.put("parent", basis);
                mounted.put(bone);
            }
            mesh.put("bones", mounted);

            // 保留原有 body 及其动画通道，覆盖作者自带骨骼和旧导入器合成锚点两种来源。
            String alias = flight, id = clipName;
            while (aliases.has(alias)) alias += "_";
            while (clips.has(id)) id += "_";
            JSONObject transform =
                    new JSONObject()
                            .put(
                                    "rotation",
                                    new JSONArray()
                                            .put("variable.shake_power - query.target_x_rotation")
                                            .put("-query.target_y_rotation")
                                            .put(0))
                            .put("scale", new JSONArray("[0.7,0.7,0.9]"));
            clips.put(
                    id,
                    new JSONObject()
                            .put("loop", true)
                            .put("bones", new JSONObject().put(frame, transform)));
            aliases.put(alias, id);
            animate.put(stockMove, new JSONObject().put("move", "!" + EntityModels.owned));
            animate.put(new JSONObject().put(alias, EntityModels.owned));
            write(meshFile, meshDocument);
            write(motionFile, motion);
            write(entityFile, entity);
            return;
        }
    }

    private static JSONObject read(File file) throws Exception {
        return new JSONObject(ResourcePackStore.read(file));
    }

    private static void write(File file, JSONObject object) throws Exception {
        Files.write(file.toPath(), object.toString().getBytes(StandardCharsets.UTF_8));
    }
}
