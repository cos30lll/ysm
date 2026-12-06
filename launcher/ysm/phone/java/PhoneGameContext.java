package org.ysm.launcher;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import java.io.File;
import org.ysm.launcher.game.InstalledGame;

/** 将游戏资源、私有目录和原有 YSM 存档绑定到同一个上下文，文件操作使用宿主 UID。 */
final class PhoneGameContext extends ContextWrapper {
    private final Context game;
    private final File data;
    private final ApplicationInfo application;
    private Resources.Theme theme;

    PhoneGameContext(Context host, Context game) {
        super(host);
        this.game = game;
        this.data = InstalledGame.gameData(host);
        application = new ApplicationInfo(host.getApplicationInfo());
        ApplicationInfo source = game.getApplicationInfo();
        application.sourceDir = source.sourceDir;
        application.publicSourceDir = source.publicSourceDir;
        application.nativeLibraryDir = source.nativeLibraryDir;
        application.dataDir = data.getAbsolutePath();
    }

    @Override public AssetManager getAssets() { return game.getAssets(); }
    @Override public Resources getResources() { return game.getResources(); }
    @Override public ClassLoader getClassLoader() { return game.getClassLoader(); }
    @Override public ApplicationInfo getApplicationInfo() { return application; }
    @Override public String getPackageCodePath() { return application.sourceDir; }
    @Override public String getPackageResourcePath() { return application.publicSourceDir; }

    @Override public Resources.Theme getTheme() {
        if (theme == null) {
            theme = game.getResources().newTheme();
            theme.applyStyle(PhoneComponentFactory.splashTheme(), true);
        }
        return theme;
    }

    @Override public File getDataDir() { return directory(data); }
    @Override public File getFilesDir() { return directory(new File(data, "files")); }
    @Override public File getCacheDir() { return directory(new File(data, "cache")); }
    @Override public File getExternalFilesDir(String type) {
        // Android 可在游戏运行期间卸载外部存储，每次按调用时的挂载状态返回目录。
        try {
            File external = InstalledGame.externalFiles(getBaseContext());
            if (external == null) return null;
            File location = type == null ? external : new File(external, type);
            if (location.isDirectory() || location.mkdirs() || location.isDirectory()) return location;
        } catch (SecurityException unavailable) {
            return null;
        }
        return null;
    }
    @Override public File[] getExternalFilesDirs(String type) {
        return new File[]{getExternalFilesDir(type)};
    }

    private static File directory(File file) {
        if (!file.isDirectory() && !file.mkdirs() && !file.isDirectory()) {
            throw new IllegalStateException("Cannot create Minecraft directory " + file);
        }
        return file;
    }
}
