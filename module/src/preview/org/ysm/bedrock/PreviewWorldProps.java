package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在作者动作明确放置道具后，才为独立预览中的道具建立世界相对位置。 */
final class PreviewWorldProps {
    private static final String var = "(?:v|variable)\\.([a-z_][a-z0-9_.]*)";
    private static final String pos = "(?:q|query)\\.position\\s*\\(\\s*([012])\\s*\\)";
    private static final String number = "(?:\\d+(?:\\.\\d*)?|\\.\\d+)";
    private static final Pattern offset =
            Pattern.compile(
                    "\\s*[+-]?\\s*\\(\\s*"
                            + var
                            + "\\s*-\\s*"
                            + pos
                            + "\\s*\\)(?:\\s*[*/]\\s*"
                            + number
                            + ")*\\s*;?\\s*",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern capture =
            Pattern.compile(
                    "\\s*" + var + "\\s*=\\s*" + pos + "\\s*;?\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern savedAngle =
            Pattern.compile("\\s*" + var + "\\s*;?\\s*", Pattern.CASE_INSENSITIVE);
    private static final Set<String> body =
            new HashSet<>(
                    Arrays.asList(
                            "Body",
                            "Waist",
                            "LeftArm",
                            "RightArm",
                            "LeftLeg",
                            "RightLeg",
                            "LeftShoulderLocator",
                            "RightShoulderLocator",
                            "ElytraLocator"));

    private static final class Anchor {
        final String bone;
        final String[] coordinates;
        final String rotationY;
        double capturedAt = Double.POSITIVE_INFINITY;

        Anchor(String bone, String[] coordinates, String rotationY) {
            this.bone = bone;
            this.coordinates = coordinates;
            this.rotationY = rotationY;
        }
    }

    private final ArrayList<Anchor> anchors = new ArrayList<>();
    private static final String[] positionVariables = {
        "variable.ysm_portrait_position_0",
        "variable.ysm_portrait_position_1",
        "variable.ysm_portrait_position_2"
    };

    PreviewWorldProps(Map<String, JSONObject> geometry, JSONObject animations) {
        Set<String> bodyRoots = new HashSet<>();
        for (String name : geometry.keySet()) {
            if (!body.contains(name)
                    && !PlayerHeadLook.isHeadBone(name)
                    && HeldItemMesh.locatorSuffix(name, false) == null
                    && HeldItemMesh.locatorSuffix(name, true) == null) continue;
            String root = rootOf(geometry, name);
            if (root != null) bodyRoots.add(root);
        }
        if (bodyRoots.isEmpty()) return;
        for (int i = 0; i < 8; ++i) {
            findAnchors(geometry, bodyRoots, animations.optJSONObject("pre_parallel" + i));
            findAnchors(geometry, bodyRoots, animations.optJSONObject("parallel" + i));
        }
    }

    private void findAnchors(
            Map<String, JSONObject> geometry, Set<String> bodyRoots, JSONObject track) {
        JSONObject bones = track == null ? null : track.optJSONObject("bones");
        if (bones == null) return;
        for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
            String bone = it.next();
            JSONObject channels = bones.optJSONObject(bone);
            JSONArray position = channels == null ? null : channels.optJSONArray("position");
            if (position == null || position.length() != 3) continue;
            String[] coordinates = new String[3];
            for (int axis = 0; axis < 3; ++axis) {
                Matcher m = offset.matcher(position.optString(axis, ""));
                if (!m.matches() || Integer.parseInt(m.group(2)) != axis) break;
                coordinates[axis] = m.group(1).toLowerCase(java.util.Locale.ROOT);
            }
            if (coordinates[2] == null
                    || coordinates[0].equals(coordinates[1])
                    || coordinates[1].equals(coordinates[2])
                    || coordinates[0].equals(coordinates[2])) continue;
            String root = rootOf(geometry, bone);
            if (root != null && !bodyRoots.contains(root)) {
                JSONArray rotation = channels.optJSONArray("rotation");
                Matcher yaw =
                        savedAngle.matcher(
                                rotation != null && rotation.length() == 3
                                        ? rotation.optString(1, "")
                                        : "");
                anchors.add(
                        new Anchor(
                                bone,
                                coordinates,
                                yaw.matches()
                                        ? yaw.group(1).toLowerCase(java.util.Locale.ROOT)
                                        : null));
            }
        }
    }

    private static String rootOf(Map<String, JSONObject> geometry, String name) {
        for (int remaining = geometry.size(); remaining > 0; --remaining) {
            JSONObject bone = geometry.get(name);
            if (bone == null) return null;
            String parent = bone.optString("parent", "");
            if (parent.isEmpty()) return name;
            name = parent;
        }
        return null;
    }

    void select(JSONObject clip) {
        if (anchors.isEmpty()) return;
        Map<String, Double> captures = new HashMap<>();
        JSONObject timeline = clip == null ? null : clip.optJSONObject("timeline");
        if (timeline != null) {
            for (Iterator<String> it = timeline.keys(); it.hasNext(); ) {
                String key = it.next();
                double time;
                try {
                    time = Double.parseDouble(key);
                } catch (NumberFormatException invalid) {
                    continue;
                }
                if (!Double.isFinite(time) || time < 0) continue;
                Object entry = timeline.opt(key);
                if (entry instanceof JSONArray) {
                    JSONArray lines = (JSONArray) entry;
                    for (int i = 0; i < lines.length(); ++i)
                        record(captures, lines.optString(i), time);
                } else if (entry instanceof String) {
                    record(captures, (String) entry, time);
                }
            }
        }
        for (Anchor anchor : anchors) {
            double complete = 0;
            for (int axis = 0; axis < 3; ++axis) {
                Double time = captures.get(axis + ":" + anchor.coordinates[axis]);
                complete = Math.max(complete, time == null ? Double.POSITIVE_INFINITY : time);
            }
            anchor.capturedAt = complete;
        }
    }

    private static void record(Map<String, Double> captures, String line, double time) {
        Matcher m = PreviewWorldProps.capture.matcher(line);
        if (!m.matches()) return;
        String key = m.group(2) + ":" + m.group(1).toLowerCase(java.util.Locale.ROOT);
        Double previous = captures.get(key);
        if (previous == null || time < previous) captures.put(key, time);
    }

    /**
     * Called after composing the author's layers and before transforming geometry or fitting the
     * camera.
     */
    boolean apply(Map<String, float[]> transforms, double clipSeconds) {
        boolean awaitingCapture = false;
        for (int i = 0; i < anchors.size(); ++i) {
            Anchor anchor = anchors.get(i);
            if (clipSeconds >= anchor.capturedAt) continue;
            awaitingCapture |= Double.isFinite(anchor.capturedAt);
            float[] pose = transforms.get(anchor.bone);
            if (pose != null) pose[6] = pose[7] = pose[8] = 0;
        }
        return awaitingCapture;
    }
}
