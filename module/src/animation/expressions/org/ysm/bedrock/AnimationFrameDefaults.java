package org.ysm.bedrock;

import org.json.*;

import java.util.*;
import java.util.regex.*;

/** 为跨帧变量写入初始值，确保第一帧读取到与后续帧一致的输入类型。 */
final class AnimationFrameDefaults {

    private static final Pattern history =
            Pattern.compile(
                    "\\b(?:v|variable)\\.(ysm_(?:equip_event_[0-9]+_(?:time|active|start|input)|hud_layer_[0-9]+|spring_[0-9]+))\\b",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern held =
            Pattern.compile(
                    "\\b(?:v|variable)\\.([a-z_][a-z0-9_]*)\\s*=\\s*variable\\.ysm_equip_event_[0-9]+_fire\\s*\\?",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern write =
            Pattern.compile(
                    "\\b(?:v|variable)\\.([a-z_][a-z0-9_]*)\\s*=(?!=)", Pattern.CASE_INSENSITIVE);

    static boolean initialize(JSONObject desc) throws JSONException {
        JSONObject scripts = desc.optJSONObject("scripts");
        if (scripts == null) return false;
        JSONArray pre = scripts.optJSONArray("pre_animation"),
                init = scripts.optJSONArray("initialize");
        if (pre == null) return false;
        Set<String> keys = new TreeSet<>(), written = new HashSet<>();
        collect(pre, history, keys);
        collect(pre, held, keys);
        collect(init, write, written);
        keys.removeAll(written);
        if (keys.isEmpty()) return false;
        JSONArray defaults = new JSONArray();
        for (String key : keys) defaults.put("variable." + key + " = 0;");
        JSONArray ordered = CodedPreMainAnimation.batches(defaults);
        for (int i = 0; init != null && i < init.length(); i++) ordered.put(init.get(i));
        scripts.put("initialize", ordered);
        return true;
    }

    private static void collect(JSONArray lines, Pattern pattern, Set<String> result)
            throws JSONException {
        for (int i = 0; lines != null && i < lines.length(); i++) {
            Matcher matcher = pattern.matcher(lines.getString(i));
            while (matcher.find()) result.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
    }
}
