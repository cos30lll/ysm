package org.ysm.bedrock;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** 通过 JNI 调用 ARM64 模型格式库，展开作者模型、纹理与动作资源。 */
final class BinaryModels {
    private BinaryModels() {}
    static void stage(File model, File privateDirectory) throws IOException {
        long size = Files.size(model.toPath());
        if (size <= 0 || size > 128L * 1024 * 1024) throw new IOException("Model exceeds YSM import bounds");
        try {
            load(Files.readAllBytes(model.toPath()), privateDirectory.getAbsolutePath());
        } catch (UnsatisfiedLinkError error) {
            throw new IOException("YSM binary importer has not been loaded", error);
        }
    }
    static native void load(byte[] model, String privateDirectory) throws IOException;
    static native byte[] texturePng(byte[] source) throws IOException;
    static native void verifyAuthorExport(byte[] pathUtf8, byte[] originalDigest) throws IOException;
    static native String blake3File(byte[] pathUtf8) throws IOException;
}
