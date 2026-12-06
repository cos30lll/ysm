package org.ysm.bedrock;


import java.security.MessageDigest;
import java.util.regex.Pattern;

/** 从原始作者资源恢复旧缓存缺失的动作及参数，补齐骨骼透明度绑定。 */
final class BoneTransparencyUpgrade {
    static final String handlers = "ysm_bone_transparency_handlers";
    static final String colorHandlers = "ysm_bone_color_handlers";
    private static final Pattern action =
            Pattern.compile("(?i)\\bysm\\.(?:bone_transparency|bone_color)\\s*\\(");

    static String digest(byte[] bytes) throws Exception {
        return java.util.Base64.getEncoder()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
