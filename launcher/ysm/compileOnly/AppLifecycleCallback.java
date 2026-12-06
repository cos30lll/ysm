package top.niunaijun.blackbox.app.configuration;

import android.app.Application;

/** Compile-only signature of the public BlackBox 2.1.0 lifecycle callback. */
public class AppLifecycleCallback {
    public void beforeApplicationOnCreate(String pkg, String process, Application app, int user) {}
}
