package org.ysm.bedrock;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.*;

/** 把一个作者材质编译为游戏资源包并写出索引行。归档内的实体、几何与动画需一起转换，才能使相同骨骼在各视角正确绑定。 */
final class VariantArchiveWriter {
    static void writeVariant(
            File pack,
            File family,
            byte[] persona,
            Map<EntityModels.Kind, byte[]> actors,
            int index)
            throws Exception {
        ModelActions.restoreRangeDefaults(pack);
        AuthorAudio.restore(pack);
        ModelParticles.prepare(pack);
        ModelAnimationInputs.prepare(pack);
        AuthorBoneInputs.prepare(pack);
        HandStateBindings.prepare(pack);
        ArrowFlightBinding.prepare(pack);
        EquineMaterials.prepare(pack);
        ActorTextureBindings.prepare(pack);
        JSONObject manifest =
                new JSONObject(ResourcePackStore.read(new File(pack, "manifest.json")));
        JSONObject head = manifest.getJSONObject("header");
        head.put("min_engine_version", new JSONArray("[1,19,70]"));
        String id = head.getString("uuid");
        JSONObject meta =
                new JSONObject(ResourcePackStore.read(new File(pack, "YSM-model-metadata.json")));
        String texture = meta.optString("ysm_texture_source", "");
        try (ZipOutputStream zip =
                        new ZipOutputStream(
                                new BufferedOutputStream(
                                        new FileOutputStream(new File(family, id + ".mcpack"))));
                Stream<Path> files = Files.walk(pack.toPath())) {
            for (Iterator<Path> it = files.filter(Files::isRegularFile).sorted().iterator();
                    it.hasNext(); ) {
                Path f = it.next();
                String name =
                        pack.toPath().relativize(f).toString().replace(File.separatorChar, '/');
                byte[] bytes = Files.readAllBytes(f);
                if (name.equals("manifest.json")) bytes = utf8(manifest);
                else if (name.equals("models/entity/ysm_player.geo.json")) {
                    bytes = bindHandGeometry(bytes);
                } else if (name.startsWith("animations/") && name.endsWith(".json"))
                    bytes = explicitScales(bytes);
                else if (name.equals("entity/player.entity.json")) {
                    bytes = bindPlayer(bytes, id);
                } else if (name.startsWith("entity/")) {
                    JSONObject actor = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                    name = bindActor(actor, name, actors, meta);
                    bytes = utf8(actor);
                }
                entry(zip, name, bytes);
            }
            entry(zip, GameAssets.personaControllerPath, persona);
            if (meta.has(MountMotor.card))
                entry(
                        zip,
                        "animations/ysm_mount_motor.animation.json",
                        utf8(ActorMotorAnimations.clips()));
        }
        JSONObject row =
                new JSONObject()
                        .put("id", id)
                        .put("variant", index)
                        .put("name", meta.getString("name"))
                        .put("texture", texture)
                        .put("file", id + ".mcpack")
                        .put(
                                "revision",
                                GameModelImporter.hex(
                                        AuthorControllerCache.digest(
                                                new File(family, id + ".mcpack"))));
        Files.write(new File(family, id + ".json").toPath(), utf8(row));
    }

    private static byte[] bindHandGeometry(byte[] bytes) throws Exception {
        JSONObject geometry = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONArray models = geometry.getJSONArray("minecraft:geometry");
        boolean changed = false;
        for (int m = 0; m < models.length(); m++)
            changed |= HandStateBindings.bindFirstPersonItems(models.getJSONObject(m));
        return changed ? utf8(geometry) : bytes;
    }

    private static byte[] bindPlayer(byte[] bytes, String id) throws Exception {
        JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONObject description = GameAssets.description(json);
        description.put("min_engine_version", "1.19.70");
        restoreFirstPersonAlias(description);
        JSONArray pre = description.getJSONObject("scripts").getJSONArray("pre_animation");
        for (int i = 0; i < pre.length(); i++) {
            String s = pre.getString(i);
            pre.put(
                    i,
                    s.replace(
                                    "variable.ysm_is_local = 0.0;",
                                    "variable.ysm_is_local = query.is_local_player;")
                            .replace(
                                    "variable.ysm_show_arms = 0.0;",
                                    "variable.ysm_show_arms = query.is_local_player;")
                            .replace(
                                    "variable.ysm_locomotion = 0;",
                                    "variable.ysm_locomotion = query.is_riding ? 6 : (query.is_wall_climbing ? 2 : 0);"));
        }
        EntityBindings.player(pre);
        PlayerSpringBindings.bind(description.getJSONObject("scripts"));
        EntityBindings.initializeOnChange(description, id);
        return utf8(json);
    }

    // 马和骡的原版资源已从 v2 迁到 v3。返回值同时决定实体输出路径及渲染程序的绑定。
    private static String bindActor(
            JSONObject json, String name, Map<EntityModels.Kind, byte[]> actors, JSONObject meta)
            throws Exception {

        JSONObject description = GameAssets.description(json);
        description.put("min_engine_version", "1.19.70");
        JSONObject scripts = description.getJSONObject("scripts");
        JSONArray pre = scripts.optJSONArray("pre_animation");
        if (pre == null) {
            pre = new JSONArray();
            scripts.put("pre_animation", pre);
        }
        for (int i = 0; i < pre.length(); i++)
            pre.put(
                    i,
                    pre.optString(i)
                            .replace(
                                    "variable.ysm_vehicle_rider = 0.0;",
                                    "variable.ysm_vehicle_rider = query.has_rider;"));
        for (EntityModels.Kind kind :
                Arrays.asList(EntityModels.Kind.BOAT, EntityModels.Kind.CHEST_BOAT))
            if (name.equals(kind.path())) {
                JSONObject stock =
                        GameAssets.description(
                                new JSONObject(
                                        new String(actors.get(kind), StandardCharsets.UTF_8)));
                String hull = stock.getJSONObject("geometry").getString("default");
                description
                        .getJSONObject("geometry")
                        .put("default", hull)
                        .put("ysm_anchor_native", hull);
                description.put(
                        "render_controllers",
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put(
                                                        "controller.render.ysm." + kind.host,
                                                        "query.has_rider")));
                // 旧版本可能在恢复缓存船时移除了乘客输入，补回本版船的动画条件。
                boolean hasRider = false;
                for (int i = 0; i < pre.length(); i++)
                    if ("variable.ysm_vehicle_rider = query.has_rider;".equals(pre.optString(i)))
                        hasRider = true;
                if (!hasRider) pre.put("variable.ysm_vehicle_rider = query.has_rider;");
            }
        for (EntityModels.Kind kind :
                Arrays.asList(EntityModels.Kind.HORSE, EntityModels.Kind.MULE))
            if (name.equals(kind.path())) {
                name = name.replace("_v2.", "_v3.");
                JSONObject stock =
                        GameAssets.description(
                                new JSONObject(
                                        new String(actors.get(kind), StandardCharsets.UTF_8)));
                JSONObject materials = stock.getJSONObject("materials");
                JSONObject generated = description.getJSONObject("materials");
                for (Iterator<String> names = generated.keys(); names.hasNext(); ) {
                    String key = names.next();
                    if (key.startsWith("ysm_")) materials.put(key, generated.get(key));
                }
                description.put("materials", materials);
                JSONArray draws = description.getJSONArray("render_controllers");
                for (int i = 0; i < draws.length(); i++) {
                    JSONObject pass = draws.optJSONObject(i);
                    if (pass != null && pass.has("controller.render.horse"))
                        pass.put(
                                stock.getJSONArray("render_controllers").getString(0),
                                pass.remove("controller.render.horse"));
                }
                JSONArray clips = description.getJSONObject("scripts").getJSONArray("animate");
                JSONObject aliases = stock.getJSONObject("animations");
                for (int i = 0; i < clips.length(); i++) {
                    Object clip = clips.get(i);
                    if (clip instanceof String && aliases.has((String) clip))
                        clips.put(i, new JSONObject().put((String) clip, "!query.has_rider"));
                    else if (clip instanceof JSONObject) {
                        JSONObject conditions = (JSONObject) clip;
                        for (Iterator<String> keys = conditions.keys(); keys.hasNext(); ) {
                            String k = keys.next();
                            if (aliases.has(k))
                                conditions.put(
                                        k, "!query.has_rider && (" + conditions.getString(k) + ")");
                        }
                    }
                }
            }
        EntityBindings.entity(description, name);
        ActorMotorAnimations.bind(description, meta);
        return name;
    }

    static boolean restoreFirstPersonAlias(JSONObject player) throws JSONException {
        JSONObject animations = player.getJSONObject("animations");
        String alias = "first_person_breathing_bob";
        if (animations.has(alias)
                || !"controller.animation.player.root".equals(animations.optString("root")))
            return false;
        // 游戏使用的根控制器来自 1.19.10，仍引用原版呼吸别名。1.19.50 玩家定义省略了别名，但归档中保留着动画。
        animations.put(alias, "animation.player.first_person.breathing_bob");
        return true;
    }

    private static byte[] explicitScales(byte[] raw) throws JSONException {
        JSONObject doc = new JSONObject(new String(raw, StandardCharsets.UTF_8));
        JSONObject clips = doc.optJSONObject("animations");
        if (clips == null) return raw;
        boolean changed = false;
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            JSONObject bones = clips.getJSONObject(it.next()).optJSONObject("bones");
            if (bones == null) continue;
            for (Iterator<String> bone = bones.keys(); bone.hasNext(); ) {
                JSONObject track = bones.optJSONObject(bone.next());
                Object scale = track == null ? null : track.opt("scale");
                if (scale instanceof Number) {
                    track.put("scale", new JSONArray().put(scale).put(scale).put(scale));
                    changed = true;
                }
            }
        }
        return changed ? utf8(doc) : raw;
    }

    private static byte[] utf8(JSONObject doc) {
        return doc.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void entry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTime(315532800000L);
        zip.putNextEntry(e);
        zip.write(data);
        zip.closeEntry();
    }
}
