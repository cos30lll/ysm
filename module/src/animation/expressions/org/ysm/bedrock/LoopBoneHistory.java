package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在短循环剪辑跨越两帧边界时，保留作者脚本读取的上一次骨骼样本。 */
final class LoopBoneHistory {
    private static final String variable = "(?:variable|v)\\.([a-z_][a-z_0-9]*)";
    private static final Pattern sample =
            Pattern.compile(
                    variable
                            + "\\s*=\\s*(?:(?:variable|v)\\.ysm_previous_bone_\\d+|0(?:\\.0+)?)\\s*;");
    private static final Pattern delta =
            Pattern.compile(variable + "\\s*=\\s*" + variable + "\\s*-\\s*" + variable + "\\s*;");
    private static final Pattern copy =
            Pattern.compile(variable + "\\s*=\\s*" + variable + "\\s*;");

    static void bind(JSONObject description, JSONObject clips) throws JSONException {
        if (clips == null) return;
        Set<String> history = new LinkedHashSet<>();
        for (Iterator<String> ids = clips.keys(); ids.hasNext(); ) {
            String id = ids.next();
            JSONObject clip = clips.optJSONObject(id);
            if (clip != null && Boolean.TRUE.equals(clip.opt("loop"))) bind(id, clip, history);
        }
        if (history.isEmpty()) return;
        JSONObject scripts = description.getJSONObject("scripts");
        JSONArray existing = scripts.optJSONArray("initialize"), init = new JSONArray();
        for (String name : history) init.put(name + " = 0;");
        // An explicit player_init or saved author setting wins over the default.
        for (int i = 0; existing != null && i < existing.length(); i++) init.put(existing.get(i));
        scripts.put("initialize", init);
    }

    private static void bind(String id, JSONObject clip, Set<String> history) throws JSONException {
        double length = clip.optDouble("animation_length", 0);
        JSONObject timeline = clip.optJSONObject("timeline");
        if (timeline == null || timeline.length() != 2 || !(length > 0)) return;
        String head = null, tail = null;
        boolean outOfRange = false;
        for (Iterator<String> keys = timeline.keys(); keys.hasNext(); ) {
            String key = keys.next();
            double time;
            try {
                time = Double.parseDouble(key);
            } catch (NumberFormatException invalid) {
                return;
            }
            if (time == 0) head = key;
            else if (time >= length && Double.isFinite(time)) {
                tail = key;
                outOfRange = time > length;
            }
        }
        if (head == null || tail == null) return;
        JSONArray start = timeline.optJSONArray(head), end = timeline.optJSONArray(tail);
        if (start == null || end == null || end.length() == 0 || start.length() != 2 * end.length())
            return;

        // Match the data flow, independent of bone/variable names and either spelling of v.
        Set<String> samples = new LinkedHashSet<>(), outputs = new LinkedHashSet<>();
        Map<String, String> previousSamples = new HashMap<>();
        for (int i = 0; i < start.length(); i++) {
            String line = start.optString(i).trim().toLowerCase(Locale.ROOT);
            Matcher sample = LoopBoneHistory.sample.matcher(line),
                    delta = LoopBoneHistory.delta.matcher(line);
            if (sample.matches()) {
                if (!samples.add(sample.group(1))) return;
            } else if (delta.matches() && samples.contains(delta.group(2))) {
                if (!outputs.add(delta.group(1))
                        || previousSamples.put(delta.group(3), delta.group(2)) != null) return;
            } else return;
        }
        if (samples.size() != end.length()
                || !previousSamples.values().containsAll(samples)
                || !Collections.disjoint(samples, previousSamples.keySet())
                || !Collections.disjoint(outputs, previousSamples.keySet())
                || !Collections.disjoint(outputs, samples)) return;
        List<String> completed = new ArrayList<>();
        for (int i = 0; i < end.length(); i++) {
            Matcher copy =
                    LoopBoneHistory.copy.matcher(end.optString(i).trim().toLowerCase(Locale.ROOT));
            if (!copy.matches() || !copy.group(2).equals(previousSamples.remove(copy.group(1))))
                return;
            completed.add("variable." + copy.group(1));
        }
        if (!previousSamples.isEmpty()) return;
        String ready =
                "variable.ysm_loop_history_"
                        + UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8))
                                .toString()
                                .replace("-", "");
        // AnimationPlayer flushes any pending terminal copies before processing the next zero
        // event.
        // At an exact-length key Bedrock can also deliver the original copy. Clear the guard there.
        StringBuilder flush = new StringBuilder(ready).append(" ? { ");
        for (int i = 0; i < end.length(); i++) flush.append(end.getString(i)).append(' ');
        JSONArray next = new JSONArray().put(flush.append("};").toString());
        for (int i = 0; i < start.length(); i++) next.put(start.get(i));
        next.put(ready + " = 1;");
        timeline.put(head, next);
        if (outOfRange) timeline.remove(tail);
        else end.put(ready + " = 0;");
        history.add(ready);
        history.addAll(completed);
    }
}
