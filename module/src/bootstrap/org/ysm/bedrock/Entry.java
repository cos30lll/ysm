package org.ysm.bedrock;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.io.IOException;

/** 连接游戏进程与模型模块。具体版本在 Activity 注册前完成自己的初始化。 */
abstract class Entry implements IXposedHookLoadPackage, IXposedHookZygoteInit {
    static final String logTag = "YsmBedrock";
    static final String gamePackage = "com.mojang.minecraftpe";
    private static String modulePath;

    static String moduleFile() {
        return modulePath;
    }

    abstract boolean prepareVersion(Context game, String version) throws IOException;

    abstract void scheduleGuestSetup(Handler main, Runnable setup);

    abstract Selector prepareSelector(Activity game) throws Exception;

    abstract static class Selector {
        abstract void showSelector();

        void setResumed(boolean resumed) {}

        void closedNormally() {}
    }

    @Override
    public void initZygote(StartupParam param) {
        modulePath = param.modulePath;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam param) {
        if (!gamePackage.equals(param.packageName)
                || !gamePackage.equals(param.processName)
                || modulePath == null) return;
        // BlackBox 在 newApplication 返回后才发布客体 Application，下一次主线程调度时再获取它。
        scheduleGuestSetup(
                new Handler(Looper.getMainLooper()),
                () -> {
                    try {
                        Class<?> thread =
                                Class.forName("top.niunaijun.blackbox.app.BActivityThread");
                        Application guest =
                                (Application) thread.getMethod("getApplication").invoke(null);
                        if (guest == null) {
                            Log.e(logTag, "无法取得 Minecraft Application");
                            return;
                        }
                        attachGame(guest, modulePath);
                    } catch (ReflectiveOperationException
                            | PackageManager.NameNotFoundException
                            | IOException
                            | LinkageError failure) {
                        Log.e(logTag, "无法启动 Minecraft 模型模块", failure);
                    }
                });
    }

    final void attachGame(Application guest, String apkPath)
            throws PackageManager.NameNotFoundException, IOException {
        if (!gamePackage.equals(guest.getPackageName()) || !prepareGame(guest, apkPath)) return;
        GameLifecycle lifecycle = new GameLifecycle(this, false);
        guest.registerActivityLifecycleCallbacks(lifecycle);
        lifecycle.inspectExistingWindow(0);
    }

    final void attachPhoneActivity(Activity game, String apkPath)
            throws PackageManager.NameNotFoundException, IOException {
        // 手机宿主还包含启动页和文件选择器，回调仅注册到当前游戏 Activity。
        if (prepareGame(game, apkPath))
            game.registerActivityLifecycleCallbacks(new GameLifecycle(this, true));
    }

    private boolean prepareGame(Context game, String apkPath)
            throws PackageManager.NameNotFoundException, IOException {
        // 手机端 Context 属于启动器。显式查询游戏包，才能取得实际运行的 Minecraft 版本。
        String version = game.getPackageManager().getPackageInfo(gamePackage, 0).versionName;
        modulePath = apkPath;
        return prepareVersion(game, version);
    }
}
