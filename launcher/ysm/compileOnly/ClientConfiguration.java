package top.niunaijun.blackbox.app.configuration;

/** Compile-only signatures of the BlackBox 2.1.0 host configuration. */
public abstract class ClientConfiguration {
    public abstract String getHostPackageName();
    public boolean isEnableDaemonService() { return true; }
}
