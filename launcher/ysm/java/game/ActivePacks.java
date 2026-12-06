package org.ysm.launcher.game;

import android.util.AtomicFile;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 原版模式启动前，从游戏全局注册表中移除 YSM 写入的两个资源包，保留玩家的其他资源与顺序。 */
public final class ActivePacks {
    private static final String playerPack = "c3b40051-905d-4582-991d-b8dfd791a3c8";
    private static final String bootstrapPack = "809de358-a1a6-4390-aebf-e2e23db12b71";

    private ActivePacks() {}

    public static void removeModelPacks(File base) throws IOException, JSONException {
        File path = new File(base, "games/com.mojang/minecraftpe/global_resource_packs.json");
        AtomicFile file = new AtomicFile(path);
        byte[] contents;
        try {
            contents = file.readFully();
        } catch (FileNotFoundException missing) {
            if (!path.exists()) return;
            throw missing;
        }
        JSONArray previous = new JSONArray(new String(contents, StandardCharsets.UTF_8));
        JSONArray kept = new JSONArray();
        for (int index = 0; index < previous.length(); index++) {
            JSONObject row = previous.optJSONObject(index);
            String packId = row == null ? "" : row.optString("pack_id");
            if (!playerPack.equals(packId) && !bootstrapPack.equals(packId)) kept.put(previous.get(index));
        }
        if (kept.length() == previous.length()) return;
        FileOutputStream output = file.startWrite();
        try {
            output.write(kept.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (IOException failure) {
            file.failWrite(output);
            throw failure;
        }
    }
}
