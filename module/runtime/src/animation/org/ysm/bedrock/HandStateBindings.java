package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 绑定双手物品状态、切换时钟和装备时间轴。多个视角共享物品身份与触发时刻，世界和 HUD 可在同一游戏帧读取姿势。 */
final class HandStateBindings {
    private static final String quoted = "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"";
    private static final Map<String, String> equipmentRules = new LinkedHashMap<>();
    private static final Pattern boundTermPattern;
    private static final String[] hands = {"mainhand", "offhand"};
    private static final Pattern[] chargedRead = new Pattern[2];
    private static final String[] chargedAssignments = new String[2];
    private static final Pattern equipmentEventWrite =
            Pattern.compile(
                    "^(?:variable\\.ysm_equip_event_\\d+_[a-z]+ = |v\\.[a-z0-9_]+ = variable\\.ysm_equip_event_\\d+_fire \\?)");

    static {
        for (int slot = 0; slot < hands.length; slot++) {
            String hand = hands[slot];
            String bedrock = slot == 0 ? "main_hand" : "off_hand";
            String other = slot == 0 ? "offhand" : "mainhand";
            String crossbow = "variable.ysm_" + hand + "_charged_crossbow";
            chargedRead[slot] =
                    Pattern.compile(
                            quoted
                                    + "|((?:variable|v)\\.ysm_"
                                    + hand
                                    + "_charged_crossbow)\\b(?!\\s*=(?!=))");
            chargedAssignments[slot] =
                    crossbow
                            + " = query.item_is_charged('"
                            + bedrock
                            + "') && "
                            + EquipmentAnimations.item(hand, "$minecraft:crossbow")
                            + ";";

            String shield = "query.blocking";
            // 双手都持盾时，原版控制器优先选副手。
            if (slot == 0)
                shield += " && !(" + EquipmentAnimations.item(other, "$minecraft:shield") + ")";
            String usingMain = "query.main_hand_item_use_duration > 0.0";
            String spyglass =
                    "variable.is_holding_spyglass && (!("
                            + EquipmentAnimations.item(other, "$minecraft:spyglass")
                            + ") || "
                            + (slot == 0 ? usingMain : "!(" + usingMain + ")")
                            + ")";
            for (String filter :
                    new String[] {
                        ":shield", "$minecraft:shield", ":spyglass", "$minecraft:spyglass"
                    }) {
                String match = EquipmentAnimations.item(hand, filter);
                String using = filter.endsWith("shield") ? shield : spyglass;
                equipmentRules.put(
                        EquipmentAnimations.condition("hold", hand, filter),
                        "(!(" + using + ") && variable.attack_time <= 0 && " + match + ")");
                equipmentRules.put(
                        EquipmentAnimations.condition("use", hand, filter),
                        "((" + using + ") && !query.is_sleeping && " + match + ")");
            }
        }
        List<String> terms = new ArrayList<>();
        terms.add(quoted);
        for (String key : equipmentRules.keySet()) terms.add(Pattern.quote(key));
        boundTermPattern = Pattern.compile(String.join("|", terms));
    }

    static void prepare(File pack) throws Exception {
        File player = new File(pack, "entity/player.entity.json");
        JSONObject entity = new JSONObject(ResourcePackStore.read(player));
        JSONObject desc =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject scripts = desc.getJSONObject("scripts");
        boolean[] charged = new boolean[2];
        boolean changed = inspect(scripts, charged);
        for (String folder :
                new String[] {"animations", "animation_controllers", "render_controllers"}) {
            File[] files = new File(pack, folder).listFiles((dir, name) -> name.endsWith(".json"));
            if (files == null) continue;
            for (File file : files) {
                String raw = ResourcePackStore.read(file);
                if (!raw.contains("_charged_crossbow")
                        && !raw.contains("'shield'")
                        && !raw.contains("'spyglass'")) continue;
                JSONObject doc = new JSONObject(raw);
                if (inspect(doc, charged)) write(file, doc);
            }
        }
        JSONArray previous = scripts.getJSONArray("pre_animation");
        JSONArray pre = new JSONArray();
        for (int slot = 0; slot < hands.length; slot++)
            if (charged[slot]) {
                String value = chargedAssignments[slot];
                boolean bound = false;
                String reset = "variable.ysm_" + hands[slot] + "_charged_crossbow = 0;";
                for (int i = 0; i < previous.length(); i++) {
                    String line = previous.getString(i);
                    if (line.equals(value)) bound = true;
                    if (line.contains(reset)) {
                        previous.put(i, line.replace(reset, value));
                        changed = true;
                    }
                }
                if (!bound) pre.put(value);
            }
        if (pre.length() > 0) {
            for (int i = 0; i < previous.length(); i++) pre.put(previous.get(i));
            scripts.put("pre_animation", pre);
            changed = true;
        }
        changed |= bindHoldClocks(pack, scripts);
        changed |= guardEquipmentEvents(scripts);
        if (changed) write(player, entity);
    }

    // 同一玩家的各绘制通道共享时间轴赋值与随机结果。只在新的世界采样上推进，小人直接读取这次姿势。
    private static boolean guardEquipmentEvents(JSONObject scripts) throws JSONException {
        JSONArray old = scripts.getJSONArray("pre_animation"), ordered = new JSONArray();
        boolean found = false;
        for (int i = 0; i < old.length(); i++) {
            String line = old.getString(i);
            if (equipmentEventWrite.matcher(line).lookingAt()) {
                if (!found) {
                    ordered.put(
                            "v.ysm_event_update = !q.is_in_ui && !v.map_face_icon"
                                    + " && (q.life_time > (v.ysm_event_stamp ?? -1)"
                                    + " || q.life_time < (v.ysm_event_stamp ?? -1) - 0.051);");
                    ordered.put("v.ysm_event_update ? {v.ysm_event_stamp = q.life_time;};");
                    found = true;
                }
                line = "v.ysm_event_update ? {" + line + "};";
            }
            ordered.put(line);
        }
        if (found) scripts.put("pre_animation", ordered);
        return found;
    }

    private static boolean bindHoldClocks(File pack, JSONObject scripts) throws Exception {
        File file = new File(pack, "animations/ysm_player.animation.json");
        if (!file.isFile()) return false;
        JSONObject document = new JSONObject(ResourcePackStore.read(file));
        JSONObject clips = document.getJSONObject("animations");
        boolean changed = false;
        for (String hand : hands) {
            String prefix = "animation.ysm.player.equipment_hold_" + hand + "_";
            String field = "v.ysm_hold_" + hand + "_";
            String legacyElapsed =
                    "(q.is_in_ui ? q.anim_time + q.delta_time : (" + field + "elapsed ?? 0))";
            String elapsed =
                    "(q.is_in_ui ? (" + field + "ui_elapsed ?? 0) : (" + field + "elapsed ?? 0))";
            boolean timed = false;
            for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
                String name = it.next();
                if (!name.startsWith(prefix)) continue;
                JSONObject clip = clips.getJSONObject(name);
                if (clip.has("anim_time_update")) {
                    String clock = clip.optString("anim_time_update");
                    if (clock.contains(legacyElapsed)) {
                        clip.put("anim_time_update", clock.replace(legacyElapsed, elapsed));
                        changed = true;
                        timed = true;
                    } else if (clock.contains(elapsed)) timed = true;
                    continue;
                }
                boolean hold = "hold_on_last_frame".equals(clip.opt("loop"));
                if (!hold && !Boolean.TRUE.equals(clip.opt("loop"))) continue;
                if (clip.has("timeline")
                        || clip.has("particle_effects")
                        || clip.has("sound_effects")) continue;
                double length = ModelActions.naturalDuration(clip);
                if (length <= 0) continue;
                if (hold) {
                    // 引擎可能在权重回升后仍停留在最后一帧。持续采样末帧，直到新的物品选择触发重播。
                    clip.put("loop", true).put("animation_length", length + 0.05);
                }
                String sample = (hold ? "math.min(" : "math.mod(") + elapsed + "," + length + ")";
                clip.put("anim_time_update", sample);
                timed = true;
                changed = true;
            }
            if (!timed) continue;
            // 使用、挥动或其他相机通道可能把持握权重降为零，此时仍需记录物品身份。同一只手的所有持握动画共用时钟。
            String slot = hand.equals("mainhand") ? "main_hand" : "off_hand";
            JSONArray pre = scripts.getJSONArray("pre_animation");
            changed |= bindSelectionClock(pre, "v.ysm_is_local && !q.is_in_ui", field, slot);
            changed |= bindSelectionClock(pre, "v.ysm_is_local && q.is_in_ui", field + "ui_", slot);
        }
        if (changed) write(file, document);
        return changed;
    }

    // 多个绘制通道可采样同一 20 Hz 游戏刻内的不同时间片。明显回退时，视为新的实体生命周期。
    static String frameTime(String last) {
        return "t.last = "
                + last
                + " ?? q.life_time;"
                + "t.rewind = q.life_time < t.last - 0.051;"
                + "t.now = t.rewind ? q.life_time : math.max(t.last,q.life_time);"
                + last
                + " = t.now;";
    }

    private static boolean bindSelectionClock(JSONArray pre, String view, String field, String slot)
            throws JSONException {
        String clock =
                view
                        + " ? {"
                        + "t.item = q.get_equipped_item_name('"
                        + slot
                        + "');"
                        + frameTime(field + "time")
                        + "t.start = "
                        + field
                        + "start ?? t.now;"
                        + field
                        + "start = t.rewind || ("
                        + field
                        + "item ?? t.item) != t.item ? t.now : t.start;"
                        + field
                        + "item = t.item;"
                        + field
                        + "elapsed = t.now - "
                        + field
                        + "start;};";
        for (int i = 0; i < pre.length(); i++) {
            String old = pre.optString(i);
            if (old.equals(clock)) return false;
            if (old.startsWith(view + " ? {") && old.contains(field + "item = t.item;")) {
                pre.put(i, clock);
                return true;
            }
        }
        pre.put(clock);
        return true;
    }

    static boolean bindFirstPersonItems(JSONObject model) throws JSONException {
        String name = model.getJSONObject("description").getString("identifier");
        if (!name.equals("geometry.ysm.first_person")
                && !name.startsWith("geometry.ysm.first_person.")) return false;
        return CameraHandRig.bindItems(model.getJSONArray("bones"), null);
    }

    private static boolean inspect(Object value, boolean[] charged) throws JSONException {
        boolean changed = false;
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (Iterator<String> names = object.keys(); names.hasNext(); ) {
                String key = names.next();
                Object old = object.get(key);
                if (old instanceof String) {
                    String updated = condition((String) old, charged);
                    if (!updated.equals(old)) {
                        object.put(key, updated);
                        changed = true;
                    }
                } else changed |= inspect(old, charged);
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                Object old = array.get(i);
                if (old instanceof String) {
                    String updated = condition((String) old, charged);
                    if (!updated.equals(old)) {
                        array.put(i, updated);
                        changed = true;
                    }
                } else changed |= inspect(old, charged);
            }
        }
        return changed;
    }

    private static String condition(String expression, boolean[] charged) {
        if (expression.contains("_charged_crossbow")) {
            for (int slot = 0; slot < hands.length; slot++) {
                if (charged[slot]) continue;
                Matcher reads = chargedRead[slot].matcher(expression);
                while (reads.find())
                    if (reads.group(1) != null) {
                        charged[slot] = true;
                        break;
                    }
            }
        }
        if (!expression.contains("'shield'") && !expression.contains("'spyglass'"))
            return expression;
        Matcher terms = boundTermPattern.matcher(expression);
        StringBuffer out = new StringBuffer();
        while (terms.find()) {
            String replacement = equipmentRules.get(terms.group());
            if (replacement != null)
                terms.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        return terms.appendTail(out).toString();
    }

    private static void write(File file, JSONObject doc) throws Exception {
        Files.write(file.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
    }
}
