package org.ysm.creator;

import java.nio.ByteBuffer;

public final class AndroidBuffers {
    private AndroidBuffers() {}

    /** Absolute bulk read for the QuickBuffers fork on Android 12. */
    public static ByteBuffer get(ByteBuffer source, int index, byte[] target, int offset, int length) {
        source.duplicate().position(index).get(target, offset, length);
        return source;
    }
}
