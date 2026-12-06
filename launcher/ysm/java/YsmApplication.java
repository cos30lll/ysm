package org.ysm.launcher;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import org.ysm.bedrock.GameModuleEntry;
import org.ysm.launcher.game.InstalledGame;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;

/** 根据 Android 版本连接独立游戏进程或 BlackBox 客体，在游戏创建时应用模型开关。 */
public final class YsmApplication extends Application {
    private AtomicFile launchProfile;

    @Override protected void attachBaseContext(Context base) {
        if (InstalledGame.usesPhoneHost()) {
            boolean game = (base.getPackageName() + ":game").equals(Application.getProcessName());
            super.attachBaseContext(game ? PhoneComponentFactory.gameApplicationBase(base) : base);
            return;
        }
        super.attachBaseContext(base);
        final String hostPackage = base.getPackageName();
        final String apkPath = base.getApplicationInfo().sourceDir;
        launchProfile = new AtomicFile(new File(base.getFilesDir(), "ysm-launch-profile"));
        BlackBoxCore core = BlackBoxCore.get();
        core.doAttachBaseContext(base, new ClientConfiguration() {
            @Override public String getHostPackageName() { return hostPackage; }
            @Override public boolean isEnableDaemonService() { return false; }
        });
        core.addAppLifecycleCallback(new AppLifecycleCallback() {
            @Override public void beforeApplicationOnCreate(String pkg, String process, Application game, int user) {
                if (user != 0 || !InstalledGame.packageName.equals(pkg) || !pkg.equals(process)) return;
                try {
                    byte[] profile = launchProfile.readFully();
                    if (profile.length == 1 && profile[0] == 1) {
                        GameModuleEntry.start(game, apkPath);
                        Log.i("YsmLauncher", "Registered YSM from the installed launcher for " + pkg);
                    }
                } catch (IOException | PackageManager.NameNotFoundException | LinkageError failure) {
                    Log.e("YsmLauncher", "Could not start the model module", failure);
                }
            }
        });
    }

    @Override public void onCreate() {
        super.onCreate();
        if (!InstalledGame.usesPhoneHost()) BlackBoxCore.get().doCreate();
    }

    // 客体可能先于宿主更新自己的 SharedPreferences 缓存，因此用原子文件跨进程传递一次启动设置。
    public void writeLaunchProfile(boolean enabled) throws IOException {
        FileOutputStream out = launchProfile.startWrite();
        try {
            out.write(enabled ? 1 : 0);
            launchProfile.finishWrite(out);
        } catch (IOException failure) {
            launchProfile.failWrite(out);
            throw failure;
        }
    }
}
