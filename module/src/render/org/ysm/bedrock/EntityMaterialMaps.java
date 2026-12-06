package org.ysm.bedrock;

import android.util.Log;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONObject;

import java.util.Map;

/** 为已绑定的载具和投射物保留作者材质通道预览，以游戏实体标识作为目录键。 */
final class EntityMaterialMaps {
    static final String card = "ysm_entity_material_maps";
    static final String[] channels = {"normal", "specular"};

    static String path(EntityModels.Kind kind, String channel) {
        return "presentation/material/" + kind.host + "/" + channel + ".png";
    }

    static void retain(
            Directory root,
            EntityModels.Kind kind,
            JSONObject texture,
            JSONObject metadata,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject inspected = metadata.optJSONObject(EntityMaterialMaps.card);
        if (inspected == null) {
            inspected = new JSONObject();
            metadata.put(EntityMaterialMaps.card, inspected);
        }
        JSONObject sources = new JSONObject();
        for (String channel : EntityMaterialMaps.channels) {
            String source = texture == null ? "" : texture.optString(channel);
            if (source.isEmpty()) continue;
            try {
                files.put(path(kind, channel), ModelSourceFiles.readPng(root, source));
                sources.put(channel, source);
            } catch (Exception error) {
                Log.w(
                        Entry.logTag,
                        "Could not read " + kind.source + " " + channel + " texture " + source,
                        error);
            }
        }
        // An empty entry records an inspected entity with no usable auxiliary images.
        inspected.put(kind.host, sources);
    }
}
