package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 每帧先写入负值哨兵，再由游戏填入当前玩家的真实饥饿值。 */
final class PlayerFoodLevel {
    private static final Pattern token =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(ysm\\.food_level)\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())",
                    Pattern.CASE_INSENSITIVE);
    static final String sample = "variable.ysm_food_level";
    static final String request = sample + " = -1;";
    static final String value = "(" + sample + " < 0 ? 20 : " + sample + ")";

    static String lower(String source) {
        if (!source.toLowerCase(Locale.ROOT).contains("ysm.food_level")) return source;
        Matcher matcher = token.matcher(source);
        StringBuffer result = new StringBuffer();
        while (matcher.find())
            if (matcher.group(1) != null) matcher.appendReplacement(result, value);
        return matcher.appendTail(result).toString();
    }

    static void bind(JSONObject scripts, JSONObject clips, JSONObject metadata)
            throws JSONException {
        JSONObject calls = metadata.optJSONObject(ControllerSpringClips.metadata);
        JSONArray original = scripts.getJSONArray("pre_animation");
        if (!clips.toString().contains(value)
                && !original.toString().contains(value)
                && (calls == null || !calls.toString().contains(value))) return;
        JSONArray frame = new JSONArray().put(request);
        for (int i = 0; i < original.length(); i++)
            if (!request.equals(original.optString(i))) frame.put(original.get(i));
        scripts.put("pre_animation", frame);
    }
}
