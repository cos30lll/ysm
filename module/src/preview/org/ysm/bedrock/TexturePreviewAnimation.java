package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** 在独立预览中采样作者关键帧与时间表达式。 */
final class TexturePreviewAnimation {
    final double durationSeconds;
    final boolean looping;
    final int unsupportedExpressions;
    private final Map<String, Frame[][]> bones;
    private final boolean animated;
    private final PreviewExpression.Value blendWeight;
    // Set only on the in-memory copy used for one authored controller slot.
    static final String slotConditionKey = "ysm_preview_slot_condition";
    private final PreviewExpression.Value slotCondition;
    private final PreviewExpression.Value controllerClock;
    private final boolean hostCurves;
    private final boolean overridePrevious;
    String controllerGroup = "";
    private static final String[] channels = {"rotation", "position", "scale"};
    private static final Frame[] empty = new Frame[0];
    private static final java.util.regex.Pattern assignedValue =
            java.util.regex.Pattern.compile(
                    "^((?:v|variable)\\.[\\w.]+)\\s*=(?!=)\\s*([^;]+?)(?:;\\s*return\\s+\\1)?;?$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    private TexturePreviewAnimation(
            Map<String, Frame[][]> bones,
            double duration,
            boolean loops,
            Parser parser,
            PreviewExpression.Value blendWeight,
            PreviewExpression.Value slotCondition,
            PreviewExpression.Value controllerClock,
            boolean hostCurves,
            boolean overridePrevious) {
        this.bones = bones;
        durationSeconds = duration;
        looping = loops;
        unsupportedExpressions = parser.unsupported;
        animated = parser.animated;
        this.blendWeight = blendWeight;
        this.slotCondition = slotCondition;
        this.controllerClock = controllerClock;
        this.hostCurves = hostCurves;
        this.overridePrevious = overridePrevious;
    }

    static TexturePreviewAnimation parse(JSONObject clip, PreviewPoseInputs inputs)
            throws JSONException {
        return parse(clip, inputs, null);
    }

    static TexturePreviewAnimation parse(
            JSONObject clip, PreviewPoseInputs inputs, JSONArray boneOrder) throws JSONException {
        return parse(clip, inputs, boneOrder, false);
    }

    static TexturePreviewAnimation parse(
            JSONObject clip, PreviewPoseInputs inputs, JSONArray boneOrder, boolean hostCurves)
            throws JSONException {
        return parse(clip, inputs, boneOrder, hostCurves, null);
    }

    private static TexturePreviewAnimation parse(
            JSONObject clip,
            PreviewPoseInputs inputs,
            JSONArray boneOrder,
            boolean hostCurves,
            java.util.Random standaloneRandom)
            throws JSONException {
        Map<String, Frame[][]> tracks = boneOrder == null ? new HashMap<>() : new LinkedHashMap<>();
        Parser parser = new Parser(inputs, standaloneRandom);
        double last = 0;
        JSONObject bones = clip.optJSONObject("bones");
        if (bones != null) {
            // JSONObject iteration order may differ between an Android import and a restored
            // archive.
            if (boneOrder != null)
                for (int i = 0; i < boneOrder.length(); i++) {
                    String name = boneOrder.getString(i);
                    if (bones.has(name)) tracks.put(name, null);
                }
            for (Iterator<String> names = bones.keys(); names.hasNext(); ) {
                String name = names.next();
                JSONObject source = bones.getJSONObject(name);
                Frame[][] channels = new Frame[3][];
                for (int c = 0; c < channels.length; c++) {
                    Frame[] frames =
                            parser.channel(
                                    source.opt(TexturePreviewAnimation.channels[c]),
                                    c == 2 ? 1 : 0);
                    channels[c] = frames;
                    if (frames.length != 0) last = Math.max(last, frames[frames.length - 1].time);
                }
                tracks.put(name, channels);
            }
        }
        double duration =
                clip.isNull("animation_length") ? last : clip.getDouble("animation_length");
        if (!Double.isFinite(duration) || duration < 0)
            throw new JSONException("Invalid preview clip length");
        PreviewExpression.Value weight =
                clip.isNull("blend_weight") ? null : parser.component(clip.get("blend_weight"), 1);
        PreviewExpression.Value condition =
                clip.isNull(slotConditionKey)
                        ? null
                        : parser.component(clip.get(slotConditionKey), 0);
        String clock = clip.optString("anim_time_update");
        PreviewExpression.Value controllerTime =
                CountdownAnimation.usesControllerClock(clip) ? parser.component(clock, 0) : null;
        return new TexturePreviewAnimation(
                tracks,
                duration,
                clip.optBoolean("loop", false),
                parser,
                weight,
                condition,
                controllerTime,
                hostCurves,
                clip.optBoolean("override_previous_animation"));
    }

    private double localTime(double seconds) {
        if (controllerClock != null) seconds = controllerClock.at(seconds, seconds);
        if (durationSeconds <= 0) return seconds;
        return looping ? seconds % durationSeconds : Math.min(seconds, durationSeconds);
    }

    private boolean slotActive(double time, double elapsed) {
        return slotCondition == null || slotCondition.at(time, elapsed) != 0;
    }

    void addToPose(double seconds, Map<String, float[]> pose, float[] sample) {
        double elapsed = Double.isFinite(seconds) ? Math.max(0, seconds) : 0;
        double time = localTime(elapsed);
        if (!slotActive(time, elapsed)) return;
        for (Map.Entry<String, Frame[][]> track : bones.entrySet()) {
            float[] result = pose.get(track.getKey());
            if (result == null) continue;
            sampleTrack(track.getValue(), time, elapsed, sample);
            if (overridePrevious) {
                System.arraycopy(sample, 0, result, 0, 9);
            } else {
                for (int i = 0; i < 6; i++) result[i] += sample[i];
                for (int i = 6; i < 9; i++) result[i] *= sample[i];
            }
        }
    }

    /**
     * Writes rotation in degrees, position in pixels, then scale. The caller may reuse the array.
     */
    boolean sample(String bone, double seconds, float[] transform9) {
        if (transform9.length < 9)
            throw new IllegalArgumentException("Preview pose needs 9 components");
        Frame[][] channels = bones.get(bone);
        double elapsed = Double.isFinite(seconds) ? Math.max(0, seconds) : 0;
        double time = localTime(elapsed);
        sampleTrack(channels != null && slotActive(time, elapsed) ? channels : null,
                time, elapsed, transform9);
        return channels != null;
    }

    private void sampleTrack(Frame[][] channels, double time, double elapsed, float[] transform9) {
        Arrays.fill(transform9, 0, 6, 0f);
        Arrays.fill(transform9, 6, 9, 1f);
        if (channels == null) return;
        for (int i = 0; i < channels.length; i++)
            interpolate(channels[i], time, elapsed, transform9, i * 3, hostCurves);
        if (blendWeight != null) {
            float weight = (float) blendWeight.at(time, elapsed);
            for (int i = 0; i < 6; i++) transform9[i] *= weight;
            for (int i = 6; i < 9; i++) transform9[i] = 1 + (transform9[i] - 1) * weight;
        }
    }

    private static void interpolate(
            Frame[] frames,
            double t,
            double elapsed,
            float[] result,
            int offset,
            boolean hostCurves) {
        if (frames.length == 0) return;
        int lo = 0, hi = frames.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (frames[mid].time <= t) lo = mid + 1;
            else hi = mid;
        }
        if (lo == 0 || lo == frames.length) {
            PreviewExpression.Value[] value = lo == 0 ? frames[0].pre : frames[lo - 1].post;
            for (int i = 0; i < 3; i++) result[offset + i] = (float) value[i].at(t, elapsed);
            return;
        }
        Frame a = frames[lo - 1], b = frames[lo];
        double u = (t - a.time) / (b.time - a.time);
        PreviewExpression.Value[] left = frames[Math.max(0, lo - 2)].post;
        Frame successor = frames[Math.min(frames.length - 1, lo + 1)];
        PreviewExpression.Value[] right = hostCurves ? successor.post : successor.pre;
        for (int i = 0; i < 3; i++) {
            // DynamicCubicKeyframes emits an incoming correction for linear host intervals.
            // Remaining native cubics use the outgoing mode, post controls and extrapolated ends.
            boolean cubic = a.spline || (!hostCurves && b.spline);
            double begin = a.post[i].at(t, elapsed),
                    end = (hostCurves && cubic ? b.post : b.pre)[i].at(t, elapsed);
            if (cubic) {
                double before = hostCurves && lo == 1 ? 2 * begin - end : left[i].at(t, elapsed);
                double after =
                        hostCurves && lo + 1 == frames.length
                                ? 2 * end - begin
                                : right[i].at(t, elapsed);
                double m0 = (end - before) * 0.5, m1 = (after - begin) * 0.5;
                double c2 = 3 * (end - begin) - 2 * m0 - m1, c3 = 2 * (begin - end) + m0 + m1;
                result[offset + i] = (float) (((c3 * u + c2) * u + m0) * u + begin);
            } else {
                result[offset + i] = (float) (begin + u * (end - begin));
            }
        }
    }

    private static final class Frame {
        final double time;
        final PreviewExpression.Value[] pre, post;
        final boolean spline;

        Frame(
                double time,
                PreviewExpression.Value[] pre,
                PreviewExpression.Value[] post,
                boolean spline) {
            this.time = time;
            this.pre = pre;
            this.post = post;
            this.spline = spline;
        }
    }

    private static final class Parser {
        final PreviewPoseInputs inputs;
        final java.util.Random random;

        Parser(PreviewPoseInputs inputs, java.util.Random standaloneRandom) {
            this.inputs = inputs;
            random =
                    inputs == null && standaloneRandom == null
                            ? new java.util.Random()
                            : standaloneRandom;
        }

        int unsupported;
        boolean animated;

        Frame[] channel(Object value, float fallback) throws JSONException {
            if (value == null || value == JSONObject.NULL) return empty;
            if (!(value instanceof JSONObject)) return new Frame[] {frame(0, value, fallback)};
            JSONObject times = (JSONObject) value;
            if (times.has("pre") || times.has("post") || times.has("vector"))
                return new Frame[] {frame(0, times, fallback)};
            TreeMap<Double, Frame> sorted = new TreeMap<>();
            for (Iterator<String> keys = times.keys(); keys.hasNext(); ) {
                String key = keys.next();
                double time;
                try {
                    time = Double.parseDouble(key);
                } catch (NumberFormatException e) {
                    throw new JSONException("Invalid preview key time " + key);
                }
                if (!Double.isFinite(time) || time < 0 || sorted.containsKey(time)) {
                    throw new JSONException("Invalid or duplicate preview key time " + key);
                }
                sorted.put(time, frame(time, times.get(key), fallback));
            }
            if (sorted.size() > 1 || (!sorted.isEmpty() && sorted.firstKey() > 0)) animated = true;
            return sorted.values().toArray(empty);
        }

        Frame frame(double time, Object data, float fallback) throws JSONException {
            if (!(data instanceof JSONObject)) {
                PreviewExpression.Value[] v = vector(data, fallback);
                return new Frame(time, v, v, false);
            }
            JSONObject frame = (JSONObject) data;
            Object pre = frame.opt("pre"), post = frame.opt("post");
            if (pre == null) pre = post == null ? frame.opt("vector") : post;
            PreviewExpression.Value[] before = vector(pre, fallback);
            PreviewExpression.Value[] after =
                    post == null || post == pre ? before : vector(post, fallback);
            return new Frame(
                    time,
                    before,
                    after,
                    "catmullrom".equalsIgnoreCase(frame.optString("lerp_mode")));
        }

        PreviewExpression.Value[] vector(Object input, float fallback) throws JSONException {
            if (!(input instanceof JSONArray)) {
                PreviewExpression.Value value = component(input, fallback);
                return new PreviewExpression.Value[] {value, value, value};
            }
            JSONArray xyz = (JSONArray) input;
            if (xyz.length() == 1) {
                PreviewExpression.Value value = component(xyz.get(0), fallback);
                return new PreviewExpression.Value[] {value, value, value};
            }
            if (xyz.length() != 3) throw new JSONException("Preview key vector needs 3 components");
            return new PreviewExpression.Value[] {
                component(xyz.get(0), fallback),
                component(xyz.get(1), fallback),
                component(xyz.get(2), fallback)
            };
        }

        PreviewExpression.Value component(Object value, float fallback) throws JSONException {
            if (value instanceof Number) {
                float n = ((Number) value).floatValue();
                if (Float.isFinite(n)) return (t, e) -> n;
            } else if (value instanceof String) {
                try {
                    String source = ((String) value).trim();
                    String constant = ConstantBoneAssignments.visual(source);
                    if (constant != null) {
                        float visual = Float.parseFloat(constant);
                        return (t, e) -> visual;
                    }
                    java.util.regex.Matcher assigned = assignedValue.matcher(source);
                    if (assigned.matches()) {
                        source = assigned.group(2);
                    } else if (source.endsWith(";"))
                        source = source.substring(0, source.length() - 1);
                    PreviewExpression.Value expression =
                            inputs == null
                                    ? PreviewExpression.compile(source, null, random)
                                    : inputs.compile(source);
                    String text = source.toLowerCase(java.util.Locale.ROOT);
                    if (text.contains(".anim_time")
                            || text.contains(".life_time")
                            || text.contains("math.random")) animated = true;
                    return (t, e) -> {
                        float n = (float) expression.at(t, e);
                        return Float.isFinite(n) ? n : fallback;
                    };
                } catch (IllegalArgumentException outsidePreview) {
                    unsupported++;
                    return (t, e) -> fallback;
                }
            }
            throw new JSONException("Expected finite numeric preview component");
        }
    }
}
