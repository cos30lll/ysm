package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 保存轮盘表单的标量绑定，并按作者顺序执行单选标签附带的赋值程序。 */
final class RouletteForms {
    private static final Pattern variable =
            Pattern.compile(
                    "(?i)(?<![\\w.])(?:v|variable)\\.(?:roaming\\.)?[a-z_][a-z_0-9]*(?![\\w.])");
    private static final Pattern assignment =
            Pattern.compile("(?is)\\s*(" + variable.pattern() + ")\\s*=(?!=)\\s*(.+)");

    static String route(String text) {
        String key = text.trim().toLowerCase(Locale.ROOT);
        if (!variable.matcher(key).matches()) return "";
        return key.startsWith("v.") ? "variable." + key.substring(2) : key;
    }

    static void collect(JSONObject form, Set<String> routes) {
        references(form.optString("value"), routes);
        JSONObject labels = form.optJSONObject("labels");
        if (labels != null)
            for (java.util.Iterator<String> it = labels.keys(); it.hasNext(); )
                references(labels.optString(it.next()), routes);
    }

    private static void references(String source, Set<String> routes) {
        Matcher match = variable.matcher(source);
        while (match.find()) routes.add(route(match.group()));
    }

    // A model can bind one variable to several sliders and radio programs. Only
    // discard a saved value if no control for that channel could have written it.
    static float savedValue(JSONObject actions, int channel, float saved) {
        JSONArray buttons =
                actions == null ? null : actions.optJSONArray("extra_animation_buttons");
        boolean slider = false;
        for (int i = 0; buttons != null && i < buttons.length(); i++) {
            JSONObject button = buttons.optJSONObject(i);
            JSONArray forms = button == null ? null : button.optJSONArray("config_forms");
            for (int j = 0; forms != null && j < forms.length(); j++) {
                JSONObject form = forms.optJSONObject(j);
                if (form == null) continue;
                String type = form.optString("type"), route = route(form.optString("value"));
                if (type.equals("radio") && radioWrites(form.optJSONObject("labels"), channel))
                    return saved;
                if (route.isEmpty() || ActionBindings.code(route) != channel) continue;
                if (type.equals("checkbox") && (saved == 0 || saved == 1)) return saved;
                if (!type.equals("range")) continue;
                float min = (float) form.optDouble("min", 0),
                        max = (float) form.optDouble("max", 100);
                if (!(min <= max && form.optDouble("step", 1) > 0)) continue;
                if (saved >= min && saved <= max) return saved;
                slider = true;
            }
        }
        return slider ? (float) actions.optDouble("default_" + channel, 0) : saved;
    }

    private static boolean radioWrites(JSONObject labels, int channel) {
        if (labels == null) return false;
        for (java.util.Iterator<String> it = labels.keys(); it.hasNext(); ) {
            for (String statement : labels.optString(it.next()).split(";")) {
                Matcher assignment = RouletteForms.assignment.matcher(statement);
                if (assignment.matches()
                        && ActionBindings.code(route(assignment.group(1))) == channel) return true;
            }
        }
        return false;
    }

    static float value(String expression, Function<String, Float> read) {
        if (expression.trim().isEmpty()) return 0;
        return (float)
                PreviewExpression.compile(
                                expression,
                                name -> {
                                    String key = route(name);
                                    if (!key.isEmpty()) return (t, e) -> read.apply(key);
                                    if (name.startsWith("q.") || name.startsWith("query."))
                                        throw new IllegalArgumentException(
                                                "Form requires live game query " + name);
                                    return null;
                                })
                        .at(0, 0);
    }

    static Map<String, Float> action(String source, Function<String, Float> read) {
        LinkedHashMap<String, Float> updates = new LinkedHashMap<>();
        for (String statement : source.split(";")) {
            statement = statement.trim();
            if (statement.isEmpty()) continue;
            if (statement.equalsIgnoreCase("return")) break;
            Matcher assignment = RouletteForms.assignment.matcher(statement);
            if (!assignment.matches())
                throw new IllegalArgumentException("Unsupported radio action: " + statement);
            String key = route(assignment.group(1));
            float result =
                    value(
                            assignment.group(2),
                            name ->
                                    updates.containsKey(name)
                                            ? updates.get(name)
                                            : read.apply(name));
            if (!Float.isFinite(result))
                throw new IllegalArgumentException("Non-finite radio value");
            updates.put(key, result);
        }
        return updates;
    }
}
