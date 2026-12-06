package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者动画的粒子效果名绑定为 1.16 客户端实体可引用的粒子别名。 */
final class ParticleBindings {
    private static final Pattern call =
            Pattern.compile(
                    "^\\s*ysm\\.particle\\(\\s*'(?:minecraft:)?(soul_fire_flame|flame|note|lava)'\\s*(?:,(.*))?\\)\\s*;?\\s*$",
                    Pattern.DOTALL);

    // A single authored particle has an actor-relative spawn position, a world-space
    // velocity in blocks/tick and a lifetime in ticks. The Bedrock emitter uses seconds.
    static JSONObject lowerTimeline(JSONObject original) throws JSONException {
        JSONObject timeline = original.optJSONObject("timeline");
        if (timeline == null || !timeline.toString().contains("ysm.particle(")) return original;
        JSONObject result = new JSONObject(original.toString());
        timeline = result.getJSONObject("timeline");
        JSONObject effects = result.optJSONObject("particle_effects");
        if (effects == null) effects = new JSONObject();
        JSONArray times = timeline.names();
        for (int i = 0; times != null && i < times.length(); i++) {
            String time = times.getString(i);
            Object raw = timeline.get(time);
            JSONArray statements =
                    raw instanceof JSONArray ? (JSONArray) raw : new JSONArray().put(raw);
            Object before = effects.opt(time);
            JSONArray emitted = before instanceof JSONArray ? (JSONArray) before : new JSONArray();
            if (before != null && before != emitted) emitted.put(before);
            JSONArray retained = new JSONArray();
            for (int j = 0; j < statements.length(); j++) {
                Object statement = statements.get(j);
                JSONObject event =
                        statement instanceof String ? particle((String) statement) : null;
                if (event == null) retained.put(statement);
                else emitted.put(event);
            }
            if (emitted.length() > 0) effects.put(time, emitted);
            if (retained.length() == 0) timeline.remove(time);
            else timeline.put(time, raw instanceof JSONArray ? retained : retained.get(0));
        }
        if (timeline.length() == 0) result.remove("timeline");
        if (effects.length() > 0) result.put("particle_effects", effects);
        return result;
    }

    static final String cherry = "ysm:wedding_deflect_cherry";
    static final String arrowCherryChecked = "ysm_arrow_cherry_inspected";
    static final String cherryFlight =
            "variable.ysm_arrow_moving > 0 && query.shake_time <= 0 "
                    + "&& !query.is_in_water && !query.is_on_fire && !query.is_on_ground";
    private static final Pattern cherryCall =
            Pattern.compile(
                    "^\\s*ysm\\.particle\\(\\s*'(?:minecraft:)?cherry_leaves'\\s*,([^()]*)\\)\\s*;?\\s*$");

    static void initializeArrowFlight(JSONObject scripts) throws JSONException {
        JSONArray init = scripts.getJSONArray("initialize");
        init.put("variable.ysm_arrow_moving = -1;");
        for (String axis : new String[] {"x", "y", "z"})
            init.put("variable.ysm_arrow_last_" + axis + " = 0;");
    }

    static boolean staticArrowLoop(JSONObject clip) throws JSONException {
        if (clip == null || !Boolean.TRUE.equals(clip.opt("loop"))) return false;
        double duration = clip.optDouble("animation_length", 0);
        return duration > 0
                && Double.isFinite(duration)
                && staticArrowPose(clip.optJSONObject("bones"));
    }

    // A matching static parallel layer already supplies the pose. Keep the air event separate.
    static JSONObject arrowCherryAir(JSONObject source) throws Exception {
        JSONObject parallel = source.optJSONObject("parallel0"), air = source.optJSONObject("air");
        if (source.length() != 2
                || !staticArrowLoop(parallel)
                || air == null
                || !Boolean.TRUE.equals(air.opt("loop"))) return null;
        double duration = air.optDouble("animation_length", 0);
        JSONObject bones = air.optJSONObject("bones");
        if (duration != parallel.optDouble("animation_length", 0)
                || !AuthorControllerCache.sameJson(bones, parallel.opt("bones"))) return null;
        JSONObject timeline = air.optJSONObject("timeline");
        if (timeline == null || timeline.length() != 1) return null;
        String key = timeline.keys().next();
        Object line = timeline.get(key);
        if (line instanceof JSONArray && ((JSONArray) line).length() == 1)
            line = ((JSONArray) line).get(0);
        if (!(line instanceof String)) return null;
        Matcher call = cherryCall.matcher((String) line);
        if (!call.matches()) return null;
        String[] args = call.group(1).split(",", -1);
        int[] expected = {0, 0, 0, 0, 0, 0, 1, 1, 100};
        if (args.length != expected.length) return null;
        try {
            if (Double.parseDouble(key) != 0) return null;
            for (int i = 0; i < args.length; i++) {
                if (Double.parseDouble(args[i].trim()) != expected[i]) return null;
            }
        } catch (NumberFormatException invalid) {
            return null;
        }
        JSONObject result = new JSONObject(air.toString());
        result.remove("timeline");
        result.remove("bones");
        JSONObject effects = result.optJSONObject("particle_effects");
        if (effects == null) {
            effects = new JSONObject();
            result.put("particle_effects", effects);
        }
        Object prior = effects.opt(key);
        JSONArray events = prior instanceof JSONArray ? (JSONArray) prior : new JSONArray();
        if (prior != null && prior != events) events.put(prior);
        // An unbound one-shot starts at the arrow origin and its particle continues in world space.
        events.put(new JSONObject().put("effect", cherry).put("bind_to_actor", false));
        effects.put(key, events);
        return result;
    }

    private static boolean staticArrowPose(JSONObject bones) throws JSONException {
        if (bones == null || bones.length() == 0) return false;
        for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
            JSONObject channels = bones.optJSONObject(it.next());
            if (channels == null) return false;
            for (Iterator<String> props = channels.keys(); props.hasNext(); ) {
                JSONArray xyz = channels.optJSONArray(props.next());
                if (xyz == null || xyz.length() != 3) return false;
                for (int axis = 0; axis < 3; axis++)
                    if (!(xyz.get(axis) instanceof Number)) return false;
            }
        }
        return true;
    }

    private static JSONObject particle(String statement) throws JSONException {
        Matcher call = ParticleBindings.call.matcher(statement);
        if (!call.matches()) return null;
        StringBuilder script = new StringBuilder();
        String[] data = {"0.0", "0.0", "0.0", "0.0", "0.0", "0.0", "0.0", "0.0", "20.0"};
        if (call.group(2) != null && !readArguments(call.group(2), data, script)) return null;
        String[] pos = {"px", "py", "pz"}, vel = {"vx", "vy", "vz"};
        String count = integer(data[7], 0);
        script.append("v.ysm_count = ").append(count).append("; ");
        script.append("v.ysm_spread_speed = ").append(product(data[6], "20.0")).append("; ");
        for (int i = 0; i < 3; i++) {
            script.append("v.ysm_").append(pos[i]).append(" = ").append(data[i]).append("; ");
            script.append("v.ysm_s")
                    .append("xyz".charAt(i))
                    .append(" = ")
                    .append(data[i + 3])
                    .append("; ");
            script.append("v.ysm_")
                    .append(vel[i])
                    .append(" = ")
                    .append(product(product("20.0", data[6]), data[i + 3]))
                    .append("; ");
        }
        script.append("v.ysm_seconds = ").append(product(integer(data[8], 1), "0.05")).append(';');
        return new JSONObject()
                .put("effect", "ysm:author_" + call.group(1))
                .put("pre_effect_script", script.toString());
    }

    // Each argument is sampled once in source order, including when a random speed
    // contributes to three different components. Emitter scope supports scalar math.
    private static boolean readArguments(String source, String[] data, StringBuilder script) {
        int start = 0, depth = 0, index = 0;
        for (int i = 0; i <= source.length(); i++) {
            char c = i == source.length() ? ',' : source.charAt(i);
            if (c == '(') depth++;
            if (c == ')' && --depth < 0) return false;
            if (c != ',' || depth != 0) continue;
            if (index == data.length) return false;
            String value = source.substring(start, i).trim();
            try {
                double number = Double.parseDouble(value);
                if (!Double.isFinite(number) || Math.abs(number) > Float.MAX_VALUE) return false;
                data[index] = Double.toString(number);
            } catch (NumberFormatException expression) {
                if (value.contains(";") || value.contains("'") || value.contains("\""))
                    return false;
                try {
                    PreviewExpression.compile(
                            value.replaceAll(
                                    "(?i)\\bmath\\.random(?:_integer)?\\s*\\(", "math.min("),
                            name -> {
                                if (name.startsWith("q.") || name.startsWith("query."))
                                    throw new IllegalArgumentException(
                                            "actor query in emitter scope");
                                return null;
                            });
                } catch (IllegalArgumentException invalid) {
                    return false;
                }
                data[index] = "v.ysm_arg_" + index;
                script.append(data[index]).append(" = ").append(value).append("; ");
            }
            index++;
            start = i + 1;
        }
        return depth == 0;
    }

    private static String integer(String value, int minimum) {
        if (value.startsWith("v.")) return "math.max(" + minimum + ",math.trunc(" + value + "))";
        return Integer.toString(Math.max(minimum, (int) Double.parseDouble(value)));
    }

    private static String product(String first, String second) {
        try {
            double result = Double.parseDouble(first) * Double.parseDouble(second);
            if (Double.isFinite(result)) return Double.toString(result);
        } catch (NumberFormatException expression) {
            // The input is an already validated scalar evaluated by the emitter.
        }
        return "(" + first + ") * (" + second + ")";
    }

    static void bind(JSONObject desc, JSONObject clips) throws Exception {
        Map<String, String> aliases = new LinkedHashMap<>();
        JSONObject effects = desc.optJSONObject("particle_effects");
        if (effects == null) effects = new JSONObject();
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            JSONObject timeline = clips.getJSONObject(it.next()).optJSONObject("particle_effects");
            if (timeline == null) continue;
            for (Iterator<String> times = timeline.keys(); times.hasNext(); ) {
                Object raw = timeline.get(times.next());
                JSONArray events =
                        raw instanceof JSONArray ? (JSONArray) raw : new JSONArray().put(raw);
                for (int i = 0; i < events.length(); i++) {
                    JSONObject event = events.optJSONObject(i);
                    if (event == null) continue;
                    String name = event.optString("effect");
                    if (name.isEmpty() || effects.has(name)) continue;
                    String id = hostName(name);
                    if (id == null) continue;
                    String alias = aliases.get(id);
                    if (alias == null) {
                        int index = aliases.size();
                        do {
                            alias = "ysm_particle_" + index++;
                        } while (effects.has(alias));
                        aliases.put(id, alias);
                        effects.put(alias, id);
                    }
                    event.put("effect", alias);
                }
            }
        }
        if (!aliases.isEmpty()) desc.put("particle_effects", effects);
    }

    private static String hostName(String name) {
        String key = name.startsWith("minecraft:") ? name.substring(10) : name;
        switch (key) {
            case "smoke":
                return "minecraft:basic_smoke_particle";
            case "flame":
                return "minecraft:basic_flame_particle";
            case "soul_fire_flame":
                return "minecraft:blue_flame_particle";
            case "bubble":
                return "minecraft:basic_bubble_particle";
            case "crit":
                return "minecraft:basic_crit_particle";
            case "heart":
                return "minecraft:heart_particle";
            case "note":
                return "minecraft:note_particle";
            case "portal":
                return "minecraft:basic_portal_particle";
            case "lava":
                return "minecraft:lava_particle";
            case "dripping_lava":
            case "falling_lava":
                return "minecraft:lava_drip_particle";
            case "dripping_water":
            case "falling_water":
                return "minecraft:water_drip_particle";
            case "splash":
                return "minecraft:water_splash_particle";
            case "fishing":
                return "minecraft:water_wake_particle";
            case "bubble_column_up":
                return "minecraft:bubble_column_up_particle";
            case "current_down":
                return "minecraft:bubble_column_down_particle";
            case "dolphin":
                return "minecraft:dolphin_move_particle";
            case "campfire_cosy_smoke":
                return "minecraft:campfire_smoke_particle";
            case "campfire_signal_smoke":
                return "minecraft:campfire_tall_smoke_particle";
            case "end_rod":
                return "minecraft:endrod";
            case "totem_of_undying":
                return "minecraft:totem_particle";
            case "angry_villager":
                return "minecraft:villager_angry";
            case "happy_villager":
                return "minecraft:villager_happy";
            case "mycelium":
                return "minecraft:mycelium_dust_particle";
            case "squid_ink":
                return "minecraft:ink_emitter";
            case "enchant":
                return "minecraft:enchanting_table_particle";
            case "explosion":
                return "minecraft:large_explosion";
            case "explosion_emitter":
                return "minecraft:huge_explosion_emitter";
            default:
                return name.matches("[a-z0-9_]+:[a-z0-9_./-]+") ? name : null;
        }
    }
}
