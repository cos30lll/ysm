package org.ysm.bedrock;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 以模型清单界定作者目录边界。仅在尚未发现模型时深入其子目录。 */
final class ModelDiscovery {
    final List<File> models = new ArrayList<>();
    final List<String> errors = new ArrayList<>();

    /** 新旧存储模式下用户手工放置作者源时使用的公共下载目录。 */
    static File sharedInbox() {
        return new File(android.os.Environment.getExternalStorageDirectory(), "Download/YSM");
    }

    static ModelDiscovery scan(File directory) throws IOException {
        ModelDiscovery result = new ModelDiscovery();
        Path root = directory.toPath();
        Files.walkFileTree(
                root,
                new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult preVisitDirectory(
                            Path path, BasicFileAttributes attributes) {
                        if (Files.isRegularFile(path.resolve("ysm.json"))
                                || Files.isRegularFile(path.resolve("main.json"))) {
                            result.models.add(path.toFile());
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        if (attrs.isRegularFile()
                                && (name.endsWith(".zip")
                                        || name.endsWith(".7z")
                                        || name.endsWith(".ysm")
                                        || name.endsWith(".mxc"))) result.models.add(path.toFile());
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path path, IOException failure) {
                        result.errors.add(root.relativize(path) + " · " + failure.getMessage());
                        return FileVisitResult.CONTINUE;
                    }
                });
        result.models.sort(Comparator.comparing(File::getPath));
        java.util.Collections.sort(result.errors);
        return result;
    }
}
