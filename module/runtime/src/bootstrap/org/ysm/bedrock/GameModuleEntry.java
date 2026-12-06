package org.ysm.bedrock;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Process;
import android.util.Log;

import java.io.IOException;
import java.util.zip.ZipFile;

/** ARM64 模型模块的公共入口。启动器和独立安装的模块共享版本选择与资源注册流程。 */
public final class GameModuleEntry extends Entry {
    /** 在 BlackBox 创建游戏 Application 后、启动 MainActivity 前调用。 */
    public static void start(Application game, String apkPath)
            throws PackageManager.NameNotFoundException, IOException {
        new GameModuleEntry().attachGame(game, apkPath);
    }

    /** 手机直启时使用宿主 APK 中的模型与配置，客体 Activity 提供游戏存储位置。 */
    public static void startPhone(Activity game, String hostApkPath)
            throws PackageManager.NameNotFoundException, IOException {
        new GameModuleEntry().attachPhoneActivity(game, hostApkPath);
    }

    @Override
    void scheduleGuestSetup(Handler main, Runnable setup) {
        // 游戏 Activity 创建时会读取资源包栈，需要赶在已排队的启动消息之前注册。
        main.postAtFrontOfQueue(setup);
    }

    @Override
    boolean prepareVersion(Context game, String version) throws IOException {
        if (!Process.is64Bit()) throw new IOException("YSM 需要 ARM64 游戏进程");
        try (ZipFile module = new ZipFile(moduleFile())) {
            String configText = GameVersionConfig.read(module, version);
            String library = "lib/arm64-v8a/libysm_runtime.so";
            System.load(ModuleArchive.nativeLibrary(module, game, library).getAbsolutePath());
            if (!ResourceReload.configureVersion(version, configText)) {
                throw new IOException("游戏函数配置无效：" + version);
            }
        }
        Log.i(logTag, "已加载游戏配置 config/" + version + ".cfg");
        try {
            ResourcePackStore.bootstrap(game);
        } catch (Exception failure) {
            throw new IOException("无法注册模型资源包", failure);
        }
        return true;
    }

    @Override
    Selector prepareSelector(Activity game) throws Exception {
        return new ModelLibraryController(game);
    }
}
