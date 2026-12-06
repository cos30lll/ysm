package org.ysm.bedrock;

import android.app.Activity;
import android.content.SharedPreferences;

import org.json.*;

import java.util.*;

/** 根据当前模型的元数据构造动作轮盘、分类与表单，点击时按当前模型解析作者键名。 */
final class ActionWheelMenu {
    final Activity game;
    final RouletteNavigation navigation = new RouletteNavigation();
    final SharedPreferences prefs;
    JSONObject source = new JSONObject(), words = new JSONObject(), button;
    private String family = "", prefix = "";
    boolean locked;

    ActionWheelMenu(Activity game) {
        this.game = game;
        prefs = game.getSharedPreferences("YsmBedrockForms", 0);
        navigation.select("");
    }

    void load(String id, JSONObject card) {
        if (!id.equals(family)) button = null;
        family = id;
        prefix = LocalRoamingCommand.family(card, id);
        navigation.select(prefix);
        String legacy = LocalRoamingCommand.family(card, "");
        if (!legacy.equals(prefix) && !prefs.contains(prefix + "migrated")) {
            SharedPreferences.Editor ed = prefs.edit();
            for (Map.Entry<String, ?> e : prefs.getAll().entrySet())
                if (e.getKey().startsWith(legacy) && e.getValue() instanceof Float)
                    ed.putFloat(
                            prefix + e.getKey().substring(legacy.length()), (Float) e.getValue());
            ed.putBoolean(prefix + "migrated", true).apply();
        }
        source = card.optJSONObject("ysm_actions");
        if (source == null) source = new JSONObject();
        JSONObject langs = source.optJSONObject("language");
        words =
                langs == null
                        ? null
                        : langs.optJSONObject(CatalogSearch.languageCode(Locale.getDefault()));
        if (words == null && langs != null) words = langs.optJSONObject("en_us");
        if (words == null) words = new JSONObject();
    }

    private JSONObject find(String section, String id) {
        JSONArray items = source.optJSONArray(section);
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject obj = items.optJSONObject(i);
            if (obj != null && id.equals(obj.optString("id"))) return obj;
        }
        return null;
    }

    private JSONObject actions() {
        JSONObject group = find("extra_animation_classify", navigation.group());
        JSONObject list = (group == null ? source : group).optJSONObject("extra_animation");
        return list == null ? source.optJSONObject("clips") : list;
    }

    private JSONObject buttonFor(String key) {
        JSONObject list = actions();
        String id = list == null ? "" : list.optString(key);
        return id.startsWith("#") ? find("extra_animation_buttons", id.substring(1)) : null;
    }

    JSONArray wheel() throws JSONException {
        JSONArray rows = new JSONArray();
        JSONObject list = actions(), clips = source.optJSONObject("clips");
        if (list == null) return rows;
        for (Iterator<String> it = list.keys(); it.hasNext(); ) {
            String id = it.next(), label = list.optString(id, id), kind;
            JSONObject config = buttonFor(id);
            if (id.equals("#return")) {
                label = "返回";
                kind = "back";
            } else if (id.startsWith("#")) {
                if (find("extra_animation_classify", id.substring(1)) == null) continue;
                kind = "group";
            } else if (clips != null && clips.has(id)) {
                kind = "action";
                if (list == clips) label = id;
            } else if (config != null) kind = "form";
            else continue;
            if (config != null) label = config.optString("name", id);
            rows.put(
                    new JSONObject()
                            .put("id", id)
                            .put(
                                    "label",
                                    words.optString("properties.extra_animation." + id, label))
                            .put("kind", kind)
                            .put("config", config != null && config.has("config_forms")));
        }
        return rows;
    }

    boolean enter(String id) {
        return id.startsWith("#")
                && find("extra_animation_classify", id.substring(1)) != null
                && navigation.enter(id.substring(1));
    }

    boolean configure(String id) {
        button = buttonFor(id);
        return button != null;
    }

    boolean play(String key) {
        JSONObject clips = source.optJSONObject("clips");
        int id = clips == null ? 0 : clips.optInt(key);
        if (id <= 0) return false;
        JSONObject lengths = source.optJSONObject("cycle_seconds");
        float duration = lengths == null ? 1 : (float) lengths.optDouble(Integer.toString(id), 1);
        ModelActions.request(id, locked, duration);
        return true;
    }

    private float read(String var) {
        int channel = ActionBindings.code(var);
        float initial = (float) source.optDouble("default_" + channel, 0);
        return RouletteForms.savedValue(source, channel, prefs.getFloat(prefix + var, initial));
    }

    JSONArray forms() throws JSONException {
        JSONArray rows = new JSONArray(),
                forms = button == null ? null : button.optJSONArray("config_forms");
        for (int i = 0; forms != null && i < forms.length(); i++) {
            JSONObject f = forms.getJSONObject(i);
            String type = f.optString("type"),
                    expr = f.optString("value"),
                    var = RouletteForms.route(expr);
            String term =
                    "properties.extra_animation_buttons."
                            + button.optString("id")
                            + ".config_forms."
                            + i
                            + ".";
            JSONObject row =
                    new JSONObject()
                            .put("id", Integer.toString(i))
                            .put("label", words.optString(term + "title", f.optString("title")))
                            .put(
                                    "description",
                                    words.optString(
                                            term + "description", f.optString("description")));
            if (type.equals("radio")) {
                JSONObject labels = f.optJSONObject("labels");
                JSONArray options = new JSONArray();
                if (labels == null) continue;
                for (Iterator<String> it = labels.keys(); it.hasNext(); )
                    options.put(words.optString(term + "labels." + options.length(), it.next()));
                int selected = 0;
                try {
                    selected = Math.round(RouletteForms.value(expr, this::read));
                } catch (IllegalArgumentException ignored) {
                }
                row.put("type", "radio")
                        .put("items", options)
                        .put("value", Math.max(0, Math.min(options.length() - 1, selected)));
            } else if (type.equals("checkbox") && !var.isEmpty())
                row.put("type", "toggle").put("value", read(var) != 0);
            else if (type.equals("range") && !var.isEmpty())
                row.put("type", "range")
                        .put("min", f.optDouble("min", 0))
                        .put("max", f.optDouble("max", 100))
                        .put("step", f.optDouble("step", 1))
                        .put("value", read(var));
            else continue;
            rows.put(row);
        }
        return rows;
    }

    void set(String id, String value) throws JSONException {
        JSONObject f = button.getJSONArray("config_forms").getJSONObject(Integer.parseInt(id));
        String var = RouletteForms.route(f.optString("value"));
        Map<String, Float> updates;
        if ("radio".equals(f.optString("type"))) {
            JSONObject labels = f.getJSONObject("labels");
            String key = labels.names().getString(Integer.parseInt(value));
            updates = RouletteForms.action(labels.getString(key), this::read);
        } else {
            float v;
            if ("checkbox".equals(f.optString("type")))
                v = Boolean.parseBoolean(value) || "1".equals(value) ? 1 : 0;
            else {
                float min = (float) f.optDouble("min", 0),
                        max = (float) f.optDouble("max", 100),
                        step = (float) f.optDouble("step", 1);
                v = Float.parseFloat(value);
                if (!Float.isFinite(v) || !(step > 0) || min > max) return;
                v = Math.min(max, Math.max(min, min + Math.round((v - min) / step) * step));
            }
            if (var.isEmpty()) return;
            updates = Collections.singletonMap(var, v);
        }
        SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, Float> field : updates.entrySet())
            edit.putFloat(prefix + field.getKey(), field.getValue());
        edit.apply();
    }
}
