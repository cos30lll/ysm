package org.ysm.bedrock;

import org.json.*;

import java.util.*;

/** 为 1.16 的资源格式生成可识别的动画标识，作者原名保留在模型元数据中。 */
final class HostAnimationNames {
    private static Map<String, String> aliases(JSONObject group, String prefix) {
        Map<String, String> result = new LinkedHashMap<>();
        int sequence = 0;
        if (group == null) return result;
        for (Iterator<String> keys = group.keys(); keys.hasNext(); ) {
            String name = keys.next();
            if (name.matches("[a-z0-9_]+")) continue;
            String safe;
            do {
                safe = prefix + (++sequence);
            } while (group.has(safe));
            result.put(name, safe);
        }
        return result;
    }

    static Map<String, String> sounds(JSONObject desc) {
        return aliases(desc.optJSONObject("sound_effects"), "ysm_sound_");
    }

    private static void rename(JSONObject object, Map<String, String> names) throws JSONException {
        for (Map.Entry<String, String> pair : names.entrySet()) {
            if (object.has(pair.getKey()))
                object.put(pair.getValue(), object.remove(pair.getKey()));
        }
    }

    static void bindSounds(JSONObject desc, JSONObject clips, Map<String, String> names)
            throws JSONException {
        if (names.isEmpty()) return;
        rename(desc.getJSONObject("sound_effects"), names);
        if (clips == null) return;
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            JSONObject events = clips.getJSONObject(it.next()).optJSONObject("sound_effects");
            if (events == null) continue;
            for (Iterator<String> times = events.keys(); times.hasNext(); ) {
                String time = times.next();
                Object raw = events.get(time);
                if (raw instanceof JSONArray) {
                    JSONArray group = (JSONArray) raw;
                    for (int i = 0; i < group.length(); i++)
                        group.put(i, soundEvent(group.get(i), names));
                } else events.put(time, soundEvent(raw, names));
            }
        }
    }

    private static Object soundEvent(Object raw, Map<String, String> names) throws JSONException {
        if (raw instanceof JSONObject) {
            JSONObject event = (JSONObject) raw;
            String alias = names.get(event.optString("effect"));
            if (alias != null) event.put("effect", alias);
        } else if (raw instanceof String && names.containsKey(raw)) return names.get(raw);
        return raw;
    }

    static boolean bindStates(JSONObject definitions) throws JSONException {
        boolean changed = false;
        if (definitions == null) return false;
        for (Iterator<String> it = definitions.keys(); it.hasNext(); ) {
            JSONObject body = definitions.getJSONObject(it.next());
            JSONObject states = body.getJSONObject("states");
            Map<String, String> names = aliases(states, "ysm_state_");
            if (names.isEmpty()) continue;
            String initial = names.get(body.optString("initial_state", "default"));
            if (initial != null) body.put("initial_state", initial);
            for (Iterator<String> ids = states.keys(); ids.hasNext(); ) {
                JSONArray transitions =
                        states.getJSONObject(ids.next()).optJSONArray("transitions");
                if (transitions != null)
                    for (int n = 0; n < transitions.length(); n++)
                        rename(transitions.getJSONObject(n), names);
            }
            rename(states, names);
            changed = true;
        }
        return changed;
    }
}
