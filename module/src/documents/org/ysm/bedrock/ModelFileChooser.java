package org.ysm.bedrock;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** 浏览游戏进程可见的存储目录，支持系统文档提供器未列出的本地模型。 */
final class ModelFileChooser {
    private final Activity game;
    private final boolean folder;
    private final Consumer<File> selected;
    private final File storage = Environment.getExternalStorageDirectory();

    ModelFileChooser(Activity game, boolean folder, Consumer<File> selected) {
        this.game = game;
        this.folder = folder;
        this.selected = selected;
    }

    void open(File start) {
        File directory = start.isDirectory() ? start : storage;
        List<String> labels = new ArrayList<>();
        List<File> options = new ArrayList<>();
        if (!directory.equals(storage) && directory.getParentFile() != null) {
            labels.add("↑ 上一级");
            options.add(directory.getParentFile());
        }
        File[] entries =
                directory.listFiles(
                        file -> {
                            if (file.isHidden()) return false;
                            if (file.isDirectory()) return true;
                            String name = file.getName().toLowerCase(Locale.ROOT);
                            return !folder
                                    && (name.endsWith(".ysm")
                                            || name.endsWith(".mxc")
                                            || name.endsWith(".7z")
                                            || name.endsWith(".zip"));
                        });
        if (entries != null) {
            Arrays.sort(
                    entries,
                    Comparator.comparing((File f) -> !f.isDirectory())
                            .thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            for (File entry : entries) {
                options.add(entry);
                labels.add(entry.getName() + (entry.isDirectory() ? "/" : ""));
            }
        }
        String title = directory.getAbsolutePath();
        if (entries == null) title += " · 无法读取目录";
        AlertDialog.Builder page =
                new AlertDialog.Builder(game)
                        .setTitle(title)
                        .setItems(
                                labels.toArray(new String[0]),
                                (dialog, index) -> {
                                    File value = options.get(index);
                                    if (value.isDirectory()) open(value);
                                    else selected.accept(value);
                                })
                        .setNegativeButton("返回", null);
        if (folder
                && (new File(directory, "ysm.json").isFile()
                        || new File(directory, "main.json").isFile()))
            page.setPositiveButton("选择此模型目录", (d, w) -> selected.accept(directory));
        page.show();
    }
}
