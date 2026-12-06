package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** 根据作者手臂模型和第一人称动作，补充玩家实体的几何与动画别名。 */
final class FirstPersonModels {
    private static final String stock = "controller.render.player.first_person";
    private static final String arm = "controller.render.ysm.first_person";
    // 沿用原版玩家渲染控制器的空手和双手可见性条件。
    private static final String right =
            "query.get_equipped_item_name(0, 1) == '' || query.get_equipped_item_name(0, 1) == 'map'";
    private static final String left =
            "(query.get_equipped_item_name(0, 1) == 'map' && query.get_equipped_item_name('off_hand') != 'shield') || (query.get_equipped_item_name('off_hand') == 'map' && !query.item_is_charged) || (!query.item_is_charged && (variable.item_use_normalized > 0 && variable.item_use_normalized < 1.0))";

    static void bind(JSONObject source, JSONArray geometry, JSONObject desc, JSONObject controllers)
            throws Exception {
        JSONObject arms = source.getJSONArray("minecraft:geometry").getJSONObject(0);
        JSONObject description = arms.getJSONObject("description");
        JSONArray bones = arms.getJSONArray("bones");
        Map<String, JSONObject> byName = new HashMap<>();
        for (int i = 0; i < bones.length(); ++i) {
            JSONObject b = bones.getJSONObject(i);
            byName.put(b.getString("name"), b);
        }
        // Bedrock's hand animation addresses leftArm/rightArm in the Steve skeleton.
        // Match each YSM arm's pivot to the host hand frame, retaining relative cube and digit
        // geometry.
        JSONArray visibility = new JSONArray().put(new JSONObject().put("*", false));
        Map<String, String> side = new HashMap<>();
        for (String name : byName.keySet()) {
            Set<String> visited = new HashSet<>();
            for (String p = name;
                    byName.containsKey(p);
                    p = byName.get(p).optString("parent", "")) {
                if (!visited.add(p)) throw new IllegalArgumentException("循环手臂骨骼");
                if (p.equalsIgnoreCase("leftArm") || p.equalsIgnoreCase("rightArm")) {
                    side.put(name, p);
                    break;
                }
            }
        }
        Map<String, JSONArray> offsets = new HashMap<>();
        for (String root : side.values()) {
            JSONObject bone = byName.get(root);
            JSONArray pivot = bone.optJSONArray("pivot");
            if (pivot == null) {
                pivot = new JSONArray().put(0).put(0).put(0);
                bone.put("pivot", pivot);
            }
            offsets.put(
                    root,
                    new JSONArray()
                            .put((root.equalsIgnoreCase("leftArm") ? 5 : -5) - pivot.getDouble(0))
                            .put(22 - pivot.getDouble(1))
                            .put(-pivot.getDouble(2)));
        }
        if (offsets.isEmpty()) return;
        for (int i = 0; i < bones.length(); ++i) {
            JSONObject b = bones.getJSONObject(i);
            String name = b.getString("name"), root = side.get(name);
            if (root == null) continue;
            JSONArray offset = offsets.get(root);
            translate(b.optJSONArray("pivot"), offset);
            JSONArray cubes = b.optJSONArray("cubes");
            for (int j = 0; cubes != null && j < cubes.length(); ++j) {
                JSONObject cube = cubes.getJSONObject(j);
                translate(cube.optJSONArray("pivot"), offset);
                translate(cube.optJSONArray("origin"), offset);
            }
            JSONObject mesh = b.optJSONObject("poly_mesh");
            if (mesh != null) {
                JSONArray vertices = mesh.getJSONArray("positions");
                for (int j = 0; j < vertices.length(); ++j) {
                    translate(vertices.getJSONArray(j), offset);
                }
            }
            String hostRoot = root.equalsIgnoreCase("leftArm") ? "leftArm" : "rightArm";
            if (name.equals(root)) {
                b.put("name", hostRoot);
                name = hostRoot;
                b.remove("parent");
            } else if (b.optString("parent").equals(root)) b.put("parent", hostRoot);
            visibility.put(
                    new JSONObject().put(name, root.equalsIgnoreCase("leftArm") ? left : right));
        }
        description.put("identifier", "geometry.ysm.first_person");
        geometry.put(arms);
        desc.getJSONObject("geometry").put("ysm_arm", "geometry.ysm.first_person");
        JSONArray bindings = desc.getJSONArray("render_controllers");
        for (int i = 0; i < bindings.length(); i++) {
            JSONObject b = bindings.optJSONObject(i);
            if (b == null || !b.has(stock)) continue;
            String first = b.getString(stock);
            desc.getJSONObject("scripts")
                    .getJSONArray("pre_animation")
                    .put("variable.ysm_show_arms = 0.0;");
            b.put(stock, first + " && !variable.ysm_show_arms");
            bindings.put(new JSONObject().put(arm, first + " && variable.ysm_show_arms"));
            controllers.put(
                    arm,
                    new JSONObject()
                            .put("geometry", "Geometry.ysm_arm")
                            .put("textures", new JSONArray().put("Texture.ysm"))
                            .put("part_visibility", visibility)
                            .put(
                                    "materials",
                                    new JSONArray()
                                            .put(new JSONObject().put("*", "Material.default"))));
            break;
        }
    }

    private static void translate(JSONArray xyz, JSONArray delta) throws Exception {
        if (xyz == null) return;
        for (int axis = 0; axis < 3; axis++)
            xyz.put(axis, xyz.getDouble(axis) + delta.getDouble(axis));
    }

    static void bindAnimations(JSONObject source, JSONObject desc, JSONObject clips)
            throws Exception {
        if (!desc.getJSONObject("geometry").has("ysm_arm")) return;
        JSONObject scripts = desc.getJSONObject("scripts");
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
            String key = it.next();
            JSONObject original = source.getJSONObject(key);
            JSONObject bones = original.optJSONObject("bones");
            if (bones == null || bones.length() == 0) continue;
            String condition =
                    "variable.is_first_person && variable.ysm_show_arms && !variable.map_face_icon";
            if (!key.matches("parallel[0-7]")) {
                String[] slots = {"head:default", "chest:default", "legs:default", "feet:default"};
                int slot = java.util.Arrays.asList(slots).indexOf(key);
                if (slot < 0) continue;
                condition += " && query.has_armor_slot(" + slot + ")";
            }
            JSONObject clip = PlayerClipBindings.translatedClip(source, key, springs);
            if (clip == null) continue;
            JSONObject channels = clip.getJSONObject("bones");
            JSONArray names = channels.names();
            for (int i = 0; names != null && i < names.length(); ++i) {
                String root = names.getString(i);
                if (root.equalsIgnoreCase("leftArm") || root.equalsIgnoreCase("rightArm"))
                    channels.put(
                            root.equalsIgnoreCase("leftArm") ? "leftArm" : "rightArm",
                            channels.remove(root));
            }
            clip.put("loop", true);
            PlayerClipBindings.bindClip(
                    desc.getJSONObject("animations"),
                    scripts.getJSONArray("animate"),
                    clips,
                    clip,
                    "fp_" + key.replace(':', '_'),
                    condition);
        }
        springs.appendTo(scripts.getJSONArray("pre_animation"));
    }
}
