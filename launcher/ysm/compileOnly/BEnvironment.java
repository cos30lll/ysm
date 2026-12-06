package top.niunaijun.blackbox.core.env;
import java.io.File;
public class BEnvironment {
    public static native File getDataDir(String pkg,int user);
    public static native File getExternalDataFilesDir(String pkg,int user);
}
