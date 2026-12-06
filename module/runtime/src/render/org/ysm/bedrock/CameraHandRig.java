package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 为作者第一人称双臂绑定原版摄像机父骨骼、握点和渲染控制器。补齐缺失侧骨骼时保留作者定义的手臂层级。 */
final class CameraHandRig {
    private CameraHandRig() {}

    private static final String armGeometry = "geometry.ysm.first_person";
    private static final String armDraw = "controller.render.ysm.first_person";
    private static final String worldOrHand =
            "((!variable.is_first_person && variable.ysm_is_local) || (variable.is_first_person && variable.ysm_show_arms))";

    static void prepare(File pack) throws Exception {
        File geo = new File(pack, "models/entity/ysm_player.geo.json");
        if (!geo.isFile()) return;
        JSONObject models = new JSONObject(ResourcePackStore.read(geo));
        JSONArray entries = models.optJSONArray("minecraft:geometry");
        if (entries == null) return;
        File draws = new File(pack, "render_controllers/ysm_player.render_controllers.json");
        JSONObject document = new JSONObject(ResourcePackStore.read(draws)),
                passes = document.getJSONObject("render_controllers");
        Set<String> authoredBones = new HashSet<>();
        for (Iterator<String> keys = passes.keys(); keys.hasNext(); ) {
            String pass = keys.next();
            if (!pass.equals(armDraw) && !pass.startsWith(armDraw + ".")) continue;
            JSONArray rows = passes.getJSONObject(pass).optJSONArray("part_visibility");
            for (int i = 0; rows != null && i < rows.length(); i++) {
                for (Iterator<String> names = rows.getJSONObject(i).keys(); names.hasNext(); )
                    authoredBones.add(names.next().toLowerCase(Locale.ROOT));
            }
        }
        boolean present = false, changed = false;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            String id = entry.getJSONObject("description").getString("identifier");
            if (!id.equals(armGeometry) && !id.startsWith(armGeometry + ".")) continue;
            present = true;
            changed |= bindRig(entry.getJSONArray("bones"));
            changed |= bindItems(entry.getJSONArray("bones"), authoredBones);
        }
        if (!present) return;
        if (changed) write(geo, models);
        File entity = new File(pack, "entity/player.entity.json");
        JSONObject player = new JSONObject(ResourcePackStore.read(entity));
        JSONObject scripts =
                player.getJSONObject("minecraft:client_entity")
                        .getJSONObject("description")
                        .getJSONObject("scripts");
        changed = false;
        for (String axis : new String[] {"scaleX", "scaleY", "scaleZ"}) {
            String old = scripts.optString(axis);
            // 第一人称相机沿用原版缩放。世界模型的宽高由作者独立定义。
            if (old.contains(worldOrHand)) {
                scripts.put(
                        axis,
                        old.replace(
                                worldOrHand,
                                "(!variable.is_first_person && variable.ysm_is_local)"));
                changed = true;
            }
        }
        if (changed) write(entity, player);
        changed = false;
        for (Iterator<String> keys = passes.keys(); keys.hasNext(); ) {
            String pass = keys.next();
            if (!pass.equals(armDraw) && !pass.startsWith(armDraw + ".")) continue;
            JSONArray visible = passes.getJSONObject(pass).optJSONArray("part_visibility");
            if (visible == null) continue;
            for (int i = 0; i < visible.length(); i++) {
                JSONObject row = visible.getJSONObject(i);
                for (Iterator<String> it = row.keys(); it.hasNext(); ) {
                    String bone = it.next();
                    Object rule = row.get(bone);
                    if (rule instanceof String && ((String) rule).contains("== 'map'")) {
                        row.put(bone, ((String) rule).replace("== 'map'", "== 'filled_map'"));
                        changed = true;
                    }
                }
            }
        }
        if (changed) write(draws, document);
    }

    // 第一人称手部渲染直接请求原版控制器槽位，当前皮肤的手臂通道需注册在此处。
    static void bindStockPass(File pack, boolean enabled) throws Exception {
        File playerFile = new File(pack, "entity/player.entity.json");
        JSONObject player = new JSONObject(ResourcePackStore.read(playerFile));
        JSONObject desc =
                player.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONArray routes = desc.optJSONArray("render_controllers");
        if (routes == null) return;
        final String stock = "controller.render.player.first_person";
        int selected = -1, original = -1;
        String alias = "";
        for (int i = 0; i < routes.length(); i++) {
            JSONObject row = routes.optJSONObject(i);
            if (row == null || row.length() != 1) continue;
            String name = row.keys().next();
            if (name.equals(stock)) original = i;
            if (selected < 0 && (name.equals(armDraw) || name.startsWith(armDraw + "."))) {
                selected = i;
                alias = name;
            }
        }
        if (original < 0) return;
        final String path = "render_controllers/player.render_controllers.json";
        File generatedFile =
                new File(pack, "render_controllers/ysm_player.render_controllers.json");
        JSONObject generated = new JSONObject(ResourcePackStore.read(generatedFile));
        JSONObject customPasses = generated.getJSONObject("render_controllers");
        JSONObject geometry = desc.getJSONObject("geometry");
        if (!geometry.optString("ysm").equals("geometry.ysm.player")) return;
        boolean author = enabled && selected >= 0 && geometry.has("ysm_arm");
        bindGeometrySlots(geometry, customPasses, author);
        JSONObject scripts = desc.getJSONObject("scripts");
        final String fp = "variable.is_first_person && !variable.map_face_icon";
        JSONArray animate = scripts.getJSONArray("animate"), entries = new JSONArray();
        JSONArray camera =
                asset("animation_controllers/player.animation_controllers.json")
                        .getJSONObject("animation_controllers")
                        .getJSONObject("controller.animation.player.root")
                        .getJSONObject("states")
                        .getJSONObject("first_person")
                        .getJSONArray("animations");
        for (int i = 0; i < animate.length(); i++) {
            JSONObject row = animate.optJSONObject(i);
            if (row == null || !row.has("root")) {
                entries.put(animate.get(i));
                continue;
            }
            entries.put(
                    new JSONObject()
                            .put("root", "!(" + fp + ") && (" + row.getString("root") + ")"));
            for (int j = 0; j < camera.length(); j++) {
                JSONObject slot = camera.optJSONObject(j);
                String key = slot == null ? camera.getString(j) : slot.keys().next();
                entries.put(
                        new JSONObject()
                                .put(
                                        key,
                                        slot == null
                                                ? fp
                                                : fp + " && (" + slot.getString(key) + ")"));
            }
        }
        scripts.put("animate", entries);
        if (author) EquipTransition.bind(pack, desc);
        JSONArray pre = scripts.getJSONArray("pre_animation");
        for (int i = 0; i < pre.length(); i++) {
            String line = pre.getString(i);
            final String assign = "variable.ysm_show_arms = ";
            String target = assign + (author ? "variable.is_first_person" : "0.0") + ";";
            pre.put(
                    i,
                    line.replace(assign + "query.is_local_player;", target)
                            .replace(
                                    assign + AuthorVariableBindings.localPlayerQuery + ";",
                                    target));
        }
        routes.put(
                original,
                new JSONObject().put(stock, "variable.is_first_person && !query.is_spectator"));
        if (selected >= 0) routes.remove(selected);
        if (author) {
            JSONObject authored = customPasses.getJSONObject(alias);
            authored.put("rebuild_animation_matrices", true);
            JSONObject target = asset(path);
            JSONObject stockPasses = target.getJSONObject("render_controllers");
            JSONObject nativeArm = stockPasses.getJSONObject(stock);
            stockPasses.put(stock, authored);
            bindMissingSide(pack, routes, authored, stockPasses, stock, nativeArm, geometry);
            String reference = "controller.render.ysm.first_person_item_reference";
            stockPasses.put(
                    reference,
                    new JSONObject()
                            .put("geometry", "Geometry.default")
                            .put(
                                    "materials",
                                    new JSONArray()
                                            .put(new JSONObject().put("*", "Material.default")))
                            .put("textures", new JSONArray().put("Texture.default"))
                            .put("rebuild_animation_matrices", true)
                            .put(
                                    "part_visibility",
                                    new JSONArray().put(new JSONObject().put("*", false))));
            // 可穿戴物品读取玩家的默认姿势，即使当前视角隐藏手臂并显示作者材质也同样如此。
            routes.put(
                    new JSONObject()
                            .put(
                                    reference,
                                    fp
                                            + " && !query.is_spectator && "
                                            + "(query.get_equipped_item_name('main_hand') != '' || query.get_equipped_item_name('off_hand') != '')"));
            write(new File(pack, path), target);
        }
        write(generatedFile, generated);
        write(playerFile, player);
    }

    private static void bindMissingSide(
            File pack,
            JSONArray routes,
            JSONObject authored,
            JSONObject passes,
            String stock,
            JSONObject original,
            JSONObject geometry)
            throws Exception {
        JSONArray parts = authored.getJSONArray("part_visibility");
        boolean left = false, right = false;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject row = parts.getJSONObject(i);
            left |= row.has("leftArm");
            right |= row.has("rightArm");
        }
        if (left == right) return;
        String missing = left ? "right" : "left";
        JSONArray nativeParts = original.getJSONArray("part_visibility"),
                filtered = new JSONArray();
        for (int i = 0; i < nativeParts.length(); i++) {
            JSONObject row = nativeParts.getJSONObject(i);
            String name = row.keys().next();
            if (name.equals("*") || name.startsWith(missing)) filtered.put(row);
        }
        original.put("part_visibility", filtered).put("rebuild_animation_matrices", true);
        String nativeSide = "controller.render.ysm.native_" + missing + "_arm";
        String extra = nativeSide;
        if (left) {
            // 主手空手经第一条相机通道绘制。即使作者只定义了左侧几何，这条通道也需要完整的右臂骨架。
            geometry.put("ysm_left_arm", geometry.getString("ysm"));
            geometry.put("ysm", geometry.getString("default"));
            authored.put("geometry", "Geometry.ysm_left_arm");
            extra = "controller.render.ysm.authored_left_arm";
            passes.put(extra, authored);
            passes.put(stock, original);
        } else passes.put(extra, original);
        routes.put(new JSONObject().put(extra, "variable.is_first_person && !query.is_spectator"));
        File personaFile = new File(pack, "render_controllers/persona.render_controllers.json");
        if (!personaFile.isFile()) return;
        JSONObject persona = new JSONObject(ResourcePackStore.read(personaFile)),
                defs = persona.getJSONObject("render_controllers");
        for (Iterator<String> keys = defs.keys(); keys.hasNext(); ) {
            String id = keys.next();
            if (!id.endsWith(".first_person")) continue;
            JSONArray visible = defs.getJSONObject(id).getJSONArray("part_visibility");
            for (int i = 0; i < visible.length(); i++) {
                JSONObject row = visible.getJSONObject(i);
                String bone = row.keys().next();
                String prefix = "(!variable.ysm_show_arms || query.is_spectator) && ";
                if (bone.startsWith(missing) && row.optString(bone).startsWith(prefix))
                    row.put(bone, row.getString(bone).substring(prefix.length()));
            }
        }
        write(personaFile, persona);
    }

    // 1.19.70 的姿势求值会读取实体的几何槽位。把全身骨架放入 Geometry.ysm 可能使手部消失，因此该槽绑定相机骨架，各绘制通道保留各自网格。
    private static void bindGeometrySlots(JSONObject geometry, JSONObject passes, boolean author)
            throws Exception {
        Map<String, String> remap = new HashMap<>();
        for (String suffix : new String[] {"", "_lit", "_glow", "_blend", "_glow_blend"}) {
            String world = "ysm" + suffix, arm = "ysm_arm" + suffix;
            Object bodyMesh = geometry.remove(world), armMesh = geometry.remove(arm);
            if (bodyMesh != null) {
                geometry.put(arm, bodyMesh);
                remap.put("Geometry." + world, "Geometry." + arm);
            }
            if (armMesh != null) {
                geometry.put(world, armMesh);
                remap.put("Geometry." + arm, "Geometry." + world);
            }
        }
        if (!author) geometry.put("ysm", geometry.getString("default"));
        for (Iterator<String> it = passes.keys(); it.hasNext(); ) {
            JSONObject pass = passes.getJSONObject(it.next());
            String replacement = remap.get(pass.optString("geometry"));
            if (replacement != null) pass.put("geometry", replacement);
        }
    }

    private static JSONObject asset(String path) throws Exception {
        try (java.util.zip.ZipFile apk = new java.util.zip.ZipFile(Entry.moduleFile());
                java.io.InputStream in =
                        apk.getInputStream(apk.getEntry("assets/runtime/" + path))) {
            return new JSONObject(
                    new String(ModelSourceFiles.readBytes(in), StandardCharsets.UTF_8));
        }
    }

    private static boolean bindRig(JSONArray bones) throws Exception {
        Map<String, JSONObject> names = new HashMap<>();
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            names.put(bone.getString("name").toLowerCase(Locale.ROOT), bone);
        }
        boolean changed = false;
        // 基础第一人称姿势随相机方向旋转 body。原版类人骨架的左右肩都位于 y=22。
        for (String anchor : new String[] {"root", "waist", "body"}) {
            JSONObject link = names.get(anchor);
            for (int depth = 0; link != null; depth++) {
                String parent = link.optString("parent").toLowerCase(Locale.ROOT);
                // 名为 body 或 root 的形体可能是作者前臂的一部分，重设父骨骼时应避免回指子孙节点。
                if (parent.equals("leftarm")
                        || parent.equals("rightarm")
                        || depth >= bones.length()) return false;
                link = names.get(parent);
            }
        }
        for (String side : new String[] {"leftarm", "rightarm"}) {
            JSONObject arm = names.get(side);
            if (arm != null && arm.optString("parent").isEmpty()) {
                arm.put(
                        "parent",
                        names.containsKey("body") ? names.get("body").getString("name") : "body");
                changed = true;
            }
        }
        if (!changed && !names.containsKey("body")) return false;
        String parent = null;
        String[] chain = {"root", "waist", "body"};
        int[] y = {0, 12, 24};
        for (int i = 0; i < chain.length; i++) {
            JSONObject link = names.get(chain[i]);
            if (link == null) {
                link =
                        new JSONObject()
                                .put("name", chain[i])
                                .put("pivot", new JSONArray().put(0).put(y[i]).put(0));
                if (parent != null) link.put("parent", parent);
                bones.put(link);
                changed = true;
            }
            parent = link.getString("name");
        }
        // 1.19 使用望远镜时会从主手切换到头部挂点。
        if (!names.containsKey("head")) {
            bones.put(
                    new JSONObject()
                            .put("name", "head")
                            .put("parent", parent)
                            .put("pivot", new JSONArray().put(0).put(24).put(0)));
            changed = true;
        }
        return changed;
    }

    static boolean bindItems(JSONArray bones, Set<String> authoredBones)
            throws org.json.JSONException {
        Map<String, JSONObject> names = new HashMap<>();
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            names.put(bone.getString("name").toLowerCase(Locale.ROOT), bone);
        }
        boolean changed = false;
        for (String side : new String[] {"right", "left"}) {
            JSONObject arm = names.get(side + "arm");
            if (arm == null) continue;
            String itemName = side + "Item";
            JSONObject item = names.get(side + "item");
            if (item != null) {
                // 旧缓存可能在写入手臂可见性掩码后才追加握点。需区分合成挂点和作者显式定义的物品骨骼。
                if (authoredBones == null
                        || authoredBones.contains(side + "item")
                        || item.length() != 3
                        || !itemName.equals(item.optString("name"))
                        || !item.has("pivot")) continue;
                String parent = item.optString("parent");
                if (HeldItemMesh.locatorSuffix(parent, side.equals("left")) == null) continue;
                JSONObject locator = names.get(parent.toLowerCase(Locale.ROOT));
                if (locator == null
                        || !item.optString("pivot").equals(locator.optString("pivot", "[0,0,0]")))
                    continue;
            } else {
                item = new JSONObject().put("name", itemName);
                bones.put(item);
            }
            // 导入器将肩部对齐到 (±5,22,0)。原版弩、攻击和呼吸轨道都通过相机空间中的这个挂点驱动物品。
            item.put("parent", arm.getString("name"));
            item.put("pivot", new JSONArray().put(side.equals("left") ? 6 : -6).put(15).put(1));
            changed = true;
        }
        return changed;
    }

    private static void write(File file, JSONObject doc) throws Exception {
        Files.write(file.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
    }
}
