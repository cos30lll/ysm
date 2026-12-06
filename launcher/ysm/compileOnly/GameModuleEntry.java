package org.ysm.bedrock;

import android.app.Application;
import android.app.Activity;
import android.content.pm.PackageManager;
import java.io.IOException;

/** 编译签名。真正的入口与版本配置由一体版的模块 DEX 提供。 */
public final class GameModuleEntry {
    public static native void start(Application game, String apkPath)
            throws PackageManager.NameNotFoundException, IOException;
    public static native void startPhone(Activity game, String apkPath)
            throws PackageManager.NameNotFoundException, IOException;
}
