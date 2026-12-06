package org.ysm.bedrock;

import android.app.Activity;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.*;

/** 管理作者源文件、导入索引及编译缓存。全部材质生成完毕后才切换来源目录的 current，失败时保留用户上次可用的版本。 */
final class GameModelImporter {
    static File library(Activity game) {
        return new File(game.getFilesDir(), "ysmModels/imported");
    }

    static void importSource(Activity game, File source, String identity) throws Exception {
        if (identity == null || identity.isEmpty()) identity = source.getCanonicalPath();
        File container =
                new File(
                        library(game),
                        "source-"
                                + UUID.nameUUIDFromBytes(
                                        identity.getBytes(StandardCharsets.UTF_8)));
        Files.createDirectories(container.toPath());
        File family = convert(game, source, container);
        rememberSource(family, source);
        ResourcePackStore.rememberImported(game, family);
        try (ZipFile module = new ZipFile(Entry.moduleFile())) {
            selectSourceFamily(container, family, source.getName(), compilerVersion(module));
        }
    }

    static String compilerVersion(ZipFile module) throws IOException {
        // 模块 DEX 和独立加载的作者编译器可分别更新，因此两个 CRC 都参与缓存键。
        ZipEntry dex = ModuleArchive.moduleDex(module),
                author = module.getEntry("assets/creator/author.jar");
        if (author == null) throw new IOException("模块缺少模型编译器");
        return Long.toHexString(dex.getCrc()) + "-" + Long.toHexString(author.getCrc());
    }

    private static void rememberSource(File family, File source) throws Exception {
        File original = new File(family, "author-source");
        if (original.isDirectory()) return;
        File temp = Files.createTempDirectory(family.toPath(), "retain-").toFile();
        try {
            Path from = source.toPath(),
                    target = DocumentFiles.child(temp, source.getName()).toPath();
            if (!source.isDirectory()) Files.copy(from, target);
            else
                try (Stream<Path> tree = Files.walk(from)) {
                    for (Iterator<Path> iter = tree.iterator(); iter.hasNext(); ) {
                        Path item = iter.next(), out = target.resolve(from.relativize(item));
                        if (Files.isSymbolicLink(item)) throw new IOException("模型目录包含符号链接");
                        if (Files.isDirectory(item)) Files.createDirectories(out);
                        else Files.copy(item, out);
                    }
                }
            if (!temp.renameTo(original) && !original.isDirectory())
                throw new IOException("无法保留作者源文件");
        } finally {
            if (temp.exists()) DocumentFiles.remove(temp);
        }
    }

    static void updateSavedSources(Activity game, String compiler) {
        File[] sources = library(game).listFiles((dir, name) -> name.startsWith("source-"));
        if (sources == null) return;
        for (File container : sources)
            try {
                File index = new File(container, "current");
                if (!index.isFile()) continue;
                JSONObject record = new JSONObject(ResourcePackStore.read(index));
                if (compiler.equals(record.optString("compiler"))) continue;
                File previous = DocumentFiles.child(container, record.getString("family"));
                File[] inputs = new File(previous, "author-source").listFiles();
                if (inputs == null || inputs.length != 1) continue;
                File family = convert(game, inputs[0], container);
                rememberSource(family, inputs[0]);
                ResourcePackStore.rememberImported(game, family);
                selectSourceFamily(container, family, record.getString("label"), compiler);
            } catch (Exception problem) {
                android.util.Log.w(Entry.logTag, "保留当前可用的导入模型 " + container.getName(), problem);
            }
    }

    static void selectSourceFamily(File container, File family, String label) throws Exception {
        selectSourceFamily(container, family, label, "");
    }

    private static void selectSourceFamily(
            File container, File family, String label, String compiler) throws Exception {
        JSONObject record = new JSONObject().put("family", family.getName()).put("label", label);
        if (!compiler.isEmpty()) record.put("compiler", compiler);
        File current = new File(container, "current");
        Set<String> known = new TreeSet<>();
        if (current.isFile()) {
            JSONArray old =
                    new JSONObject(ResourcePackStore.read(current)).optJSONArray("variantIds");
            for (int i = 0; old != null && i < old.length(); i++) known.add(old.getString(i));
        }
        File[] variants = family.listFiles((dir, name) -> name.endsWith(".json"));
        if (variants == null || variants.length == 0) throw new IOException("导入目录中找不到模型材质");
        for (File variant : variants)
            known.add(new JSONObject(ResourcePackStore.read(variant)).getString("id"));
        record.put("variantIds", new JSONArray(known));
        File next = File.createTempFile("current-", ".part", container);
        try {
            Files.write(next.toPath(), utf8(record));
            Files.move(
                    next.toPath(),
                    current.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(next.toPath());
        }
    }

    static File convert(Activity game, File source, File destination) throws Exception {
        BoneFunctionSamples.attach(game);
        AuthorPlayerScripts.attach(game);
        File scratch =
                Files.createTempDirectory(game.getCacheDir().toPath(), "ysm-import-").toFile();
        try {
            Map<EntityModels.Kind, byte[]> actors = GameAssets.actorDefinitions(game);
            List<File> packs;
            try (InputStream in = game.getAssets().open(GameAssets.playerDefinitionPath)) {
                packs = LooseModelImporter.convert(in, actors, source, scratch);
            }
            byte[] persona = GameAssets.personaController(game);
            File family = Files.createTempDirectory(scratch.toPath(), "family-").toFile();
            for (int i = 0; i < packs.size(); i++)
                VariantArchiveWriter.writeVariant(packs.get(i), family, persona, actors, i);
            // 整组材质编译完再重命名发布，避免目录读取到部分结果。
            File dest = new File(destination, familyName(family));
            Files.createDirectories(destination.toPath());
            if (!dest.isDirectory() && !family.renameTo(dest) && !dest.isDirectory())
                throw new IOException("无法保存导入的模型");
            return dest;
        } finally {
            DocumentFiles.remove(scratch);
        }
    }

    static String familyName(File family) throws Exception {
        String[] rows = family.list((d, n) -> n.endsWith(".json"));
        if (rows == null || rows.length == 0) throw new IOException("模型没有可用材质");
        Arrays.sort(rows);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (String row : rows) digest.update(AuthorControllerCache.digest(new File(family, row)));
        return "family-" + hex(digest.digest());
    }

    static String hex(byte[] digest) {
        StringBuilder text = new StringBuilder(2 * digest.length);
        for (byte b : digest)
            text.append(Character.forDigit((b >>> 4) & 15, 16))
                    .append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    private static byte[] utf8(JSONObject doc) {
        return doc.toString().getBytes(StandardCharsets.UTF_8);
    }
}
