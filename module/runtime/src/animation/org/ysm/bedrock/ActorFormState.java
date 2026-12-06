package org.ysm.bedrock;

import android.app.Activity;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.UUID;

/** 识别作者时间轴中的体型提交事件，把当前本地玩家的表单值交给原生层保存。 */
final class ActorFormState {
    private static final String formVariableA = "variable.ysm_form_" + RoamingAnimationInputs.aId;
    private static final String formVariableB = "variable.ysm_form_" + RoamingAnimationInputs.bId;
    private static final String markerFileName = ".ysm-body-form";
    private static final String[] formKeys = {"a", "b", "a0", "a1", "b0", "b1", "arrow"};
    private static String selected = "", prefix = "";
    private static int generation, sequence;
    private static long[] activeKeys = {};
    private static SharedPreferences preferences;

    private static native void bind(long[] keys, int generation, int saved);

    private static String family(String id, String key) {
        return "ysm:body_" + id + "_" + key;
    }

    private static String query(String id, String key) {
        return "q.has_any_family('" + family(id, key) + "')";
    }

    private static String commit(String id, String slot, String variable, String original) {
        return "q.is_local_player && !q.is_in_ui ? {"
                + original
                + "v.ysm_form_saved="
                + variable
                + " ? "
                + query(id, slot + "1")
                + " : "
                + query(id, slot + "0")
                + ";};";
    }

    private static JSONObject read(File file) throws Exception {
        return new JSONObject(ResourcePackStore.read(file));
    }

    private static void write(File file, JSONObject value) throws Exception {
        Files.write(file.toPath(), value.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject scripts(JSONObject file) throws Exception {
        return file.getJSONObject("minecraft:client_entity")
                .getJSONObject("description")
                .getJSONObject("scripts");
    }

    static void prepare(File stage) throws Exception {
        File marker = new File(stage, markerFileName);
        Files.deleteIfExists(marker.toPath());
        File clipFile = new File(stage, "animations/ysm_player.animation.json");
        if (!clipFile.isFile()) return;
        String motion = ResourcePackStore.read(clipFile);
        if (!motion.contains("variable.ysm_body_commit_a")
                || !motion.contains("variable.ysm_body_commit_b")) return;
        JSONObject file = new JSONObject(motion), clips = file.getJSONObject("animations");
        JSONObject parallel = clips.optJSONObject("animation.ysm.player.parallel1");
        JSONObject bones = parallel == null ? null : parallel.optJSONObject("bones");
        if (bones == null
                || bones.optJSONObject("AllBody") == null
                || bones.optJSONObject("FOX") == null
                || !("1-" + formVariableA).equals(bones.getJSONObject("AllBody").optString("scale"))
                || !formVariableA.equals(bones.getJSONObject("FOX").optString("scale"))) return;
        String id =
                UUID.fromString(
                                read(new File(stage, "manifest.json"))
                                        .getJSONObject("header")
                                        .getString("uuid"))
                        .toString();
        String aKey =
                formVariableA
                        + "=1-"
                        + formVariableB
                        + "; variable.ysm_body_commit_a = 1-"
                        + formVariableB
                        + ";";
        String bKey =
                formVariableB
                        + "="
                        + formVariableA
                        + "; variable.ysm_body_commit_b = "
                        + formVariableA
                        + ";";
        String aCommit = commit(id, "a", formVariableA, aKey),
                bCommit = commit(id, "b", formVariableB, bKey);
        JSONArray keyframeScripts = new JSONArray();
        for (Iterator<String> names = clips.keys(); names.hasNext(); ) {
            String name = names.next();
            String prefix = "animation.ysm.player.extra_";
            if (!name.startsWith(prefix)) continue;
            String clipId = name.substring(prefix.length());
            if (!clipId.matches("[0-9]{1,8}")) continue;
            JSONObject time = clips.getJSONObject(name).optJSONObject("timeline");
            if (time == null) continue;
            String setA =
                    commit(
                            id,
                            "a",
                            formVariableA,
                            formVariableA
                                    + "=v.ysm_body_target; variable.ysm_body_commit_a="
                                    + formVariableA
                                    + ";");
            String setB =
                    commit(
                            id,
                            "b",
                            formVariableB,
                            formVariableB
                                    + "=v.ysm_body_target; variable.ysm_body_commit_b="
                                    + formVariableB
                                    + ";");
            String a = null, b = null;
            for (Iterator<String> keys = time.keys(); keys.hasNext(); ) {
                String tick = keys.next(), line = time.optString(tick);
                if (line.equals(aKey) || line.equals(aCommit) || line.equals(setA)) a = tick;
                if (line.equals(bKey) || line.equals(bCommit) || line.equals(setB)) b = tick;
            }
            if (a == null || b == null || !(Double.parseDouble(a) <= Double.parseDouble(b)))
                continue;
            time.put(a, setA);
            time.put(b, setB);
            String picked =
                    "q.is_local_player && !q.is_in_ui && !v.map_face_icon && (v.ysm_ui_pick??0)=="
                            + clipId
                            + " && !(v.ysm_ui_pending??0) && (v.ysm_ui_token??0)>0";
            // 开始时固定目标值。世界、小人、延迟帧或重复的时间轴求值都应提交同一个结果。
            keyframeScripts.put(
                    picked
                            + " && (v.ysm_body_token??0)!=v.ysm_ui_token?{v.ysm_body_target=1-"
                            + query(id, "b")
                            + ";v.ysm_body_token=v.ysm_ui_token;};");
            for (String slot : new String[] {"a", "b"}) {
                String tick = slot.equals("a") ? a : b;
                String field = slot.equals("a") ? formVariableA : formVariableB;
                String seen = "v.ysm_body_" + slot + "_token";
                keyframeScripts.put(
                        picked
                                + " && (v.ysm_ui_elapsed??0)>="
                                + tick
                                + " && ("
                                + seen
                                + "??0)!=v.ysm_ui_token?{"
                                + field
                                + "=v.ysm_body_target;v.ysm_form_saved="
                                + field
                                + "?"
                                + query(id, slot + "1")
                                + ":"
                                + query(id, slot + "0")
                                + ";"
                                + seen
                                + "=v.ysm_ui_token;};");
            }
        }
        if (keyframeScripts.length() == 0) return;
        File playerFile = new File(stage, "entity/player.entity.json");
        JSONObject player = read(playerFile);
        JSONArray pre = scripts(player).getJSONArray("pre_animation");
        for (int i = 0; i < pre.length(); i++) {
            String line = pre.getString(i);
            for (String key : new String[] {"a", "b"}) {
                String slot = key.equals("a") ? formVariableA : formVariableB;
                line =
                        line.replace(
                                slot + " = variable.ysm_act_form_value;",
                                slot
                                        + " = q.is_local_player && !q.is_in_ui ? "
                                        + query(id, key)
                                        + " : ("
                                        + slot
                                        + " ?? 0);");
            }
            pre.put(i, line);
        }
        for (int k = 0; k < keyframeScripts.length(); k++) {
            String sample = keyframeScripts.getString(k);
            boolean exists = false;
            for (int i = 0; i < pre.length(); i++)
                if (sample.equals(pre.optString(i))) {
                    exists = true;
                    break;
                }
            if (!exists) pre.put(sample);
        }
        File arrowFile = new File(stage, "entity/arrow.entity.json");
        JSONObject arrowClip = clips.optJSONObject("animation.ysm.arrow.parallel1");
        JSONObject arrowBones = arrowClip == null ? null : arrowClip.optJSONObject("bones");
        JSONObject board = arrowBones == null ? null : arrowBones.optJSONObject("Board");
        if (arrowFile.isFile()
                && board != null
                && ("!(" + RoamingAnimationInputs.arrowSlot + " ?? 0)")
                        .equals(board.optString("scale"))) {
            JSONObject arrow = read(arrowFile);
            JSONArray frame = scripts(arrow).getJSONArray("pre_animation");
            String assignment =
                    RoamingAnimationInputs.arrowSlot
                            + " = !q.is_in_ui && "
                            + query(id, "arrow")
                            + ";";
            boolean bound = false;
            for (int i = 0; i < frame.length(); i++)
                if (assignment.equals(frame.optString(i))) bound = true;
            if (!bound) frame.put(assignment);
            write(arrowFile, arrow);
        }
        write(clipFile, file);
        write(playerFile, player);
        Files.write(marker.toPath(), id.getBytes(StandardCharsets.UTF_8));
    }

    static synchronized void select(Activity game, File stage, String source) throws Exception {
        File marker = new File(stage, markerFileName);
        String id = source != null && marker.isFile() ? ResourcePackStore.read(marker) : "";
        String next = id.isEmpty() ? "" : source + "/" + id;
        if (next.equals(selected)) return;
        selected = next;
        prefix = source + "/";
        sequence = 0;
        generation++;
        preferences = game.getSharedPreferences("YsmBedrockForms", Activity.MODE_PRIVATE);
        long[] keys = new long[id.isEmpty() ? 0 : formKeys.length];
        for (int i = 0; i < keys.length; i++) {
            long hash = 0xcbf29ce484222325L;
            for (byte c : family(id, formKeys[i]).getBytes(StandardCharsets.US_ASCII))
                hash = (hash * 0x100000001b3L) ^ (c & 255);
            keys[i] = hash;
        }
        int initial = 0;
        if (!id.isEmpty()) {
            if (preferences.getFloat(prefix + RoamingAnimationInputs.A, 0) != 0) initial |= 1;
            if (preferences.getFloat(prefix + RoamingAnimationInputs.B, 0) != 0) initial |= 2;
        }
        activeKeys = keys;
        bind(keys, generation, initial);
    }

    static synchronized void clear(String source) {
        if (selected.isEmpty() || !prefix.equals(source + "/")) return;
        sequence = 0;
        bind(activeKeys, ++generation, 0);
        preferences
                .edit()
                .remove(prefix + RoamingAnimationInputs.A)
                .remove(prefix + RoamingAnimationInputs.B)
                .apply();
    }

    private static synchronized void save(int scope, int event, int bits) {
        if (scope != generation || event <= sequence || selected.isEmpty()) return;
        sequence = event;
        preferences
                .edit()
                .putFloat(prefix + RoamingAnimationInputs.A, bits & 1)
                .putFloat(prefix + RoamingAnimationInputs.B, (bits >> 1) & 1)
                .apply();
        android.util.Log.i(
                "YsmActorForms", "Saved author form A=" + (bits & 1) + " B=" + ((bits >> 1) & 1));
    }
}
