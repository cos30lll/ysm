package com.elfmcys.ysm.buffer;

import java.lang.ref.Reference;
import java.nio.ByteBuffer;

/** Android NIO views preserve the upstream storage lifetime without requiring Netty Unsafe. */
public final class UniBufferIO {
    private UniBufferIO() {}

    private static ByteBuffer range(UniBuffer buffer, int offset, int length) {
        if (offset < 0 || length < 0 || offset > buffer.size() - length) throw new IndexOutOfBoundsException();
        ByteBuffer view = buffer.nio();
        view.position(offset).limit(offset + length);
        return view;
    }

    public static void copy(UniBuffer source, int sourceOffset, UniBuffer target, int targetOffset, int length) {
        try {
            range(target, targetOffset, length).put(range(source, sourceOffset, length));
        } finally {
            Reference.reachabilityFence(source);
            Reference.reachabilityFence(target);
        }
    }

    public static boolean equals(UniBuffer source, int sourceOffset, byte[] target, int targetOffset, int length) {
        try {
            return range(source, sourceOffset, length).equals(ByteBuffer.wrap(target, targetOffset, length));
        } finally {
            Reference.reachabilityFence(source);
        }
    }

    public static boolean equals(UniBuffer left, int leftOffset, UniBuffer right, int rightOffset, int length) {
        try {
            return range(left, leftOffset, length).equals(range(right, rightOffset, length));
        } finally {
            Reference.reachabilityFence(left);
            Reference.reachabilityFence(right);
        }
    }
}
