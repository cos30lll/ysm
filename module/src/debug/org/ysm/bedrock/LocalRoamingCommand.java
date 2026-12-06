package org.ysm.bedrock;


import org.json.JSONObject;

import java.util.LinkedHashSet;
import java.util.Set;

/** 处理当前模型的本地漫游命令，将作者可识别的变量写入现有模型会话。 */
final class LocalRoamingCommand {
    static String family(JSONObject metadata, String source) {
        return source.isEmpty()
                ? metadata.optString("name") + "/" + metadata.optString("authors") + "/"
                : source + "/";
    }

    static String argument(String input) {
        input = input.trim();
        if (input.isEmpty()) throw new IllegalArgumentException("请提供名称");
        if (input.charAt(0) != '"' && input.charAt(0) != '\'') return input;
        char quote = input.charAt(0);
        StringBuilder result = new StringBuilder();
        for (int i = 1; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == quote && i == input.length() - 1) return result.toString();
            if (c == quote) break;
            if (c == '\\') {
                if (++i >= input.length()) break;
                c = input.charAt(i);
                if (c != quote && c != '\\') break;
            }
            result.append(c);
        }
        throw new IllegalArgumentException("名称引号不匹配");
    }

    static String[] namedExpression(String input) {
        input = input.trim();
        if (input.isEmpty()) throw new IllegalArgumentException("请提供监视名称和表达式");
        char first = input.charAt(0);
        boolean quoted = first == '"' || first == '\'';
        int end = quoted ? 1 : 0;
        while (end < input.length()) {
            char ch = input.charAt(end);
            if (!quoted && Character.isWhitespace(ch)) break;
            end++;
            if (quoted && ch == '\\' && end < input.length()) end++;
            else if (quoted && ch == first) break;
        }
        if (end >= input.length() || !Character.isWhitespace(input.charAt(end)))
            throw new IllegalArgumentException("请提供监视名称和表达式");
        String name = argument(input.substring(0, end)), source = input.substring(end).trim();
        if (name.trim().isEmpty() || source.isEmpty())
            throw new IllegalArgumentException("请提供监视名称和表达式");
        return new String[] {name, source};
    }

    static Set<String> keys(Set<String> stored, String family) {
        Set<String> result = new LinkedHashSet<>();
        for (String key : stored)
            if (key.startsWith(family + "variable.roaming.")
                    && !RouletteForms.route(key.substring(family.length())).isEmpty())
                result.add(key);
        return result;
    }
}
