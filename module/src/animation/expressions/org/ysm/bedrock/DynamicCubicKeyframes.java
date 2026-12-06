package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 为只能预计算数值关键帧的游戏版本保留动态 Catmull-Rom 插值曲线。 */
final class DynamicCubicKeyframes {
    static final String cacheVersionKey = "ysm_keyframe_host_version";
    static final int cacheVersion = 4;
    private static final Pattern pureName =
            Pattern.compile("[a-z_][a-z_0-9]*(?:\\.[a-z_][a-z_0-9]*)*", Pattern.CASE_INSENSITIVE);
    private static final Pattern assignment = Pattern.compile("(?<![=!<>])=(?!=)");

    static boolean prepare(JSONObject bones, String id, JSONArray issues) throws JSONException {
        if (bones == null) return false;
        boolean changed = false;
        for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
            String bone = it.next();
            JSONObject tracks = bones.optJSONObject(bone);
            if (tracks == null) continue;
            for (String channel : new String[] {"rotation", "position", "scale"}) {
                JSONObject curve = tracks.optJSONObject(channel);
                if (curve != null)
                    changed |= convert(curve, id + "/" + bone + "/" + channel, issues);
            }
        }
        return changed;
    }

    private static final class Key {
        final String name;
        final double time;
        final Object pre, post;
        final boolean originalCubic;
        boolean nativeCubic;
        Object newPre, newPost;

        Key(String name, double time, Object value) {
            this.name = name;
            this.time = time;
            JSONObject key = value instanceof JSONObject ? (JSONObject) value : null;
            Object point = key == null ? value : key.opt("vector");
            Object before = key != null && key.has("pre") ? key.opt("pre") : point;
            Object after = key != null && key.has("post") ? key.opt("post") : point;
            pre = newPre = before == null ? after : before;
            post = newPost = after == null ? before : after;
            nativeCubic =
                    originalCubic =
                            key != null
                                    && "catmullrom".equalsIgnoreCase(key.optString("lerp_mode"));
        }
    }

    private static boolean constant(Object value) {
        if (value instanceof Number) return true;
        if (!(value instanceof JSONArray)) return false;
        JSONArray v = (JSONArray) value;
        for (int i = 0; i < v.length(); i++) if (!(v.opt(i) instanceof Number)) return false;
        return true;
    }

    private static boolean convert(JSONObject curve, String path, JSONArray issues)
            throws JSONException {
        TreeMap<Double, Key> sorted = new TreeMap<>();
        boolean hasCubic = false, alreadyCompiled = false;
        for (Iterator<String> it = curve.keys(); it.hasNext(); ) {
            String name = it.next();
            double t;
            try {
                t = Double.parseDouble(name);
            } catch (NumberFormatException notATimeline) {
                return false;
            }
            if (!Double.isFinite(t) || t < 0 || sorted.containsKey(t)) return false;
            Key key = new Key(name, t, curve.get(name));
            alreadyCompiled |= compiled(key.pre);
            sorted.put(t, key);
            hasCubic |= key.originalCubic;
        }
        if (!hasCubic) return false;
        List<Key> keys = new ArrayList<>(sorted.values());
        Key last = keys.get(keys.size() - 1);
        // Version 3 packs can already contain the incoming correction in pre.
        // The host only precomputes intervals with a successor, but also samples
        // the last key's outgoing mode while holding its pose.
        if (alreadyCompiled) {
            if (!last.originalCubic) return false;
            curve.getJSONObject(last.name).remove("lerp_mode");
            return true;
        }
        for (int i = 0; i + 1 < keys.size(); i++) {
            Key a = keys.get(i), b = keys.get(i + 1);
            if (!a.originalCubic && !b.originalCubic) continue;
            Key left = keys.get(Math.max(0, i - 1)),
                    right = keys.get(Math.min(keys.size() - 1, i + 2));
            // 1.16 precomputes each control from its last (post) transform. Its first
            // and last ghost points are linear extrapolations. YSM duplicates the
            // nearest endpoint instead, and chooses pre on the incoming side.
            if (a.originalCubic
                    && constant(left.post)
                    && constant(a.post)
                    && constant(b.post)
                    && constant(right.post)
                    && samePoint(b.pre, b.post)
                    && samePoint(right.pre, right.post)
                    && (i > 0 || samePoint(a.post, b.pre))
                    && (i + 2 < keys.size() || samePoint(a.post, b.pre))) continue;
            a.nativeCubic = false;
            String u =
                    "math.clamp((query.anim_time-(" + a.time + "))/" + (b.time - a.time) + ",0,1)";
            JSONArray end = new JSONArray();
            boolean rewritten = false;
            for (int axis = 0; axis < 3; axis++) {
                Object p0 = component(left.post, axis), p1 = component(a.post, axis);
                Object p2 = component(b.pre, axis), p3 = component(right.pre, axis);
                Object result = p2;
                if (pure(p0) && pure(p1) && pure(p2) && pure(p3)) {
                    result = correctedEnd(p0, p1, p2, p3, u);
                } else {
                    issues.put(path + " [" + a.name + ", " + b.name + "] " + "xyz".charAt(axis));
                }
                end.put(result);
                rewritten |= !result.equals(p2);
            }
            if (rewritten) b.newPre = end;
        }
        // The previous native key or the incoming expression carries the authored
        // curve up to the endpoint. Its post value then holds for the rest of the clip.
        last.nativeCubic = false;
        boolean converted = false;
        for (Key key : keys) {
            if (key.nativeCubic == key.originalCubic
                    && key.newPre == key.pre
                    && key.newPost == key.post) continue;
            JSONObject wrapper = curve.optJSONObject(key.name);
            if (wrapper == null) wrapper = new JSONObject();
            if (key == last && key.newPre == key.pre && key.newPost == key.post) {
                wrapper.remove("lerp_mode");
                converted = true;
                continue;
            }
            wrapper.remove("vector");
            if (!key.nativeCubic) wrapper.remove("lerp_mode");
            wrapper.put("pre", key.newPre).put("post", key.newPost);
            curve.put(key.name, wrapper);
            converted = true;
        }
        return converted;
    }

    private static Object component(Object vector, int axis) throws JSONException {
        if (!(vector instanceof JSONArray)) return vector;
        JSONArray v = (JSONArray) vector;
        return v.get(v.length() == 1 ? 0 : axis);
    }

    private static boolean pure(Object value) {
        if (value instanceof Number) return true;
        if (!(value instanceof String)) return false;
        String s = ((String) value).toLowerCase(java.util.Locale.ROOT);
        if (s.contains(";")
                || s.contains("'")
                || s.contains("\"")
                || s.contains("{")
                || assignment.matcher(s).find()) return false;
        java.util.regex.Matcher names = pureName.matcher(s);
        while (names.find()) {
            String n = names.group();
            if (n.equals("e") || n.equals("true") || n.equals("false")) continue;
            if (n.startsWith("v.")
                    || n.startsWith("variable.")
                    || n.startsWith("q.")
                    || n.startsWith("query.")) continue;
            if (n.startsWith("math.") && !n.contains("random") && !n.contains("die_roll")) continue;
            return false;
        }
        return true;
    }

    private static boolean samePoint(Object first, Object second) throws JSONException {
        for (int axis = 0; axis < 3; axis++) {
            Object a = component(first, axis), b = component(second, axis);
            if (!(a instanceof Number)
                    || !(b instanceof Number)
                    || ((Number) a).doubleValue() != ((Number) b).doubleValue()) return false;
        }
        return true;
    }

    private static boolean compiled(Object point) throws JSONException {
        for (int axis = 0; axis < 3; axis++) {
            Object v = component(point, axis);
            if (v instanceof String && ((String) v).startsWith("((1-math.clamp((query.anim_time-("))
                return true;
        }
        return false;
    }

    private static String delta(Object point, Object a, Object b) {
        if (point instanceof Number && a instanceof Number && b instanceof Number) {
            double value =
                    ((Number) point).doubleValue()
                            - .5 * (((Number) a).doubleValue() + ((Number) b).doubleValue());
            return value == 0 ? "0" : Double.toString(value);
        }
        if (point.equals(a) && point.equals(b)) return "0";
        return "((" + point + ")-0.5*((" + a + ")+(" + b + ")))";
    }

    private static Object correctedEnd(Object p0, Object p1, Object p2, Object p3, String u) {
        String c0 = delta(p1, p0, p2), c1 = delta(p2, p1, p3);
        if ("0".equals(c0) && "0".equals(c1)) return p2;
        // The host interpolates linearly from p1 to this value. Keeping p1 and
        // every post field untouched also preserves adjacent native precomputations.
        String blend;
        if ("0".equals(c0)) blend = u + "*(" + c1 + ")";
        else if ("0".equals(c1)) blend = "(1-" + u + ")*(" + c0 + ")";
        else blend = "(1-" + u + ")*(" + c0 + ")+" + u + "*(" + c1 + ")";
        return "((1-" + u + ")*(" + blend + ")+(" + p2 + "))";
    }
}
