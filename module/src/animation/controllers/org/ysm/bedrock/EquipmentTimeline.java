package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在玩家的挥击或使用物品时钟上，按作者给定顺序执行装备变量赋值。 */
final class EquipmentTimeline {
    private static final Pattern write =
            Pattern.compile(
                    "(?:v|variable)\\.([a-z_][a-z0-9_]*)\\s*=(?!=)\\s*(.+)",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern random =
            Pattern.compile("\\bmath\\.(?:random_integer|random)\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern hostVars =
            Pattern.compile("\\b(?:v|variable)\\.([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private final String prefix;
    private final double duration;
    private final boolean swing;
    private final TreeMap<Double, List<String[]>> events = new TreeMap<>();

    EquipmentTimeline(JSONObject raw, String slot, int ordinal) throws Exception {
        prefix = "variable.ysm_equip_event_" + ordinal + "_";
        swing = slot.equals("swing") || slot.equals("swing_mainhand");
        if (!swing && !slot.equals("use_mainhand") && !slot.equals("use_offhand"))
            throw new IllegalArgumentException("未适配该装备时间线类型");
        JSONObject timeline = raw.optJSONObject("timeline");
        if (timeline == null) throw new IllegalArgumentException("时间线需要按秒排列的事件");
        duration = raw.optDouble("animation_length", 0);
        boolean instant = swing && !raw.has("bones") && timeline.length() == 1;
        if (!Double.isFinite(duration)
                || duration < 0
                || (duration == 0 && !instant)
                || raw.has("anim_time_update"))
            throw new IllegalArgumentException("需要有限动画时长和原版播放时钟");
        for (Iterator<String> keys = timeline.keys(); keys.hasNext(); ) {
            String k = keys.next();
            double t = Double.parseDouble(k);
            if (!Double.isFinite(t) || t < 0 || t > duration || events.containsKey(t))
                throw new IllegalArgumentException("无效或重复的事件时间 " + k);
            if (!swing && t != 0) throw new IllegalArgumentException("使用物品的循环内事件需要逐轮执行");
            List<String[]> writes = new ArrayList<>();
            Object value = timeline.get(k);
            JSONArray batch =
                    value instanceof JSONArray ? (JSONArray) value : new JSONArray().put(value);
            for (int i = 0; i < batch.length(); i++) {
                Object action = batch.get(i);
                if (!(action instanceof String)) throw new IllegalArgumentException("时间线事件需要赋值语句");
                for (String line : ((String) action).split(";")) {
                    if (!line.trim().isEmpty()) writes.add(assignment(line.trim()));
                }
            }
            events.put(t, writes);
        }
        if (!swing)
            for (List<String[]> batch : events.values())
                for (String[] write : batch)
                    if (!write[1].matches("[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)"))
                        throw new IllegalArgumentException("循环使用时间线的状态写入需要逐轮求值");
    }

    private static String[] assignment(String source) {
        Matcher m = EquipmentTimeline.write.matcher(source);
        if (!m.matches()) throw new IllegalArgumentException("未适配的时间线语句 " + source);
        String target = m.group(1).toLowerCase(Locale.ROOT);
        // Keep the local-player and pack-routing flags private to the host.
        if (target.startsWith("ysm_")
                || target.equals("attack_time")
                || target.startsWith("is_")
                || target.equals("map_face_icon"))
            throw new IllegalArgumentException("时间线不能写入客户端状态 " + target);
        String expr = BedrockExpressions.lower(m.group(2), true);
        if (expr.contains(";")) throw new IllegalArgumentException("时间线赋值需要单一数值表达式");
        // The preview scalar parser validates arithmetic, ternaries, names and arity.
        // Random is emitted unchanged into Bedrock and has the same two-argument shape as min.
        String validation = random.matcher(expr).replaceAll("math.min(");
        PreviewExpression.compile(
                validation,
                name -> {
                    if (name.matches("(?:v|variable)\\.[a-z_][a-z0-9_]*")
                            || name.matches(
                                    "(?:q|query)\\.(?:is_jumping|vertical_speed|ground_speed|life_time|anim_time|is_on_ground|is_sneaking)"))
                        return (t, e) -> 0;
                    return null;
                });
        return new String[] {"v." + target, expr};
    }

    void validateHostNames(java.util.Set<String> stock) {
        for (List<String[]> batch : events.values())
            for (String[] write : batch) {
                String name = write[0].substring(2);
                if (stock.contains(name))
                    throw new IllegalArgumentException("时间线不能写入原版玩家变量 " + name);
            }
    }

    static java.util.Set<String> stockNames(JSONObject scripts) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (String section : new String[] {"initialize", "pre_animation"}) {
            JSONArray statements = scripts.optJSONArray(section);
            for (int i = 0; statements != null && i < statements.length(); i++) {
                Matcher m = hostVars.matcher(statements.optString(i));
                while (m.find()) names.add(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }

    String emit(JSONObject clip, JSONArray pre, String matches, String using) throws Exception {
        String run = prefix + "active",
                previous = prefix + "previous",
                start = prefix + "start",
                time = prefix + "time";
        String begin = prefix + "begin",
                eligible = prefix + "eligible",
                lastInput = prefix + "input",
                oldTime = prefix + "old";
        String local = "variable.ysm_is_local", clock = "query.life_time";
        String attack = "variable.attack_time";
        pre.put(
                eligible
                        + " = "
                        + local
                        + " && !query.is_sleeping && ("
                        + (swing ? matches : using)
                        + ");");
        if (swing) {
            String newAttack =
                    attack
                            + " > 0 && ("
                            + lastInput
                            + " <= 0 || "
                            + attack
                            + " < "
                            + lastInput
                            + ")";
            pre.put(prefix + "gesture = " + newAttack + ";");
            pre.put(begin + " = " + eligible + " && " + prefix + "gesture;");
            pre.put(lastInput + " = " + attack + ";");
        } else {
            pre.put(
                    begin + " = " + eligible + " && (!" + previous + " || " + clock + " < " + start
                            + ");");
            pre.put(previous + " = " + eligible + ";");
        }
        // Preserve final events after a sparse render; a fresh gesture interrupts the old run.
        pre.put(oldTime + " = " + begin + " ? -1 : " + time + ";");
        pre.put(start + " = " + begin + " ? " + clock + " : " + start + ";");
        String keep =
                swing
                        ? local
                                + " && !query.is_sleeping && "
                                + clock
                                + " >= "
                                + start
                                + " && !("
                                + prefix
                                + "gesture && !"
                                + eligible
                                + ")"
                        : eligible;
        pre.put(run + " = " + begin + " || (" + run + " && " + keep + ");");
        pre.put(time + " = " + run + " ? math.max(0," + clock + "-" + start + ") : 0;");
        String fire = prefix + "fire";
        for (java.util.Map.Entry<Double, List<String[]>> entry : events.entrySet()) {
            double key = entry.getKey();
            if (swing)
                pre.put(
                        fire + " = " + run + " && " + oldTime + " < " + key + " && " + time + " >= "
                                + key + ";");
            else
                pre.put(
                        fire
                                + " = "
                                + begin
                                + " || ("
                                + run
                                + " && math.floor("
                                + time
                                + "/"
                                + duration
                                + ") > math.floor("
                                + oldTime
                                + "/"
                                + duration
                                + "));");
            for (String[] write : entry.getValue()) {
                String value =
                        write[1].replaceAll(
                                "(?i)\\b(?:q|query)\\.anim_time\\b",
                                swing ? time : "math.mod(" + time + "," + duration + ")");
                pre.put(write[0] + " = " + fire + " ? (" + value + ") : " + write[0] + ";");
            }
        }
        if (swing) pre.put(run + " = " + run + " && " + time + " < " + duration + ";");
        clip.remove("timeline");
        // The run remains selected between gestures. Explicit time lets a new swing
        // start at frame zero even if the preceding one still had a pose on screen.
        clip.put(
                "anim_time_update",
                swing
                        ? "math.min(" + time + "," + duration + ")"
                        : "math.mod(" + time + "," + duration + ")");
        clip.put("loop", swing ? "hold_on_last_frame" : true);
        return run;
    }
}
