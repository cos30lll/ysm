package org.ysm.bedrock;

import android.app.Activity;
import android.os.Build;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 执行菜单中的文件选择、导入辅助和导出操作。磁盘操作在工作线程进行，结果交给 Activity 主线程。 */
final class MenuFileTools {
    interface Sink {
        void done(String message, File output);
    }

    private static final ExecutorService worker =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "YSM creator"));
    private final Activity game;

    MenuFileTools(Activity game) {
        this.game = game;
    }

    void pickAndRun(String op, Sink sink) {
        game.runOnUiThread(
                () ->
                        ModelPicker.open(
                                game,
                                true,
                                (source, identity, cleanup) -> run(op, source, cleanup, null, sink),
                                error -> sink.done(error, null)));
    }

    void exportPreview(ModelVariant model, Sink sink) {
        run("preview", model.preview, () -> {}, model.previewForms, sink);
    }

    private void run(String op, File source, Runnable cleanup, ModelActions.Selection forms, Sink sink) {
        worker.execute(
                () -> {
                    try {
                        if (source == null || !source.isDirectory())
                            throw new IOException("请选择模型目录");
                        if ("id".equals(op)) {
                            finish(
                                    sink,
                                    AuthorModelIdentity.read(source, game.getCacheDir()),
                                    null);
                            return;
                        }
                        File output = downloadDirectory("YSM-Exports");
                        File result;
                        switch (op) {
                            case "ysm":
                                result =
                                        AuthorModelExport.export(
                                                source, output, AuthorModelExport.Format.YSM);
                                break;
                            case "zip":
                                result =
                                        AuthorModelExport.export(
                                                source, output, AuthorModelExport.Format.ZIP);
                                break;
                            case "mxc":
                                result = publish(source, output);
                                break;
                            case "preview":
                                byte[] pixels = MenuPreviewPoses.exportPng(source, forms);
                                result = File.createTempFile("YSM-preview-", ".png", output);
                                try {
                                    Files.write(result.toPath(), pixels);
                                } catch (IOException error) {
                                    Files.deleteIfExists(result.toPath());
                                    throw error;
                                }
                                break;
                            default:
                                throw new IOException("未知创作操作 " + op);
                        }
                        finish(sink, "已导出 " + result.getAbsolutePath(), result);
                    } catch (Exception | LinkageError e) {
                        finish(sink, "创作失败 · " + e, null);
                    } finally {
                        cleanup.run();
                    }
                });
    }

    void save(File file, Sink sink) {
        if (file == null || !file.isFile()) {
            finish(sink, "没有可另存的文件", null);
            return;
        }
        String name = file.getName();
        String mime =
                name.endsWith(".png")
                        ? "image/png"
                        : name.endsWith(".zip") ? "application/zip" : "application/octet-stream";
        game.runOnUiThread(
                () -> ModelPicker.save(game, file, mime, message -> sink.done(message, file)));
    }

    private void finish(Sink sink, String message, File result) {
        game.runOnUiThread(
                () -> {
                    if (!game.isDestroyed() && !game.isFinishing()) sink.done(message, result);
                });
    }

    File downloadDirectory(String name) throws IOException {
        if (Build.VERSION.SDK_INT < 29 || Environment.isExternalStorageLegacy()) {
            File downloads =
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File shared = writableDirectory(downloads, name);
            if (shared != null) return shared;
        }
        File downloads = game.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        File external = writableDirectory(downloads, name);
        if (external != null) return external;
        File output = new File(game.getFilesDir(), name);
        Files.createDirectories(output.toPath());
        return output;
    }

    private static File writableDirectory(File parent, String name) {
        if (parent == null) return null;
        File directory = new File(parent, name);
        try {
            if ((directory.isDirectory() || directory.mkdirs() || directory.isDirectory())
                    && directory.canWrite()) {
                return directory;
            }
        } catch (SecurityException denied) {
            // 部分旧存储提供器在公共 Download 权限不足时会抛出异常，继续尝试应用目录。
        }
        return null;
    }

    private File publish(File source, File output) throws Exception {
        File scratch =
                Files.createTempDirectory(game.getCacheDir().toPath(), "ysm-publish-").toFile();
        File result = new File(output, source.getName() + "-" + UUID.randomUUID() + ".mxc");
        try {
            AuthorMxcRuntime.export(
                    game,
                    source,
                    scratch,
                    result,
                    () -> {
                        File family =
                                GameModelImporter.convert(
                                        game, source, new File(scratch, "variants"));
                        File[] rows = family.listFiles((dir, name) -> name.endsWith(".json"));
                        if (rows != null)
                            for (File f : rows) {
                                JSONObject row = new JSONObject(ResourcePackStore.read(f));
                                if (row.optInt("variant", -1) != 0) continue;
                                File stage = new File(scratch, "preview");
                                try (InputStream pack =
                                        Files.newInputStream(
                                                new File(family, row.getString("id") + ".mcpack")
                                                        .toPath())) {
                                    ResourcePackStore.unpack(pack, stage);
                                }
                                return MenuPreviewPoses.exportPng(stage, null);
                            }
                        throw new IOException("没有可预览的作者材质");
                    });
            return result;
        } catch (Exception | LinkageError e) {
            Files.deleteIfExists(result.toPath());
            throw e;
        } finally {
            DocumentFiles.remove(scratch);
        }
    }
}
