package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 从世界骨架收集有序的左右手挂点，写入原生手持物渲染器读取的握点索引。 */
final class HandAttachmentPoints {
    static final String markerFileName = ".ysm-world-grips";
    private static final String worldPlayerCondition =
            "variable.ysm_is_local && (query.is_in_ui || !variable.is_first_person) && !variable.map_face_icon && !query.is_spectator";
    private static final String activeCondition =
            worldPlayerCondition
                    + " && (query.get_equipped_item_name('main_hand') != '' || query.get_equipped_item_name('off_hand') != '')";
    private static final String gripBinding =
            "variable.ysm_world_grips = " + activeCondition + " ? (query.is_in_ui ? 2 : 1) : 0;";
    private static final String defaultPass = "controller.render.ysm.grip_reference";
    private static final String gripPrefix = "ysmgrip";

    static void prepare(File root) throws Exception {
        File geometry = new File(root, "models/entity/ysm_player.geo.json");
        if (!geometry.isFile()) return;
        JSONObject document = new JSONObject(ResourcePackStore.read(geometry));
        JSONArray models = document.getJSONArray("minecraft:geometry");
        JSONArray bones = null;
        for (int i = 0; i < models.length(); i++) {
            JSONObject model = models.getJSONObject(i);
            if ("geometry.ysm.player"
                    .equals(model.getJSONObject("description").getString("identifier")))
                bones = model.getJSONArray("bones");
        }
        if (bones == null) return;
        File mark = new File(root, markerFileName);
        if (mark.isFile()) return;
        List<JSONObject> right = new ArrayList<>(), left = new ArrayList<>();
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            String name = bone.getString("name");
            if (name.regionMatches(true, 0, gripPrefix, 0, gripPrefix.length())) return;
            if (HeldItemMesh.locatorSuffix(name, false) != null) right.add(bone);
            if (HeldItemMesh.locatorSuffix(name, true) != null) left.add(bone);
        }
        if (right.isEmpty() && left.isEmpty()) return;
        File player = new File(root, "entity/player.entity.json");
        JSONObject entity = new JSONObject(ResourcePackStore.read(player));
        JSONObject desc =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONArray routes = desc.getJSONArray("render_controllers");
        int body = 0;
        while (body < routes.length()
                && (routes.optJSONObject(body) == null
                        || !routes.getJSONObject(body).has("controller.render.ysm.player"))) body++;
        if (body == routes.length() || !desc.getJSONObject("geometry").has("default")) return;
        File controllers = new File(root, "render_controllers/ysm_player.render_controllers.json");
        JSONObject render = new JSONObject(ResourcePackStore.read(controllers));
        JSONObject passes = render.getJSONObject("render_controllers");
        if (passes.has(defaultPass)) return;
        // 分层模型的主通道常用 Geometry.ysm_lit，Geometry.ysm 可能只是未绘制的源骨架副本。
        JSONObject primary = passes.optJSONObject("controller.render.ysm.player");
        String binding = primary == null ? "" : primary.optString("geometry");
        if (!binding.startsWith("Geometry.")) return;
        String identifier =
                desc.getJSONObject("geometry").optString(binding.substring("Geometry.".length()));
        JSONArray drawn = null;
        for (int i = 0; i < models.length(); i++) {
            JSONObject model = models.getJSONObject(i);
            if (identifier.equals(model.getJSONObject("description").getString("identifier")))
                drawn = model.getJSONArray("bones");
        }
        if (drawn == null
                || !(identifier.equals("geometry.ysm.player")
                        || identifier.startsWith("geometry.ysm.player."))) return;
        if (drawn != bones && !retainGrips(bones, drawn, right, left)) return;
        int hands = add(drawn, right, false) | add(drawn, left, true);
        if (hands == 0) return;
        desc.getJSONObject("scripts").getJSONArray("pre_animation").put(gripBinding);
        // 第三人称物品渲染器读取名为 default 的姿势数组。让引擎在此视角求值，同时隐藏这份骨架的人物表面。
        passes.put(
                defaultPass,
                new JSONObject()
                        .put("geometry", "Geometry.default")
                        .put(
                                "materials",
                                new JSONArray().put(new JSONObject().put("*", "Material.default")))
                        .put("textures", new JSONArray().put("Texture.default"))
                        .put(
                                "part_visibility",
                                new JSONArray().put(new JSONObject().put("*", false))));
        // 保持作者身体为首项，其他装备挂点也依赖这一顺序。
        routes.put(new JSONObject().put(defaultPass, "variable.ysm_world_grips"));
        write(geometry, document);
        write(player, entity);
        write(controllers, render);
        String counts = right.size() + " " + left.size();
        Files.write(mark.toPath(), counts.getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean retainGrips(
            JSONArray source, JSONArray drawn, List<JSONObject> right, List<JSONObject> left)
            throws Exception {
        Map<String, JSONObject> originals = new HashMap<>();
        Set<String> present = new HashSet<>();
        for (int i = 0; i < source.length(); i++) {
            JSONObject b = source.getJSONObject(i);
            originals.put(b.getString("name").toLowerCase(Locale.ROOT), b);
        }
        for (int i = 0; i < drawn.length(); i++) {
            String name = drawn.getJSONObject(i).getString("name").toLowerCase(Locale.ROOT);
            if (name.startsWith(gripPrefix) || !present.add(name)) return false;
        }
        List<JSONObject> grips = new ArrayList<>(right);
        grips.addAll(left);
        for (JSONObject grip : grips) {
            List<JSONObject> chain = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String name = grip.getString("name").toLowerCase(Locale.ROOT);
            while (!name.isEmpty() && !present.contains(name)) {
                JSONObject bone = originals.get(name);
                if (bone == null || !seen.add(name)) return false;
                chain.add(bone);
                name = bone.optString("parent").toLowerCase(Locale.ROOT);
            }
            for (int i = chain.size() - 1; i >= 0; i--) {
                JSONObject bone = chain.get(i), empty = new JSONObject();
                for (String field :
                        new String[] {
                            "name",
                            "parent",
                            "pivot",
                            "rotation",
                            "bind_pose_rotation",
                            "scale",
                            "binding"
                        }) if (bone.has(field)) empty.put(field, bone.get(field));
                drawn.put(empty);
                present.add(bone.getString("name").toLowerCase(Locale.ROOT));
            }
        }
        return true;
    }

    private static int add(JSONArray bones, List<JSONObject> locators, boolean left)
            throws Exception {
        // 多个握点同时可见时，作者的无编号握点优先。
        if (locators.isEmpty()) return 0;
        locators.sort(
                Comparator.comparingInt((JSONObject b) -> b.optString("name").length())
                        .thenComparing(b -> b.optString("name")));
        for (int i = 0; i < locators.size(); i++) {
            JSONObject locator = locators.get(i);
            JSONObject marker =
                    new JSONObject()
                            .put("name", gripPrefix + (left ? "l" : "r") + i)
                            .put("parent", locator.getString("name"));
            if (locator.has("pivot")) marker.put("pivot", locator.get("pivot"));
            bones.put(marker);
        }
        return left ? 2 : 1;
    }

    private static void write(File file, JSONObject json) throws Exception {
        Files.write(file.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
    }
}
