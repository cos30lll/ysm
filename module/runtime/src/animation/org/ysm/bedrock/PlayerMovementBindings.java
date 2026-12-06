package org.ysm.bedrock;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将已导入的移动表达式映射到本版引擎的载具、攀爬和玩家状态查询。 */
final class PlayerMovementBindings {
    private static final String targetBinding = "variable.ysm_locomotion = ";
    private static final String oldRide =
            "query.is_riding ? (query.has_any_family('ysm:riding_boat') ? 5 : "
                    + "(query.has_any_family('ysm:riding_pig') ? 4 : 6))";
    private static final String oldFoot = "(query.is_wall_climbing ? 2 : 0);";
    private static final String currentBinding =
            targetBinding
                    + "query.is_riding ? (query.has_any_family('ysm:riding_boat') ? 5 : "
                    + "(query.has_any_family('ysm:riding_pig') ? 4 : (query.has_any_family('ysm:riding_mount') ? 6 : 7)))"
                    + " : (query.has_any_family('ysm:riptide') ? 3 : (query.has_any_family('ysm:climbable') ? 2 : "
                    + "(query.has_any_family('ysm:flying') ? 1 : 0)));";
    private static final Pattern riderPattern =
            Pattern.compile("(variable\\.ysm_rider_([0-9a-f]+))\\s*=\\s*-819\\.75;");

    static String bind(String line) {
        String result =
                line.replace(targetBinding + oldRide + " : " + oldFoot, currentBinding)
                        .replace(targetBinding + "query.is_riding ? 6 : " + oldFoot, currentBinding)
                        .replace(targetBinding + "0;", currentBinding);
        Matcher m = riderPattern.matcher(result);
        if (!m.find()) return result;
        StringBuffer output = new StringBuffer();
        do {
            String hex = m.group(2);
            if ((hex.length() & 1) != 0) continue;
            StringBuilder id = new StringBuilder();
            for (int i = 0; i < hex.length(); i += 2)
                id.append((char) Integer.parseInt(hex.substring(i, i + 2), 16));
            if (!id.toString().matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) continue;
            m.appendReplacement(
                    output,
                    Matcher.quoteReplacement(
                            m.group(1)
                                    + " = query.is_riding && query.has_any_family('ysm:ride/"
                                    + id
                                    + "');"));
        } while (m.find());
        return m.appendTail(output).toString();
    }

    private PlayerMovementBindings() {}
}
