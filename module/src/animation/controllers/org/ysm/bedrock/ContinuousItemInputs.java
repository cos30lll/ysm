package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 提取作者在常驻动画层通过骨骼表达式声明的装备开关。 */
final class ContinuousItemInputs {
    static final String metadata = "ysm_continuous_item_inputs";
    private static final Pattern assign =
            Pattern.compile(
                    "((?:v|variable)\\.roaming\\.([a-z0-9_]+))\\s*=\\s*(variable\\.ysm_named_(?:mainhand|offhand)_[a-z0-9_]+)\\s*;(?:\\s*return\\s+\\1\\s*;)?");

    static void bind(
            JSONObject entity, JSONObject clips, JSONObject controllers, JSONObject metadata)
            throws JSONException {
        JSONObject definitions =
                controllers == null ? null : controllers.optJSONObject("animation_controllers");
        JSONObject names = metadata.optJSONObject("ysm_controllers"),
                aliases = entity.getJSONObject("animations");
        if (definitions == null || names == null) return;
        String animationText = clips.toString();
        if (!animationText.contains("variable.ysm_named_")) return;
        String programs = animationText + entity.getJSONObject("scripts") + definitions;
        JSONArray active = entity.getJSONObject("scripts").getJSONArray("animate");
        JSONObject fields = new JSONObject(), forms = metadata.optJSONObject("ysm_actions");
        for (int i = 0; i < active.length(); i++) {
            JSONObject layer = active.optJSONObject(i);
            if (layer == null || layer.length() != 1) continue;
            String alias = layer.keys().next(), prefix = "ysm_author_controller_";
            if (!alias.startsWith(prefix) || !ActionBindings.view.equals(layer.optString(alias)))
                continue;
            JSONObject name = names.optJSONObject(alias.substring(prefix.length()));
            if (name == null
                    || !name.optString("name")
                            .matches(
                                    "(?:controller\\.animation\\.)?player\\.(?:pre_)?parallel_[0-9]+"))
                continue;
            JSONObject controller = definitions.optJSONObject(aliases.optString(alias));
            if (controller == null) continue;
            JSONObject states = controller.getJSONObject("states");
            if (states.length() != 1) continue;
            JSONObject state = states.getJSONObject(states.keys().next());
            JSONArray slots = state.optJSONArray("animations");
            for (int j = 0; slots != null && j < slots.length(); j++) {
                if (!(slots.get(j) instanceof String)) continue;
                JSONObject clip = clips.optJSONObject(aliases.optString(slots.getString(j)));
                if (clip == null
                        || !clip.optBoolean("loop")
                        || clip.has("blend_weight")
                        || clip.has("start_delay")
                        || clip.has("loop_delay")) continue;
                JSONObject bones = clip.optJSONObject("bones");
                for (Iterator<String> it =
                                bones == null
                                        ? java.util.Collections.<String>emptyList().iterator()
                                        : bones.keys();
                        it.hasNext(); ) {
                    JSONObject bone = bones.getJSONObject(it.next());
                    for (Iterator<String> ci = bone.keys(); ci.hasNext(); ) {
                        Object channel = bone.get(ci.next());
                        if (channel instanceof String)
                            collect((String) channel, programs, forms, fields);
                        else if (channel instanceof JSONArray) {
                            JSONArray vector = (JSONArray) channel;
                            for (int n = 0; n < vector.length(); n++)
                                if (vector.opt(n) instanceof String)
                                    collect(vector.getString(n), programs, forms, fields);
                        }
                    }
                }
            }
        }
        if (fields.length() != 0) metadata.put(ContinuousItemInputs.metadata, fields);
    }

    private static void collect(
            String expression, String programs, JSONObject forms, JSONObject fields)
            throws JSONException {
        Matcher assignment = assign.matcher(expression);
        if (!assignment.matches()) return;
        String key = assignment.group(2), item = assignment.group(3);
        if (fields.has(key)
                || (forms != null
                        && forms.has("default_" + ActionBindings.code("variable.roaming." + key))))
            return;
        // Other enabled states, timelines or entity scripts may also set the author's variable.
        // Only hoist a single pure definition, allowing copies of the same source clip.
        Matcher writes =
                Pattern.compile(
                                "(?<![\\w.])(?:v|variable)\\.(?:roaming\\.|ysm_roaming_)"
                                        + Pattern.quote(key)
                                        + "\\s*=(?!=)\\s*("
                                        + Pattern.quote(item)
                                        + "\\s*;)?",
                                Pattern.CASE_INSENSITIVE)
                        .matcher(programs);
        while (writes.find()) if (writes.group(1) == null) return;
        fields.put(key, item);
    }
}
