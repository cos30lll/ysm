package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 保存上一帧已经提交的局部骨骼旋转，角度和坐标约定沿用作者模型。 */
final class AuthorBoneRotations {
    static final String shared = "ysm_shared_bone_rotations";
    private static final Pattern rotationReadPattern =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|\\bysm\\.bone_rot\\s*\\(\\s*(['\"])([^'\"\\\\]+)\\1\\s*\\)\\s*\\.([xyz])\\b",
                    Pattern.CASE_INSENSITIVE);
    private final Map<String, JSONObject> bones = new LinkedHashMap<>();
    private final Map<String, Channel> channels = new LinkedHashMap<>();
    private final JSONObject[] animationGroups;
    private final boolean controllers;
    private final ArrayList<String> issues = new ArrayList<>();
    private JSONObject published;
    private JSONArray pre;

    private static final class Channel {
        final String bone, clip, current, previous;
        final int axis, ordinal;
        final double rest;
        boolean bound;

        Channel(String bone, String clip, int axis, int ordinal, double rest) {
            this.bone = bone;
            this.clip = clip;
            this.axis = axis;
            this.ordinal = ordinal;
            this.rest = rest;
            current = "variable.ysm_sample_bone_" + ordinal;
            previous = previous(ordinal);
        }
    }

    AuthorBoneRotations(
            JSONArray skeleton,
            JSONObject main,
            JSONObject extra,
            JSONObject equipment,
            JSONObject player)
            throws JSONException {
        animationGroups =
                equipment == null
                        ? new JSONObject[] {main, extra}
                        : new JSONObject[] {main, extra, equipment};
        JSONArray declarations = player.optJSONArray("animation_controllers");
        controllers = declarations != null && declarations.length() != 0;
        for (int i = 0; i < skeleton.length(); i++) {
            JSONObject bone = skeleton.getJSONObject(i);
            bones.put(bone.getString("name"), bone);
        }
    }

    static String previous(int ordinal) {
        return "variable.ysm_previous_bone_" + ordinal;
    }

    boolean hasBone(String name) {
        return bones.containsKey(name);
    }

    String read(String name, String component) {
        int axis = "xyz".indexOf(component);
        if (component.length() != 1 || axis < 0)
            throw new IllegalArgumentException("未知骨骼轴 " + component);
        JSONObject bone = bones.get(name);
        if (bone == null) return "0.0"; // ModelBuiltins.boneRotation returns zero for absent bones.
        String key = name + '\0' + component;
        Channel channel = channels.get(key);
        if (channel == null) {
            String writer = null;
            boolean shared = controllers;
            for (JSONObject group : animationGroups) {
                for (Iterator<String> it = group.keys(); it.hasNext(); ) {
                    String id = it.next();
                    JSONObject clip = group.optJSONObject(id);
                    JSONObject tracks = clip == null ? null : clip.optJSONObject("bones");
                    JSONObject track = tracks == null ? null : tracks.optJSONObject(name);
                    if (track == null || !track.has("rotation")) continue;
                    JSONArray rotation = track.optJSONArray("rotation");
                    Object value = rotation == null ? null : rotation.opt(axis);
                    if (writer != null
                            || group != animationGroups[0]
                            || !id.matches("parallel[0-9]+")
                            || !Boolean.TRUE.equals(clip.opt("loop"))
                            || clip.has("blend_weight")
                            || clip.has("override_previous_animation")
                            || rotation == null
                            || rotation.length() != 3
                            || !(value instanceof Number || value instanceof String)
                            || value.toString().contains(";")) shared = true;
                    writer = id;
                }
            }
            JSONArray initial = bone.optJSONArray("rotation");
            double base = initial == null ? 0 : initial.optDouble(axis, 0);
            if (writer == null) return Double.toString(base);
            channel = new Channel(name, shared ? null : writer, axis, channels.size(), base);
            channels.put(key, channel);
        }
        if (published != null) bind(channel);
        return channel.previous;
    }

    void translateClips() throws JSONException {
        ArrayList<Runnable> omitted = new ArrayList<>();
        for (JSONObject group : animationGroups) {
            for (Iterator<String> it = group.keys(); it.hasNext(); ) {
                String id = it.next();
                JSONObject clip = group.optJSONObject(id);
                if (clip != null && clip.has("timeline"))
                    clip.put("timeline", rewrite(clip.get("timeline")));
                JSONObject tracks = clip == null ? null : clip.optJSONObject("bones");
                if (tracks == null) continue;
                for (Iterator<String> keys = tracks.keys(); keys.hasNext(); ) {
                    String name = keys.next();
                    JSONObject track = tracks.optJSONObject(name);
                    if (track == null) continue;
                    for (String key : new String[] {"position", "rotation", "scale"}) {
                        Object channel = track.opt(key);
                        if (channel == null) continue;
                        try {
                            track.put(key, rewrite(channel));
                        } catch (IllegalArgumentException unavailable) {
                            issues.add(
                                    id
                                            + " / "
                                            + name
                                            + " / "
                                            + key
                                            + " · "
                                            + unavailable.getMessage());
                            omitted.add(() -> track.remove(key));
                        }
                    }
                }
            }
        }
        // Finish discovering all writers before omitting an unsupported channel.
        for (Runnable remove : omitted) remove.run();
    }

    // Player handlers can introduce more reads after clips are attached.
    void finish(JSONObject scripts, JSONObject metadata) throws JSONException {
        metadata.put("ysm_bone_readback_version", 1);
        if (channels.isEmpty()) return;
        JSONArray requests = new JSONArray(), initial = new JSONArray();
        for (Channel c : channels.values()) {
            initial.put(c.previous + " = " + c.rest + ";");
            if (c.clip == null)
                requests.put(new JSONArray().put(c.bone).put(c.axis).put(c.ordinal));
            else initial.put(c.current + " = 0;");
        }
        if (requests.length() != 0) metadata.put(AuthorBoneRotations.shared, requests);
        JSONArray authored = scripts.optJSONArray("initialize");
        for (int i = 0; authored != null && i < authored.length(); i++)
            initial.put(authored.get(i));
        scripts.put("initialize", initial);
    }

    private Object rewrite(Object value) throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object old = object.get(key), updated = rewrite(old);
                if (old != updated) object.put(key, updated);
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                Object old = array.get(i), updated = rewrite(old);
                if (old != updated) array.put(i, updated);
            }
        } else if (value instanceof String
                && ((String) value).toLowerCase(java.util.Locale.ROOT).contains("ysm.bone_rot")) {
            Matcher calls = rotationReadPattern.matcher((String) value);
            StringBuffer result = new StringBuffer();
            while (calls.find()) {
                if (calls.group(2) == null) continue;
                String sample =
                        read(calls.group(2), calls.group(3).toLowerCase(java.util.Locale.ROOT));
                calls.appendReplacement(result, Matcher.quoteReplacement(sample));
            }
            return calls.appendTail(result).toString();
        }
        return value;
    }

    void attach(JSONObject clips, JSONArray preAnimation, JSONObject metadata)
            throws JSONException {
        published = clips;
        pre = preAnimation;
        for (Channel c : channels.values()) {
            try {
                bind(c);
            } catch (IllegalArgumentException error) {
                issues.add(error.getMessage());
            }
        }
        if (!issues.isEmpty()) metadata.put("ysm_bone_rotation_issues", new JSONArray(issues));
    }

    private void bind(Channel c) {
        if (c.bound || c.clip == null) return;
        JSONObject clip = published.optJSONObject("animation.ysm.player." + c.clip);
        JSONObject tracks = clip == null ? null : clip.optJSONObject("bones");
        JSONObject track = tracks == null ? null : tracks.optJSONObject(c.bone);
        JSONArray rotation = track == null ? null : track.optJSONArray("rotation");
        if (rotation == null)
            throw new IllegalArgumentException("未加载骨骼 " + c.bone + " 的旋转动画 " + c.clip);
        try {
            // The original processor commits bones after every controller has finished.
            // All reads this frame must see the previously committed degree component.
            String value = rotation.get(c.axis).toString();
            rotation.put(c.axis, c.current + " = " + value + "; return " + c.current + ";");
            pre.put(
                    c.previous
                            + " = "
                            + c.current
                            + (c.rest == 0 ? "" : " + (" + c.rest + ")")
                            + ";");
            c.bound = true;
        } catch (JSONException error) {
            throw new IllegalArgumentException("无法记录骨骼 " + c.bone + " 的旋转", error);
        }
    }
}
