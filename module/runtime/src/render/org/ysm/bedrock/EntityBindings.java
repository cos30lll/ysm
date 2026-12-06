package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;

/** 把玩家、骑乘者和投射物拥有者的关系绑定到原版实体，并准备船的作者模型和原版模型定义。 */
final class EntityBindings {
    private EntityBindings() {}

    private static final String localRiderQuery = "query.has_any_family('ysm:local_rider')";
    private static final String ownerQuery = "query.has_any_family('ysm:local_owner')";

    static boolean initializeOnChange(JSONObject description, String model) throws JSONException {
        JSONObject scripts = description.getJSONObject("scripts");
        JSONArray init = scripts.optJSONArray("initialize"),
                previous = scripts.getJSONArray("pre_animation");
        if (init == null || init.length() == 0) return false;
        for (int i = 0; i < init.length(); i++)
            if (init.optString(i).startsWith("variable.ysm_model_stamp = ")) return false;
        // 游戏内切换模型时，引擎可能保留实体变量。模型激活时需重放 initialize，例如 Tactics 仅在此处设置根节点缩放用的 player_size。
        int stamp = 1 + (model.hashCode() & 0x7fffff);
        String mark = "variable.ysm_model_stamp = " + stamp + ";";
        JSONArray pre = new JSONArray();
        pre.put("variable.ysm_init_pending = (variable.ysm_model_stamp ?? 0) != " + stamp + ";");
        for (int i = 0; i < init.length(); i++) {
            String expression = init.getString(i).trim();
            if (!expression.endsWith(";")) expression += ";";
            pre.put("variable.ysm_init_pending ? {" + expression + "};");
        }
        pre.put(mark);
        for (int i = 0; i < previous.length(); i++) pre.put(previous.get(i));
        init.put(mark);
        scripts.put("pre_animation", pre);
        return true;
    }

    // 护甲点数来自当前游戏版本的原版物品。
    private static String armorPoints() {
        String[] slots = {"head", "chest", "legs", "feet"};
        String[] suffix = {"helmet", "chestplate", "leggings", "boots"};
        String[] materials = {"leather", "golden", "chainmail", "iron", "diamond", "netherite"};
        int[][] points = {
            {1, 3, 2, 1}, {2, 5, 3, 1}, {2, 5, 4, 1}, {2, 6, 5, 2}, {3, 8, 6, 3}, {3, 8, 6, 3}
        };
        StringBuilder result = new StringBuilder("variable.ysm_armor_value = 0");
        for (int slot = 0; slot < slots.length; slot++) {
            for (int value = 1; value <= 8; value++) {
                StringBuilder names = new StringBuilder();
                for (int m = 0; m < materials.length; m++)
                    if (points[m][slot] == value)
                        names.append(", 'minecraft:")
                                .append(materials[m])
                                .append('_')
                                .append(suffix[slot])
                                .append("'");
                if (slot == 0 && value == 2) names.append(", 'minecraft:turtle_helmet'");
                if (names.length() != 0)
                    result.append(" + ")
                            .append(value)
                            .append("*query.is_item_name_any('slot.armor.")
                            .append(slots[slot])
                            .append("'")
                            .append(names)
                            .append(")");
            }
        }
        return result.append(';').toString();
    }

    private static final String armorPointQuery = armorPoints();

    static boolean player(JSONArray pre) throws JSONException {
        StringBuilder food = new StringBuilder("variable.ysm_food_level = ");
        for (int i = 0; i < 5; i++) {
            if (i > 0) food.append("+");
            food.append(1 << i).append("*query.has_any_family('ysm:food").append(i).append("')");
        }
        food.append(";");
        boolean changed = false;
        for (int i = 0; i < pre.length(); i++) {
            String line = pre.getString(i);
            String updated =
                    PlayerMovementBindings.bind(PlayerRelativeMovement.bindWorldDirection(line))
                            .replace("variable.ysm_food_level = -1;", food.toString())
                            .replace("variable.ysm_food_level = 20;", food.toString())
                            .replace(
                                    "variable.ysm_weather = 0;",
                                    "variable.ysm_weather = query.has_any_family('ysm:thunder') ? 2 : query.has_any_family('ysm:rain');")
                            .replace(
                                    "variable.ysm_is_open_air = 0;",
                                    "variable.ysm_is_open_air = query.has_any_family('ysm:open_air');")
                            .replace(
                                    "variable.ysm_frames_per_second = 0;",
                                    "variable.ysm_frames_per_second = query.average_frame_time(9) > 0 ? math.round(1 / query.average_frame_time(9)) : 0;")
                            .replace(
                                    "variable.ysm_has_elytra = 0;",
                                    "variable.ysm_has_elytra = query.is_item_name_any('slot.armor.chest', 'minecraft:elytra');")
                            .replace("variable.ysm_armor_value = 0;", armorPointQuery)
                            .replace(
                                    "variable.ysm_view_yaw = 0;",
                                    "variable.ysm_view_yaw = query.head_y_rotation(0);")
                            .replace(
                                    "variable.ysm_view_yaw = query.body_y_rotation;",
                                    "variable.ysm_view_yaw = query.head_y_rotation(0);")
                            .replace(
                                    "variable.ysm_has_world_actor && !query.is_in_ui",
                                    "query.is_local_player && !query.is_in_ui");
            if (!updated.equals(line)) {
                pre.put(i, updated);
                changed = true;
            }
        }
        return changed;
    }

    static void entity(JSONObject description, String path) throws JSONException {
        JSONObject scripts = description.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        boolean mount =
                path.endsWith("/boat.entity.json")
                        || path.endsWith("/chest_boat.entity.json")
                        || path.endsWith("/minecart.entity.json")
                        || path.endsWith("/horse_v3.entity.json")
                        || path.endsWith("/mule_v3.entity.json");
        if (!mount) {
            String owner = "variable.ysm_projectile_owner = " + ownerQuery + ";";
            appendOnce(pre, owner);
            if (path.endsWith("/arrow.entity.json")) bindArrowInputs(scripts, pre);
            return;
        }
        for (int i = 0; i < pre.length(); i++)
            pre.put(i, pre.getString(i).replace("query.has_rider", localRiderQuery));
        // 模型、动画和原版马具叠层应读取同一个乘客。
        for (JSONArray bindings :
                new JSONArray[] {
                    description.optJSONArray("render_controllers"), scripts.optJSONArray("animate")
                }) {
            if (bindings == null) continue;
            for (int i = 0; i < bindings.length(); i++) {
                JSONObject item = bindings.optJSONObject(i);
                if (item == null) continue;
                for (Iterator<String> keys = item.keys(); keys.hasNext(); ) {
                    String key = keys.next();
                    item.put(key, item.getString(key).replace("query.has_rider", localRiderQuery));
                }
            }
        }
    }

    private static void appendOnce(JSONArray program, String line) {
        for (int i = 0; i < program.length(); i++) if (line.equals(program.optString(i))) return;
        program.put(line);
    }

    private static void bindArrowInputs(JSONObject scripts, JSONArray pre) {
        JSONArray init = scripts.optJSONArray("initialize");
        if (init == null) return;
        // 箭取得发射者时记住其装备，飞行期间切换物品不会改变已经发出的箭。
        for (int i = 0; i < init.length(); i++) {
            String line = init.optString(i);
            if (line.equals("variable.ysm_crossbow = 0.0;"))
                appendOnce(
                        pre,
                        "v.ysm_projectile_owner && !(v.ysm_weapon_sampled ?? 0) ? {"
                                + "v.ysm_crossbow = q.has_any_family('ysm:owner_crossbow'); v.ysm_weapon_sampled = 1;};");
            if (line.equals("variable.ysm_arrow_moving = -1;"))
                appendOnce(
                        pre,
                        "v.ysm_projectile_owner && (v.ysm_arrow_tick ?? -1) != q.time_stamp ? {"
                                + "t.ax = q.position(0); t.ay = q.position(1); t.az = q.position(2);"
                                + "v.ysm_arrow_moving = v.ysm_arrow_moving >= 0 && (t.ax != v.ysm_arrow_last_x "
                                + "|| t.ay != v.ysm_arrow_last_y || t.az != v.ysm_arrow_last_z);"
                                + "v.ysm_arrow_last_x = t.ax; v.ysm_arrow_last_y = t.ay; v.ysm_arrow_last_z = t.az;"
                                + "v.ysm_arrow_tick = q.time_stamp;};");
        }
    }

    static void restoreEntities(File stage) throws Exception {
        ArrowFlightBinding.prepare(stage);
        File directory = new File(stage, "entity");
        File[] files =
                directory.listFiles(
                        (dir, name) ->
                                name.endsWith(".entity.json")
                                        && !name.equals("player.entity.json"));
        if (files == null || files.length == 0) return;
        JSONObject metadata =
                new JSONObject(ResourcePackStore.read(new File(stage, "YSM-model-metadata.json")));
        for (File file : files) {
            JSONObject entity = new JSONObject(ResourcePackStore.read(file));
            JSONObject d =
                    entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
            JSONObject scripts = d.optJSONObject("scripts");
            if (scripts == null || scripts.optJSONArray("pre_animation") == null) continue;
            String before = d.toString();
            entity(d, "entity/" + file.getName());
            if (d.optJSONObject("animations") != null) ActorMotorAnimations.bind(d, metadata);
            if (!before.equals(d.toString()))
                Files.write(file.toPath(), entity.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (metadata.has(MountMotor.card)) {
            File clips = new File(stage, "animations/ysm_mount_motor.animation.json");
            Files.write(
                    clips.toPath(),
                    ActorMotorAnimations.clips().toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    static void prepareBoat(File stage) throws Exception {
        prepareBoat(stage, EntityModels.Kind.BOAT);
        prepareBoat(stage, EntityModels.Kind.CHEST_BOAT);
    }

    private static void prepareBoat(File stage, EntityModels.Kind kind) throws Exception {
        File boat = new File(stage, kind.path());
        if (!boat.isFile()) return;
        JSONObject file = new JSONObject(ResourcePackStore.read(boat));
        JSONObject desc =
                file.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject geometries = desc.getJSONObject("geometry");
        if (!geometries.has("ysm_projectile")) return;
        JSONObject skins = new JSONObject(), textures = desc.getJSONObject("textures");
        for (Iterator<String> it = textures.keys(); it.hasNext(); ) {
            String name = it.next();
            if (!name.startsWith("ysm_")) skins.put(name, textures.get(name));
        }
        JSONObject stock =
                new JSONObject()
                        .put("identifier", "ysm:stock_" + kind.host)
                        .put("textures", skins)
                        .put("geometry", new JSONObject().put("default", "geometry." + kind.host));
        JSONObject alternate =
                new JSONObject()
                        .put("format_version", "1.8.0")
                        .put("minecraft:client_entity", new JSONObject().put("description", stock));
        Files.write(
                new File(boat.getParentFile(), "ysm_stock_" + kind.host + ".entity.json").toPath(),
                alternate.toString().getBytes(StandardCharsets.UTF_8));
        // 动画组件查询默认骨架，船的原版绘制则通过独立实体定义获取船体。
        String mesh = geometries.getString("ysm_projectile");
        geometries.put("default", mesh).put("ysm_anchor_native", mesh);
        desc.put("render_controllers", new JSONArray().put("controller.render.ysm." + kind.host));
        Files.write(boat.toPath(), file.toString().getBytes(StandardCharsets.UTF_8));
    }
}
