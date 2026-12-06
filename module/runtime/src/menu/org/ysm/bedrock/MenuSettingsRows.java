package org.ysm.bedrock;

import android.content.SharedPreferences;

import org.json.*;

/** 将用户偏好编码为菜单的开关与数值范围，并在用户提交后按对应的类型保存。 */
final class MenuSettingsRows {
    private static final String[][] toggles = {
        {"body", "显示人物模型"},
        {"arms", "显示第一人称手臂"},
        {"vehicles", "显示作者载具"},
        {"projectiles", "显示作者投射物"},
        {"hud", "显示右上角小人"},
        {"print_animation_roulette_msg", "显示轮盘动作消息"}
    };
    private static final Range[] ranges = {
        new Range("volume", "作者音量", 0, 100, 100),
        new Range("hud_right", "小人距右侧", 0, 180, 43),
        new Range("hud_top", "小人距顶部", 0, 150, 29),
        new Range("hud_size", "小人大小", 8, 68, 24),
        new Range("loading_state_position", "加载提示位置", 0, 6, 1)
    };

    private static final class Range {
        final String key, label;
        final int min, max, defaultValue;

        Range(String key, String label, int min, int max, int defaultValue) {
            this.key = key;
            this.label = label;
            this.min = min;
            this.max = max;
            this.defaultValue = defaultValue;
        }

        boolean controlsLoadingMessage() {
            return key.equals("loading_state_position");
        }
    }

    static JSONObject item(String id, String label) throws JSONException {
        return new JSONObject().put("id", id).put("label", label);
    }

    static JSONArray settings(SharedPreferences preferences) throws JSONException {
        JSONArray rows = new JSONArray();
        for (String[] toggle : toggles)
            rows.put(
                    item(toggle[0], toggle[1])
                            .put("type", "toggle")
                            .put(
                                    "value",
                                    preferences.getBoolean(
                                            toggle[0],
                                            !toggle[0].equals("print_animation_roulette_msg"))));
        for (Range range : ranges) {
            int value = preferences.getInt(range.key, range.defaultValue);
            if (range.controlsLoadingMessage()
                    && preferences.getBoolean("disable_loading_state_screen", false)) value = 6;
            rows.put(
                    item(range.key, range.label)
                            .put("type", "range")
                            .put("value", value)
                            .put("min", range.min)
                            .put("max", range.max)
                            .put("step", 1));
        }
        return rows;
    }

    static boolean setting(SharedPreferences preferences, String id, String raw) {
        for (String[] toggle : toggles)
            if (toggle[0].equals(id)) {
                preferences.edit().putBoolean(id, "true".equals(raw) || "1".equals(raw)).apply();
                return true;
            }
        for (Range range : ranges)
            if (range.key.equals(id)) {
                float parsed = Float.parseFloat(raw);
                if (!Float.isFinite(parsed)) return false;
                int value = Math.min(range.max, Math.max(range.min, Math.round(parsed)));
                SharedPreferences.Editor editor = preferences.edit();
                if (range.controlsLoadingMessage())
                    editor.putBoolean("disable_loading_state_screen", value == 6);
                editor.putInt(id, range.controlsLoadingMessage() && value == 6 ? 1 : value).apply();
                return true;
            }
        return false;
    }
}
