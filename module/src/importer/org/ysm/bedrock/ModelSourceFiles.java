package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 统一打开作者目录、ZIP、7z 和二进制模型，并限制单个资源的读取大小。 */
final class ModelSourceFiles {
    private static final byte[] pngSignature = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};

    /** 回调只能在此调用内使用虚拟目录；返回前归还文件句柄，随后清理解压目录。 */
    interface ReadSource<T> {
        T read(Directory root, String displayName) throws Exception;
    }

    static <T> T withSource(File sourceDir, File cacheDirectory, ReadSource<T> reader)
            throws Exception {
        if (sourceDir.isDirectory()) {
            try (Directory root = new Directory(sourceDir.toPath())) {
                return reader.read(root, sourceDir.getName());
            }
        }
        Files.createDirectories(cacheDirectory.toPath());
        File staging =
                Files.createTempDirectory(cacheDirectory.toPath(), "archive-")
                        .toFile()
                        .getCanonicalFile();
        try {
            String name = sourceDir.getName().toLowerCase(java.util.Locale.ROOT);
            File directory;
            if (name.endsWith(".ysm") || name.endsWith(".mxc")) {
                BinaryModels.stage(sourceDir, staging);
                directory = staging;
            } else if (name.endsWith(".7z")) {
                BinaryModels.stage(sourceDir, staging);
                ModelDiscovery contents = ModelDiscovery.scan(staging);
                if (!contents.errors.isEmpty()
                        || contents.models.size() != 1
                        || !contents.models.get(0).isDirectory())
                    throw new IOException("7z 内须有一个作者模型目录");
                directory = contents.models.get(0);
            } else {
                directory = unpack(sourceDir, staging);
            }
            try (Directory root = new Directory(directory.toPath())) {
                return reader.read(root, fileStem(sourceDir));
            }
        } finally {
            DocumentFiles.remove(staging);
        }
    }

    /** ZIP 可能来自系统选择器。逐项限制路径、文件数与展开字节数，定位唯一的现代或旧版模型根。 */
    private static File unpack(File archive, File destination) throws IOException {
        List<File> modern = new ArrayList<>(), legacy = new ArrayList<>();
        int count = 0;
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive.toPath()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++count > 4096) throw new IOException("Model ZIP exceeds 4096 entries");
                String name = entry.getName();
                File file = new File(destination, name).getCanonicalFile();
                if (name.indexOf('\\') >= 0
                        || name.startsWith("/")
                        || !file.toPath().startsWith(destination.toPath())
                        || file.equals(destination))
                    throw new IOException("Invalid ZIP entry: " + name);
                if (entry.isDirectory()) continue;
                byte[] data = readBytes(zip);
                total += data.length;
                if (total > 128L * 1024 * 1024)
                    throw new IOException("Model ZIP exceeds 128 MiB expanded");
                Files.createDirectories(file.getParentFile().toPath());
                Files.write(file.toPath(), data, java.nio.file.StandardOpenOption.CREATE_NEW);
                if (file.getName().equals("ysm.json")) modern.add(file.getParentFile());
                if (file.getName().equals("arm.json")) legacy.add(file.getParentFile());
            }
        }
        if (modern.size() == 1) return modern.get(0);
        if (modern.isEmpty() && legacy.size() == 1 && new File(legacy.get(0), "main.json").isFile())
            return legacy.get(0);
        throw new IOException("Expected one YSM model in ZIP");
    }

    static byte[] readPng(Directory root, String ref) throws Exception {
        byte[] pixels = readFile(root, ref);
        if (pixels.length >= pngSignature.length
                && Arrays.equals(pngSignature, Arrays.copyOf(pixels, pngSignature.length)))
            return pixels;
        try {
            return BinaryModels.texturePng(pixels);
        } catch (IOException | UnsatisfiedLinkError error) {
            throw new IOException("无法读取材质 " + ref + " · " + error.getMessage(), error);
        }
    }

    static String fileStem(File file) {
        String name = file.getName();
        int end = name.lastIndexOf('.');
        return end > 0 ? name.substring(0, end) : name;
    }

    static JSONObject readJson(Directory root, String reference) throws Exception {
        return parseJson(readFile(root, reference));
    }

    static JSONObject parseJson(byte[] data) throws JSONException {
        String text = new String(data, StandardCharsets.UTF_8);
        return new JSONObject(text.startsWith("\uFEFF") ? text.substring(1) : text);
    }

    static byte[] readFile(Directory root, String reference) throws IOException {
        if (reference.isEmpty() || new File(reference).isAbsolute())
            throw new IOException("Invalid source reference");
        byte[] result = root.getFile(reference);
        if (result == null)
            throw new IOException("Missing or out-of-directory asset: " + reference);
        return result;
    }

    static byte[] readBytes(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        int size;
        while ((size = input.read(block)) != -1) {
            if (output.size() + size > 32 * 1024 * 1024)
                throw new IOException("Asset exceeds 32 MiB");
            output.write(block, 0, size);
        }
        return output.toByteArray();
    }
}
