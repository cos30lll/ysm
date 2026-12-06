package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析作者动画轨道和控制器条件中的装备查询与当前材质查询。 */
final class PlayerItemExpressions {
    static final String main = "variable.ysm_mainhand_charged_crossbow";
    static final String off = "variable.ysm_offhand_charged_crossbow";
    static final String fishing = "variable.ysm_is_fishing";
    static final String armor = "variable.ysm_armor_value";
    static final String elytra = "variable.ysm_has_elytra";
    private static final String[] slots = {
        "has_helmet", "has_chest_plate", "has_leggings", "has_boots"
    };
    static final String skin = "variable.ysm_skin_is_";
    private static final Pattern input =
            Pattern.compile(
                    "\\bvariable\\.ysm_(has_helmet|has_chest_plate|has_leggings|has_boots|has_elytra|armor_value|skin_is_[a-z0-9_]+|named_(?:mainhand|offhand)_[a-z0-9_]+)\\b");
    private static final String quoted = "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"";
    private static final Pattern heldItem =
            Pattern.compile(
                    quoted
                            + "|(?<![\\w.])(?i:ctrl\\.hold)\\s*\\(\\s*(['\"])(?i:(mainhand|offhand))\\1"
                            + "\\s*,\\s*(['\"])([:$a-z0-9_]+)\\3\\s*\\)");
    private static final Pattern backpack =
            Pattern.compile(
                    quoted
                            + "|(?<![\\w.])(ctrl\\.has_sophisticated_backpack)\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())",
                    Pattern.CASE_INSENSITIVE);
    static final String named = "variable.ysm_named_";
    static final Pattern namedField =
            Pattern.compile(Pattern.quote(named) + "(mainhand|offhand)_([a-z0-9_]+)");
    private static final Pattern namedItem =
            Pattern.compile(
                    quoted
                            + "|(?<![\\w.])(?i:(?:q|query)\\.is_item_name_any)\\s*\\(\\s*(['\"])(?i:(mainhand|offhand))\\1\\s*,\\s*(['\"])(?:minecraft:)?([a-z0-9_]+)\\3\\s*\\)");
    private static final Pattern skinTest =
            Pattern.compile(
                    "(?<![\\w.])(?i:ysm\\.texture_name)\\b(?:\\s*\\(\\s*\\))?\\s*(==|!=)\\s*(['\"])([a-z0-9_]+)\\2|"
                            + quoted);
    private static final Pattern token =
            Pattern.compile(
                    quoted
                            + "|(?<![\\w.])ysm\\.((?:mainhand|offhand)_charged_crossbow|is_fishing|has_helmet|has_chest_plate|has_leggings|has_boots|has_elytra|armor_value)\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())",
                    Pattern.CASE_INSENSITIVE);

    static String lower(String expression) {
        String lower = expression.toLowerCase(Locale.ROOT);
        if (lower.contains("ctrl.hold")) {
            Matcher calls = heldItem.matcher(expression);
            StringBuffer out = new StringBuffer();
            while (calls.find()) {
                if (calls.group(2) == null) continue;
                // ctrl.hold 单独比较手中物品，使用或挥动时仍可为真。
                String predicate = EquipmentAnimations.item(calls.group(2).toLowerCase(Locale.ROOT), calls.group(4));
                if (predicate != null) calls.appendReplacement(out, Matcher.quoteReplacement("(" + predicate + ")"));
            }
            expression = calls.appendTail(out).toString();
        }
        if (lower.contains("has_sophisticated_backpack")) {
            // The author predicate requires the Sophisticated Backpacks Java mod to be installed.
            Matcher mod = backpack.matcher(expression);
            StringBuffer out = new StringBuffer();
            while (mod.find()) if (mod.group(1) != null) mod.appendReplacement(out, "0");
            expression = mod.appendTail(out).toString();
        }
        if (lower.contains("is_item_name_any")) {
            Matcher items = namedItem.matcher(expression);
            StringBuffer result = new StringBuffer();
            while (items.find())
                if (items.group(2) != null)
                    items.appendReplacement(
                            result,
                            named + items.group(2).toLowerCase(Locale.ROOT) + "_" + items.group(4));
            expression = items.appendTail(result).toString();
        }
        if (!lower.contains("ysm.")) return expression;
        if (lower.contains("ysm.texture_name")) {
            Matcher tests = skinTest.matcher(expression);
            StringBuffer replaced = new StringBuffer();
            while (tests.find())
                if (tests.group(1) != null)
                    tests.appendReplacement(
                            replaced,
                            "("
                                    + ("!=".equals(tests.group(1)) ? "!" : "")
                                    + skin
                                    + tests.group(3)
                                    + ")");
            expression = tests.appendTail(replaced).toString();
        }
        Matcher tokens = token.matcher(expression);
        StringBuffer result = new StringBuffer();
        while (tokens.find()) {
            String query = tokens.group(1);
            if (query != null)
                tokens.appendReplacement(result, "variable.ysm_" + query.toLowerCase(Locale.ROOT));
        }
        return tokens.appendTail(result).toString();
    }

    private final Set<String> fields = new LinkedHashSet<>();
    private final JSONObject continuous;

    PlayerItemExpressions(JSONObject metadata, JSONObject... programs) {
        continuous = metadata.optJSONObject(ContinuousItemInputs.metadata);
        collect(metadata);
        for (JSONObject program : programs) if (program != null) collect(program);
    }

    private void collect(JSONObject program) {
        Matcher found = input.matcher(program.toString());
        while (found.find()) fields.add(found.group());
    }

    void bind(JSONObject scripts, String selected) throws JSONException {
        if (fields.isEmpty()) return;
        JSONArray frame = new JSONArray();
        for (int i = 0; i < slots.length; i++) {
            String variable = "variable.ysm_" + slots[i];
            if (fields.contains(variable))
                frame.put(variable + " = query.has_armor_slot(" + i + ");");
        }
        if (fields.contains(armor)) frame.put(armor + " = 0;");
        if (fields.contains(elytra)) frame.put(elytra + " = 0;");
        for (String field : fields)
            if (field.startsWith(named)) {
                Matcher item = namedField.matcher(field);
                if (item.matches())
                    frame.put(
                            field
                                    + " = "
                                    + EquipmentAnimations.item(
                                            item.group(1), "$minecraft:" + item.group(2))
                                    + ";");
            }
        if (continuous != null)
            for (java.util.Iterator<String> it = continuous.keys(); it.hasNext(); ) {
                String key = it.next();
                frame.put("variable.ysm_roaming_" + key + " = " + continuous.getString(key) + ";");
            }
        for (String field : fields)
            if (field.startsWith(skin))
                frame.put(
                        field
                                + " = "
                                + (field.substring(skin.length()).equals(selected) ? 1 : 0)
                                + ";");
        JSONArray original = scripts.getJSONArray("pre_animation");
        for (int i = 0; i < original.length(); i++) frame.put(original.get(i));
        scripts.put("pre_animation", frame);
    }
}
