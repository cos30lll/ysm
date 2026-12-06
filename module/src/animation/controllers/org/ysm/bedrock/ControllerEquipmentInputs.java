package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析控制器里的物品标识检查，并映射基岩版缺少的 Java 版集成条件。 */
final class ControllerEquipmentInputs {
    private static final String slot = "(mainhand|offhand|head|chest|legs|feet)";
    private static final String id = "[a-z0-9_.-]+:[a-z0-9_./-]+";
    private static final String string = "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"";
    private static final Pattern call =
            Pattern.compile(
                    string
                            + "|(?<![\\w.])ctrl\\.(hold|armor)\\s*\\(\\s*['\"]"
                            + ControllerEquipmentInputs.slot
                            + "['\"]\\s*,\\s*['\"]\\$("
                            + ControllerEquipmentInputs.id
                            + ")['\"]\\s*\\)"
                            + "|(?<![\\w.])ctrl\\.(parcool_state|slashblade_animation|tac_hold_gun|carryon_is_princess)\\b(?:\\s*\\(\\s*\\)|(?!\\s*\\())"
                            + "|(?<![\\w.])ysm\\.(has_any_curios)\\s*\\(\\s*['\"][a-z0-9_]+['\"](?:\\s*,\\s*['\"]"
                            + ControllerEquipmentInputs.id
                            + "['\"])+\\s*\\)",
                    Pattern.CASE_INSENSITIVE);
    private static final String prefix = "variable.ysm_equipped_";
    private static final Pattern field = Pattern.compile(Pattern.quote(prefix) + "[0-5]_[0-9a-f]+");
    private static final String hex = "0123456789abcdef";
    private static final java.util.List<String> slots =
            java.util.Arrays.asList("mainhand", "offhand", "head", "chest", "legs", "feet");

    static String lower(String input) {
        Matcher matches = call.matcher(input);
        StringBuffer out = new StringBuffer();
        while (matches.find()) {
            String replacement;
            if (matches.group(1) != null) {
                int slot = slots.indexOf(matches.group(2).toLowerCase(Locale.ROOT));
                boolean armor = matches.group(1).equalsIgnoreCase("armor");
                if (armor != (slot >= 2)) continue;
                String id = matches.group(3);
                // Resource locations are case-sensitive. A mixed-case filter cannot match a
                // registry ID.
                if (!id.equals(id.toLowerCase(Locale.ROOT))) replacement = "0";
                else {
                    StringBuilder field = new StringBuilder(prefix).append(slot).append('_');
                    for (int i = 0; i < id.length(); i++) {
                        int c = id.charAt(i);
                        field.append(hex.charAt(c >>> 4)).append(hex.charAt(c & 15));
                    }
                    replacement = "(" + field + " > 0)";
                }
            } else if (matches.group(4) != null) {
                String name = matches.group(4).toLowerCase(Locale.ROOT);
                replacement =
                        name.equals("parcool_state") || name.equals("slashblade_animation")
                                ? "''"
                                : "0";
            } else if (matches.group(5) != null) replacement = "0";
            else continue;
            matches.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        return matches.appendTail(out).toString();
    }

    static void bind(JSONObject controllers, JSONObject scripts) throws org.json.JSONException {
        if (controllers == null) return;
        JSONArray pre = scripts.getJSONArray("pre_animation");
        TreeSet<String> fields = new TreeSet<>();
        for (Object source : new Object[] {controllers, pre}) {
            Matcher references = ControllerEquipmentInputs.field.matcher(source.toString());
            while (references.find()) fields.add(references.group());
        }
        if (fields.isEmpty()) return;
        JSONArray ordered = new JSONArray();
        for (String field : fields) ordered.put(field + " = -818.75;");
        for (int i = 0; i < pre.length(); i++) ordered.put(pre.get(i));
        scripts.put("pre_animation", ordered);
    }
}
