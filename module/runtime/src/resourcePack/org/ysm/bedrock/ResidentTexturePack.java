package org.ysm.bedrock;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 为坐骑和投射物维护按内容寻址的常驻贴图包，跨模型切换共享贴图。更新索引后再移除活动包中的副本。 */
final class ResidentTexturePack {
    static final String packId = "809de358-a1a6-4390-aebf-e2e23db12b71";
    private static final String moduleId = "c439c70d-161a-49ea-b2e9-c5e809f7425a";
    static final String directoryName = "ysm_textures_runtime";
    static final String entryPrefix = "textures/entity/horse2/ysm_";
    static final String indexPath = "textures/textures_list.json";
    private static final String assetPrefix = "assets/runtime/equine-textures/";
    private static final Pattern namePattern = Pattern.compile("ysm_[0-9a-f]{64}\\.png");
    private static final Set<String> newInProcess = Collections.synchronizedSet(new HashSet<>());

    static File ensure(File root) throws Exception {
        File resident = new File(new File(root, "resource_packs"), directoryName);
        if (resident.exists()) {
            File manifest = new File(resident, "manifest.json");
            if (Files.isSymbolicLink(resident.toPath()) || !manifest.isFile())
                throw new IOException("贴图库目录已被其他内容使用：" + resident);
            JSONObject doc = new JSONObject(ResourcePackStore.read(manifest));
            if (!packId.equals(doc.getJSONObject("header").optString("uuid"))
                    || !moduleId.equals(
                            doc.getJSONArray("modules").getJSONObject(0).optString("uuid")))
                throw new IOException("无法确认贴图库归属：" + resident);
            seed(resident);
        } else {
            File temp =
                    Files.createTempDirectory(new File(root, ".ysm-runtime").toPath(), "textures-")
                            .toFile();
            try {
                JSONArray version = new JSONArray("[1,0,0]");
                JSONObject header =
                        new JSONObject()
                                .put("name", "YSM · 载具贴图")
                                .put("description", "YSM 作者载具贴图")
                                .put("uuid", packId)
                                .put("version", version)
                                .put("min_engine_version", new JSONArray("[1,19,70]"));
                JSONObject module =
                        new JSONObject()
                                .put("type", "resources")
                                .put("uuid", moduleId)
                                .put("version", version);
                atomic(
                        new File(temp, "manifest.json"),
                        new JSONObject()
                                .put("format_version", 2)
                                .put("header", header)
                                .put("modules", new JSONArray().put(module))
                                .toString()
                                .getBytes(StandardCharsets.UTF_8));
                seed(temp);
                Files.move(temp.toPath(), resident.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } finally {
                if (temp.exists()) DocumentFiles.remove(temp);
            }
        }
        return resident;
    }

    private static void seed(File resident) throws Exception {
        File receipt = new File(resident, ".ysm-seeded");
        try (ZipFile module = new ZipFile(Entry.moduleFile())) {
            byte[] source;
            try (InputStream in =
                    module.getInputStream(module.getEntry(assetPrefix + "index.json"))) {
                source = ModelSourceFiles.readBytes(in);
            }
            String revision = hash(source) + "/" + Build.FINGERPRINT;
            if (receipt.isFile()) {
                JSONObject saved = new JSONObject(ResourcePackStore.read(receipt));
                JSONArray list = saved.getJSONArray("textures");
                boolean ready =
                        revision.equals(saved.optString("revision"))
                                && new File(resident, indexPath).isFile();
                for (int i = 0; ready && i < list.length(); i++)
                    ready = new File(resident, list.getString(i) + ".png").isFile();
                if (ready) return;
            }
            JSONObject bundled = new JSONObject(new String(source, StandardCharsets.UTF_8));
            Set<String> installed = new TreeSet<>();
            for (Iterator<String> it = bundled.keys(); it.hasNext(); ) {
                String hash = it.next();
                if (!hash.matches("[0-9a-f]{64}")) throw new IOException("贴图库资源标识无效");
                byte[] png;
                try (InputStream in =
                        module.getInputStream(module.getEntry(assetPrefix + hash + ".png"))) {
                    png = ModelSourceFiles.readBytes(in);
                }
                if (!hash.equals(hash(png))) throw new IOException("模块中的载具贴图校验失败");
                install(resident, hash, png);
                installed.add(entryPrefix + hash);
                if (bundled.getBoolean(hash)) {
                    // Python 归档器和 Android Bitmap 可能把同一旋转面贴图编码为不同的 PNG。两个内容摘要都需预热。
                    byte[] android = encodeAtlas(png);
                    String identity = hash(android);
                    install(resident, identity, android);
                    installed.add(entryPrefix + identity);
                }
            }
            index(resident);
            atomic(
                    receipt,
                    new JSONObject()
                            .put("revision", revision)
                            .put("textures", new JSONArray(installed))
                            .toString()
                            .getBytes(StandardCharsets.UTF_8));
        }
    }

    static void adopt(File stage, File resident) throws Exception {
        File folder = new File(stage, "textures/entity/horse2");
        File[] images = folder.listFiles((dir, name) -> namePattern.matcher(name).matches());
        if (images == null || images.length == 0) return;
        Set<String> transferred = new HashSet<>();
        for (File image : images) {
            String name = image.getName(), id = name.substring(4, name.length() - 4);
            byte[] texels = Files.readAllBytes(image.toPath());
            if (!id.equals(hash(texels))) throw new IOException("导入模型的载具贴图校验失败：" + name);
            if (install(resident, id, texels)) newInProcess.add(entryPrefix + id);
            transferred.add(entryPrefix + id);
        }
        // 先发布常驻提供器的索引，再从私有暂存目录移除重复副本。
        index(resident);
        for (File image : images) Files.delete(image.toPath());
        File stagedIndex = new File(stage, indexPath);
        if (!stagedIndex.isFile()) return;
        JSONArray before = new JSONArray(ResourcePackStore.read(stagedIndex)),
                after = new JSONArray();
        for (int i = 0; i < before.length(); i++)
            if (!transferred.contains(before.getString(i))) after.put(before.getString(i));
        if (after.length() != before.length())
            atomic(stagedIndex, after.toString().getBytes(StandardCharsets.UTF_8));
    }

    // 更新时旧版可能已经选中了作者模型，需先纳入该模型的贴图。
    static void rememberActive(File active, File resident) throws Exception {
        boolean changed = false;
        for (EntityModels.Kind kind : EntityModels.Kind.values()) {
            String name = ActorTextureBindings.readSkin(active, kind);
            if (name.isEmpty()) continue;
            String original = kind.skin();
            boolean hashed =
                    name.startsWith(entryPrefix)
                            && name.substring(entryPrefix.length()).matches("[0-9a-f]{64}");
            if (!hashed && !name.equals(original)) continue;
            if (hashed && new File(resident, name + ".png").isFile()) continue;
            File png = new File(active, (hashed ? name : original) + ".png");
            if (hashed && !png.isFile()) png = new File(active, original + ".png");
            if (!png.isFile()) continue;
            byte[] bytes = Files.readAllBytes(png.toPath());
            String id = hash(bytes);
            if (hashed && !name.equals(entryPrefix + id)) continue;
            changed |= install(resident, id, bytes);
        }
        if (changed) index(resident);
    }

    // 导入时登记全部材质。即使下次进入世界时选中原版或其他模型，引擎也能提前找到这些贴图。
    static void rememberImported(File family, File resident) throws Exception {
        File[] variants = family.listFiles((dir, name) -> name.endsWith(".mcpack"));
        if (variants == null) return;
        boolean hasImages = false;
        for (File variant : variants)
            try (ZipFile pack = new ZipFile(variant)) {
                for (EntityModels.Kind kind : EntityModels.Kind.values()) {
                    ZipEntry image = pack.getEntry(kind.skin() + ".png");
                    if (image == null) continue;
                    hasImages = true;
                    byte[] bytes;
                    try (InputStream in = pack.getInputStream(image)) {
                        bytes = ModelSourceFiles.readBytes(in);
                    }
                    String id = hash(bytes);
                    if (install(resident, id, bytes)) newInProcess.add(entryPrefix + id);
                }
            }
        if (hasImages) index(resident);
    }

    static boolean takeRestartNotice(File active) throws Exception {
        boolean found = false;
        for (EntityModels.Kind kind : EntityModels.Kind.values())
            found |= newInProcess.remove(ActorTextureBindings.readSkin(active, kind));
        return found;
    }

    private static byte[] encodeAtlas(byte[] source) throws IOException {
        Bitmap decoded = BitmapFactory.decodeByteArray(source, 0, source.length);
        if (decoded == null) throw new IOException("无法读取模块载具图集");
        Bitmap atlas = null;
        try {
            int width = decoded.getWidth(), height = decoded.getHeight();
            atlas = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                decoded.getPixels(row, 0, width, 0, y, width, 1);
                atlas.setPixels(row, 0, width, 0, y, width, 1);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!atlas.compress(Bitmap.CompressFormat.PNG, 100, out))
                throw new IOException("无法编码模块载具图集");
            return out.toByteArray();
        } finally {
            decoded.recycle();
            if (atlas != null) atlas.recycle();
        }
    }

    private static String hash(byte[] data) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    static String hex(byte[] data) {
        StringBuilder out = new StringBuilder(data.length * 2);
        for (byte b : data)
            out.append(Character.forDigit((b >>> 4) & 15, 16))
                    .append(Character.forDigit(b & 15, 16));
        return out.toString();
    }

    private static boolean install(File resident, String id, byte[] png) throws Exception {
        File path = new File(resident, entryPrefix + id + ".png");
        if (path.isFile() && id.equals(hex(AuthorControllerCache.digest(path)))) return false;
        atomic(path, png);
        return true;
    }

    private static void index(File resident) throws Exception {
        String[] names =
                new File(resident, "textures/entity/horse2")
                        .list((dir, name) -> namePattern.matcher(name).matches());
        Set<String> entries = new TreeSet<>();
        if (names != null)
            for (String name : names)
                entries.add("textures/entity/horse2/" + name.substring(0, name.length() - 4));
        File list = new File(resident, indexPath);
        String content = new JSONArray(entries).toString();
        if (!list.isFile() || !content.equals(ResourcePackStore.read(list)))
            atomic(list, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void atomic(File target, byte[] data) throws IOException {
        Path parent = target.getParentFile().toPath();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, ".ysm-", ".part");
        try {
            Files.write(temp, data);
            Files.move(
                    temp,
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
