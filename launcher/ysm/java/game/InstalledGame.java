package org.ysm.launcher.game;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Properties;

/** 按已装 Minecraft 的版本读取宿主自带的配置。在手机上加载游戏代码前，还要核对原包身份。 */
public final class InstalledGame {
    public static final String packageName = "com.mojang.minecraftpe";
    private static String verifiedApkPath;

    private InstalledGame() {}

    public static boolean usesPhoneHost() {
        return Build.VERSION.SDK_INT >= 33;
    }

    /** 首页展示系统已安装的版本；用户点击启动时重新查询，避免沿用显示阶段的结果。 */
    public static String displayVersion(Context host) {
        try {
            String version = host.getPackageManager().getPackageInfo(packageName, 0).versionName;
            return version == null ? "" : version;
        } catch (PackageManager.NameNotFoundException missing) {
            return "";
        }
    }

    /** versionName 来自系统包管理器。保留每个数字段的前导零，确保文件名与发行版本完全一致。 */
    static String configuredDigest(Context host, String versionName) throws IOException {
        if (versionName == null || !versionName.matches("[0-9]+(?:\\.[0-9]+)+")) {
            throw new IOException("无法识别游戏版本 " + versionName);
        }
        String asset = "config/" + versionName + ".cfg";
        Properties config = new Properties();
        try (InputStreamReader reader = new InputStreamReader(host.getAssets().open(asset), StandardCharsets.UTF_8)) {
            config.load(reader);
        }
        String digest = config.getProperty("gameApkSha256", "").trim();
        if (!versionName.equals(config.getProperty("version", "").trim()) || !digest.matches("[a-fA-F0-9]{64}")) {
            throw new IOException("游戏配置中的版本或原包摘要有误 " + asset);
        }
        return digest;
    }

    /** :game 是独立进程，必须自行校验。同一进程可复用系统安装目录，更换 APK 会分配新路径。 */
    public static ApplicationInfo requirePhoneGame(Context host) throws IOException, PackageManager.NameNotFoundException {
        PackageInfo game = host.getPackageManager().getPackageInfo(packageName, 0);
        return verifyPhoneApk(game.applicationInfo, configuredDigest(host, game.versionName));
    }

    static synchronized ApplicationInfo verifyPhoneApk(ApplicationInfo app, String expectedDigest) throws IOException {
        if (app == null || app.sourceDir == null || (app.splitSourceDirs != null && app.splitSourceDirs.length != 0)) {
            throw new IOException("手机启动需要完整的 ARM64 Minecraft APK");
        }
        if (app.sourceDir.equals(verifiedApkPath)) return app;
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        try (FileInputStream input = new FileInputStream(app.sourceDir)) {
            byte[] buffer = new byte[256 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) sha256.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : sha256.digest()) {
            hex.append(Character.forDigit((value & 255) >>> 4, 16));
            hex.append(Character.forDigit(value & 15, 16));
        }
        if (!expectedDigest.equalsIgnoreCase(hex.toString())) throw new IOException("Minecraft 原包摘要不匹配");
        verifiedApkPath = app.sourceDir;
        return app;
    }

    /** 两种启动方式复用同一份模型、资源包和存档目录。 */
    public static File gameData(Context host) {
        return new File(host.getDataDir(), "blackbox/data/user/0/" + packageName);
    }

    public static File externalFiles(Context host) {
        File base = host.getExternalFilesDir("blackbox");
        return base == null ? null : new File(base, "storage/emulated/0/Android/data/" + packageName + "/files");
    }
}
