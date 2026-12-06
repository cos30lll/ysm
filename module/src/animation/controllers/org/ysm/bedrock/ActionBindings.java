package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/** 为作者动作登记可供轮盘选取的剪辑、触发条件和本地化文本。 */
final class ActionBindings {
    static void languages(com.elfmcys.ysm.format.vfs.Directory root, JSONObject manifest)
            throws Exception {
        JSONObject metadata = manifest.getJSONObject("metadata");
        JSONObject actions = metadata.optJSONObject("ysm_actions");
        String path = manifest.getJSONObject("files").optString("language_path", "lang");
        if (path.isEmpty()) path = "lang";
        JSONObject locales = new JSONObject(), catalogLocales = new JSONObject();
        String[] entries;
        try {
            entries = root.listFiles(path);
        } catch (RuntimeException failure) {
            if (actions != null) throw failure;
            android.util.Log.w(
                    Entry.logTag, "Cannot list optional catalog translations at " + path, failure);
            return;
        }
        for (String name : entries) {
            if (!name.endsWith(".json")) continue;
            JSONObject language;
            try {
                language = ModelSourceFiles.readJson(root, path + "/" + name);
            } catch (Exception failure) {
                if (actions != null) throw failure;
                android.util.Log.w(
                        Entry.logTag,
                        "Cannot read optional catalog translations in " + name,
                        failure);
                continue;
            }
            JSONObject terms = new JSONObject(), catalogTerms = new JSONObject();
            CatalogSearch.copyTerms(language, catalogTerms, metadata);
            for (Iterator<String> it = language.keys(); actions != null && it.hasNext(); ) {
                String key = it.next();
                if (key.startsWith("properties.extra_animation"))
                    terms.put(key, language.getString(key));
            }
            String code = name.substring(0, name.length() - 5).toLowerCase(java.util.Locale.ROOT);
            if (terms.length() > 0) locales.put(code, terms);
            if (catalogTerms.length() > 0) catalogLocales.put(code, catalogTerms);
        }
        if (actions != null && locales.length() > 0) actions.put("language", locales);
        if (catalogLocales.length() > 0) metadata.put(CatalogSearch.languages, catalogLocales);
    }

    static final String view =
            "variable.ysm_is_local && !variable.is_first_person && !variable.map_face_icon";
    static final String id = "variable.ysm_act_id";
    static final String move =
            "query.is_moving || query.is_using_item || variable.attack_time > 0.0";

    static int code(String key) {
        CRC32 crc = new CRC32();
        crc.update(key.getBytes(StandardCharsets.UTF_8));
        return 1 + (int) (crc.getValue() & 0x7fffff);
    }

    private static void lowerFormRead(Object node, Pattern route, String resolved)
            throws Exception {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object value = object.get(key);
                if (value instanceof String)
                    object.put(key, route.matcher((String) value).replaceAll(resolved));
                else lowerFormRead(value, route, resolved);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                Object value = array.get(i);
                if (value instanceof String)
                    array.put(i, route.matcher((String) value).replaceAll(resolved));
                else lowerFormRead(value, route, resolved);
            }
        }
    }

    static void configure(
            JSONObject manifest,
            JSONObject desc,
            JSONObject clips,
            AuthorControllers.Sources library,
            JSONObject extra)
            throws Exception {
        JSONObject properties = manifest.optJSONObject("properties");
        if (properties == null) properties = new JSONObject();
        JSONObject definitions = new JSONObject();
        for (String k :
                new String[] {
                    "extra_animation", "extra_animation_buttons", "extra_animation_classify"
                }) if (properties.has(k)) definitions.put(k, properties.get(k));
        JSONObject scripts = desc.getJSONObject("scripts"),
                aliases = desc.getJSONObject("animations");
        JSONArray animate = scripts.getJSONArray("animate"), pre = new JSONArray();
        JSONObject valid = new JSONObject();
        JSONObject durations = new JSONObject();
        List<String> keys = new ArrayList<>();
        if (extra != null)
            for (Iterator<String> i = extra.keys(); i.hasNext(); ) keys.add(i.next());
        Collections.sort(keys);
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (String key : keys) {
            JSONObject clip = PlayerClipBindings.translatedClip(extra, key, springs);
            if (clip == null) continue;
            int id = code(key);
            valid.put(key, id);
            if (!clip.optBoolean("loop")
                    && !"hold_on_last_frame".equals(clip.optString("loop"))
                    && clip.optDouble("animation_length", 0) > 0)
                durations.put(key, clip.getDouble("animation_length"));
            PlayerClipBindings.bindClip(
                    aliases,
                    animate,
                    clips,
                    clip,
                    "extra_" + id,
                    view + " && " + ActionBindings.id + " == " + id);
        }
        if (valid.length() > 0) {
            pre.put("variable.ysm_act_clock = query.life_time;");
            pre.put("variable.ysm_act_move = " + move + ";");
            pre.put(ActionBindings.id + " = 0.0;");
        }
        String[][] inputs = {
            {"use_mainhand", "query.is_using_item && query.main_hand_item_use_duration > 0.0"},
            {"use_offhand", "query.is_using_item && query.main_hand_item_use_duration <= 0.0"},
            {"swing_hand", "variable.attack_time > 0.0"}
        };
        for (String[] input : inputs) {
            AuthorControllers.Group group = library.find(input[0]);
            if (group == null) continue;
            JSONObject clip = PlayerClipBindings.translatedClip(group.clips(), input[0], springs);
            if (clip != null) {
                // YSM UsePredicate loops for the duration of use. SwingPredicate plays once.
                if (input[0].startsWith("use_")) clip.put("loop", true);
                PlayerClipBindings.bindClip(
                        aliases,
                        animate,
                        clips,
                        clip,
                        input[0],
                        view + " && !query.is_sleeping && (" + input[1] + ")");
            }
        }
        java.util.Set<String> routes = new java.util.TreeSet<>();
        JSONArray buttons = properties.optJSONArray("extra_animation_buttons");
        if (buttons != null)
            for (int b = 0; b < buttons.length(); b++) {
                JSONObject button = buttons.getJSONObject(b);
                JSONArray forms = button.optJSONArray("config_forms");
                if (forms == null) continue;
                for (int f = 0; f < forms.length(); f++) {
                    RouletteForms.collect(forms.getJSONObject(f), routes);
                }
            }
        for (String route : routes) {
            int channel = code(route);
            double fallback = 0;
            Matcher authorDefault =
                    Pattern.compile(
                                    "(?i)(?:v|variable)"
                                            + Pattern.quote(route.substring(8))
                                            + "\\s*\\?\\?\\s*([-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+))")
                            .matcher(clips.toString());
            if (authorDefault.find()) fallback = Double.parseDouble(authorDefault.group(1));
            pre.put("variable.ysm_act_form_key = " + channel + ";");
            pre.put("variable.ysm_act_form_value = " + fallback + ";");
            String resolved = "variable.ysm_form_" + channel;
            pre.put(resolved + " = variable.ysm_act_form_value;");
            if (!route.startsWith("variable.roaming.")) pre.put(route + " = " + resolved + ";");
            Pattern reads =
                    Pattern.compile(
                            "(?i)(?<![\\w.])(?:v|variable)"
                                    + Pattern.quote(route.substring(8))
                                    + "(?![\\w.])(?:\\s*\\?\\?\\s*[-+]?[0-9]+(?:\\.[0-9]+)?)?");
            lowerFormRead(clips, reads, resolved);
            definitions.put("default_" + channel, fallback);
        }
        if (valid.length() > 0 || definitions.length() > 0) {
            definitions.put("clips", valid);
            definitions.put("durations", durations);
            manifest.getJSONObject("metadata").put("ysm_actions", definitions);
        }
        JSONArray existing = scripts.getJSONArray("pre_animation");
        for (int i = 0; i < existing.length(); i++) pre.put(existing.get(i));
        springs.appendTo(pre);
        scripts.put("pre_animation", pre);
    }
}
