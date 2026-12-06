package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Scanner;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** 根据玩家乘坐的实体选择作者骑乘动作，再提交共享人物帧。 */
final class RiderAnimations {
    static final String version = "ysm_rider_poses_version";
    private static final String hud = "variable.ysm_hud_pose = variable.ysm_pose;";
    private static final String base = "variable.ysm_pose == ";
    private static final Pattern name = Pattern.compile("vehicle[$#][a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final String hex = "0123456789abcdef";

    static void collect(JSONObject target, JSONObject source) throws Exception {
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
            String name = it.next();
            if (RiderAnimations.name.matcher(name).matches() && !target.has(name))
                target.put(name, source.get(name));
        }
    }

    private static JSONObject tags() throws Exception {
        try (ZipFile module = new ZipFile(Entry.moduleFile());
                InputStream input =
                        module.getInputStream(module.getEntry("assets/rider_entity_tags.json"));
                Scanner text = new Scanner(input, "UTF-8").useDelimiter("\\A")) {
            return new JSONObject(text.next());
        }
    }

    private static String field(String id) {
        StringBuilder name = new StringBuilder("variable.ysm_rider_");
        for (int i = 0; i < id.length(); i++) {
            int c = id.charAt(i);
            name.append(hex.charAt(c >>> 4)).append(hex.charAt(c & 15));
        }
        return name.toString();
    }

    static boolean bind(
            JSONObject desc,
            JSONObject clips,
            JSONObject metadata,
            JSONObject controllers,
            JSONObject authored,
            boolean cached)
            throws Exception {
        metadata.put(version, 1);
        if (authored.length() == 0) return false;
        JSONObject scripts = desc.getJSONObject("scripts"),
                aliases = desc.getJSONObject("animations");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        // Older converted files can contain several generated assignments in one array element.
        int publish = -1;
        for (int i = 0; i < pre.length(); i++)
            if (pre.getString(i).contains(hud)) {
                publish = i;
                break;
            }
        if (publish < 0) return false;
        JSONArray base = metadata.optJSONArray("ysm_coded_base");
        boolean coded = base != null;
        if (!coded && hasAuthorMain(metadata)) return false;
        if (!coded) base = scripts.getJSONArray("animate");
        JSONObject tagMembers = null, added = new JSONObject();
        JSONArray bindings = new JSONArray();
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        Map<String, Integer> exact = new LinkedHashMap<>(), byTag = new LinkedHashMap<>();
        int index = PlayerClipBindings.poses.length;
        for (Iterator<String> it = authored.keys(); it.hasNext(); ) {
            String name = it.next(), id = name.substring("vehicle$".length());
            boolean tag = name.charAt(7) == '#';
            JSONArray members = null;
            if (tag) {
                if (tagMembers == null) tagMembers = tags();
                members = tagMembers.optJSONArray(id);
                if (members == null || members.length() == 0) continue;
            }
            JSONObject clip = PlayerClipBindings.translatedClip(authored, name, springs);
            if (clip == null) continue;
            ++index;
            // VehiclePredicate explicitly requests LOOP even if the motion file has no loop flag.
            clip.put("loop", true);
            PlayerClipBindings.bindClip(
                    aliases, bindings, added, clip, "rider_" + index, RiderAnimations.base + index);
            if (tag) {
                for (int i = 0; i < members.length(); i++)
                    byTag.putIfAbsent(members.getString(i), index);
            } else exact.put(id, index);
        }
        if (bindings.length() == 0) return false;
        for (Map.Entry<String, Integer> route : byTag.entrySet())
            exact.putIfAbsent(route.getKey(), route.getValue());
        if (cached) {
            BedrockExpressions.prepare(added);
            BedrockAnimationChannels.normalize(added);
        }
        for (Iterator<String> it = added.keys(); it.hasNext(); ) {
            String key = it.next();
            clips.put(key, added.get(key));
        }
        JSONArray sequence = insertBindings(base, bindings);
        if (coded) {
            metadata.put("ysm_coded_base", sequence);
            if (controllers != null)
                controllers
                        .getJSONObject("animation_controllers")
                        .getJSONObject("controller.animation.ysm_coded_main")
                        .getJSONObject("states")
                        .getJSONObject("default")
                        .put("animations", sequence);
        } else scripts.put("animate", sequence);
        JSONArray ordered = new JSONArray();
        for (String id : exact.keySet()) ordered.put(field(id) + " = -819.75;");
        for (int i = 0; i < publish; i++) ordered.put(pre.get(i));
        String line = pre.getString(publish);
        int split = line.indexOf(hud);
        if (split > 0) ordered.put(line.substring(0, split));
        for (Map.Entry<String, Integer> route : exact.entrySet()) {
            ordered.put(
                    "variable.ysm_pose = (query.is_alive && query.is_riding && "
                            + field(route.getKey())
                            + " == 1) ? "
                            + route.getValue()
                            + " : variable.ysm_pose;");
        }
        ordered.put(line.substring(split));
        for (int i = publish + 1; i < pre.length(); i++) ordered.put(pre.get(i));
        springs.appendTo(ordered);
        scripts.put("pre_animation", ordered);
        return true;
    }

    private static boolean hasAuthorMain(JSONObject metadata) {
        JSONObject names = metadata.optJSONObject("ysm_controllers");
        if (names == null) return false;
        for (Iterator<String> it = names.keys(); it.hasNext(); ) {
            JSONObject entry = names.optJSONObject(it.next());
            if (entry != null
                    && "player.main"
                            .equals(
                                    entry.optString("name")
                                            .replaceFirst("^controller\\.animation\\.", "")))
                return true;
        }
        return false;
    }

    private static JSONArray insertBindings(JSONArray original, JSONArray bindings)
            throws Exception {
        int after = 0;
        for (int i = 0; i < original.length(); i++) {
            JSONObject entry = original.optJSONObject(i);
            if (entry == null || entry.length() == 0) continue;
            String key = entry.keys().next();
            if (key.equals("root") || entry.optString(key).startsWith(RiderAnimations.base))
                after = i + 1;
        }
        JSONArray result = new JSONArray();
        for (int i = 0; i < after; i++) result.put(original.get(i));
        for (int i = 0; i < bindings.length(); i++) result.put(bindings.get(i));
        for (int i = after; i < original.length(); i++) result.put(original.get(i));
        return result;
    }
}
