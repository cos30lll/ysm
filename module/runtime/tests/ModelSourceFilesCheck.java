package org.ysm.bedrock;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 用最小模型源验证目录、归档与临时文件的生命周期，并核对重构前记录的资源包缓存身份。 */
public final class ModelSourceFilesCheck {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("ysm-author-source-");
        try {
            Path cache = Files.createDirectory(root.resolve("cache"));
            Path direct = Files.createDirectory(root.resolve("folder"));
            Files.write(
                    direct.resolve("ysm.json"), "{\"spec\":2}".getBytes(StandardCharsets.UTF_8));
            require(
                    ModelSourceFiles.withSource(
                            direct.toFile(),
                            cache.toFile(),
                            (source, label) ->
                                    label.equals("folder")
                                            && ModelSourceFiles.readJson(source, "ysm.json")
                                                            .getInt("spec")
                                                    == 2),
                    "无法从作者目录读取清单");
            Path archive = root.resolve("appearance.zip");
            writeZip(archive, "creator/model/ysm.json");
            require(
                    ModelSourceFiles.withSource(
                            archive.toFile(),
                            cache.toFile(),
                            (source, label) ->
                                    label.equals("appearance") && source.hasFile("ysm.json")),
                    "无法定位嵌套归档的模型根目录");
            writeZip(archive, "creator/arm.json", "creator/main.json");
            require(
                    ModelSourceFiles.withSource(
                            archive.toFile(),
                            cache.toFile(),
                            (source, label) ->
                                    source.hasFile("arm.json") && source.hasFile("main.json")),
                    "无法读取旧版模型");
            rejectArchive(archive, cache, "one/ysm.json", "two/ysm.json");
            rejectArchive(archive, cache, "../outside.json");
            try (java.util.stream.Stream<Path> entries = Files.list(cache)) {
                require(!entries.findAny().isPresent(), "临时解包目录未清理");
            }

            Map<String, byte[]> files = new LinkedHashMap<>();
            files.put("textures/demo.png", new byte[] {1, 2, 3});
            files.put("entity/demo.json", "{}".getBytes(StandardCharsets.UTF_8));
            File published = ModelPackCache.publish(cache.toFile(), "demo", files);
            require(
                    published.getName().equals("loose-e93b1c27-06e6-375e-bcfd-98eac8894c10"),
                    "既有缓存身份发生变化");
            require(new File(published, "manifest.json").isFile(), "缺少资源包清单");
            require(
                    published.equals(ModelPackCache.publish(cache.toFile(), "demo", files)),
                    "相同输入未复用缓存");
            files.put("textures/demo.png", new byte[] {3, 2, 1});
            require(
                    !published.equals(ModelPackCache.publish(cache.toFile(), "demo", files)),
                    "材质变化未生成新修订");
        } finally {
            DocumentFiles.remove(root.toFile());
        }
        System.out.println("作者源识别、暂存目录清理与既有缓存身份通过");
    }

    private static void writeZip(Path file, String... names) throws IOException {
        try (ZipOutputStream archive = new ZipOutputStream(Files.newOutputStream(file))) {
            for (String name : names) {
                archive.putNextEntry(new ZipEntry(name));
                archive.write("{}".getBytes(StandardCharsets.UTF_8));
                archive.closeEntry();
            }
        }
    }

    private static void rejectArchive(Path archive, Path cache, String... names) throws Exception {
        writeZip(archive, names);
        try {
            ModelSourceFiles.withSource(archive.toFile(), cache.toFile(), (source, label) -> label);
            throw new AssertionError("错误接受了归档 " + String.join(", ", names));
        } catch (IOException expected) {
            // 调用返回后再检查暂存目录，覆盖了解包阶段发生异常的路径。
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
