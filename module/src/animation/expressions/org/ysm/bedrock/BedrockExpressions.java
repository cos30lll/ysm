package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者数值通道转换为基岩版 1.16 可计算的标量表达式或语句。 */
final class BedrockExpressions {
    static final String wingRatio =
            "variable.ysm_wing_ratio = query.is_gliding ? (query.position_delta(1) < 0 ? 1 - math.pow(-query.movement_direction(1), 1.5) : 1) : 1;";
    private static final Pattern assign =
            Pattern.compile("^((?:v|variable)\\.[a-zA-Z_][\\w.]*)\\s*=(?!=)(.+)$");
    private static final String wingRoll =
            "(query.is_gliding ? math.lerp(-15,-90,(query.position_delta(1) < 0 ? 1-math.pow(-query.movement_direction(1),1.5) : 1)) : (query.is_sneaking ? -45 : -15))";

    static String lower(String value, boolean scalar) {
        value = PlayerItemExpressions.lower(ShoulderExpressions.lower(value));
        StringBuilder result = new StringBuilder(value.length());
        ArrayDeque<Integer> choices = new ArrayDeque<>();
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (quote != 0) {
                result.append(c);
                if (c == '\\' && i + 1 < value.length()) result.append(value.charAt(++i));
                else if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') quote = c;
            if (c == '?' && i + 1 < value.length() && value.charAt(i + 1) == '?') {
                result.append("??");
                i++;
                continue;
            }
            if (c == ')' || c == '}' || c == ']' || c == ',' || c == ';') {
                while (!choices.isEmpty() && choices.peek() == depth) {
                    choices.pop();
                    result.append(" : 0");
                }
            }
            if (c == '?') choices.push(depth);
            else if (c == ':' && !choices.isEmpty() && choices.peek() == depth) choices.pop();
            else if (c == '(' || c == '{' || c == '[') depth++;
            else if (c == ')' || c == '}' || c == ']') depth--;
            result.append(c);
        }
        while (!choices.isEmpty()) {
            choices.pop();
            result.append(" : 0");
        }
        String expression = result.toString().trim();
        if (!scalar) return expression;
        String simple =
                expression.endsWith(";")
                        ? expression.substring(0, expression.length() - 1).trim()
                        : expression;
        if (simple.contains(";")) return ConstantBoneAssignments.host(expression);
        Matcher assignment = assign.matcher(simple);
        if (assignment.matches()) return simple + "; return " + assignment.group(1) + ";";
        if (simple.regionMatches(true, 0, "return ", 0, 7)) return simple + ";";
        return simple;
    }

    static void prepare(JSONObject clips) throws Exception {
        prepare(clips, null);
    }

    static void prepare(JSONObject clips, JSONObject metadata) throws Exception {
        JSONArray issues = new JSONArray();
        for (Iterator<String> names = clips.keys(); names.hasNext(); ) {
            String id = names.next();
            JSONObject clip = clips.optJSONObject(id);
            if (clip == null) continue;
            translate(clip.optJSONObject("bones"), source -> lower(source, true));
            translate(clip.optJSONObject("timeline"), source -> lower(source, false));
            DynamicCubicKeyframes.prepare(clip.optJSONObject("bones"), id, issues);
        }
        if (issues.length() > 0 && metadata != null)
            metadata.put("ysm_linear_keyframe_intervals", issues);
        if (metadata != null) metadata.put(ConstantBoneAssignments.cacheVersion, 1);
    }

    static void adaptToHost(JSONObject desc, JSONObject clips, JSONObject metadata)
            throws Exception {
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        JSONArray skipped = new JSONArray();
        for (Iterator<String> names = clips.keys(); names.hasNext(); ) {
            String id = names.next();
            JSONObject clip = clips.getJSONObject(id);
            // Authored equipment timelines can depend on private script state. Retain the
            // source for the card and avoid publishing that script as a 1.16 bone track.
            if (id.startsWith("animation.ysm.player.equipment_") && clip.has("timeline")) {
                skipped.put(id);
                names.remove();
            }
        }
        if (skipped.length() > 0) {
            JSONObject aliases = desc.getJSONObject("animations");
            JSONArray sequence = scripts.getJSONArray("animate");
            for (int i = sequence.length() - 1; i >= 0; i--) {
                JSONObject item = sequence.optJSONObject(i);
                if (item == null) continue;
                String name = item.keys().next();
                String id = aliases.optString(name);
                if (id.startsWith("animation.ysm.player.equipment_") && !clips.has(id)) {
                    sequence.remove(i);
                    aliases.remove(name);
                }
            }
            if (metadata != null) metadata.put("ysm_equipment_script_issues", skipped);
        }
        if (clips.toString().contains(wingRoll)) {
            pre.put(wingRatio);
            pre.put(
                    "variable.ysm_wing_roll = query.is_gliding ? math.lerp(-15,-90,variable.ysm_wing_ratio) : (query.is_sneaking ? -45 : -15);");
            for (Iterator<String> names = clips.keys(); names.hasNext(); ) {
                JSONObject bones = clips.getJSONObject(names.next()).optJSONObject("bones");
                if (bones != null) replaceWing(bones);
            }
        }
    }

    private static void replaceWing(Object node) throws Exception {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                Object v = o.get(k);
                if (v instanceof String)
                    o.put(k, ((String) v).replace(wingRoll, "variable.ysm_wing_roll"));
                else replaceWing(v);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                Object v = a.get(i);
                if (v instanceof String)
                    a.put(i, ((String) v).replace(wingRoll, "variable.ysm_wing_roll"));
                else replaceWing(v);
            }
        }
    }

    private static void translate(Object node, java.util.function.UnaryOperator<String> rewrite)
            throws Exception {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            for (Iterator<String> it = object.keys(); it.hasNext(); ) {
                String key = it.next();
                Object value = object.get(key);
                if (value instanceof String) {
                    String updated = rewrite.apply((String) value);
                    if (!updated.equals(value)) object.put(key, updated);
                } else translate(value, rewrite);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                Object value = array.get(i);
                if (value instanceof String) {
                    String updated = rewrite.apply((String) value);
                    if (!updated.equals(value)) array.put(i, updated);
                } else translate(value, rewrite);
            }
        }
    }
}
