package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 在工作线程把完整作者目录导出为 YSGP v1 或源 ZIP，保留供再次编辑的资源。 */
final class AuthorModelExport {
    private static final int maxEntries = 4096;
    private static final long maxTotal = 128L * 1024 * 1024;
    private static final SecureRandom random = new SecureRandom();

    enum Format {
        YSM(".ysm", "application/octet-stream"),
        ZIP(".zip", "application/zip");
        final String extension, mime;

        Format(String extension, String mime) {
            this.extension = extension;
            this.mime = mime;
        }
    }

    static File export(File authorDirectory, File outputDirectory, Format format) throws Exception {
        Path folder = authorDirectory.toPath().toRealPath();
        if (!Files.isDirectory(folder)) throw new IOException("请选择作者原始目录");
        Path output = outputDirectory.getCanonicalFile().toPath();
        if (output.startsWith(folder)) throw new IOException("导出目录须在原始模型目录外");
        Files.createDirectories(output);
        String base = folder.getFileName().toString();
        String unique = UUID.randomUUID().toString();
        Path destination = output.resolve(base + "-" + unique.substring(0, 8) + format.extension);
        Path temp = Files.createTempFile(output, ".ysm-author-", ".part");
        try (Directory source = new Directory(folder)) {
            validatePlayer(source);
            List<String> entries = new ArrayList<>();
            collect(source, "", 0, entries);
            Collections.sort(entries);
            if (format == Format.ZIP) writeZip(source, entries, temp);
            else writeYsm(source, entries, temp);
            try {
                Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, destination);
            }
            return destination.toFile();
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void writeYsm(Directory source, List<String> entries, Path temp)
            throws Exception {
        MessageDigest original = MessageDigest.getInstance("SHA-256");
        try (RandomAccessFile archive = new RandomAccessFile(temp.toFile(), "rw")) {
            archive.write(new byte[] {'Y', 'S', 'G', 'P', 0, 0, 0, 1});
            archive.write(new byte[16]);
            MessageDigest check = MessageDigest.getInstance("MD5");
            long total = 0;
            for (String entry : entries) {
                byte[] raw = source.getFile(entry);
                if (raw == null || (total += raw.length) > maxTotal)
                    throw new IOException("模型已变更或超过大小限制");
                byte[] name = entry.getBytes(StandardCharsets.UTF_8);
                byte[] nameLength = ByteBuffer.allocate(4).putInt(name.length).array();
                original.update(nameLength);
                original.update(name);
                original.update(ByteBuffer.allocate(8).putLong(raw.length).array());
                original.update(raw);
                byte[] key = new byte[16], iv = new byte[16];
                random.nextBytes(key);
                random.nextBytes(iv);
                Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
                aes.init(
                        Cipher.ENCRYPT_MODE,
                        new SecretKeySpec(key, "AES"),
                        new IvParameterSpec(iv));
                ByteArrayOutputStream compressed = new ByteArrayOutputStream();
                try (DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
                    deflater.write(raw);
                }
                byte[] member = aes.doFinal(compressed.toByteArray());
                if (member.length > 32 * 1024 * 1024) throw new IOException("单个模型资源超过读取器上限");
                for (byte[] part :
                        new byte[][] {
                            nameLength,
                            name,
                            ByteBuffer.allocate(4).putInt(member.length).array(),
                            key,
                            iv,
                            member
                        }) {
                    archive.write(part);
                    check.update(part);
                }
                if (archive.getFilePointer() > maxTotal) throw new IOException("导出文件超过读取器上限");
            }
            archive.seek(8);
            archive.write(check.digest());
            archive.getFD().sync();
        }
        BinaryModels.verifyAuthorExport(
                temp.toString().getBytes(StandardCharsets.UTF_8), original.digest());
    }

    private static void writeZip(Directory source, List<String> entries, Path temp)
            throws Exception {
        Map<String, byte[]> checksums = new LinkedHashMap<>();
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (FileOutputStream stream = new FileOutputStream(temp.toFile());
                ZipOutputStream zip = new ZipOutputStream(stream)) {
            for (String entry : entries) {
                byte[] raw = source.getFile(entry);
                if (raw == null || (total += raw.length) > maxTotal)
                    throw new IOException("模型已变更或超过大小限制");
                zip.putNextEntry(new ZipEntry(entry));
                zip.write(raw);
                zip.closeEntry();
                checksums.put(entry, sha.digest(raw));
            }
            zip.finish();
            zip.flush();
            stream.getFD().sync();
        }
        try (ZipFile archive = new ZipFile(temp.toFile())) {
            if (archive.size() != checksums.size()) throw new IOException("ZIP 文件清单校验失败");
            byte[] block = new byte[8192];
            for (Map.Entry<String, byte[]> expected : checksums.entrySet()) {
                ZipEntry entry = archive.getEntry(expected.getKey());
                if (entry == null) throw new IOException("ZIP 缺少作者文件 " + expected.getKey());
                try (InputStream input = archive.getInputStream(entry)) {
                    for (int n; (n = input.read(block)) != -1; ) sha.update(block, 0, n);
                }
                if (!MessageDigest.isEqual(expected.getValue(), sha.digest()))
                    throw new IOException("ZIP 文件内容校验失败 " + expected.getKey());
            }
        }
    }

    private static void validatePlayer(Directory source) throws Exception {
        byte[] bytes = source.getFile("ysm.json");
        if (bytes == null) throw new IOException("作者源缺少 ysm.json");
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (root.getInt("spec") != 2) throw new IOException("仅接受 spec 2 作者目录");
        JSONObject player = root.getJSONObject("files").getJSONObject("player");
        JSONObject model = player.getJSONObject("model");
        requireFile(source, model.getString("main"));
        requireFile(source, model.getString("arm"));
        Object textures = player.get("texture");
        JSONArray variants =
                textures instanceof JSONArray
                        ? (JSONArray) textures
                        : new JSONArray().put(textures);
        if (variants.length() == 0) throw new IOException("缺少作者玩家纹理");
        for (int i = 0; i < variants.length(); i++) {
            JSONObject variant = variants.optJSONObject(i);
            requireFile(source, variant == null ? variants.getString(i) : variant.getString("uv"));
        }
    }

    private static void requireFile(Directory source, String relative) throws IOException {
        if (!source.hasFile(relative)) throw new IOException("作者源缺少文件 " + relative);
    }

    private static void collect(Directory source, String prefix, int depth, List<String> out)
            throws IOException {
        if (depth > 32) throw new IOException("模型目录过深");
        for (String file : source.listFiles(prefix)) {
            if (file.startsWith(".")) continue;
            String lower = file.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".ysm")
                    || lower.endsWith(".mxc")
                    || lower.endsWith(".mcpack")
                    || lower.endsWith(".zip")
                    || lower.endsWith(".7z")
                    || lower.endsWith(".apk")) {
                throw new IOException("作者模型目录中含有独立发布包 " + file);
            }
            out.add(prefix + file);
            if (out.size() > maxEntries) throw new IOException("模型文件数量超出限制");
        }
        for (String child : source.listDirectories(prefix)) {
            if (!child.startsWith(".")) collect(source, prefix + child + "/", depth + 1, out);
        }
    }
}
