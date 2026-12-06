package org.ysm.bedrock;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 保存小人离屏幕边缘的距离与尺寸，把同一布局用于 HUD 文件和缓存修订号。 */
final class HudLayout {
    final int right, top, size;

    HudLayout(SharedPreferences prefs) {
        right = prefs.getInt("hud_right", 43);
        top = prefs.getInt("hud_top", 29);
        size = prefs.getInt("hud_size", 24);
    }

    String revision() {
        return "/hud/" + right + "/" + top + "/" + size;
    }

    void write(File stage) throws Exception {
        File file = new File(stage, "ui/hud_screen.json");
        JSONObject root = new JSONObject(ResourcePackStore.read(file));
        JSONArray controls = root.getJSONObject("root_panel").getJSONArray("controls");
        for (int i = 0; i < controls.length(); i++) {
            JSONObject actor = controls.getJSONObject(i).optJSONObject("ysm_player");
            if (actor == null) continue;
            actor.put("offset", new JSONArray().put(-right).put(top));
            actor.put("size", new JSONArray().put(Math.round(size * 21f / 24)).put(size));
            Files.write(file.toPath(), root.toString().getBytes(StandardCharsets.UTF_8));
            return;
        }
        throw new java.io.IOException("右上角人物控件缺失");
    }
}
