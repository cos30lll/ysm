package org.ysm.launcher.game;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;
import java.io.IOException;
import org.ysm.launcher.YsmApplication;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.entity.pm.InstallResult;

/** 准备游戏、模型设置和客体进程。调用方在工作线程执行安装与摘要核对。 */
public final class GameLauncher {
    public static final String enableModelsExtra = "org.ysm.launcher.ENABLE_MODELS";
    // Android 用 applicationId 匹配已安装的独立模组，升级时沿用原包名以保留安装状态。
    private static final String modulePackage = "org.ysm.bedrock119";
    private static final int guestUser = 0;
    private final Activity host;
    private final SharedPreferences settings;

    /** 状态值与本地启动界面的提示序号对应。 */
    public static final class LaunchIssue extends Exception {
        static final int missingGame = 2;
        static final int missingModule = 3;
        static final int unsupportedGame = 4;
        static final int startFailed = 5;
        public final int status;

        LaunchIssue(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public GameLauncher(Activity host, SharedPreferences settings) {
        this.host = host;
        this.settings = settings;
    }

    public void setModelsEnabled(boolean enabled) throws Exception {
        if (!(host.getApplication() instanceof YsmApplication)) configureExternalModule(enabled);
        if (!settings.edit().putBoolean("enabled", enabled).commit()) {
            throw new IOException("无法保存启动器设置");
        }
    }

    public void launch(boolean enabled) throws Exception {
        PackageInfo game = installed(InstalledGame.packageName, LaunchIssue.missingGame);
        boolean phoneHost = host.getApplication() instanceof YsmApplication && InstalledGame.usesPhoneHost();
        try {
            String digest = InstalledGame.configuredDigest(host, game.versionName);
            if (phoneHost) InstalledGame.verifyPhoneApk(game.applicationInfo, digest);
        } catch (IOException mismatch) {
            throw new LaunchIssue(LaunchIssue.unsupportedGame, game.versionName + " (" + mismatch.getMessage() + ")");
        }
        if (phoneHost) {
            Intent play = new Intent(Intent.ACTION_MAIN).setClassName(host, "org.ysm.launcher.PhoneGameActivity");
            host.startActivity(play.putExtra(enableModelsExtra, enabled));
        } else {
            launchVirtualGame(game, enabled);
        }
        Log.i("YsmLauncher", "启动 Minecraft " + game.versionName + "，启用 YSM=" + enabled);
    }

    private PackageInfo installed(String name, int status) throws LaunchIssue {
        try {
            return host.getPackageManager().getPackageInfo(name, 0);
        } catch (PackageManager.NameNotFoundException missing) {
            throw new LaunchIssue(status, name);
        }
    }

    private static String installStamp(PackageInfo info) {
        return info.lastUpdateTime + "|" + info.applicationInfo.sourceDir;
    }

    private static void requireInstall(InstallResult result) throws IOException {
        if (result == null || !result.success) {
            throw new IOException(result == null ? "BlackBox 安装服务不可用" : result.msg);
        }
    }

    private void configureExternalModule(boolean enabled) throws Exception {
        BlackBoxCore core = BlackBoxCore.get();
        if (enabled) {
            String stamp = installStamp(installed(modulePackage, LaunchIssue.missingModule));
            if (!core.isInstalledXposedModule(modulePackage) || !stamp.equals(settings.getString("module", ""))) {
                requireInstall(core.installXPModule(modulePackage));
                settings.edit().putString("module", stamp).commit();
            }
            if (!core.isXPEnable()) core.setXPEnable(true);
        }
        if (core.isInstalledXposedModule(modulePackage) && core.isModuleEnable(modulePackage) != enabled) {
            core.setModuleEnable(modulePackage, enabled);
        }
        if (core.isModuleEnable(modulePackage) != enabled || (enabled && !core.isXPEnable())) {
            throw new IOException("BlackBox 未能应用 YSM 模组设置");
        }
    }

    private void launchVirtualGame(PackageInfo game, boolean enabled) throws Exception {
        BlackBoxCore core = BlackBoxCore.get();
        String gameName = InstalledGame.packageName;
        String gameStamp = installStamp(game);
        if (!core.isInstalled(gameName, guestUser) || !gameStamp.equals(settings.getString("game", ""))) {
            requireInstall(core.installPackageAsUser(gameName, guestUser));
            settings.edit().putString("game", gameStamp).commit();
        }
        String moduleStamp;
        if (host.getApplication() instanceof YsmApplication) {
            // 旧三包版可能在 BlackBox 里留着同一模块。切换到一体版后由宿主注册一次即可。
            if (core.isInstalledXposedModule(modulePackage) && core.isModuleEnable(modulePackage)) {
                core.setModuleEnable(modulePackage, false);
                if (core.isModuleEnable(modulePackage)) throw new IOException("无法关闭旧版 YSM 模块");
            }
            ((YsmApplication) host.getApplication()).writeLaunchProfile(enabled);
            moduleStamp = installStamp(installed(host.getPackageName(), LaunchIssue.startFailed));
        } else {
            configureExternalModule(enabled);
            moduleStamp = settings.getString("module", "");
        }
        // 仅在安装包或启用状态变化时重启客体，让旧进程释放上一套模型和渲染资源。
        String profile = gameStamp + "|" + enabled + "|" + (enabled ? moduleStamp : "");
        if (!profile.equals(settings.getString("lastLaunch", ""))) core.stopPackage(gameName, guestUser);
        if (!enabled) {
            ActivePacks.removeModelPacks(BEnvironment.getDataDir(gameName, guestUser));
            ActivePacks.removeModelPacks(BEnvironment.getExternalDataFilesDir(gameName, guestUser));
        }
        if (!core.launchApk(gameName, guestUser)) throw new IOException("未找到 Minecraft 启动 Activity");
        settings.edit().putString("lastLaunch", profile).commit();
    }
}
