package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/** 按资源内容发布可共享的模型材质包。目录身份和文件迭代顺序属于既有缓存格式。 */
final class ModelPackCache {

    /** 路径、内容及标题共同确定缓存身份。只有完整写完清单后才发布暂存目录；并发发布者可以复用胜出者。 */
    static File publish(File cache, String title, Map<String, byte[]> files) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(title.getBytes(StandardCharsets.UTF_8));
        digest.update("1.16.200".getBytes(StandardCharsets.UTF_8));
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
            digest.update(MessageDigest.getInstance("SHA-256").digest(entry.getValue()));
        }
        UUID id = UUID.nameUUIDFromBytes(digest.digest());
        File output = new File(cache, "loose-" + id);
        File manifest = new File(output, "manifest.json");
        if (manifest.isFile()) return output;
        Files.createDirectories(cache.toPath());
        File staging = Files.createTempDirectory(cache.toPath(), "loose-part-").toFile();
        try {
            JSONArray version = new JSONArray().put(1).put(0).put(0);
            JSONObject header =
                    new JSONObject()
                            .put("name", title)
                            .put("description", "YSM player model")
                            .put("uuid", id.toString())
                            .put("version", version)
                            .put("min_engine_version", new JSONArray().put(1).put(16).put(200));
            JSONObject module =
                    new JSONObject()
                            .put("type", "resources")
                            .put("version", version)
                            .put(
                                    "uuid",
                                    UUID.nameUUIDFromBytes(
                                                    ("resources/" + id)
                                                            .getBytes(StandardCharsets.UTF_8))
                                            .toString());
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                File target = new File(staging, entry.getKey());
                Files.createDirectories(target.getParentFile().toPath());
                Files.write(target.toPath(), entry.getValue());
            }
            JSONObject metadata =
                    new JSONObject()
                            .put("format_version", 2)
                            .put("header", header)
                            .put("modules", new JSONArray().put(module));
            Files.write(
                    new File(staging, "manifest.json").toPath(),
                    metadata.toString().getBytes(StandardCharsets.UTF_8));
            if (!staging.renameTo(output) && !manifest.isFile())
                throw new IOException("Could not publish " + title);
            return output;
        } finally {
            DocumentFiles.remove(staging);
        }
    }
}
