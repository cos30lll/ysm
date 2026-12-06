package org.ysm.bedrock;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 两种安装形式共用的模块归档读写入口。 */
final class ModuleArchive {
    /** 独立模块与一体包的 DEX 序号不同。导入缓存据此追踪真正包含模型逻辑的代码。 */
    static ZipEntry moduleDex(ZipFile module) throws IOException {
        String name = "classes.dex";
        ZipEntry index = module.getEntry("assets/runtime/module-dex.txt");
        if (index != null) {
            try (InputStream in = module.getInputStream(index)) {
                name = new String(ModelSourceFiles.readBytes(in), StandardCharsets.US_ASCII).trim();
            }
            if (!name.matches("classes([2-9]|[1-9][0-9]+)?\\.dex"))
                throw new IOException("Invalid YSM dex entry " + name);
        }
        ZipEntry dex = module.getEntry(name);
        if (dex == null) throw new IOException("Missing YSM code " + name);
        return dex;
    }

    /** 优先使用系统已安装的库。独立模块则将指定库按 CRC 发布到游戏私有缓存。 */
    static File nativeLibrary(ZipFile module, Context game, String entry) throws IOException {
        ZipEntry lib = module.getEntry(entry);
        if (lib == null) throw new IOException("Missing library " + entry);
        // 手机 Activity 使用客体资源。模块 APK 和已安装的原生库由 Application 标识。
        Context application = game instanceof Activity ? ((Activity) game).getApplication() : game;
        ApplicationInfo host = application.getApplicationInfo();
        if (module.getName().equals(host.sourceDir)) {
            File installed = new File(host.nativeLibraryDir, new File(entry).getName());
            if (installed.isFile()) return installed;
        }
        long crc = lib.getCrc();
        File dest =
                new File(
                        game.getCodeCacheDir(),
                        new File(entry).getName() + "-" + Long.toHexString(crc) + ".so");
        if (!dest.isFile()) {
            copy(module, entry, dest);
            if (!dest.setReadOnly())
                throw new IOException("Could not protect " + new File(entry).getName());
        }
        return dest;
    }

    static void copy(ZipFile zip, String name, File destination) throws IOException {
        File parent = destination.getParentFile();
        Files.createDirectories(parent.toPath());
        File temporary = File.createTempFile("ysm", ".part", parent);
        try (InputStream data = zip.getInputStream(zip.getEntry(name))) {
            Files.copy(data, temporary.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.move(
                    temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            temporary.delete();
        }
    }
}
