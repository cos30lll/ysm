package top.niunaijun.blackbox;
import top.niunaijun.blackbox.entity.pm.InstallResult;
import android.content.Context;
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;

/** Compile-only signatures for the unchanged runtime supplied by BlackBox64 2.1.0. */
public abstract class BlackBoxCore {
    public static native BlackBoxCore get();
    public abstract void doAttachBaseContext(Context base, ClientConfiguration config);
    public abstract void doCreate();
    public abstract void addAppLifecycleCallback(AppLifecycleCallback listener);
    public abstract boolean isInstalled(String pkg, int user);
    public abstract InstallResult installPackageAsUser(String pkg, int user);
    public abstract boolean isInstalledXposedModule(String pkg);
    public abstract InstallResult installXPModule(String pkg);
    public abstract boolean isModuleEnable(String pkg);
    public abstract void setModuleEnable(String pkg, boolean enabled);
    public abstract boolean isXPEnable();
    public abstract void setXPEnable(boolean enabled);
    public abstract void stopPackage(String pkg, int user);
    public abstract boolean launchApk(String pkg, int user);
}
