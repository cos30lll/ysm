package org.ysm.creator;

/** JDK operations used by the pinned writer and expression engine on Android 8. */
public final class AndroidJdk {
    private AndroidJdk() {}
    private static volatile Object fence;

    public static void reachabilityFence(Object owner) {
        // The volatile publication keeps the owner live through its last native use.
        fence = owner;
        fence = null;
    }

    public static int compareUnsigned(byte[] left, byte[] right) {
        int length = Math.min(left.length, right.length);
        for (int i = 0; i < length; i++) {
            int difference = (left[i] & 255) - (right[i] & 255);
            if (difference != 0) return difference;
        }
        return left.length - right.length;
    }

    public static final class Hex {
        private static final Hex INSTANCE = new Hex();
        private static final String DIGITS = "0123456789abcdef";
        private Hex() {}
        public static Hex of() { return INSTANCE; }

        public String formatHex(byte[] bytes) { return formatHex(bytes, 0, bytes.length); }

        public String formatHex(byte[] bytes, int start, int end) {
            if (start < 0 || end < start || end > bytes.length) throw new IndexOutOfBoundsException();
            char[] result = new char[2 * (end - start)];
            int out = 0;
            for (int i = start; i < end; i++) {
                result[out++] = DIGITS.charAt((bytes[i] & 255) >>> 4);
                result[out++] = DIGITS.charAt(bytes[i] & 15);
            }
            return new String(result);
        }

        public String toHexDigits(long value) {
            char[] result = new char[16];
            for (int i = result.length - 1; i >= 0; i--) {
                result[i] = DIGITS.charAt((int) value & 15);
                value >>>= 4;
            }
            return new String(result);
        }
    }
}
