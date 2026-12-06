package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者命中事件与实体朝向、最近发布的模型空间枢轴对应。 */
final class ShieldParticleTrack {
    private static final String variable = "(?:v|variable)\\s*\\.\\s*([a-z_][a-z0-9_]*)";
    private static final String pivotPrefix =
            variable + "\\s*=\\s*ysm\\s*\\.\\s*bone_pivot_abs\\s*\\(";
    private static final Pattern pivot =
            Pattern.compile(
                    pivotPrefix + "\\s*'([^'\\r\\n]+)'\\s*\\)\\s*;", Pattern.CASE_INSENSITIVE);
    private static final Pattern effectStart =
            Pattern.compile(
                    "(?:" + pivotPrefix + "|ysm\\s*\\.\\s*particle\\s*\\()",
                    Pattern.CASE_INSENSITIVE);
    private static final String comma = "\\s*,\\s*";
    private static final String axis = variable + "\\s*\\.\\s*";
    private static final String particle = "(?i:ysm\\s*\\.\\s*particle)\\s*\\(\\s*";
    private static final String end = "\\s*\\)\\s*;";
    private static final Pattern lavaBurst =
            Pattern.compile(
                    particle
                            + String.join(
                                    comma,
                                    "'minecraft:lava'",
                                    "0",
                                    "1\\.5",
                                    "0\\.5",
                                    "0",
                                    "0",
                                    "0",
                                    "1",
                                    "10",
                                    "100")
                            + end);
    private static final Pattern leaf =
            Pattern.compile(
                    particle
                            + String.join(
                                    comma,
                                    "'minecraft:cherry_leaves'",
                                    "(?i:" + axis + "x)\\s*/\\s*24",
                                    "(?i:" + axis + "y)\\s*/\\s*24",
                                    "(?i:" + axis + "z)\\s*/\\s*-\\s*24",
                                    "0",
                                    "0",
                                    "0",
                                    "3",
                                    "1",
                                    "100")
                            + end);

    private static final class Cue {
        final double seconds;
        final String bone; // Lava uses the fixed entity-relative offset.

        Cue(double seconds, String bone) {
            this.seconds = seconds;
            this.bone = bone;
        }
    }

    private final List<Cue> cues;

    private ShieldParticleTrack(List<Cue> cues) {
        this.cues = cues;
    }

    static ShieldParticleTrack readIfSupported(JSONObject clip, String state) {
        try {
            return read(clip, state);
        } catch (IllegalArgumentException | JSONException unknown) {
            return null;
        }
    }

    static boolean effectInstruction(String line, String state) {
        Matcher effect = effectStart.matcher(line.trim());
        return effect.lookingAt() && !state.equalsIgnoreCase(effect.group(1));
    }

    private static ShieldParticleTrack read(JSONObject clip, String state) throws JSONException {
        List<Cue> cues = new ArrayList<>();
        JSONObject timeline = clip.optJSONObject("timeline");
        if (timeline == null) return new ShieldParticleTrack(cues);
        for (Iterator<String> it = timeline.keys(); it.hasNext(); ) {
            String key = it.next();
            double time = Double.parseDouble(key);
            if (!Double.isFinite(time) || time < 0)
                throw new IllegalArgumentException("Invalid shield cue time " + key);
            Object raw = timeline.get(key);
            JSONArray lines = raw instanceof JSONArray ? (JSONArray) raw : new JSONArray().put(raw);
            Map<String, String> written = new HashMap<>();
            for (int i = 0; i < lines.length(); i++) {
                String source = lines.getString(i).trim();
                Matcher write = ShieldParticleTrack.pivot.matcher(source);
                if (write.matches() && !state.equalsIgnoreCase(write.group(1))) {
                    written.put(write.group(1).toLowerCase(Locale.ROOT), write.group(2));
                    continue;
                }
                if (lavaBurst.matcher(source).matches()) {
                    cues.add(new Cue(time, null));
                    continue;
                }
                Matcher leaf = ShieldParticleTrack.leaf.matcher(source);
                if (leaf.matches()) {
                    String bone = written.get(leaf.group(1).toLowerCase(Locale.ROOT));
                    if (bone != null
                            && bone.equals(written.get(leaf.group(2).toLowerCase(Locale.ROOT)))
                            && bone.equals(written.get(leaf.group(3).toLowerCase(Locale.ROOT)))) {
                        cues.add(new Cue(time, bone));
                        continue;
                    }
                }
                if (ShieldUsePattern.advance(source, state) < 0)
                    throw new IllegalArgumentException("Unrecognized shield instruction " + source);
            }
        }
        // List.sort is stable, preserving authored order within the same keyframe.
        cues.sort(Comparator.comparingDouble(c -> c.seconds));
        return new ShieldParticleTrack(cues);
    }
}
