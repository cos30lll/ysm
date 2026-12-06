package org.ysm.bedrock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 用两个近似版本模拟安装包，覆盖前导零、精确选择及未知版本的启动行为。 */
public final class GameVersionConfigCheck {
    public static void main(String[] args) throws IOException {
        Path archive = Files.createTempFile("ysm-version-selection-", ".zip");
        try {
            try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive))) {
                add(output, "1.19.70.02");
                add(output, "1.19.70.2");
            }
            try (ZipFile module = new ZipFile(archive.toFile())) {
                for (String version : new String[]{"1.19.70.02", "1.19.70.2"}) {
                    if (!GameVersionConfig.read(module, version).equals("# 测试\nversion=" + version)) {
                        throw new AssertionError("匹配到其他版本：" + version);
                    }
                }
                for (String missing : new String[]{"1.19.70", "1.19.70.03", "../1.19.70.2", null}) {
                    try {
                        GameVersionConfig.read(module, missing);
                        throw new AssertionError("错误接受版本：" + missing);
                    } catch (IOException expected) {
                        // 启动应在进入 JNI 前结束。
                    }
                }
            }
        } finally {
            Files.delete(archive);
        }
        System.out.println("精确版本选择与未知版本拒绝通过");
    }

    private static void add(ZipOutputStream output, String version) throws IOException {
        output.putNextEntry(new ZipEntry("assets/config/" + version + ".cfg"));
        output.write(("# 测试\nversion=" + version).getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
