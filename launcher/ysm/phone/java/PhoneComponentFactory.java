package org.ysm.launcher;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Service;
import android.content.Context;
import android.content.ComponentName;
import org.ysm.launcher.game.InstalledGame;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import dalvik.system.PathClassLoader;

/** 在 :game 进程中使用已核验游戏的类、资源表和本地库命名空间。 */
public final class PhoneComponentFactory extends AppComponentFactory {
    private static int splashTheme;
    private static final String gameActivity = "org.ysm.launcher.PhoneGameActivity";
    private static Context game;
    private static ClassLoader bridge;
    private static String hostApk;

    public static Context gameApplicationBase(Context host) {
        try {
            ApplicationInfo installed = InstalledGame.requirePhoneGame(host);
            game = host.createPackageContext(installed.packageName,
                    Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
            if (!installed.sourceDir.equals(game.getApplicationInfo().sourceDir)) {
                throw new IllegalStateException("Minecraft was updated during startup");
            }
            // 主题引用属于当前游戏自己的资源表，从清单的实际入口取出，升级版本时 ID 可以变化。
            ComponentName main = new ComponentName(installed.packageName, "com.mojang.minecraftpe.MainActivity");
            splashTheme = host.getPackageManager().getActivityInfo(main, 0).getThemeResource();
            hostApk = host.getApplicationInfo().sourceDir;
            final ClassLoader hostClasses = host.getClassLoader();
            // 活动子类需由游戏加载器派生。其余 YSM 类交还宿主加载，多个入口由此共享同一份模块状态。
            bridge = new PathClassLoader(hostApk, game.getClassLoader()) {
                @Override protected Class<?> loadClass(String name, boolean resolve)
                        throws ClassNotFoundException {
                    if (name.startsWith("org.ysm.") && !gameActivity.equals(name)) {
                        return hostClasses.loadClass(name);
                    }
                    return super.loadClass(name, resolve);
                }
            };
            return new PhoneGameContext(host, game);
        } catch (Exception failure) {
            throw new IllegalStateException("无法打开已安装的 Minecraft", failure);
        }
    }

    @Override public Activity instantiateActivity(ClassLoader cl, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (gameActivity.equals(name)) {
            if (bridge == null) throw new IllegalStateException("YSM game process is not initialized");
            return super.instantiateActivity(bridge, name, intent);
        }
        return super.instantiateActivity(cl, name, intent);
    }

    @Override public Service instantiateService(ClassLoader cl, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (game != null && (name.equals("com.mojang.minecraftpe.NotificationListenerService") ||
                name.equals("com.google.firebase.components.ComponentDiscoveryService") ||
                name.equals("com.google.android.datatransport.runtime.backends.TransportBackendDiscovery"))) {
            return super.instantiateService(game.getClassLoader(), name, intent);
        }
        return super.instantiateService(cl, name, intent);
    }

    public static Context activityBase(Context host) {
        Context configured = game.createConfigurationContext(host.getResources().getConfiguration());
        return new PhoneGameContext(host, configured);
    }

    public static int splashTheme() { return splashTheme; }

    public static String hostApk() { return hostApk; }
}
