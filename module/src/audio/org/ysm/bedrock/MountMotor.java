package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 从载具动画的时间轴识别并绑定作者命名的引擎音控制函数。 */
final class MountMotor {
    static final String checked = "ysm_mount_motor_inspected", card = "ysm_mount_motor";
    static final String result = "variable.ysm_mount_motor_result";
    static final String speed = "variable.ysm_mount_motor_speed",
            rpm = "variable.ysm_mount_motor_input";
    static final String clock = "variable.ysm_mount_motor_clock";
    static final String wheel = "variable.ysm_mount_motor_wheel";
    // 以分词后的 UTF-8 文本识别两段已支持的作者函数，忽略注释和排版差异。
    private static final String motorScriptDigest = "t2Sk6D98zA57wB20OnJ8j/LJTNQFHSxJxx5WPPui9hI=";
    private static final String moveScriptDigest = "6JJdHCHJkWdLRY5A4JbOGF68B2AWVlipx0HawRJsLTA=";
    private static final Pattern call =
            Pattern.compile("\\b(?:fn|function)\\.motorsynth\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern tokenPattern = Pattern.compile("'[^']*'|[a-zA-Z_0-9]+|[^\\s]");
    private static final Pattern verticalRotation =
            Pattern.compile(
                    "(?i)^\\s*ysm\\.yya(\\s*\\*\\s*[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)\\s*)$");
    private final String path, event;
    private final Set<String> animations = new HashSet<>(),
            targets = new HashSet<>(),
            bound = new HashSet<>();
    private boolean allCalls = true;

    private MountMotor(String path, String event) {
        this.path = path;
        this.event = event;
    }

    private static String tokens(String value) {
        java.util.regex.Matcher tokenizer =
                tokenPattern.matcher(value.replace("\uFEFF", "").replaceAll("//[^\\r\\n]*", ""));
        StringBuilder result = new StringBuilder();
        while (tokenizer.find()) result.append(tokenizer.group()).append(' ');
        return result.toString().toLowerCase(Locale.ROOT);
    }

    private static String scriptDigest(String source) throws Exception {
        return BoneTransparencyUpgrade.digest(tokens(source).getBytes(StandardCharsets.UTF_8));
    }

    private static int issue(JSONObject card) throws Exception {
        JSONArray issues = card.optJSONArray("ysm_function_issues");
        for (int i = 0; issues != null && i < issues.length(); i++)
            if (issues.getString(i)
                    .split(" · ", 2)[0]
                    .toLowerCase(Locale.ROOT)
                    .endsWith("/motorsynth.molang")) return i;
        return -1;
    }

    static void groundRotation(Object track) throws Exception {
        if (!(track instanceof JSONArray)) return;
        JSONArray axes = (JSONArray) track;
        for (int i = 0; i < axes.length(); i++) {
            Object value = axes.opt(i);
            if (!(value instanceof String)) continue;
            java.util.regex.Matcher input = verticalRotation.matcher((String) value);
            if (input.matches()) axes.put(i, "0" + input.group(1));
        }
    }

    static MountMotor inspect(
            Directory root, JSONObject source, JSONObject card, Map<String, byte[]> files)
            throws Exception {
        int index = issue(card);
        if (index < 0) return null;
        card.put(checked, 2);
        String path = card.getJSONArray("ysm_function_issues").getString(index).split(" · ", 2)[0];
        if (!motorScriptDigest.equals(scriptDigest(text(root, path)))) return null;
        String move = path.substring(0, path.lastIndexOf('/') + 1) + "move@player_update.molang";
        if (!root.hasFile(move) || !moveScriptDigest.equals(scriptDigest(text(root, move))))
            return null;
        JSONObject vehicles = source.optJSONObject("vehicles");
        if (vehicles == null) return null;
        MountMotor motor =
                new MountMotor(
                        path,
                        ModelAudio.register(root, source, Collections.singleton("motor"), files)
                                .get("motor"));
        if (motor.event == null) return null;
        for (Iterator<String> it = vehicles.keys(); it.hasNext(); ) {
            String id = it.next(), animation = vehicles.getJSONObject(id).optString("animation");
            if (animation.isEmpty() || !root.hasFile(animation)) continue;
            JSONObject clips =
                    ModelSourceFiles.readJson(root, animation).optJSONObject("animations");
            if (!matches(clips)) continue;
            motor.animations.add(animation);
            motor.targets.add(id.contains(":") ? id : "minecraft:" + id);
        }
        if (motor.targets.isEmpty()) return null;
        motor.checkCalls(root, "");
        return motor;
    }

    private static String text(Directory root, String path) throws Exception {
        return new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8);
    }

    // Keep the function warning when another player's clip, event or script also calls this
    // function.
    private void checkCalls(Directory root, String folder) throws Exception {
        String prefix = folder.isEmpty() ? "" : folder + "/";
        for (String file : root.listFiles(folder)) {
            String entry = prefix + file;
            if (!file.endsWith(".json") && !file.endsWith(".molang")) continue;
            String script = text(root, entry).replaceAll("//[^\\r\\n]*", "");
            if (!call.matcher(script).find()) continue;
            if (!animations.contains(entry)) {
                allCalls = false;
                continue;
            }
            JSONObject copy = new JSONObject(script).getJSONObject("animations");
            copy.getJSONObject("has_ride").remove("timeline");
            if (call.matcher(copy.toString()).find()) allCalls = false;
        }
        for (String child : root.listDirectories(folder)) checkCalls(root, prefix + child);
    }

    private static boolean timeline(JSONObject clip, String first) throws Exception {
        if (clip == null || !clip.optBoolean("loop") || clip.optDouble("animation_length") != .0083)
            return false;
        JSONObject times = clip.optJSONObject("timeline");
        JSONArray lines = times == null ? null : times.optJSONArray("0.0");
        return times != null
                && times.length() == 1
                && lines != null
                && lines.length() == 2
                && tokens(lines.getString(0)).equals(tokens(first))
                && tokens(lines.getString(1)).equals(tokens("v.roaming.rocate = fn.move();"));
    }

    static boolean matches(JSONObject clips) throws Exception {
        return clips != null
                && timeline(clips.optJSONObject("has_ride"), "fn.motorSynth();")
                && timeline(clips.optJSONObject("not_ride"), "ysm.stop_sound('motor',1);");
    }

    boolean supports(EntityModels.Kind kind, String animation) {
        return targets.contains(kind.source) && animations.contains(animation);
    }

    void bind(EntityModels.Kind kind, JSONObject scripts) throws Exception {
        JSONArray pre = scripts.optJSONArray("pre_animation");
        if (pre == null) {
            pre = new JSONArray();
            scripts.put("pre_animation", pre);
        }
        JSONArray init = scripts.optJSONArray("initialize");
        if (init == null) {
            init = new JSONArray();
            scripts.put("initialize", init);
        }
        init.put("variable.rpm = 0;");
        pre.put(clock + " = query.life_time;")
                .put(speed + " = query.ground_speed;")
                .put(rpm + " = variable.rpm;")
                .put("variable.ysm_mount_motor_x = query.position(0);")
                .put("variable.ysm_mount_motor_z = query.position(2);")
                .put(wheel + " = 0;")
                .put(MountMotor.result + " = 0;");
        bound.add(kind.source);
    }

    void finish(JSONObject card, JSONObject scripts) throws Exception {
        if (bound.isEmpty()) return;
        scripts.getJSONArray("initialize").put("variable.ysm_mount_motor_enabled = 1;");
        card.put(
                MountMotor.card,
                new JSONObject()
                        .put("source", path)
                        .put("event", event)
                        .put("targets", new JSONArray(new java.util.TreeSet<>(bound))));
        if (allCalls && bound.equals(targets))
            card.getJSONArray("ysm_function_issues").remove(issue(card));
    }
}
