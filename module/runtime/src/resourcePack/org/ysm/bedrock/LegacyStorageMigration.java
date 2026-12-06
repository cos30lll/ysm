package org.ysm.bedrock;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** 旧版本把游戏版本简称写进了目录、首选项和生成的资源。迁移时保留来源归档、模型 UUID 和材质索引。 */
final class LegacyStorageMigration {
    private static final String oldNamespace = "ysm119";
    private static final String pendingName = ".ysm-migrate-bindings";

    static void migrateSelection(Context game) throws IOException {
        SharedPreferences previous =
                game.getSharedPreferences("Ysm119Selection", Context.MODE_PRIVATE);
        SharedPreferences current =
                game.getSharedPreferences("YsmModelSelection", Context.MODE_PRIVATE);
        Map<String, ?> old = previous.getAll();
        if (old.isEmpty() || current.getBoolean("legacySelectionImported", false)) return;
        SharedPreferences.Editor editor = current.edit();
        for (Map.Entry<String, ?> entry : old.entrySet()) {
            String key = entry.getKey();
            if (current.contains(key)) continue;
            Object value = entry.getValue();
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Set) {
                Set<String> strings = new HashSet<>();
                for (Object item : (Set<?>) value) strings.add((String) item);
                editor.putStringSet(key, strings);
            }
        }
        if (!editor.putBoolean("legacySelectionImported", true).commit())
            throw new IOException("无法保存原有模型选择");
    }

    static void migrateImports(File files) throws IOException {
        // compiled 缓存依赖旧 DEX；只搬运包含原作者文件和 current 相对索引的 imported。
        moveIfPresent(new File(files, "ysm119/imported"), new File(files, "ysmModels/imported"));
    }

    static void migratePacks(File root) throws Exception {
        File packs = new File(root, "resource_packs");
        moveIfPresent(new File(root, ".ysm119"), new File(root, ".ysm-runtime"));
        File oldPlayer = new File(packs, "ysm_player_119");
        File active = ResourcePackStore.active(root);
        if (owns(oldPlayer, ResourcePackStore.packId)) {
            // 先创建标记，确保切换目录后进程中断仍可补完 JSON 和挂点文件迁移。
            new File(oldPlayer, pendingName).createNewFile();
            moveIfPresent(oldPlayer, active);
        }
        File textures = new File(packs, "ysm_textures_119");
        if (owns(textures, ResidentTexturePack.packId))
            moveIfPresent(textures, new File(packs, ResidentTexturePack.directoryName));
    }

    private static boolean owns(File directory, String packId) throws Exception {
        File manifest = new File(directory, "manifest.json");
        if (!manifest.isFile() || Files.isSymbolicLink(directory.toPath())) return false;
        return packId.equals(
                new JSONObject(ResourcePackStore.read(manifest))
                        .getJSONObject("header")
                        .optString("uuid"));
    }

    private static void moveIfPresent(File from, File to) throws IOException {
        if (!from.exists()) return;
        Files.createDirectories(to.getParentFile().toPath());
        if (to.exists()) throw new IOException("新旧数据目录同时存在，请检查：" + from + "、" + to);
        Files.move(from.toPath(), to.toPath());
    }

    static void upgradeBindings(File pack) throws IOException {
        File pending = new File(pack, pendingName);
        File player = new File(pack, "entity/player.entity.json");
        if (!pending.exists()) {
            if (!player.isFile() || !ResourcePackStore.read(player).contains(oldNamespace)) return;
            pending.createNewFile();
        }
        // 输入是已发布资源包或私有解包目录。作者源归档、名称、说明、配置和纹理均保留原文。
        for (String group :
                new String[] {
                    "entity",
                    "models",
                    "animations",
                    "animation_controllers",
                    "render_controllers",
                    "attachables",
                    "sounds",
                    "particles",
                    "ui"
                }) {
            Path directory = new File(pack, group).toPath();
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue;
            try (Stream<Path> paths = Files.walk(directory)) {
                Iterator<Path> entries =
                        paths.filter(
                                        p ->
                                                Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                                                        && p.getFileName()
                                                                .toString()
                                                                .endsWith(".json"))
                                .iterator();
                while (entries.hasNext()) {
                    Path path = entries.next();
                    String before = ResourcePackStore.read(path.toFile());
                    String after = rewriteBindings(before);
                    if (!before.equals(after)) {
                        Path temp = Files.createTempFile(path.getParent(), "binding-", ".part");
                        try {
                            Files.write(temp, after.getBytes(StandardCharsets.UTF_8));
                            Files.move(
                                    temp,
                                    path,
                                    StandardCopyOption.ATOMIC_MOVE,
                                    StandardCopyOption.REPLACE_EXISTING);
                        } finally {
                            Files.deleteIfExists(temp);
                        }
                    }
                    String name = path.getFileName().toString();
                    String updated = rewriteBindings(name);
                    if (!updated.equals(name)) Files.move(path, path.resolveSibling(updated));
                }
            }
        }
        moveIfPresent(
                new File(pack, ".ysm119-world-grips"),
                new File(pack, HandAttachmentPoints.markerFileName));
        moveIfPresent(new File(pack, ".ysm119-body-form"), new File(pack, ".ysm-body-form"));
        Files.delete(pending.toPath());
    }

    private static String rewriteBindings(String value) {
        if (!value.contains(oldNamespace)) return value;
        return value.replace("ysm119:", "ysm:")
                .replace("ysm119_", "ysm_")
                .replace("ysm119.", "ysm.")
                .replace("ysm119grip", "ysmgrip");
    }
}
