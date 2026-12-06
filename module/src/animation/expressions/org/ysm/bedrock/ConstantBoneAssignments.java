package org.ysm.bedrock;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 求出作者骨骼上一连串无条件常量赋值之后的最终数值。 */
final class ConstantBoneAssignments {
    static final String cacheVersion = "ysm_constant_bone_assignments_version";
    private static final String number =
            "[-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?";
    private static final Pattern write =
            Pattern.compile(
                    "\\s*((?:v|variable)\\.[a-z_][a-z0-9_]*(?:\\.[a-z_][a-z0-9_]*)*)\\s*=\\s*("
                            + number
                            + ")\\s*(?:;|$)",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern returnPattern =
            Pattern.compile("\\s*return\\s+(" + number + ")\\s*;?\\s*", Pattern.CASE_INSENSITIVE);

    private static String result(String source, boolean allowReturn) {
        if (source.indexOf(';') < 0 || source.indexOf('=') < 0) return null;
        Matcher write = ConstantBoneAssignments.write.matcher(source);
        int start = 0, count = 0;
        String last = null;
        while (start < source.length() && write.region(start, source.length()).lookingAt()) {
            last = write.group(2);
            if (!Float.isFinite(Float.parseFloat(last))) return null;
            count++;
            start = write.end();
        }
        if (count < 2) return null;
        if (start == source.length() || source.substring(start).trim().isEmpty()) return last;
        if (!allowReturn) return null;
        Matcher explicit = returnPattern.matcher(source).region(start, source.length());
        return explicit.matches() && Float.isFinite(Float.parseFloat(explicit.group(1)))
                ? explicit.group(1)
                : null;
    }

    static String host(String source) {
        String value = result(source, false);
        if (value == null) return source;
        // YSM returns the last assignment. Bedrock 1.16 requires an explicit return for a complex
        // scalar. Keep every write as authored and terminate a bare final statement in old sources.
        String program = source.trim();
        return program + (program.endsWith(";") ? "" : ";") + " return " + value + ";";
    }

    static String visual(String source) {
        // The host executes the writes once in its own animation. Replay only the resulting number.
        return result(source, true);
    }
}
