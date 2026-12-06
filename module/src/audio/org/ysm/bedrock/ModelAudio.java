package org.ysm.bedrock;

import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 以内容标识保存作者音频，并在游戏触发相应关键帧时播放音效。 */
final class ModelAudio {
    private static final String prefix = "ysm.audio.";
    private static volatile Handler main;
    private static final Map<MediaPlayer, Float> players = new LinkedHashMap<>();
    private static final Map<String, MediaPlayer> named = new LinkedHashMap<>();
    private static volatile File selected;
    private static volatile int selectionTicket;
    private static JSONObject bowRelease;
    private static JSONArray useSounds;
    private static boolean continueBowUse;
    private static int volume = 100;
    private static final Map<Integer, AudioCueTrack> tracks = new LinkedHashMap<>();
    private static int currentAction;

    static void bind(
            Directory root,
            JSONObject source,
            JSONObject desc,
            JSONObject clips,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject references = desc.optJSONObject("sound_effects");
        if (references == null) references = new JSONObject();
        java.util.Set<String> cues = new java.util.LinkedHashSet<>();
        for (java.util.Iterator<String> it = clips.keys(); it.hasNext(); ) {
            JSONObject events = clips.getJSONObject(it.next()).optJSONObject("sound_effects");
            if (events == null) continue;
            for (java.util.Iterator<String> times = events.keys(); times.hasNext(); ) {
                Object raw = events.get(times.next());
                JSONArray group =
                        raw instanceof JSONArray ? (JSONArray) raw : new JSONArray().put(raw);
                for (int i = 0; i < group.length(); ++i) {
                    JSONObject item = group.optJSONObject(i);
                    if (item != null && !item.optString("effect").isEmpty())
                        cues.add(item.optString("effect"));
                }
            }
        }
        if (cues.isEmpty()) return;
        Map<String, String> local = register(root, source, cues, files);
        for (String cue : cues) {
            if (local.containsKey(cue)) references.put(cue, local.get(cue));
            else if (cue.startsWith("minecraft:") && !references.has(cue))
                references.put(cue, cue.substring(10));
        }
        desc.put("sound_effects", references);
        JSONObject clocks = new JSONObject();
        int index = 0;
        for (java.util.Iterator<String> it = clips.keys(); it.hasNext(); ) {
            String name = it.next();
            JSONObject clip = clips.getJSONObject(name),
                    events = clip.optJSONObject("sound_effects");
            if (events == null) continue;
            JSONArray timeline = new JSONArray();
            JSONObject hostEvents = new JSONObject();
            double end = clip.optDouble("animation_length", 0);
            for (java.util.Iterator<String> times = events.keys(); times.hasNext(); ) {
                String key = times.next();
                double at = Double.parseDouble(key);
                if (!Double.isFinite(at) || at < 0) throw new IOException("无效的音效时间 " + key);
                end = Math.max(end, at);
                Object raw = events.get(key);
                JSONArray group =
                        raw instanceof JSONArray ? (JSONArray) raw : new JSONArray().put(raw);
                JSONArray retained = new JSONArray();
                for (int i = 0; i < group.length(); i++) {
                    JSONObject item = group.optJSONObject(i);
                    String sound = item == null ? null : local.get(item.optString("effect"));
                    if (sound == null) retained.put(group.get(i));
                    else {
                        JSONArray cue = new JSONArray().put(at).put(sound);
                        if (item.has("ysm_play_once_id"))
                            cue.put(item.getString("ysm_play_once_id"));
                        timeline.put(cue);
                    }
                }
                if (retained.length() > 0)
                    hostEvents.put(key, raw instanceof JSONArray ? retained : retained.get(0));
            }
            if (timeline.length() == 0) continue;
            if (hostEvents.length() == 0) clip.remove("sound_effects");
            else clip.put("sound_effects", hostEvents);
            String actionPrefix = "animation.ysm.player.extra_";
            int track;
            if (name.startsWith(actionPrefix)
                    && name.substring(actionPrefix.length()).matches("[0-9]+")) {
                track = Integer.parseInt(name.substring(actionPrefix.length()));
            } else {
                track = -(++index);
                String update =
                        clip.optString("anim_time_update", "query.anim_time + query.delta_time")
                                .trim();
                String script = update.contains(";") ? update : "return " + update + ";";
                clip.put(
                        "anim_time_update",
                        "variable.ysm_audio_track = "
                                + track
                                + "; variable.ysm_audio_time = query.anim_time; "
                                + script);
            }
            clocks.put(
                    Integer.toString(track),
                    new JSONObject()
                            .put("cues", timeline)
                            .put("period", clip.optBoolean("loop") ? end : 0));
        }
        if (clocks.length() > 0) {
            desc.getJSONObject("scripts")
                    .getJSONArray("pre_animation")
                    .put("variable.ysm_audio_ready = 1;");
            files.put(
                    "audio/tracks.json",
                    clocks.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    static Map<String, String> register(
            Directory root,
            JSONObject source,
            java.util.Set<String> cues,
            Map<String, byte[]> files)
            throws Exception {
        String path = source.optString("sound_path", "");
        if (path.isEmpty()) path = source.getJSONObject("player").optString("sound_path", "sounds");
        if (path.isEmpty()) path = "sounds";
        Map<String, String> local = new LinkedHashMap<>();
        collect(root, path, "", cues, local, files);
        return local;
    }

    private static void collect(
            Directory root,
            String folder,
            String relative,
            java.util.Set<String> cues,
            Map<String, String> local,
            Map<String, byte[]> files)
            throws Exception {
        for (String file : root.listFiles(folder)) {
            int extension = file.lastIndexOf('.');
            String stem = relative + (extension > 0 ? file.substring(0, extension) : file);
            if (!cues.contains(stem)) continue;
            byte[] data = root.getFile(folder + "/" + file);
            if (data == null || data.length == 0) throw new IOException("无法读取音频 " + stem);
            StringBuilder digest = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
                digest.append(String.format(Locale.ROOT, "%02x", b & 255));
            if (local.put(stem, prefix + digest) != null) throw new IOException("重复的音频名称 " + stem);
            files.put("audio/" + digest, data);
        }
        for (String child : root.listDirectories(folder))
            collect(root, folder + "/" + child, relative + child + "/", cues, local, files);
    }

    static synchronized void select(File model, SharedPreferences settings, int ticket) {
        silence();
        selected = model;
        selectionTicket = ticket;
        bowRelease = null;
        continueBowUse = false;
        useSounds = null;
        File useFile = new File(model, CodedUseAnimation.audio);
        if (useFile.isFile())
            try {
                useSounds = PreParallelAnimations.read(useFile).getJSONArray("events");
            } catch (Exception error) {
                Log.w(Entry.logTag, "Could not read use-controller sounds", error);
            }
        File releaseFile = new File(model, BowReleaseSound.file);
        if (releaseFile.isFile())
            try {
                bowRelease = PreParallelAnimations.read(releaseFile);
            } catch (Exception error) {
                Log.w(Entry.logTag, "Could not read bow release cue", error);
            }
        if (main == null) main = new Handler(Looper.getMainLooper());
        volume = settings.getInt("sound_volume", 100);
        tracks.clear();
        currentAction = 0;
        File file = new File(model, "audio/tracks.json");
        if (file.isFile())
            try {
                JSONObject data =
                        new JSONObject(
                                new String(
                                        java.nio.file.Files.readAllBytes(file.toPath()),
                                        java.nio.charset.StandardCharsets.UTF_8));
                for (java.util.Iterator<String> it = data.keys(); it.hasNext(); ) {
                    String key = it.next();
                    tracks.put(Integer.valueOf(key), new AudioCueTrack(data.getJSONObject(key)));
                }
            } catch (Exception error) {
                Log.w(Entry.logTag, "Could not read model sound cues", error);
            }
    }

    static synchronized void deselect(int ticket) {
        selectionTicket = ticket;
        selected = null;
        tracks.clear();
        silence();
    }

    // The local player and their current mount submit clocks on their animation thread.

    static void volume(int percent) {
        volume = Math.max(0, Math.min(100, percent));
        for (Map.Entry<MediaPlayer, Float> entry : players.entrySet()) {
            float level = entry.getValue() * volume / 100f;
            entry.getKey().setVolume(level, level);
        }
    }

    static void silence() {
        for (MediaPlayer player : new ArrayList<>(players.keySet())) release(player);
    }

    private static String instanceKey(String key, boolean global) {
        return (global ? "global:" : "actor:") + key;
    }

    static void start(String event, String key, int mode, float level, float pitch) {
        if (key.isEmpty() || mode < 0 || mode > 7) return;
        play(
                event,
                instanceKey(key, (mode & 2) != 0),
                (mode & 1) != 0,
                (mode & 4) != 0,
                level,
                pitch);
    }

    static void stop(String key, boolean global) {
        Handler queue = main;
        int ticket = selectionTicket;
        if (queue != null)
            queue.post(
                    () -> {
                        if (ticket != selectionTicket) return;
                        MediaPlayer player = named.get(instanceKey(key, global));
                        if (player != null) release(player);
                    });
    }

    private static void play(
            String event, String key, boolean force, boolean loop, float level, float pitch) {
        // JNI produces an ASCII content hash. The game and activity share this main looper.
        if (!event.startsWith(prefix) || event.length() != prefix.length() + 64) return;
        String id = event.substring(prefix.length());
        if (!id.matches("[0-9a-f]{64}")) return;
        Handler queue = main;
        File sourceModel = selected;
        int ticket = selectionTicket;
        if (queue == null) return;
        queue.post(
                () -> {
                    if (sourceModel == null
                            || ticket != selectionTicket
                            || !sourceModel.equals(selected)
                            || volume == 0) return;
                    File source = new File(sourceModel, "audio/" + id);
                    if (!source.isFile()) return;
                    MediaPlayer previous = key.isEmpty() ? null : named.get(key);
                    if (previous != null) {
                        if (!force) return;
                        release(previous);
                    }
                    MediaPlayer player = new MediaPlayer();
                    try {
                        float gain = Float.isFinite(level) ? Math.max(0, Math.min(1, level)) : 1;
                        players.put(player, gain);
                        if (!key.isEmpty()) named.put(key, player);
                        player.setAudioAttributes(
                                new AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_GAME)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                        .build());
                        player.setDataSource(source.getAbsolutePath());
                        player.setOnErrorListener(
                                (p, w, e) -> {
                                    Log.w(Entry.logTag, "YSM audio decoder error " + w + "/" + e);
                                    release(p);
                                    return true;
                                });
                        player.setOnCompletionListener(ModelAudio::release);
                        player.setOnPreparedListener(
                                p -> {
                                    if (!players.containsKey(p)) return;
                                    try {
                                        float v = gain * volume / 100f;
                                        p.setVolume(v, v);
                                        if (Float.isFinite(pitch) && pitch > 0 && pitch != 1)
                                            p.setPlaybackParams(
                                                    p.getPlaybackParams()
                                                            .setPitch(
                                                                    Math.max(
                                                                            .5f,
                                                                            Math.min(2, pitch))));
                                        p.setLooping(loop);
                                        p.start();
                                        Log.i(Entry.logTag, "YSM audio keyframe " + id);
                                    } catch (RuntimeException error) {
                                        release(p);
                                        Log.w(Entry.logTag, "YSM audio playback failed", error);
                                    }
                                });
                        player.prepareAsync();
                    } catch (IOException | RuntimeException error) {
                        release(player);
                        Log.w(Entry.logTag, "YSM audio could not open", error);
                    }
                });
    }

    private static void release(MediaPlayer player) {
        named.values().remove(player);
        if (players.remove(player) != null) player.release();
    }
}
