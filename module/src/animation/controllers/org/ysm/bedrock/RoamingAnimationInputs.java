package org.ysm.bedrock;

import org.json.*;

import java.util.*;
import java.util.regex.*;

/** 将作者玩家脚本写出的漫游变量传递给本地骑乘者所在的坐骑。 */
final class RoamingAnimationInputs {
    private static final Pattern write =
            Pattern.compile("\\bv\\.ysm_roaming_([a-z_][a-z0-9_]*)\\s*=(?!=)");
    private static final Pattern read =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|\\b(?:v|variable)\\.roaming\\.([a-z_][a-z0-9_]*)\\b",
                    Pattern.CASE_INSENSITIVE);
    static final String channels = "ysm_roaming_channels";

    static final String A = "variable.roaming.a", B = "variable.roaming.b";
    static final int aId = ActionBindings.code(A), bId = ActionBindings.code(B);
    private static final String aSlot = "variable.ysm_form_" + aId,
            bSlot = "variable.ysm_form_" + bId;
    static final String arrowSlot = "variable.ysm_arrow_body_form";

    /**
     * Both old and new packs can contain the body/fox switch before its timeline has been routed.
     */
    static void bindBodyVisibility(JSONObject scripts, JSONObject clips, JSONObject metadata)
            throws JSONException {
        JSONObject clip =
                clips == null ? null : clips.optJSONObject("animation.ysm.player.parallel1");
        JSONObject bones = clip == null ? null : clip.optJSONObject("bones");
        if (bones == null) return;
        JSONObject body = bones.optJSONObject("AllBody"), fox = bones.optJSONObject("FOX");
        if (body == null
                || fox == null
                || !("1-" + aSlot).equals(route(body.optString("scale")))
                || !aSlot.equals(route(fox.optString("scale")))) return;
        JSONObject declared = metadata.optJSONObject(RoamingAnimationInputs.channels),
                items = metadata.optJSONObject(ContinuousItemInputs.metadata);
        if ((declared != null && declared.has("a")) || (items != null && items.has("a"))) return;
        body.put("scale", "1-" + aSlot);
        fox.put("scale", aSlot);
        JSONObject actions = metadata.optJSONObject("ysm_actions");
        seed(scripts, aId, actions);
        boolean switchable = false;
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            String id = it.next();
            if (!id.startsWith("animation.ysm.player.extra_")) continue;
            JSONObject timeline = clips.getJSONObject(id).optJSONObject("timeline");
            if (timeline == null) continue;
            // The first key changes the shape. The later key latches the value for the next
            // activation.
            String change = null, latch = null;
            for (Iterator<String> keys = timeline.keys(); keys.hasNext(); ) {
                String time = keys.next(),
                        statement = route(timeline.optString(time)).replace(" ", "");
                if (statement.equals(aSlot + "=1-" + bSlot + ";")) change = time;
                if (statement.equals(bSlot + "=" + aSlot + ";")) latch = time;
            }
            if (change == null || latch == null) continue;
            timeline.put(change, commit(aSlot, "1-" + bSlot, aId));
            timeline.put(latch, commit(bSlot, aSlot, bId));
            switchable = true;
        }
        if (!switchable) return;
        seed(scripts, bId, actions);
        for (int id : new int[] {aId, bId}) {
            String out = "variable.ysm_form_" + id + " = variable.ysm_act_form_value;";
            JSONArray pre = scripts.getJSONArray("pre_animation");
            if (pre.toString().contains(out)) continue;
            pre.put("variable.ysm_act_form_key = " + id + ";");
            pre.put("variable.ysm_act_form_value = " + initial(id, actions) + ";");
            pre.put(out);
        }
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            String id = it.next();
            if (id.startsWith("animation.ysm.player.") || id.startsWith("animation.ysm.arrow.")) {
                JSONObject track = clips.getJSONObject(id).optJSONObject("bones");
                if (track != null) lowerBodyTracks(track, id.startsWith("animation.ysm.arrow."));
            }
        }
    }

    private static String commit(String slot, String value, int id) {
        String event = id == aId ? "variable.ysm_body_commit_a" : "variable.ysm_body_commit_b";
        return slot + "=" + value + "; " + event + " = " + value + ";";
    }

    private static double initial(int id, JSONObject actions) {
        return actions == null ? 0 : actions.optDouble("default_" + id, 0);
    }

    private static void seed(JSONObject scripts, int id, JSONObject actions) throws JSONException {
        String slot = "variable.ysm_form_" + id;
        JSONArray init = scripts.getJSONArray("initialize");
        if (!init.toString().contains(slot + " ="))
            init.put(slot + " = " + initial(id, actions) + ";");
    }

    private static String route(String source) {
        Matcher m = read.matcher(source);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String name = m.group(1);
            if ("a".equalsIgnoreCase(name)) m.appendReplacement(out, aSlot);
            else if ("b".equalsIgnoreCase(name)) m.appendReplacement(out, bSlot);
        }
        return m.appendTail(out).toString();
    }

    private static Object lowerBodyTracks(Object value, boolean arrow) throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String key = it.next();
                o.put(key, lowerBodyTracks(o.get(key), arrow));
            }
        } else if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            for (int i = 0; i < a.length(); i++) a.put(i, lowerBodyTracks(a.get(i), arrow));
        } else if (value instanceof String) {
            String routed = route((String) value);
            return arrow ? routed.replace(aSlot, "(" + arrowSlot + " ?? 0)") : routed;
        }
        return value;
    }

    static void bindPlayer(JSONObject scripts, JSONObject metadata, JSONArray issues)
            throws JSONException {
        Set<String> writes = new TreeSet<>();
        for (String phase : new String[] {"initialize", "pre_animation"}) {
            JSONArray lines = scripts.optJSONArray(phase);
            for (int i = 0; lines != null && i < lines.length(); i++) {
                Matcher m = write.matcher(lines.getString(i));
                while (m.find()) writes.add(m.group(1));
            }
        }
        if (writes.isEmpty()) return;
        JSONObject channels = new JSONObject();
        JSONArray pre = scripts.getJSONArray("pre_animation");
        for (String name : writes) {
            if (channels.length() == 256) {
                issues.put("v.roaming." + name + " · 本地载具共享变量超过 256 个");
                continue;
            }
            int id = channels.length() + 1;
            channels.put(name, id);
            pre.put("variable.ysm_mount_roaming_slot = " + id + ";");
            pre.put("variable.ysm_mount_roaming_write = v.ysm_roaming_" + name + ";");
        }
        metadata.put(RoamingAnimationInputs.channels, channels);
        initialize(scripts, metadata);
    }

    static void initialize(JSONObject scripts, JSONObject metadata) throws JSONException {
        JSONObject channels = metadata.optJSONObject(RoamingAnimationInputs.channels);
        if (channels == null || channels.length() == 0) return;
        JSONArray old = scripts.optJSONArray("initialize"), ordered = new JSONArray();
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = channels.keys(); it.hasNext(); ) names.add(it.next());
        Collections.sort(names);
        for (String name : names) ordered.put("v.ysm_roaming_" + name + " = 0;");
        // The prefix must precede even an author's first read-modify-write in initialize.
        boolean present = old != null && old.length() >= ordered.length();
        for (int i = 0; present && i < ordered.length(); i++)
            present = ordered.getString(i).equals(old.optString(i));
        if (present) return;
        for (int i = 0; old != null && i < old.length(); i++) ordered.put(old.get(i));
        scripts.put("initialize", ordered);
    }

    static void bindMount(JSONArray pre, JSONObject channels, Set<String> reads)
            throws JSONException {
        for (String name : reads) {
            pre.put("variable.ysm_mount_roaming_slot = " + channels.getInt(name) + ";");
            pre.put("variable.ysm_mount_roaming_read = 0;");
            pre.put("v.ysm_roaming_" + name + " = variable.ysm_mount_roaming_read;");
        }
    }

    static Object translate(Object value, JSONObject channels, Set<String> reads)
            throws JSONException {
        if (channels == null) return value;
        if (value instanceof JSONObject) {
            JSONObject o = (JSONObject) value;
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                o.put(k, translate(o.get(k), channels, reads));
            }
        } else if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            for (int i = 0; i < a.length(); i++) a.put(i, translate(a.get(i), channels, reads));
        } else if (value instanceof String) {
            Matcher m = read.matcher((String) value);
            StringBuffer lowered = new StringBuffer();
            while (m.find()) {
                if (m.group(1) == null) continue;
                String key = m.group(1).toLowerCase(Locale.ROOT);
                if (!channels.has(key)) continue;
                reads.add(key);
                m.appendReplacement(lowered, "v.ysm_roaming_" + key);
            }
            return m.appendTail(lowered).toString();
        }
        return value;
    }
}
