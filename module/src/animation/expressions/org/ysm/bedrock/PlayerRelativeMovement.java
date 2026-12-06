package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将玩家位移投影到朝向、前后和左右轴，对应作者模型的 relativeMoveInput。 */
final class PlayerRelativeMovement {
    private static final String vertical = "variable.ysm_input_vertical";
    private static final String horizontal = "variable.ysm_input_horizontal";
    private static final Pattern token =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(?:ysm\\.(input_vertical|input_horizontal|head_yaw|head_pitch)|(?:q|query)\\.(head_[xy]_rotation))\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())",
                    Pattern.CASE_INSENSITIVE);
    private static final String yaw = "variable.ysm_view_yaw = 0;";
    private static final String clock = "variable.ysm_step_clock";
    private static final String reset =
            clock
                    + " = -1; variable.ysm_step_prev_x = 0; variable.ysm_step_prev_z = 0; "
                    + "variable.ysm_step_x = 0; variable.ysm_step_z = 0;";
    // PositionComponent retains the last displacement on another draw at the same actor time.
    private static final String displacement =
            "t.last = "
                    + clock
                    + "; "
                    + "variable.ysm_step_x = t.last < 0 || t.now < t.last ? 0 : (t.now == t.last ? variable.ysm_step_x : t.x - variable.ysm_step_prev_x); "
                    + "variable.ysm_step_z = t.last < 0 || t.now < t.last ? 0 : (t.now == t.last ? variable.ysm_step_z : t.z - variable.ysm_step_prev_z); "
                    + "variable.ysm_step_prev_x = t.now == t.last ? variable.ysm_step_prev_x : t.x; "
                    + "variable.ysm_step_prev_z = t.now == t.last ? variable.ysm_step_prev_z : t.z; "
                    + clock
                    + " = t.now;";
    private static final String oldSample =
            "t.now = query.life_time; t.x = query.position(0); t.z = query.position(2); "
                    + displacement;
    // Menu player models have a render clock but no world position. Preserve any
    // preceding world sample if the inventory also draws the same actor this frame.
    private static final String uiSample =
            "t.now = query.is_in_ui ? "
                    + clock
                    + " : query.life_time; "
                    + "t.x = query.is_in_ui ? 0 : query.position(0); t.z = query.is_in_ui ? 0 : query.position(2); "
                    + displacement;
    static final String worldActor = "variable.ysm_has_world_actor";
    static final String canSample = worldActor + " && !query.is_in_ui";
    private static final String sample =
            "t.world = "
                    + canSample
                    + "; t.now = t.world ? query.life_time : "
                    + clock
                    + "; "
                    + "t.x = t.world ? query.position(0) : 0; t.z = t.world ? query.position(2) : 0; "
                    + displacement;
    private static final String[] project = {
        "variable.ysm_step_length = math.sqrt(variable.ysm_step_x * variable.ysm_step_x + variable.ysm_step_z * variable.ysm_step_z);",
        "variable.ysm_forward_step = variable.ysm_step_z * math.cos(variable.ysm_view_yaw) - variable.ysm_step_x * math.sin(variable.ysm_view_yaw);",
        vertical
                + " = variable.ysm_step_length < 0.0001 ? 0 : variable.ysm_forward_step / variable.ysm_step_length;",
        horizontal
                + " = variable.ysm_step_length < 0.0001 ? 0 : (-variable.ysm_step_x * math.cos(variable.ysm_view_yaw) - variable.ysm_step_z * math.sin(variable.ysm_view_yaw)) / variable.ysm_step_length;"
    };

    // In 1.19 a portrait can redraw the same actor with a different head yaw.
    // Pair each displacement with the world heading that produced it, and keep
    // a late interpolation sample within one game tick from rewinding the pair.
    static String bindWorldDirection(String line) {
        if (line.contains("t.world = ") && line.contains(displacement)) {
            String sample =
                    "t.last = "
                            + clock
                            + "; t.world && (t.now > t.last || t.last < 0 || "
                            + "t.now < t.last - 0.051) ? {"
                            + "variable.ysm_step_x = t.last < 0 || t.now < t.last ? 0 : t.x - variable.ysm_step_prev_x; "
                            + "variable.ysm_step_z = t.last < 0 || t.now < t.last ? 0 : t.z - variable.ysm_step_prev_z; "
                            + "variable.ysm_step_prev_x = t.x; variable.ysm_step_prev_z = t.z; "
                            + "v.ysm_step_yaw = variable.ysm_view_yaw; "
                            + clock
                            + " = t.now;};";
            line = line.replace(displacement, sample);
        }
        for (String expression : project) {
            if (expression.contains("variable.ysm_view_yaw") && line.contains(expression))
                line =
                        line.replace(
                                expression,
                                expression.replace(
                                        "variable.ysm_view_yaw", "(v.ysm_step_yaw ?? 0)"));
        }
        return line;
    }

    static String lower(String source) {
        String folded = source.toLowerCase(Locale.ROOT);
        if (!folded.contains("ysm.input_") && !folded.contains("head_")) return source;
        Matcher matches = token.matcher(source);
        StringBuffer result = new StringBuffer();
        while (matches.find()) {
            // EntityBuiltins' zero-argument X and Y are the author's headYaw and headPitch.
            // Bedrock's indexed head calls refer to the named axis and pass through unchanged.
            if (matches.group(2) != null)
                matches.appendReplacement(
                        result,
                        matches.group(2).equalsIgnoreCase("head_x_rotation")
                                ? "query.target_y_rotation"
                                : "(-query.target_x_rotation)");
            else if (matches.group(1) != null) {
                String variable = matches.group(1).toLowerCase(Locale.ROOT);
                switch (variable) {
                    case "head_yaw":
                        matches.appendReplacement(result, "query.target_y_rotation");
                        break;
                    case "head_pitch":
                        matches.appendReplacement(result, "query.target_x_rotation");
                        break;
                    case "input_vertical":
                        matches.appendReplacement(result, vertical);
                        break;
                    case "input_horizontal":
                        matches.appendReplacement(result, horizontal);
                        break;
                }
            }
        }
        return matches.appendTail(result).toString();
    }

    private static boolean requested(Object value) {
        if (value == null) return false;
        String source = value.toString();
        return source.contains(vertical)
                || source.contains(horizontal)
                || source.contains("variable.ysm_view_yaw");
    }

    static void bind(
            JSONObject scripts, JSONObject clips, JSONObject states, JSONObject controllerCalls)
            throws JSONException {
        JSONArray original = scripts.getJSONArray("pre_animation");
        if (!requested(original)
                && !requested(clips)
                && !requested(states)
                && !requested(controllerCalls)) return;
        JSONArray clean = new JSONArray();
        for (int i = 0; i < original.length(); i++) {
            String line = original.getString(i);
            if (line.contains("variable.ysm_step_") || line.contains("variable.ysm_view_yaw")) {
                line =
                        line.replace(yaw, "")
                                .replace(PlayerRelativeMovement.sample, "")
                                .replace(uiSample, "")
                                .replace(oldSample, "")
                                .replace("variable.ysm_step_x = query.position_delta(0);", "")
                                .replace("variable.ysm_step_z = query.position_delta(2);", "");
                for (String write : project) line = line.replace(write, "");
            }
            if (!line.trim().isEmpty()) clean.put(line);
        }
        JSONArray frame = new JSONArray().put(yaw);
        if (usesDirection(clean)
                || usesDirection(clips)
                || usesDirection(states)
                || usesDirection(controllerCalls)) {
            frame.put(PlayerRelativeMovement.sample);
            for (String line : project) frame.put(line);
            JSONArray init = scripts.optJSONArray("initialize");
            if (init == null) {
                init = new JSONArray();
                scripts.put("initialize", init);
            }
            if (!init.toString().contains(reset)) init.put(reset);
        }
        for (int i = 0; i < clean.length(); i++) frame.put(clean.get(i));
        scripts.put("pre_animation", frame);
    }

    private static boolean usesDirection(Object value) {
        if (value == null) return false;
        String text = value.toString();
        return text.contains(vertical) || text.contains(horizontal);
    }
}
