package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者音轨发布为基岩版动画声音资源，按内容复用音频文件并应用玩家设置的音量。 */
final class AuthorAudio {
    private static final String definitionsPath = "sounds/sound_definitions.json";
    private static final String playerPath = "entity/player.entity.json";
    private static final String animationsPath = "animations/ysm_player.animation.json";
    private static final String entryPrefix = "ysm.audio.";
    private static final Pattern trackPattern =
            Pattern.compile(
                    "^variable\\.ysm_audio_track = (-?[0-9]+); variable\\.ysm_audio_time = query\\.anim_time; (.+)$",
                    Pattern.DOTALL);

    private static JSONObject read(File pack, String name) throws Exception {
        return new JSONObject(
                new String(
                        Files.readAllBytes(new File(pack, name).toPath()), StandardCharsets.UTF_8));
    }

    private static void write(File pack, String name, JSONObject value) throws Exception {
        File path = new File(pack, name);
        Files.createDirectories(path.getParentFile().toPath());
        Files.write(path.toPath(), value.toString().getBytes(StandardCharsets.UTF_8));
    }

    static void restore(File pack) throws Exception {
        if (!new File(pack, "audio/tracks.json").isFile()) {
            restoreMotor(pack);
            return;
        }
        JSONObject tracks = read(pack, "audio/tracks.json"),
                player = read(pack, playerPath),
                motion = read(pack, animationsPath);
        JSONObject desc =
                player.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject sounds = desc.optJSONObject("sound_effects");
        if (sounds == null) {
            sounds = new JSONObject();
            desc.put("sound_effects", sounds);
        }
        JSONObject clips = motion.getJSONObject("animations"), definitions = new JSONObject();
        Map<String, JSONObject> byTrack = new HashMap<>();
        Map<String, String> clipNames = new HashMap<>();
        Map<String, JSONObject> clipSounds = new HashMap<>();
        HashSet<String> failedSounds = new HashSet<>();
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            String id = it.next();
            JSONObject clip = clips.getJSONObject(id);
            if (id.startsWith("animation.ysm.player.extra_")) {
                String key = id.substring("animation.ysm.player.extra_".length());
                byTrack.put(key, clip);
                clipNames.put(key, id);
            }
            Matcher track = trackPattern.matcher(clip.optString("anim_time_update"));
            if (track.matches()) {
                byTrack.put(track.group(1), clip);
                clipNames.put(track.group(1), id);
                clip.put("anim_time_update", track.group(2));
            }
        }
        for (Iterator<String> it = tracks.keys(); it.hasNext(); ) {
            String key = it.next();
            JSONObject clip = byTrack.get(key);
            if (clip == null) continue;
            JSONArray cues = tracks.getJSONObject(key).getJSONArray("cues");
            for (int i = 0; i < cues.length(); i++) {
                JSONArray cue = cues.getJSONArray(i);
                String sound = cue.getString(1);
                if (failedSounds.contains(sound)) continue;
                if (!publishSound(pack, sound, definitions)) {
                    failedSounds.add(sound);
                    continue;
                }
                String hash = sound.substring(entryPrefix.length());
                String alias = "ysm_audio_" + hash;
                sounds.put(alias, sound);
                String clipName = clipNames.get(key);
                JSONObject used = clipSounds.get(clipName);
                if (used == null) {
                    used = new JSONObject();
                    clipSounds.put(clipName, used);
                }
                used.put(alias, sound);
                JSONObject events = clip.optJSONObject("sound_effects");
                if (events == null) {
                    events = new JSONObject();
                    clip.put("sound_effects", events);
                }
                double time = cue.getDouble(0);
                String at = Double.toString(time);
                // 同一时刻的关键帧可以写成 0、0.0 或 0.00，比较时使用数值。
                for (Iterator<String> times = events.keys(); times.hasNext(); ) {
                    String original = times.next();
                    if (Double.parseDouble(original) == time) {
                        at = original;
                        break;
                    }
                }
                Object previous = events.opt(at);
                JSONObject value = new JSONObject().put("effect", alias);
                if (previous == null) events.put(at, value);
                else if (previous instanceof JSONArray) ((JSONArray) previous).put(value);
                else events.put(at, new JSONArray().put(previous).put(value));
            }
        }
        if (definitions.length() > 0) {
            write(pack, playerPath, player);
            write(pack, animationsPath, motion);
            write(pack, definitionsPath, definitions);
            File[] entities =
                    new File(pack, "entity")
                            .listFiles(
                                    (dir, name) ->
                                            name.endsWith(".entity.json")
                                                    && !name.equals("player.entity.json"));
            if (entities != null)
                for (File file : entities) {
                    String path = "entity/" + file.getName();
                    JSONObject entity = read(pack, path);
                    JSONObject client =
                            entity.getJSONObject("minecraft:client_entity")
                                    .getJSONObject("description");
                    JSONObject assignments = client.optJSONObject("animations");
                    if (assignments == null) continue;
                    boolean changed = false;
                    JSONObject aliases = client.optJSONObject("sound_effects");
                    if (aliases == null) aliases = new JSONObject();
                    for (Iterator<String> names = assignments.keys(); names.hasNext(); ) {
                        JSONObject used = clipSounds.get(assignments.optString(names.next()));
                        if (used == null) continue;
                        for (Iterator<String> ids = used.keys(); ids.hasNext(); ) {
                            String id = ids.next();
                            aliases.put(id, used.getString(id));
                        }
                        changed = true;
                    }
                    if (changed) {
                        client.put("sound_effects", aliases);
                        write(pack, path, entity);
                    }
                }
        }
        restoreMotor(pack);
    }

    static void restoreMotor(File pack) throws Exception {
        String metadata = "YSM-model-metadata.json";
        if (!new File(pack, metadata).isFile()) return;
        JSONObject motor = read(pack, metadata).optJSONObject("ysm_mount_motor");
        if (motor == null) return;
        String sound = motor.optString("event");
        JSONObject document =
                new File(pack, definitionsPath).isFile()
                        ? read(pack, definitionsPath)
                        : new JSONObject();
        JSONObject definitions = events(document);
        if (!definitions.has(sound) && publishSound(pack, sound, definitions))
            write(pack, definitionsPath, document);
    }

    private static boolean publishSound(File pack, String sound, JSONObject definitions)
            throws Exception {
        if (!sound.matches("ysm\\.audio\\.[0-9a-f]{64}")) return false;
        if (definitions.has(sound)) return true;
        String hash = sound.substring(entryPrefix.length());
        File raw = new File(pack, "audio/" + hash);
        if (!raw.isFile()) return false;
        String extension = extension(raw);
        if (extension == null) return false;
        String path = "sounds/ysm/" + hash;
        boolean opus = extension.equals(".opus");
        File output = new File(pack, path + (opus ? ".wav" : extension));
        Files.createDirectories(output.getParentFile().toPath());
        if (opus) {
            try {
                OpusDecoder.writeWave(raw, output);
            } catch (java.io.IOException | RuntimeException failure) {
                Files.deleteIfExists(output.toPath());
                android.util.Log.w("YsmBedrock", "作者 Opus 音轨无法转换 " + hash, failure);
                return false;
            }
        } else Files.copy(raw.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
        JSONObject sample = new JSONObject().put("name", path).put("volume", 1);
        definitions.put(
                sound,
                new JSONObject()
                        .put("category", "player")
                        .put("sounds", new JSONArray().put(sample)));
        return true;
    }

    private static String extension(File input) throws Exception {
        byte[] header = new byte[48];
        try (java.io.DataInputStream in =
                new java.io.DataInputStream(new java.io.FileInputStream(input))) {
            if (input.length() < header.length) return null;
            in.readFully(header);
        }
        String signature = new String(header, StandardCharsets.ISO_8859_1);
        if (signature.startsWith("OggS") && signature.contains("vorbis")) return ".ogg";
        if (signature.startsWith("OggS") && signature.contains("OpusHead")) return ".opus";
        if (signature.startsWith("RIFF") && signature.startsWith("WAVE", 8)) return ".wav";
        return null;
    }

    private static JSONObject events(JSONObject document) {
        JSONObject wrapped = document.optJSONObject("sound_definitions");
        return wrapped == null ? document : wrapped;
    }

    static void engineFormat(File root) throws Exception {
        if (!new File(root, definitionsPath).isFile()) return;
        JSONObject document = read(root, definitionsPath);
        if (!document.has("sound_definitions"))
            write(
                    root,
                    definitionsPath,
                    new JSONObject()
                            .put("format_version", "1.14.0")
                            .put("sound_definitions", document));
    }

    static void volume(File root, int percent) throws Exception {
        File file = new File(root, definitionsPath);
        if (!file.isFile()) return;
        JSONObject document = read(root, definitionsPath), defs = events(document);
        double gain = Math.max(0, Math.min(100, percent)) / 100.0;
        boolean changed = false;
        for (Iterator<String> it = defs.keys(); it.hasNext(); ) {
            String name = it.next();
            if (!name.startsWith(entryPrefix)) continue;
            JSONArray sounds = defs.getJSONObject(name).getJSONArray("sounds");
            for (int i = 0; i < sounds.length(); i++) {
                JSONObject sample = sounds.getJSONObject(i);
                if (sample.optDouble("volume", 1) != gain) {
                    sample.put("volume", gain);
                    changed = true;
                }
            }
        }
        if (changed) write(root, definitionsPath, document);
    }
}
