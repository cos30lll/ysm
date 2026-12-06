package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;

/** 将作者贴图绑定到马与骡的材质采样槽，同时保留半透明层和原版马铠挂点。 */
final class EquineMaterials {
    static void prepare(File pack) throws Exception {
        File path = new File(pack, "render_controllers/ysm_player.render_controllers.json");
        JSONObject doc = new JSONObject(ResourcePackStore.read(path));
        JSONObject passes = doc.getJSONObject("render_controllers");
        boolean changed = false;
        LinkedHashSet<String> blendedActors = new LinkedHashSet<>();
        LinkedHashSet<String> equines = new LinkedHashSet<>();
        for (String kind : new String[] {"horse", "mule"}) {
            File actor = new File(pack, "entity/" + kind + "_v3.entity.json");
            if (!actor.isFile()) actor = new File(pack, "entity/" + kind + "_v2.entity.json");
            if (!actor.isFile()) continue;
            equines.add(kind);
            JSONObject entity = new JSONObject(ResourcePackStore.read(actor));
            JSONObject description =
                    entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
            JSONObject geometry = description.optJSONObject("geometry");
            if (geometry != null
                    && geometry.has("ysm_anchor_native")
                    && geometry.optString("default").equals(geometry.optString("ysm_anchor_native"))
                    && !passes.toString()
                            .toLowerCase(java.util.Locale.ROOT)
                            .contains("geometry.ysm_anchor_native")
                    && !description
                            .toString()
                            .toLowerCase(java.util.Locale.ROOT)
                            .contains("geometry.ysm_anchor_native")) {
                geometry.remove("ysm_anchor_native");
                Files.write(actor.toPath(), entity.toString().getBytes(StandardCharsets.UTF_8));
            }
            JSONObject textures = description.optJSONObject("textures");
            if (textures == null || !textures.has("ysm_mount")) continue;
            JSONObject materials = description.optJSONObject("materials");
            if (materials != null && materials.has("ysm_blend")) blendedActors.add(kind);
        }
        for (Iterator<String> keys = passes.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if (!key.matches(
                    "controller\\.render\\.ysm\\.(?:horse|mule)(?:\\.(?:lit|glow|blend|glow_blend))?"))
                continue;
            JSONObject pass = passes.getJSONObject(key);
            JSONArray textures = pass.getJSONArray("textures");
            if (!"Texture.ysm_mount".equals(textures.optString(0))) continue;
            String geometry = pass.optString("geometry");
            // 半透明层使用单采样器材质，已有转换缓存可能把它覆盖为三采样器的原版马材质。
            String kind = key.split("\\.")[3];
            boolean translucent =
                    geometry.endsWith("_blend")
                            || ("Geometry.ysm_mount".equals(geometry)
                                    && blendedActors.contains(kind));
            if (translucent) {
                if (textures.length() != 1
                        || !"Material.ysm_blend"
                                .equals(
                                        pass.getJSONArray("materials")
                                                .getJSONObject(0)
                                                .optString("*"))) {
                    pass.put("textures", new JSONArray().put("Texture.ysm_mount"));
                    pass.put(
                            "materials",
                            new JSONArray().put(new JSONObject().put("*", "Material.ysm_blend")));
                    changed = true;
                }
                continue;
            }
            if (textures.length() != 1) continue;
            // 当前游戏自带的两张辅助纹理都是全透明图。
            textures.put("Texture.markings_none").put("Texture.armor_none");
            pass.put(
                    "materials",
                    new JSONArray().put(new JSONObject().put("*", "Material.default")));
            changed = true;
        }
        if (changed) Files.write(path.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
        if (!equines.isEmpty()) separateArmorLocators(pack, passes, equines);
    }

    private static void separateArmorLocators(File pack, JSONObject passes, Iterable<String> kinds)
            throws Exception {
        File meshes = new File(pack, "models/entity/ysm_player.geo.json");
        File animations = new File(pack, "animations/ysm_player.animation.json");
        if (!meshes.isFile() || !animations.isFile()) return;
        JSONObject model = new JSONObject(ResourcePackStore.read(meshes));
        JSONArray geometries = model.getJSONArray("minecraft:geometry");
        JSONObject clips =
                new JSONObject(ResourcePackStore.read(animations)).getJSONObject("animations");
        boolean changed = false;
        for (String kind : kinds) {
            String prefix = "geometry.ysm." + kind;
            if (usesBodyByName(clips, "animation.ysm." + kind + ".")
                    || usesBodyByName(passes, "controller.render.ysm." + kind)) continue;
            for (int i = 0; i < geometries.length(); i++) {
                JSONObject mesh = geometries.getJSONObject(i);
                String id = mesh.getJSONObject("description").getString("identifier");
                if (!id.equals(prefix) && !id.startsWith(prefix + ".")) continue;
                JSONArray bones = mesh.getJSONArray("bones");
                JSONArray headPivot = null, bodyPivot = null;
                boolean explicitOffset = false;
                for (int j = 0; j < bones.length(); j++) {
                    JSONObject bone = bones.getJSONObject(j);
                    String name = bone.getString("name");
                    if (name.equalsIgnoreCase("head")) headPivot = bone.optJSONArray("pivot");
                    if (name.equalsIgnoreCase("body")) bodyPivot = bone.optJSONArray("pivot");
                    explicitOffset |=
                            name.equalsIgnoreCase("bodyArmorOffset")
                                    || name.equalsIgnoreCase("body_ysm_vehicle");
                }
                if (explicitOffset
                        || bodyPivot == null
                        || headPivot == null
                        || !bodyPivot.toString().equals(headPivot.toString())) continue;
                // 1.19 会为 Body 与 Head 骨架自动加入颈部护甲槽，独立车壳需要避开第二个枢轴上的重复挂点。
                for (int j = 0; j < bones.length(); j++) {
                    JSONObject bone = bones.getJSONObject(j);
                    if (bone.getString("name").equalsIgnoreCase("body"))
                        bone.put("name", "body_ysm_vehicle");
                    if (bone.optString("parent").equalsIgnoreCase("body"))
                        bone.put("parent", "body_ysm_vehicle");
                }
                changed = true;
            }
        }
        if (changed)
            Files.write(meshes.toPath(), model.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static boolean usesBodyByName(JSONObject entries, String prefix) throws Exception {
        for (Iterator<String> names = entries.keys(); names.hasNext(); ) {
            String name = names.next();
            if (!name.startsWith(prefix)) continue;
            String text = entries.getJSONObject(name).toString().toLowerCase(Locale.ROOT);
            if (text.contains("\"body\"")
                    || text.contains("'body'")
                    || text.contains("bone_")
                    || text.contains("get_default_bone_pivot")
                    || text.contains("part_visibility")) return true;
        }
        return false;
    }
}
