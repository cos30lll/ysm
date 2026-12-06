/* SPDX-License-Identifier: Apache-2.0
 * Port of YesSteveModel/YesSteveModel 3ec7068136f9a6a07d0eb227d69b20b8bcc00d85,
 * src/main/java/com/elfmcys/ysm/format/parser/LegacyManifestBuilder.java.
 * Android port: JSONObject replaces Gson/Forge POJOs. The portable file layout and
 * author fallback match the official loader. Only player assets feed the Bedrock renderer.
 */
package com.elfmcys.ysm.format.parser;

import com.elfmcys.ysm.format.vfs.Directory;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public final class LegacyManifestBuilder {
    private LegacyManifestBuilder() {}

    public static JSONObject build(Directory source, String displayName) throws Exception {
        if (!source.hasFile("main.json")) throw new FileNotFoundException("File main.json not found");
        if (!source.hasFile("arm.json")) throw new FileNotFoundException("File arm.json not found");
        JSONObject models = new JSONObject().put("main", "main.json").put("arm", "arm.json");
        JSONArray textures = new JSONArray();
        for (String name : source.listFiles(null)) {
            if (name.toLowerCase(Locale.ROOT).endsWith(".png") && !name.equals("arrow.png")) textures.put(name);
        }
        if (source.hasFile("arrow.png") != source.hasFile("arrow.json")) {
            throw new FileNotFoundException("Arrow assets require both arrow.json and arrow.png");
        }
        JSONObject animations = new JSONObject();
        if (source.hasFile("main.animation.json")) animations.put("main", "main.animation.json");
        JSONObject player = new JSONObject().put("model", models).put("texture", textures).put("animation", animations);
        byte[] infoBytes = source.getFile("info.json");
        JSONObject info = infoBytes == null ? new JSONObject() : new JSONObject(new String(infoBytes, StandardCharsets.UTF_8));
        JSONArray authors = new JSONArray(), originalAuthors = info.optJSONArray("authors");
        if (originalAuthors != null) {
            for (int i = 0; i < originalAuthors.length(); i++) {
                authors.put(new JSONObject().put("name", originalAuthors.getString(i)));
            }
        }
        JSONObject metadata = new JSONObject().put("name", info.optString("name", displayName))
                .put("tips", info.optString("tips")).put("authors", authors)
                .put("license", new JSONObject().put("type", info.optString("license", "All Rights Reserved")));
        return new JSONObject().put("spec", 2).put("metadata", metadata)
                .put("files", new JSONObject().put("player", player));
    }
}
