package org.ysm.bedrock;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者肩部鹦鹉的两种字符串查询转换为等价的标量比较。 */
final class ShoulderExpressions {
    static final String left = "variable.ysm_left_shoulder_colour",
            right = "variable.ysm_right_shoulder_colour";
    private static final List<String> names =
            Arrays.asList("empty", "red_blue", "blue", "green", "yellow_blue", "gray");
    private static final String variant =
            "ysm\\.(?:left|right)_shoulder_parrot_variant\\b(?:\\s*\\(\\s*\\))?";
    private static final String present =
            "ysm\\.has_(?:left|right)_shoulder_parrot\\b(?:\\s*\\(\\s*\\))?";
    private static final String quote = "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"";
    private static final String atom = "(?:" + variant + "|" + quote + ")";
    private static final String operandPattern =
            "(?:" + ShoulderExpressions.atom + "|\\(\\s*" + ShoulderExpressions.atom + "\\s*\\))";
    private static final Pattern terms =
            Pattern.compile(
                    "(?<![\\w.])("
                            + operandPattern
                            + ")\\s*(==|!=)\\s*("
                            + operandPattern
                            + ")|"
                            + "("
                            + quote
                            + ")|(?<![\\w.])("
                            + present
                            + ")|(?<![\\w.])("
                            + variant
                            + ")",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern direct = Pattern.compile(variant, Pattern.CASE_INSENSITIVE);

    private static String ungroup(String s) {
        s = s.trim();
        while (s.startsWith("(") && s.endsWith(")")) s = s.substring(1, s.length() - 1).trim();
        return s;
    }

    static String variantField(String source) {
        String value = ungroup(source);
        return direct.matcher(value).matches() ? field(value) : null;
    }

    private static String field(String source) {
        return source.toLowerCase(Locale.ROOT).contains("left_shoulder") ? left : right;
    }

    static String name(double code) {
        return code >= 0 && code < names.size() && code == (int) code
                ? names.get((int) code)
                : "empty";
    }

    private static String operand(String text) {
        String atom = ungroup(text);
        if (direct.matcher(atom).matches()) return field(atom);
        // A literal outside the six actual results cannot compare equal to either side.
        return Integer.toString(names.indexOf(atom.substring(1, atom.length() - 1)));
    }

    static String lower(String source) {
        if (!source.toLowerCase(Locale.ROOT).contains("shoulder_parrot")) return source;
        Matcher tokens = terms.matcher(source);
        StringBuffer result = new StringBuffer();
        while (tokens.find()) {
            String replacement = tokens.group();
            if (tokens.group(1) != null) {
                if (variantField(tokens.group(1)) != null || variantField(tokens.group(3)) != null)
                    replacement =
                            "("
                                    + operand(tokens.group(1))
                                    + " "
                                    + tokens.group(2)
                                    + " "
                                    + operand(tokens.group(3))
                                    + ")";
            } else if (tokens.group(5) != null) {
                replacement = "(" + field(tokens.group(5)) + " != 0)";
            } else if (tokens.group(6) != null) {
                throw new IllegalArgumentException("肩鸟变种是字符串，此处需用 == 或 != 与颜色名称或另一侧变种比较");
            }
            tokens.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        return tokens.appendTail(result).toString();
    }
}
