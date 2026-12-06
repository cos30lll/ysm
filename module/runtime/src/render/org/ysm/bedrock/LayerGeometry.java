package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 在游戏创建网格前精简独立的附加渲染层。保留作者的可见面、UV 及被人物或手臂共用的几何。 */
final class LayerGeometry {
    private static final String[][] facePairs = {
        {"east", "west"}, {"up", "down"}, {"north", "south"}
    };
    private static final Set<String> transform =
            new HashSet<>(
                    Arrays.asList(
                            "name",
                            "parent",
                            "pivot",
                            "rotation",
                            "mirror",
                            "inflate",
                            "bind_pose_rotation"));
    private static final Set<String> attachments =
            new HashSet<>(
                    Arrays.asList(
                            "root",
                            "head",
                            "body",
                            "waist",
                            "cape",
                            "leftarm",
                            "rightarm",
                            "leftleg",
                            "rightleg",
                            "lefthand",
                            "righthand",
                            "leftitem",
                            "rightitem",
                            "lefthandlocator",
                            "righthandlocator",
                            "helmet",
                            "leftboot",
                            "rightboot"));

    private static String read(File dir, String path) throws Exception {
        return new String(Files.readAllBytes(new File(dir, path).toPath()), StandardCharsets.UTF_8);
    }

    static void prepare(File stage) throws Exception {
        String controllers = read(stage, "render_controllers/ysm_player.render_controllers.json");
        JSONObject passes = new JSONObject(controllers).getJSONObject("render_controllers");
        Set<String> aliases = new HashSet<>(), drawAliases = new HashSet<>();
        for (String base :
                Arrays.asList("controller.render.ysm.player", "controller.render.ysm.first_person"))
            for (String suffix : Arrays.asList("", ".lit", ".glow", ".blend", ".glow_blend")) {
                JSONObject pass = passes.optJSONObject(base + suffix);
                if (pass == null) continue;
                String geometry = pass.optString("geometry");
                if (geometry.startsWith("Geometry.")) {
                    String alias = geometry.substring("Geometry.".length());
                    drawAliases.add(alias);
                    if (!suffix.isEmpty()) aliases.add(alias);
                }
            }
        if (drawAliases.isEmpty()) return;
        String player = read(stage, "entity/player.entity.json");
        JSONObject names =
                new JSONObject(player)
                        .getJSONObject("minecraft:client_entity")
                        .getJSONObject("description")
                        .getJSONObject("geometry");
        Set<String> meshes = new HashSet<>(), drawn = new HashSet<>();
        for (String alias : aliases) if (names.has(alias)) meshes.add(names.getString(alias));
        for (String alias : drawAliases) if (names.has(alias)) drawn.add(names.getString(alias));
        // 主角或第一人称手臂共用的网格仍有其他绘制用途，保留其几何。
        for (Iterator<String> keys = names.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if (!aliases.contains(key)) meshes.remove(names.getString(key));
        }
        if (drawn.isEmpty()) return;
        String animation = "animations/ysm_player.animation.json";
        if (!meshes.isEmpty()
                && (readsBoneTransform(controllers)
                        || readsBoneTransform(player)
                        || (new File(stage, animation).isFile()
                                && readsBoneTransform(read(stage, animation))))) meshes.clear();
        String path = "models/entity/ysm_player.geo.json";
        JSONObject document = new JSONObject(read(stage, path));
        JSONArray geometries = document.getJSONArray("minecraft:geometry");
        boolean changed = false;
        for (int i = 0; i < geometries.length(); i++) {
            JSONObject geometry = geometries.getJSONObject(i);
            String id = geometry.getJSONObject("description").getString("identifier");
            changed |= HandStateBindings.bindFirstPersonItems(geometry);
            if (drawn.contains(id)) changed |= removeZeroAreaFaces(geometry);
            if (meshes.contains(id)) changed |= trim(geometry);
        }
        if (changed)
            Files.write(
                    new File(stage, path).toPath(),
                    document.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static boolean readsBoneTransform(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("q.bone_")
                || lower.contains("query.bone_")
                || lower.contains(".get_default_bone_pivot")
                || lower.contains(".get_locator_offset")
                || lower.contains(".get_root_locator_offset");
    }

    private static boolean removeZeroAreaFaces(JSONObject geometry) throws Exception {
        boolean changed = false;
        JSONArray bones = geometry.getJSONArray("bones");
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            JSONArray cubes = bone.optJSONArray("cubes");
            if (cubes == null || bone.optDouble("inflate", 0) != 0) continue;
            for (int j = 0; j < cubes.length(); j++) {
                JSONObject cube = cubes.getJSONObject(j);
                JSONArray size = cube.optJSONArray("size");
                JSONObject faces = cube.optJSONObject("uv");
                if (size == null
                        || size.length() != 3
                        || faces == null
                        || cube.optDouble("inflate", 0) != 0) continue;
                double width = size.optDouble(0),
                        height = size.optDouble(1),
                        depth = size.optDouble(2);
                if (!Double.isFinite(width) || !Double.isFinite(height) || !Double.isFinite(depth))
                    continue;
                int flatAxis;
                if (width == 0 && height != 0 && depth != 0) {
                    flatAxis = 0;
                } else if (height == 0 && width != 0 && depth != 0) {
                    flatAxis = 1;
                } else if (depth == 0 && width != 0 && height != 0) {
                    flatAxis = 2;
                } else continue;
                // 平面正反面和对应 UV 都需要保留。旧客户端遇到空的显式 UV 时可能重新生成盒状 UV。
                String[] planar = facePairs[flatAxis];
                if (!faces.has(planar[0]) && !faces.has(planar[1])) continue;
                for (int axis = 0; axis < facePairs.length; axis++) {
                    if (axis == flatAxis) continue;
                    for (String edge : facePairs[axis])
                        if (faces.remove(edge) != null) changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean trim(JSONObject geometry) throws Exception {
        JSONArray bones = geometry.getJSONArray("bones");
        Map<String, String> parents = new HashMap<>();
        Set<String> needed = new HashSet<>();
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            String name = bone.getString("name").toLowerCase(Locale.ROOT);
            if (name.isEmpty() || parents.containsKey(name)) return false;
            parents.put(name, bone.optString("parent").toLowerCase(Locale.ROOT));
            if (attachments.contains(name)) needed.add(name);
            for (Iterator<String> keys = bone.keys(); keys.hasNext(); )
                if (!transform.contains(keys.next())) {
                    needed.add(name);
                    break;
                }
        }
        for (String parent : parents.values())
            if (!parent.isEmpty() && !parents.containsKey(parent)) return false;
        Set<String> keep = new HashSet<>();
        for (String name : needed)
            while (!name.isEmpty() && keep.add(name)) name = parents.get(name);
        if (keep.isEmpty() || keep.size() == bones.length()) return false;
        JSONArray retained = new JSONArray();
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            if (keep.contains(bone.getString("name").toLowerCase(Locale.ROOT))) retained.put(bone);
        }
        geometry.put("bones", retained);
        return true;
    }
}
