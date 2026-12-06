package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.Map;

/** 读取作者的预览姿势、背景和显示参数，生成目录及导出预览所需资源。 */
final class PreviewPresentation {
    private static final String file = "presentation/animations.json";
    final JSONObject animations;
    final String defaultClip;
    final boolean fixedRotation;

    private PreviewPresentation(JSONObject animations, String defaultClip, boolean fixedRotation) {
        this.animations = animations;
        this.defaultClip = defaultClip;
        this.fixedRotation = fixedRotation;
    }

    static void bind(
            Directory root,
            JSONObject properties,
            JSONObject source,
            JSONObject extra,
            JSONObject converted,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject clips = new JSONObject();
        append(clips, source);
        append(clips, extra);
        String prefix = "animation.ysm.player.";
        for (Iterator<String> it = converted.keys(); it.hasNext(); ) {
            String id = it.next();
            if (id.startsWith(prefix + "fp_")) {
                String name = id.substring(prefix.length());
                if (!clips.has(name)) clips.put(name, converted.get(id));
            }
        }
        JSONObject data = new JSONObject().put("animations", clips);
        if (properties != null) {
            data.put("default", properties.optString("preview_animation", "idle"));
            data.put("fixed_rotation", properties.optBoolean("disable_preview_rotation"));
            data.put("gui_no_lighting", properties.optBoolean("gui_no_lighting"));
            for (String layer : new String[] {"background", "foreground"}) {
                String image = properties.optString("gui_" + layer);
                if (!image.isEmpty() && root.hasFile(image))
                    files.put("presentation/" + layer, root.getFile(image));
            }
        }
        files.put(PreviewPresentation.file, data.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void append(JSONObject clips, JSONObject source) throws JSONException {
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
            String name = it.next();
            JSONObject clip = source.optJSONObject(name);
            if (!name.startsWith("——") && clip != null && !clips.has(name)) clips.put(name, clip);
        }
    }

    static PreviewPresentation read(File model) throws Exception {
        File path = new File(model, PreviewPresentation.file);
        if (path.isFile()) {
            JSONObject data = json(path);
            return new PreviewPresentation(
                    data.getJSONObject("animations"),
                    data.optString("default", "idle"),
                    data.optBoolean("fixed_rotation"));
        }
        // Imports made before the preview metadata was added still have their Bedrock clips.
        JSONObject converted =
                json(new File(model, "animations/ysm_player.animation.json"))
                        .getJSONObject("animations");
        JSONObject clips = new JSONObject();
        JSONObject actions = null;
        File meta = new File(model, "YSM-model-metadata.json");
        if (meta.isFile()) {
            JSONObject info = json(meta).optJSONObject("ysm_actions");
            if (info != null) actions = info.optJSONObject("clips");
        }
        for (Iterator<String> it = converted.keys(); it.hasNext(); ) {
            String id = it.next();
            String name =
                    id.startsWith("animation.ysm.player.")
                            ? id.substring("animation.ysm.player.".length())
                            : id;
            if (name.startsWith("extra_") && actions != null) {
                for (Iterator<String> keys = actions.keys(); keys.hasNext(); ) {
                    String key = keys.next();
                    if (name.equals("extra_" + actions.optInt(key))) {
                        name = key;
                        break;
                    }
                }
            }
            clips.put(name, converted.get(id));
        }
        return new PreviewPresentation(clips, "idle", false);
    }

    private static JSONObject json(File file) throws Exception {
        return new JSONObject(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }
}
