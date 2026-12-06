package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在作者当前帧事件结束后，为每个实体计算一次装备条件姿势的累加值。 */
final class EquipmentPoseValues {
    static final String prefix = "variable.ysm_equip_pose_";
    private static final String name = "(?:v|variable)\\.([a-z_][a-z0-9_]*)";
    private static final String number = "[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)";
    private static final Pattern eventWrite =
            Pattern.compile("^" + name + " = variable\\.ysm_equip_event_[0-9]+_fire \\?");
    private static final Pattern variable = Pattern.compile(name, Pattern.CASE_INSENSITIVE);
    private static final String ref = "(?:v|variable)\\.[a-z_][a-z0-9_]*";
    private static final Pattern term =
            Pattern.compile(
                    "\\(\\s*("
                            + ref
                            + "(?:\\s*(?:==|!=|<=|>=|<|>)\\s*"
                            + number
                            + ")?)\\s*\\?\\s*\\(\\s*("
                            + number
                            + "(?:\\s*[+-]\\s*"
                            + ref
                            + ")?)\\s*\\)\\s*:\\s*0\\s*\\)",
                    Pattern.CASE_INSENSITIVE);

    private final Set<String> frameValues = new HashSet<>();
    private final Map<String, String> poses = new LinkedHashMap<>();
    private final JSONArray frame;

    private EquipmentPoseValues(JSONArray frame) {
        this.frame = frame;
        for (int i = 0; i < frame.length(); i++) {
            Matcher write = eventWrite.matcher(frame.optString(i));
            if (write.find()) frameValues.add(write.group(1).toLowerCase(Locale.ROOT));
        }
    }

    static boolean bind(JSONObject description, JSONObject clips) throws JSONException {
        JSONArray pre = description.getJSONObject("scripts").getJSONArray("pre_animation");
        EquipmentPoseValues values = new EquipmentPoseValues(pre);
        if (values.frameValues.isEmpty()) return false;
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            String id = it.next();
            if (!id.startsWith("animation.ysm.player.equipment_")) continue;
            JSONObject bones = clips.getJSONObject(id).optJSONObject("bones");
            if (bones != null) values.replace(bones);
        }
        return !values.poses.isEmpty();
    }

    private void replace(Object node) throws JSONException {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            for (Iterator<String> it = object.keys(); it.hasNext(); ) {
                String key = it.next();
                Object value = object.get(key);
                if (value instanceof String) object.put(key, lower((String) value));
                else replace(value);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                Object value = array.get(i);
                if (value instanceof String) array.put(i, lower((String) value));
                else replace(value);
            }
        }
    }

    private String lower(String original) {
        if (original.indexOf('?') < 0
                || original.indexOf(';') >= 0
                || original.indexOf('\'') >= 0
                || original.indexOf('"') >= 0) return original;
        Matcher term = EquipmentPoseValues.term.matcher(original);
        StringBuilder output = new StringBuilder();
        int copied = 0;
        boolean found = term.find();
        while (found) {
            int start = term.start(), end = term.end(), count = 1;
            while ((found = term.find())
                    && original.substring(end, term.start()).trim().equals("+")) {
                end = term.end();
                count++;
            }
            if (count < 2) continue;
            String expression = original.substring(start, end);
            Matcher refs = variable.matcher(expression);
            boolean stable = true;
            while (refs.find())
                stable &= frameValues.contains(refs.group(1).toLowerCase(Locale.ROOT));
            if (!stable) continue;
            // Match a complete additive operand. Replacing only part of a product or
            // negated sum would change the precedence of imported author expressions.
            int left = start - 1, right = end;
            while (left >= 0 && Character.isWhitespace(original.charAt(left))) left--;
            while (right < original.length() && Character.isWhitespace(original.charAt(right)))
                right++;
            if ((left >= 0 && original.charAt(left) != '(')
                    || (right < original.length() && original.charAt(right) != ')')) continue;
            String pose = poses.get(expression);
            if (pose == null) {
                pose = prefix + poses.size();
                poses.put(expression, pose);
                Matcher part = EquipmentPoseValues.term.matcher(expression);
                boolean first = true;
                while (part.find()) {
                    String value = "(" + part.group(1) + " ? " + part.group(2) + " : 0)";
                    frame.put(pose + " = " + (first ? "" : pose + " + ") + value + ";");
                    first = false;
                }
            }
            output.append(original, copied, start).append(pose);
            copied = end;
        }
        return copied == 0
                ? original
                : output.append(original, copied, original.length()).toString();
    }
}
