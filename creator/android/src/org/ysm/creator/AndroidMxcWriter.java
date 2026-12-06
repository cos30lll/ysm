package org.ysm.creator;

import com.elfmcys.ysm.natives.NativeRuntime;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;

public final class AndroidMxcWriter {
    private AndroidMxcWriter() {}

    /** 调用方提供私有编译目录和新的输出路径，反射调用依赖此签名。 */
    public static String export(File library, File source, File scratch, File destination, Callable<byte[]> preview)
            throws Exception {
        System.load(library.getCanonicalPath());
        NativeRuntime.initialize(new NativeRuntime.JavaConfig(3));
        Path output = destination.getCanonicalFile().toPath();
        Path author = source.getCanonicalFile().toPath();
        if (output.startsWith(author) || Files.exists(output)) throw new IOException("Choose a new output outside the source");

        // 编译缓存和用户选择的存储卷可能不同。校验和最终移动必须使用目标卷上的临时文件。
        Path stage = Files.createTempDirectory(output.getParent(), ".ysm-author-");
        Path publicationFile = stage.resolve("verified.mxc");
        try {
            return MxcPublication.publish(author, scratch.toPath(), "android-author", publicationFile, output, preview);
        } finally {
            Files.deleteIfExists(publicationFile);
            Files.deleteIfExists(stage);
        }
    }
}
