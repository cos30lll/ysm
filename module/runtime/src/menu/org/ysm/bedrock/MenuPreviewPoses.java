package org.ysm.bedrock;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 在工作线程采样作者动画姿势并缓存到模型目录。预览与导出复用这些姿势，最终像素由 GLES 绘制。 */
final class MenuPreviewPoses {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Set<String> pending = new HashSet<>();
    private static final LinkedHashMap<String, Bank> banks = new LinkedHashMap<>(8, .75f, true);
    private static final int sampleRate = 15;
    private static final int sampleSeconds = 2;

    private static native byte[] renderPng(byte[] directory, byte[] sampledPose);

    static byte[] exportPng(File root, ModelActions.Selection forms) throws Exception {
        File pose = File.createTempFile("portrait-", ".pose", root);
        try {
            try (Bank bank = new Bank(root, "@default", forms);
                    DataOutputStream out =
                    new DataOutputStream(
                            new BufferedOutputStream(Files.newOutputStream(pose.toPath())))) {
                bank.write(out, 0);
            }
            byte[] bytes =
                    renderPng(
                            root.getAbsolutePath().getBytes(StandardCharsets.UTF_8),
                            pose.getAbsolutePath().getBytes(StandardCharsets.UTF_8));
            if (bytes == null) throw new IOException("GLES 无法生成模型预览");
            return bytes;
        } finally {
            Files.deleteIfExists(pose.toPath());
        }
    }

    private static String fileKey(String value) {
        long hash = 0xcbf29ce484222325L;
        for (byte b : value.getBytes(StandardCharsets.UTF_8))
            hash = (hash ^ (b & 255)) * 0x100000001b3L;
        return Long.toHexString(hash);
    }

    static String formKey(ModelActions.Selection forms) {
        return forms == null || forms.forms.isEmpty() ? "" : fileKey(forms.revisionSuffix());
    }

    static void request(ModelVariant model, String argument) {
        File root = model.preview;
        ModelActions.Selection forms = model.previewForms;
        if (root == null) return;
        try {
            JSONObject spec = new JSONObject(argument);
            String clip = spec.getString("clip");
            int block = spec.getInt("block");
            if (block < 0 || block > 86400 || clip.length() > 512) return;
            String revision = formKey(forms);
            if (!revision.equals(spec.optString("poseForms"))) return;
            String digest = fileKey(model.family + "\n" + clip);
            File cache = new File(root, ".native-ui-v2");
            String prefix = digest + "-" + block + "-";
            File output = new File(cache, prefix + revision + ".pose");
            String key = output.getPath();
            synchronized (pending) {
                if (output.isFile() || !pending.add(key)) return;
            }
            worker.execute(
                    () -> {
                        File temp = null;
                        try {
                            Files.createDirectories(cache.toPath());
                            String bankKey = root.getAbsolutePath() + "\u0000" + digest + "-" + revision;
                            Bank bank = banks.get(bankKey);
                            if (bank == null) {
                                bank = new Bank(root, clip, forms);
                                banks.put(bankKey, bank);
                                if (banks.size() > 12)
                                    banks.remove(banks.keySet().iterator().next()).close();
                            }
                            temp = File.createTempFile("sample-", ".tmp", cache);
                            try (DataOutputStream out =
                                    new DataOutputStream(
                                            new BufferedOutputStream(
                                                    Files.newOutputStream(temp.toPath())))) {
                                bank.write(out, block);
                            }
                            Files.move(
                                    temp.toPath(),
                                    output.toPath(),
                                    StandardCopyOption.ATOMIC_MOVE,
                                    StandardCopyOption.REPLACE_EXISTING);
                            // 换装后旧块可以淘汰，长动画只保留首块及最近的采样。
                            String expired = digest + "-" + (block - 3) + "-";
                            File[] stale = cache.listFiles((dir, name) ->
                                    name.endsWith(".pose") && !name.equals(output.getName())
                                            && (name.startsWith(prefix) || (block >= 4 && name.startsWith(expired))));
                            if (stale != null)
                                for (File file : stale) Files.deleteIfExists(file.toPath());
                        } catch (Exception e) {
                            Log.w(Entry.logTag, "YSM preview pose " + clip, e);
                        } finally {
                            if (temp != null && temp.exists()) temp.delete();
                            synchronized (pending) {
                                pending.remove(key);
                            }
                        }
                    });
        } catch (Exception e) {
            Log.w(Entry.logTag, "Invalid preview request", e);
        }
    }

    private static final class Bank implements AutoCloseable {
        final Map<String, float[]> bones = new LinkedHashMap<>();
        final ArrayList<TexturePreviewAnimation> layers = new ArrayList<>();
        final PreviewWorldProps props;
        final PreviewBoneFunctions functions;
        final float[] sample = new float[9];

        Bank(File root, String clip, ModelActions.Selection forms) throws Exception {
            JSONArray skeleton =
                    new JSONObject(
                                    ResourcePackStore.read(
                                            new File(root, "models/entity/ysm_player.geo.json")))
                            .getJSONArray("minecraft:geometry")
                            .getJSONObject(0)
                            .getJSONArray("bones");
            Map<String, JSONObject> defs = new LinkedHashMap<>();
            for (int i = 0; i < skeleton.length(); i++) {
                JSONObject bone = skeleton.getJSONObject(i);
                String name = bone.getString("name");
                bones.put(name, new float[9]);
                defs.put(name, bone);
            }
            PreviewPresentation data = PreviewPresentation.read(root);
            File meta = new File(root, "YSM-model-metadata.json");
            JSONObject metadata = meta.isFile()
                    ? new JSONObject(ResourcePackStore.read(meta)) : new JSONObject();
            PreviewPoseInputs inputs =
                    new PreviewPoseInputs(
                            metadata,
                            forms == null ? Collections.emptyMap() : forms.forms);
            functions = PreviewBoneFunctions.read(root);
            inputs.bindFunctions(functions);
            String name = clip.equals("@default") ? data.defaultClip : clip;
            JSONObject track = data.animations.optJSONObject(name);
            JSONObject actions = metadata.optJSONObject("ysm_actions");
            JSONObject extras = actions == null ? null : actions.optJSONObject("clips");
            boolean wheel = track != null && extras != null && extras.has(name);
            if (track == null) track = data.animations.optJSONObject("idle");
            props = new PreviewWorldProps(defs, data.animations);
            props.select(track);
            for (int i = 0; i < 8; i++)
                add(data.animations.optJSONObject("pre_parallel" + i), inputs);
            add(wheel ? data.animations.optJSONObject("idle") : track, inputs);
            for (int i = 0; i < 8; i++) add(data.animations.optJSONObject("parallel" + i), inputs);
            if (wheel) {
                // Published clips omit this flag. Use the same wheel default as PoseTransitions.
                if (!track.has("override_previous_animation")) track.put("override_previous_animation", true);
                add(track, inputs);
            }
            if (functions != null) functions.start();
        }

        @Override
        public void close() {
            if (functions != null) functions.close();
        }

        void add(JSONObject track, PreviewPoseInputs inputs) throws Exception {
            if (track != null) layers.add(TexturePreviewAnimation.parse(track, inputs));
        }

        void write(DataOutputStream out, int block) throws Exception {
            out.writeInt(0x59535031);
            out.writeInt(bones.size());
            out.writeInt(sampleRate * sampleSeconds + 1);
            for (int frame = 0; frame <= sampleRate * sampleSeconds; frame++) {
                if (functions != null) functions.frame(block * sampleSeconds * sampleRate + frame, sampleRate);
                double t = sampleSeconds * (double) block + frame / (double) sampleRate;
                for (float[] pose : bones.values()) {
                    Arrays.fill(pose, 0, 6, 0);
                    Arrays.fill(pose, 6, 9, 1);
                }
                for (TexturePreviewAnimation layer : layers) layer.addToPose(t, bones, sample);
                props.apply(bones, t);
                for (float[] pose : bones.values()) {
                    int mask = 0;
                    for (int j = 0; j < 9; j++)
                        if (Float.isFinite(pose[j]) && pose[j] != (j < 6 ? 0 : 1)) mask |= 1 << j;
                    out.writeShort(mask);
                    for (int j = 0; j < 9; j++) if ((mask & (1 << j)) != 0) out.writeFloat(pose[j]);
                }
            }
        }
    }
}
