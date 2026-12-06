package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在游戏把未设置的实体变量读为零之前，写入作者声明且能确定的标量默认值。 */
final class ModelVariableDefaults {
    private static final Set<String> coldScalars =
            new HashSet<>(
                    java.util.Arrays.asList(
                            "hv",
                            "hg",
                            "leftbow",
                            "rightbow",
                            "ysm_ctrl_pose",
                            "exp",
                            "foxeye",
                            "next_idle"));
    private static final String number =
            "[-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?";
    private static final Pattern reference =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(?:v|variable)\\.([a-z_][a-z0-9_]*)(?![\\w.])"
                            + "\\s*(?:\\?\\?\\s*("
                            + number
                            + ")(?=\\s*(?:$|[),;}\\]]))|(=(?!=)))?",
                    Pattern.CASE_INSENSITIVE);

    static void bind(JSONObject description, JSONObject clips, JSONObject controllers)
            throws JSONException {
        if (clips == null) return;
        boolean optionalClips = clips.toString().contains("??");
        Map<String, Double> defaults = new TreeMap<>();
        Set<String> ambiguous = new HashSet<>();
        JSONObject scripts = description.getJSONObject("scripts");
        Set<String> firstReads = new java.util.TreeSet<>(), optional = new HashSet<>();
        // A bare read before the author's first write observes zero. Do not change that
        // contract when two expressions use different defaults for the same variable.
        scan(clips, defaults, ambiguous, firstReads, optional);
        scan(controllers, defaults, ambiguous, firstReads, optional);
        scan(scripts, defaults, ambiguous, firstReads, optional);
        JSONArray old = scripts.optJSONArray("initialize"), seed = new JSONArray();
        Set<String> existing = new HashSet<>();
        for (int i = 0; old != null && i < old.length(); i++) {
            String program = old.optString(i).trim();
            existing.add(program);
            Matcher init = reference.matcher(program);
            while (init.find())
                if (init.group(3) != null)
                    firstReads.remove(init.group(1).toLowerCase(Locale.ROOT));
        }
        firstReads.removeAll(optional);
        for (String name : firstReads) seed.put("variable." + name + " = 0;");
        for (Map.Entry<String, Double> e : defaults.entrySet()) {
            if (!optionalClips || ambiguous.contains(e.getKey()) || e.getValue() == 0) continue;
            String line = "variable." + e.getKey() + " = " + e.getValue() + ";";
            if (!existing.contains(line)) seed.put(line);
        }
        if (seed.length() == 0) return;
        for (int i = 0; old != null && i < old.length(); i++) seed.put(old.get(i));
        scripts.put("initialize", seed);
    }

    private static void scan(
            Object value,
            Map<String, Double> defaults,
            Set<String> ambiguous,
            Set<String> firstReads,
            Set<String> optional)
            throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject obj = (JSONObject) value;
            for (Iterator<String> it = obj.keys(); it.hasNext(); )
                scan(obj.get(it.next()), defaults, ambiguous, firstReads, optional);
        } else if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            for (int i = 0; i < arr.length(); i++)
                scan(arr.get(i), defaults, ambiguous, firstReads, optional);
        } else if (value instanceof String) {
            String program = (String) value;
            Matcher matches = reference.matcher(program);
            while (matches.find()) {
                if (matches.group(1) == null || matches.group(3) != null) continue;
                String name = matches.group(1).toLowerCase(Locale.ROOT);
                // These plain reads precede the first host pose on a cold or newly selected actor.
                // The author's leftbow/rightbow flags are distinct from the equipment's *bow2
                // flags.
                if (coldScalars.contains(name)) {
                    if (matches.group(2) != null || program.startsWith("??", matches.end()))
                        optional.add(name);
                    else firstReads.add(name);
                }
                if (name.startsWith("ysm_")) continue;
                if (matches.group(2) == null) {
                    ambiguous.add(name);
                    continue;
                }
                double fallback = Double.parseDouble(matches.group(2));
                Double previous = defaults.putIfAbsent(name, fallback);
                if (!Double.isFinite(fallback) || (previous != null && previous != fallback))
                    ambiguous.add(name);
            }
        }
    }
}
