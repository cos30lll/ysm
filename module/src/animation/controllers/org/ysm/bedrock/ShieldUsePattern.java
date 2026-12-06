package org.ysm.bedrock;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 描述可支持的盾牌控制程序及其作者指定的资源和变量名。 */
final class ShieldUsePattern {
    private static final String controllerSlot = "@player_ctrl_use.molang";
    private static final Pattern token =
            Pattern.compile(
                    "//[^\\r\\n]*|'[^'\\r\\n]*'|\\s+|\\$?[A-Za-z_][A-Za-z0-9_]*|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)|==|&&|(?s:.)");
    private static final Pattern name = Pattern.compile("[a-z_][a-z0-9_]*");
    private static final int programLength = 361;
    private static final String programDigest = "Na6BvYZcg8G7vBVvyTZ2FDNFTRTDQb3aqdMvcOWwqT0=";

    // 同一套控制器允许作者重命名变量、动画、声音和按键。位置按规范化后的词序计数。
    private static final class Capture {
        final String role;
        final int[] positions;

        Capture(String role, int... positions) {
            this.role = role;
            this.positions = positions;
        }
    }

    private static final Capture[] captures = {
        new Capture("$counter", 17, 21, 27, 95, 124, 153, 177, 229, 263, 297, 328, 352),
        new Capture("$stage", 89, 118, 147, 183, 215, 249, 283, 344),
        new Capture("$random", 34, 47),
        new Capture("$sound1", 56), new Capture("$key1", 58),
        new Capture("$sound2", 70), new Capture("$key2", 72),
        new Capture("$hit1", 199), new Capture("$hit2", 169),
        new Capture("$hit3", 111), new Capture("$hit4", 140),
        new Capture("$ready2", 237), new Capture("$ready3", 271), new Capture("$ready4", 305)
    };

    final String state;
    final String[] hit, ready, sounds, keys;

    private ShieldUsePattern(Map<String, String> bound) {
        state = bound.get("$stage");
        hit =
                new String[] {
                    bound.get("$hit1"), bound.get("$hit2"), bound.get("$hit3"), bound.get("$hit4")
                };
        ready = new String[] {bound.get("$ready2"), bound.get("$ready3"), bound.get("$ready4")};
        sounds = new String[] {bound.get("$sound1"), bound.get("$sound2")};
        keys = new String[] {bound.get("$key1"), bound.get("$key2")};
    }

    static boolean slot(String path) {
        return path.endsWith(controllerSlot);
    }

    private static List<String> tokens(String source, int maximum) {
        List<String> out = new ArrayList<>();
        Matcher matcher = token.matcher(source);
        while (matcher.find()) {
            String s = matcher.group();
            if (s.equals("\uFEFF") || Character.isWhitespace(s.charAt(0)) || s.startsWith("//"))
                continue;
            if (out.size() == maximum) {
                out.add("");
                return out;
            }
            if (s.charAt(0) != 39) s = s.toLowerCase(Locale.ROOT);
            if (Character.isDigit(s.charAt(0)) || s.length() > 1 && s.charAt(0) == '.')
                s = new java.math.BigDecimal(s).stripTrailingZeros().toPlainString();
            out.add(s);
        }
        for (int i = 0; i + 1 < out.size(); i++)
            if (out.get(i + 1).equals(".") && (i == 0 || !out.get(i - 1).equals("."))) {
                if (out.get(i).equals("variable")) out.set(i, "v");
                else if (out.get(i).equals("query")) out.set(i, "q");
            }
        return out;
    }

    static ShieldUsePattern parse(String source) throws Exception {
        List<String> input = tokens(source, programLength);
        if (input.size() != programLength) return null;
        Map<String, String> bound = new HashMap<>();
        for (Capture capture : captures) {
            String actual = input.get(capture.positions[0]);
            for (int index : capture.positions) {
                if (!input.get(index).equals(actual)) return null;
                input.set(index, capture.role);
            }
            if (capture.role.equals("$counter") || capture.role.equals("$stage") || capture.role.equals("$random")) {
                if (!name.matcher(actual).matches()) return null;
                bound.put(capture.role, actual);
            } else {
                if (actual.length() < 3 || actual.charAt(0) != 39 || actual.charAt(actual.length() - 1) != 39)
                    return null;
                bound.put(capture.role, actual.substring(1, actual.length() - 1));
            }
        }
        // 长度前缀使任意词序列的边界明确；摘要只识别已支持的控制流程。
        StringBuilder program = new StringBuilder();
        for (String word : input) program.append(word.length()).append(':').append(word);
        if (!programDigest.equals(BoneTransparencyUpgrade.digest(program.toString().getBytes(StandardCharsets.UTF_8))))
            return null;
        if (new HashSet<>(
                                Arrays.asList(
                                        bound.get("$counter"),
                                        bound.get("$stage"),
                                        bound.get("$random")))
                        .size()
                != 3) return null;
        return new ShieldUsePattern(bound);
    }

    /** Read stage writes only from the variable captured in the controller. */
    static int advance(String source, String state) {
        List<String> v = tokens(source, 6);
        if (v.size() != 6
                || !v.get(0).equals("v")
                || !v.get(1).equals(".")
                || !v.get(2).equals(state)
                || !v.get(3).equals("=")
                || !v.get(5).equals(";")) return -1;
        switch (v.get(4)) {
            case "0":
                return 0;
            case "2":
                return 2;
            case "3":
                return 3;
            case "4":
                return 4;
            default:
                return -1;
        }
    }
}
