package org.ysm.bedrock;



import org.json.JSONArray;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;

/** 将作者弹簧表达式注册为具有稳定标识的游戏动画通道，按调用顺序生成绑定语句。 */
public final class BedrockActionRuntime {

    public static final class Bindings {
        private static final String call = "ysm.second_order(";
        private final Map<Integer, List<String>> bindings = new TreeMap<>();

        public Bindings() {}

        public Bindings(Bindings other) {
            bindings.putAll(other.bindings);
        }

        public void adopt(Bindings other) {
            bindings.putAll(other.bindings);
        }

        public String translate(String value) {
            value =
                    PlayerRelativeMovement.lower(
                            PlayerItemExpressions.lower(ShoulderExpressions.lower(value)));
            int start;
            while ((start = value.indexOf(call)) >= 0) {
                int depth = 0, begin = start + call.length(), end = begin;
                char quote = 0;
                List<String> args = new ArrayList<>();
                for (; end < value.length(); end++) {
                    char c = value.charAt(end);
                    if (quote != 0) {
                        if (c == quote) quote = 0;
                    } else if (c == '\'' || c == '"') quote = c;
                    else if (c == '(') depth++;
                    else if (c == ')' && depth == 0) break;
                    else if (c == ')') depth--;
                    else if (c == ',' && depth == 0) {
                        args.add(value.substring(begin, end).trim());
                        begin = end + 1;
                    }
                }
                if (end == value.length())
                    throw new IllegalArgumentException("Unclosed ysm.second_order");
                args.add(value.substring(begin, end).trim());
                if (args.size() != 5 || !args.get(0).matches("('[^']+'|\"[^\"]+\")")) {
                    throw new IllegalArgumentException(
                            "Expected a named five-argument ysm.second_order");
                }
                String key = args.get(0).substring(1, args.get(0).length() - 1);
                args.set(0, key);
                for (int i = 1; i <= 4; i++) {
                    String arg =
                            args.get(i)
                                    .replaceAll("\\bysm\\.ground_speed2\\b", "query.ground_speed")
                                    .replace("ysm.is_close_eyes", "variable.is_blinking");
                    if (arg.contains("ysm."))
                        throw new IllegalArgumentException("Unsupported spring input " + arg);
                    args.set(i, arg);
                }
                CRC32 crc = new CRC32();
                crc.update(key.getBytes(StandardCharsets.UTF_8));
                int id = (int) (crc.getValue() & 0xffffff);
                List<String> previous = bindings.get(id);
                if (previous != null && !previous.equals(args))
                    throw new IllegalArgumentException("Conflicting spring " + key);
                bindings.put(id, args);
                value =
                        value.substring(0, start)
                                + "variable.ysm_spring_"
                                + id
                                + value.substring(end + 1);
            }
            return value;
        }

        public void appendTo(JSONArray pre) {
            appendTo(pre, false);
        }

        void appendTo(JSONArray pre, boolean playerEvent) {
            if (bindings.isEmpty()) return;
            pre.put("variable.ysm_phy_dt = query.delta_time;");
            pre.put("variable.ysm_phy_clock = query.life_time;");
            for (Map.Entry<Integer, List<String>> binding : bindings.entrySet()) {
                int id = binding.getKey();
                List<String> args = binding.getValue();
                // Both signs fit the Bedrock float slot exactly. Event calls select the
                // previous-input update order and share the same named channel state.
                pre.put("variable.ysm_phy_channel = " + (playerEvent ? -1 - id : id) + ";");
                String[] slots = {"frequency", "damping", "response"};
                for (int i = 0; i < slots.length; i++)
                    pre.put("variable.ysm_phy_" + slots[i] + " = " + args.get(i + 2) + ";");
                pre.put("variable.ysm_phy_step = " + args.get(1) + ";");
                pre.put("variable.ysm_spring_" + id + " = variable.ysm_phy_step;");
            }
        }
    }

    // Called by native on the thread evaluating this player's pre_animation program.
}
