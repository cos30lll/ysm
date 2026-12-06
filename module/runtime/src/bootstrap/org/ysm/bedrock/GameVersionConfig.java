package org.ysm.bedrock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 根据 PackageManager 返回的完整版本号从模块 APK 选择配置；保留末段的前导零。 */
final class GameVersionConfig {
    static String read(ZipFile module, String version) throws IOException {
        if (version == null || !version.matches("[0-9]+(?:\\.[0-9]+)+")) {
            throw new IOException("无法识别 Minecraft 版本：" + version);
        }
        String path = "assets/config/" + version + ".cfg";
        ZipEntry entry = module.getEntry(path);
        if (entry == null) throw new IOException("没有适配 Minecraft " + version + "，缺少 " + path);
        try (InputStream input = module.getInputStream(entry)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private GameVersionConfig() {}
}
