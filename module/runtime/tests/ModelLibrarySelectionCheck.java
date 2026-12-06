package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 用旧版松散材质和新版来源索引同时还原目录，覆盖重导入后的身份匹配顺序。 */
public final class ModelLibrarySelectionCheck {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("ysm-library-check-");
        try {
            Path oldFolder = Files.createDirectories(root.resolve("legacy"));
            writeRow(oldFolder, "old-blue", "blue.png", 0);
            Path source = Files.createDirectories(root.resolve("source-example"));
            Path current = Files.createDirectory(source.resolve("revision"));
            writeRow(current, "old-red", "red.png", 0);
            writeRow(current, "old-blue", "blue.png", 1);
            Files.write(
                    source.resolve("current"),
                    new JSONObject()
                            .put("family", "revision")
                            .put("label", "作者模型")
                            .put("variantIds", new JSONArray().put("old-blue"))
                            .toString()
                            .getBytes(StandardCharsets.UTF_8));

            List<ModelVariant> choices = ModelLibraryIndex.importedChoices(root.toFile());
            require(choices.size() == 2, "已被索引取代的旧材质重复出现");
            ModelVariant red = choices.get(0);
            ModelVariant blue = choices.get(1);
            require(blue.id.equals("source-example/blue.png"), "导入 ID 没有保留来源身份");
            require(ModelLibraryIndex.restore("old-blue", choices) == blue, "旧 ID 未能找到材质");
            require(ModelLibraryIndex.restore("removed", choices) == red, "已移除材质应回退到首项");
            require(ModelLibraryIndex.restore("", choices) == null, "保存的原版选择未生效");
            require(
                    ModelLibraryIndex.restore("old-blue", Collections.emptyList()) == null,
                    "空目录不应有选择");

            ModelVariant legacyBlue =
                    new ModelVariant(row("old-blue", "blue.png", 0), oldFolder.toFile());
            require(ModelLibraryIndex.replacementFor(legacyBlue, choices) == blue, "应优先匹配旧材质 ID");
            require(
                    ModelLibraryIndex.replacementFor(blue, Arrays.asList(red, blue)) == blue,
                    "同一材质优先于同族");
            require(
                    ModelLibraryIndex.replacementFor(blue, Collections.singletonList(red)) == red,
                    "同族回退失败");
            require(ModelLibraryIndex.replacementFor(null, choices) == null, "重导入后应保持原版");
        } finally {
            DocumentFiles.remove(root.toFile());
        }
        System.out.println("模型目录去重、旧选择恢复和重导入匹配通过");
    }

    private static JSONObject row(String id, String texture, int index) throws Exception {
        return new JSONObject()
                .put("id", id)
                .put("texture", texture)
                .put("variant", index)
                .put("name", "模型")
                .put("revision", "r1")
                .put("file", id + ".mcpack");
    }

    private static void writeRow(Path folder, String id, String texture, int index)
            throws Exception {
        Files.write(
                folder.resolve(id + ".json"),
                row(id, texture, index).toString().getBytes(StandardCharsets.UTF_8));
        Files.createFile(folder.resolve(id + ".mcpack"));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
