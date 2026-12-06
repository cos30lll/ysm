package org.ysm.bedrock;

import android.content.Context;

import dalvik.system.DexClassLoader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.Callable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 在独立类加载环境中运行官方 MXC 写入器和表达式引擎，避免与游戏依赖冲突。 */
final class AuthorMxcRuntime {
    private static ClassLoader code;
    private static File nativeFile;

    static synchronized ClassLoader loader(Context game) throws IOException {
        if (code == null) {
            try (ZipFile module = new ZipFile(Entry.moduleFile())) {
                File cache = new File(game.getCodeCacheDir(), "ysm-author");
                Files.createDirectories(cache.toPath());
                File dex = extract(module, "assets/creator/author.jar", cache);
                String libraries =
                        game.getApplicationInfo().nativeLibraryDir
                                + File.pathSeparator
                                + cache.getPath();
                code =
                        new DexClassLoader(
                                dex.getPath(),
                                cache.getPath(),
                                libraries,
                                Context.class.getClassLoader());
            }
        }
        return code;
    }

    static String export(
            Context game, File source, File scratch, File output, Callable<byte[]> fallback)
            throws Exception {
        Class<?> writer = loader(game).loadClass("org.ysm.creator.AndroidMxcWriter");
        synchronized (AuthorMxcRuntime.class) {
            if (nativeFile == null)
                try (ZipFile module = new ZipFile(Entry.moduleFile())) {
                    nativeFile =
                            extract(
                                    module,
                                    "lib/arm64-v8a/libysm_author.so",
                                    new File(game.getCodeCacheDir(), "ysm-author"));
                }
        }
        try {
            return (String)
                    writer.getMethod(
                                    "export",
                                    File.class,
                                    File.class,
                                    File.class,
                                    File.class,
                                    Callable.class)
                            .invoke(null, nativeFile, source, scratch, output, fallback);
        } catch (InvocationTargetException wrapped) {
            Throwable reason = wrapped.getCause();
            if (reason instanceof Exception) throw (Exception) reason;
            if (reason instanceof Error) throw (Error) reason;
            throw wrapped;
        }
    }

    private static File extract(ZipFile module, String path, File cache) throws IOException {
        ZipEntry entry = module.getEntry(path);
        if (entry == null) throw new IOException("缺少创作组件 " + path);
        File result =
                new File(cache, Long.toHexString(entry.getCrc()) + "-" + new File(path).getName());
        if (result.isFile() && result.length() == entry.getSize()) return result;
        File temporary = File.createTempFile("staging-", ".tmp", cache);
        try (InputStream input = module.getInputStream(entry)) {
            Files.copy(input, temporary.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (!temporary.setReadOnly()) throw new IOException("无法设置创作组件访问权限");
            Files.move(temporary.toPath(), result.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            temporary.delete();
        }
        return result;
    }
}
