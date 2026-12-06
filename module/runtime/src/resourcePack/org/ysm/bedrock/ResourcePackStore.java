package org.ysm.bedrock;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 管理游戏资源包目录和注册顺序。先在独立目录准备资源，然后切换活动目录。previous 用于切换出错或进程中断后的恢复。 */
final class ResourcePackStore {
    static final String packId = "c3b40051-905d-4582-991d-b8dfd791a3c8";
    private static final String moduleId = "ba744030-04db-4aaf-81e4-ad60d8c79e16";
    private static final String directoryName = "ysm_player_runtime";

    interface Source {
        InputStream open() throws Exception;
    }

    static List<File> storage(Context game) throws IOException {
        // 按当前游戏 MainActivity 的内部与外部存储路径查找 games/com.mojang。
        List<File> roots = new ArrayList<>(), candidates = new ArrayList<>();
        for (File base : Arrays.asList(game.getDataDir(), game.getExternalFilesDir(null))) {
            if (base == null) continue;
            File tree = new File(base, "games/com.mojang");
            if (!candidates.contains(tree)) {
                candidates.add(tree);
                if (tree.isDirectory()) roots.add(tree);
            }
        }
        return roots.isEmpty() ? candidates : roots;
    }

    static void bootstrap(Context game) throws Exception {
        LegacyStorageMigration.migrateSelection(game);
        LegacyStorageMigration.migrateImports(game.getFilesDir());
        BoneFunctionSamples.attach(game);
        for (File root : storage(game)) bootstrap(root);
    }

    static synchronized void bootstrap(File root) throws Exception {
        LegacyStorageMigration.migratePacks(root);
        File active = active(root), area = new File(root, ".ysm-runtime");
        Files.createDirectories(area.toPath());
        Files.createDirectories(active.getParentFile().toPath());
        File previous = new File(area, "previous");
        if (!active.exists() && previous.isDirectory() && owned(previous)) move(previous, active);
        if (!active.exists()) {
            select(root, "bootstrap", null, null, PackViewSettings.bootstrap(), null);
        } else {
            if (!owned(active)) throw new IOException("资源包目录已被其他内容使用：" + active);
            LegacyStorageMigration.upgradeBindings(active);
            File resident = ResidentTexturePack.ensure(root);
            ResidentTexturePack.rememberActive(active, resident);
            register(root);
        }
        Log.i(Entry.logTag, "YSM startup resource packs registered in " + root);
    }

    static synchronized void rememberImported(Context game, File family) throws Exception {
        for (File root : storage(game)) {
            Files.createDirectories(new File(root, ".ysm-runtime").toPath());
            Files.createDirectories(new File(root, "resource_packs").toPath());
            ResidentTexturePack.rememberImported(family, ResidentTexturePack.ensure(root));
        }
    }

    static synchronized void select(
            File root,
            String revision,
            Source pack,
            ModelActions.Selection action,
            PackViewSettings options,
            ModelDebugConsole debug)
            throws Exception {
        revision += "/live-wheel-v2/first-person-camera-v10/player-armor-v1/arrow-axis-v1";
        if (options.hud && options.layout != null) revision += options.layout.revision();
        if (debug != null) revision += debug.revision();
        revision =
                revision
                        + "/material-geometry-v4/player-bindings-v6/resident-textures-v1/particles-v1/world-grips-v4/bone-functions-v2/animation-inputs-v1/player-spring-views-v2";
        revision += "/player-motion-v3";
        File area = new File(root, ".ysm-runtime");
        File active = active(root);
        File previous = new File(area, "previous");
        Files.createDirectories(area.toPath());
        Files.createDirectories(active.getParentFile().toPath());
        if (!active.exists() && previous.isDirectory()) move(previous, active);
        if (active.exists() && !owned(active)) throw new IOException("资源包目录已被其他内容使用：" + active);
        File resident = ResidentTexturePack.ensure(root);
        if (!revision.equals(revision(active))) {
            File stage = Files.createTempDirectory(area.toPath(), "stage-").toFile();
            try {
                File manifest = new File(stage, "manifest.json");
                JSONObject doc;
                if (pack == null) {
                    doc = emptyManifest();
                } else {
                    try (InputStream input = pack.open()) {
                        unpack(input, stage);
                    }
                    PackPreparation.prepare(stage, resident, action, options, debug);
                    doc = new JSONObject(read(manifest));
                }
                doc.getJSONObject("header").put("uuid", packId).put("name", "YSM · 局内选择");
                doc.getJSONArray("modules").getJSONObject(0).put("uuid", moduleId);
                Files.write(manifest.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
                Files.write(
                        new File(stage, ".ysm-revision").toPath(),
                        revision.getBytes(StandardCharsets.UTF_8));
                if (previous.exists()) {
                    if (!owned(previous)) throw new IOException("旧版资源目录无法识别");
                    DocumentFiles.remove(previous);
                }
                if (active.exists()) move(active, previous);
                try {
                    move(stage, active);
                } catch (IOException failure) {
                    if (!active.exists() && previous.exists()) move(previous, active);
                    throw failure;
                }
            } finally {
                if (stage.exists()) DocumentFiles.remove(stage);
            }
        }
        register(root);
        Log.i(Entry.logTag, "YSM selection " + revision + " in " + root);
    }

    static File active(File root) {
        return new File(new File(root, "resource_packs"), directoryName);
    }

    private static JSONObject emptyManifest() throws Exception {
        JSONArray version = new JSONArray("[1,0,0]");
        return new JSONObject()
                .put("format_version", 2)
                .put(
                        "header",
                        new JSONObject()
                                .put("description", "Minecraft")
                                .put("version", version)
                                .put("min_engine_version", new JSONArray("[1,19,70]")))
                .put(
                        "modules",
                        new JSONArray()
                                .put(
                                        new JSONObject()
                                                .put("type", "resources")
                                                .put("version", version)));
    }

    private static String revision(File root) throws IOException {
        File file = new File(root, ".ysm-revision");
        return file.isFile() ? read(file) : "";
    }

    private static boolean owned(File root) throws Exception {
        File f = new File(root, "manifest.json");
        return f.isFile()
                && packId.equals(new JSONObject(read(f)).getJSONObject("header").optString("uuid"));
    }

    private static void move(File from, File to) throws IOException {
        if (!from.renameTo(to)) throw new IOException("无法切换资源目录 " + from + " → " + to);
    }

    static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    static void unpack(InputStream packed, File stage) throws IOException {
        File base = stage.getCanonicalFile();
        DocumentFiles.CopyBudget budget = new DocumentFiles.CopyBudget();
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(packed))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (++budget.entries > 8192) throw new IOException("资源包中的文件数超过 8192");
                File target = new File(base, e.getName()).getCanonicalFile();
                if (e.getName().contains("\\")
                        || !target.toPath().startsWith(base.toPath())
                        || target.equals(base)) throw new IOException("非法资源包路径");
                if (e.isDirectory()) {
                    Files.createDirectories(target.toPath());
                    continue;
                }
                Files.createDirectories(target.getParentFile().toPath());
                if (target.exists()) throw new IOException("重复的资源：" + e.getName());
                budget.write(zip, target);
            }
        }
        if (!new File(base, "entity/player.entity.json").isFile())
            throw new IOException("资源包没有玩家定义");
        LegacyStorageMigration.upgradeBindings(base);
    }

    private static void register(File root) throws Exception {
        File file = new File(root, "minecraftpe/global_resource_packs.json");
        Files.createDirectories(file.getParentFile().toPath());
        AtomicFile atomic = new AtomicFile(file);
        JSONArray before;
        try (InputStream input = atomic.openRead()) {
            before =
                    new JSONArray(
                            new String(ModelSourceFiles.readBytes(input), StandardCharsets.UTF_8));
        } catch (FileNotFoundException absent) {
            if (file.exists()) throw absent;
            before = new JSONArray();
        }
        JSONArray out = new JSONArray();
        out.put(new JSONObject().put("pack_id", packId).put("version", new JSONArray("[1,0,0]")));
        out.put(
                new JSONObject()
                        .put("pack_id", ResidentTexturePack.packId)
                        .put("version", new JSONArray("[1,0,0]")));
        for (int i = 0; i < before.length(); i++) {
            JSONObject item = before.optJSONObject(i);
            String id = item == null ? "" : item.optString("pack_id");
            if (!packId.equals(id) && !ResidentTexturePack.packId.equals(id))
                out.put(before.get(i));
        }
        if (before.toString().equals(out.toString())) return;
        FileOutputStream stream = atomic.startWrite();
        try {
            stream.write(out.toString().getBytes(StandardCharsets.UTF_8));
            atomic.finishWrite(stream);
        } catch (IOException e) {
            atomic.failWrite(stream);
            throw e;
        }
    }
}
