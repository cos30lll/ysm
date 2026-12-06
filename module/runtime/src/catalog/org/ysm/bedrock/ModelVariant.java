package org.ysm.bedrock;

import android.app.*;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** 目录中的一个模型材质。内置模型从模块 APK 读取，导入模型指向私有目录。首次选用内置模型时按编译器版本和作者源 CRC 缓存结果。 */
final class ModelVariant {
    final String id, label, revision, asset, family, texture, author, sourceLabel, legacyId;
    final int variant;
    File preview;
    JSONObject display;
    ModelActions.Selection previewForms;
    final File file;

    ModelVariant(JSONObject row, File folder) throws Exception {
        texture = row.getString("texture");
        legacyId = row.getString("id");
        family = row.optString("family", folder == null ? legacyId : folder.getName());
        id = folder != null && family.startsWith("source-") ? family + "/" + texture : legacyId;
        variant = row.optInt("variant", 0);
        label = row.getString("name") + " · " + new File(texture).getName();
        sourceLabel = row.optString("sourceLabel", folder == null ? family : row.getString("name"));
        author = row.optString("author", "");
        revision = row.getString("revision");
        asset = row.optString("asset", "");
        file = folder == null ? null : new File(folder, row.getString("file"));
    }

    boolean matchesSavedId(String savedId) {
        return id.equals(savedId) || legacyId.equals(savedId);
    }

    @Override
    public String toString() {
        return label;
    }

    InputStream open() throws IOException {
        if (file != null) return new FileInputStream(file);
        ZipFile zip = new ZipFile(Entry.moduleFile());
        try {
            ZipEntry e = zip.getEntry(asset);
            if (e == null) throw new IOException("目录中缺少资源包 " + asset);
            return new FilterInputStream(zip.getInputStream(e)) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        zip.close();
                    }
                }
            };
        } catch (IOException failure) {
            zip.close();
            throw failure;
        }
    }

    File compiled(Activity game, String compiler) throws Exception {
        if (file != null) return file;
        try (ZipFile module = new ZipFile(Entry.moduleFile())) {
            ZipEntry source = module.getEntry(author);
            if (source == null) throw new IOException("模块缺少模型作者文件：" + family);
            File cache =
                    new File(
                            game.getFilesDir(),
                            "ysmModels/compiled/"
                                    + compiler
                                    + "/"
                                    + Long.toHexString(source.getCrc()));
            File completed = new File(cache, "variants");
            if (!completed.isFile()) {
                Files.createDirectories(cache.toPath());
                File archive = File.createTempFile("source-", ".zip", game.getCacheDir());
                try (InputStream in = module.getInputStream(source)) {
                    Files.copy(
                            in,
                            archive.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    File familyDir = GameModelImporter.convert(game, archive, cache);
                    File index = File.createTempFile("variants-", ".part", cache);
                    try {
                        Files.write(
                                index.toPath(),
                                familyDir.getName().getBytes(StandardCharsets.UTF_8));
                        if (!index.renameTo(completed) && !completed.isFile())
                            throw new IOException("无法保存模型材质索引");
                    } finally {
                        index.delete();
                    }
                } finally {
                    archive.delete();
                }
            }
            File path = new File(cache, ResourcePackStore.read(completed));
            File[] rows = path.listFiles((d, n) -> n.endsWith(".json"));
            if (rows != null)
                for (File item : rows) {
                    JSONObject row = new JSONObject(ResourcePackStore.read(item));
                    String image = new File(row.getString("texture")).getName();
                    int dot = image.lastIndexOf('.');
                    if (texture.equals(dot < 0 ? image : image.substring(0, dot)))
                        return new File(path, row.getString("file"));
                }
            throw new IOException("找不到选中的材质：" + texture);
        }
    }
}
