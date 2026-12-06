package org.ysm.bedrock;

import android.util.Log;
import java.io.File;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import org.json.JSONArray;
import org.json.JSONObject;

/** Samples the selected preview layers' author functions with a stationary player and a local clock. */
final class PreviewBoneFunctions implements AutoCloseable {
    private static final String prefix = "preview_motion_";
    private final JSONObject declaration;
    private final Set<String> available;
    private final Map<String, Integer> slots = new LinkedHashMap<>();
    private final ControllerSpringState springs = new ControllerSpringState();
    private float[] values;
    private Object programs;
    private Method sample;
    private int lastFrame = -1;

    static PreviewBoneFunctions read(File root) throws Exception {
        File file = new File(root, BoneFunctionSamples.file);
        if (!file.isFile()) return null;
        JSONObject declaration = new JSONObject(ResourcePackStore.read(file));
        JSONArray calls = declaration.optJSONArray("preview_motion");
        return calls == null ? null : new PreviewBoneFunctions(declaration, calls);
    }

    private PreviewBoneFunctions(JSONObject declaration, JSONArray calls) throws Exception {
        this.declaration = declaration;
        available = new HashSet<>(Arrays.asList(BoneFunctionSamples.strings(calls)));
    }

    String lower(String expression) {
        Matcher matches = BoneFunctionSamples.call.matcher(expression);
        StringBuffer result = new StringBuffer();
        while (matches.find()) {
            if (matches.group(1) == null) continue;
            String call = matches.group().toLowerCase(Locale.ROOT);
            if (available.contains(call)) {
                Integer slot = slots.get(call);
                if (slot == null) {
                    slot = slots.size();
                    slots.put(call, slot);
                }
                matches.appendReplacement(result, prefix + slot);
            }
        }
        return matches.appendTail(result).toString();
    }

    PreviewExpression.Value value(String name) {
        if (!name.startsWith(prefix)) return null;
        int slot = Integer.parseInt(name.substring(prefix.length()));
        return (t, e) -> values != null && slot >= 0 && slot < values.length ? values[slot] : 0;
    }

    void start() {
        if (slots.isEmpty()) return;
        try {
            Class<?> type = BoneFunctionSamples.runtime();
            sample = type.getMethod("sample", float.class, float.class, float[].class);
            BiFunction<String, float[], Float> sampleSpring =
                    (name, args) -> springs.sample(name, args[0], args[1], args[2], args[3]);
            programs = type.getConstructor(String[].class, String[].class, String[].class, BiFunction.class)
                    .newInstance(BoneFunctionSamples.strings(declaration.getJSONArray("names")),
                            BoneFunctionSamples.strings(declaration.getJSONArray("bodies")),
                            slots.keySet().toArray(new String[0]), sampleSpring);
            values = new float[slots.size()];
        } catch (Exception | LinkageError failure) {
            Log.w(Entry.logTag, "Could not compile catalog motion functions", failure);
        }
    }

    void frame(int frame, int rate) throws Exception {
        if (programs == null || frame == lastFrame) return;
        // Keep continuous playback uninterrupted. After a backward or distant seek, replay
        // a bounded, repeatable history for springs driven by the preview clock.
        if (lastFrame > frame || frame - lastFrame > 10 * rate) {
            int epoch = frame / (8 * rate) * (8 * rate);
            springs.reset();
            lastFrame = Math.max(0, epoch - 2 * rate) - 1;
        }
        while (lastFrame < frame) {
            if (lastFrame >= 0) springs.advance(1f / rate);
            lastFrame++;
            sample.invoke(programs, (float) lastFrame / rate, 20f, values);
        }
    }

    @Override
    public void close() {
        if (programs == null) return;
        try {
            ((AutoCloseable) programs).close();
        } catch (Exception failure) {
            Log.w(Entry.logTag, "Could not close catalog motion functions", failure);
        } finally {
            programs = null;
        }
    }
}
