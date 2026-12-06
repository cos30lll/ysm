package org.ysm.bedrock;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;

/** Java 与游戏资源重载线程之间的 JNI 接口。函数表在任何资源或交互功能启用前安装。 */
final class ResourceReload {
    static final int queued = 1;
    static final int submitted = 2;
    static volatile WeakReference<ModelLibraryController> front = new WeakReference<>(null);

    static native boolean configureVersion(String version, String configText);

    /** 正值为本次重载的票号，可交给 status 查询游戏线程的执行结果。 */
    static native int request();

    static native int status(int ticket);

    static native float[] readObservations();

    static native void clearObservations();

    static native boolean motorEnabled(boolean enabled);

    static native long motorStatus();

    static native boolean attachChat();

    private static native boolean bindActors(int mask);

    private static native boolean bindGrips(int right, int left);

    /** 游戏聊天回调可能晚于 Activity 销毁。仅把命令交给仍在前台的目录。 */
    private static boolean localCommand(byte[] utf8) {
        ModelLibraryController catalog = front.get();
        if (catalog == null) return false;
        catalog.chat(new String(utf8, StandardCharsets.UTF_8));
        return true;
    }

    /** 位序与原生实体渲染器共享。基础位表示已选中模型，其余位取决于模型提供的实体文件。 */
    private static int actorMask(File active) {
        int mask = 1;
        if (new File(active, "entity/boat.entity.json").isFile()) mask |= 2;
        if (new File(active, "entity/thrown_trident.entity.json").isFile()) mask |= 4;
        if (new File(active, "entity/fireworks_rocket.entity.json").isFile()) mask |= 8;
        if (new File(active, "entity/chest_boat.entity.json").isFile()) mask |= 16;
        return mask;
    }

    static boolean setActors(File active, boolean selected) {
        boolean ready = bindActors(selected ? actorMask(active) : 0);
        int right = 0;
        int left = 0;
        File index = new File(active, HandAttachmentPoints.markerFileName);
        // 旧资源包可能没有握点索引。切回原版或读取失败时仍需把上一模型的两个握点清零。
        if (ready && selected && index.isFile()) {
            try {
                String[] counts = ResourcePackStore.read(index).trim().split("\\s+");
                if (counts.length != 2) throw new IOException("握点索引需要左右手两个数量");
                int rightCount = Integer.parseInt(counts[0]);
                left = Integer.parseInt(counts[1]);
                right = rightCount;
            } catch (IOException | NumberFormatException failure) {
                Log.w(Entry.logTag, "无法读取世界握点索引", failure);
            }
        }
        if (!bindGrips(right, left)) Log.w(Entry.logTag, "无法绑定世界手持物握点");
        return ready;
    }

    private ResourceReload() {}
}
