package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Set;
import java.util.TreeSet;

/** 将只对拥有者生效的飞行动作应用到烟花模型所有根骨骼的共同上层。 */
final class RocketAssembly {
    static final String version = "ysm_rocket_mount_version";
    private static final String owner = "variable.ysm_projectile_owner";
    private static final String stockMovementClip = "animation.fireworks_rocket.move";
    private static final String mount = "ysm_rocket_mount";
    private static final String flight = "animation.ysm.fireworks_rocket.mount";

    private static int stockMove(JSONObject desc) {
        JSONObject aliases = desc.optJSONObject("animations");
        JSONObject scripts = desc.optJSONObject("scripts");
        JSONArray order = scripts == null ? null : scripts.optJSONArray("animate");
        if (aliases == null || !stockMovementClip.equals(aliases.optString("move"))) return -1;
        for (int i = 0; order != null && i < order.length(); i++)
            if ("move".equals(order.opt(i))) return i;
        return -1;
    }

    static boolean bind(JSONObject geometry, JSONObject desc, JSONObject clips)
            throws JSONException {
        int move = stockMove(desc);
        if (move < 0) return false;
        JSONArray bones = geometry.getJSONArray("bones");
        if (bones.length() == 0) return false;
        JSONObject aliases = desc.getJSONObject("animations");
        Set<String> reserved = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < bones.length(); i++)
            reserved.add(bones.getJSONObject(i).getString("name"));
        for (Iterator<String> it = aliases.keys(); it.hasNext(); ) {
            JSONObject clip = clips.optJSONObject(aliases.optString(it.next()));
            JSONObject tracks = clip == null ? null : clip.optJSONObject("bones");
            if (tracks != null)
                for (Iterator<String> keys = tracks.keys(); keys.hasNext(); )
                    reserved.add(keys.next());
        }
        String frame = mount;
        while (reserved.contains(frame)) frame += "_";
        JSONArray mounted =
                new JSONArray()
                        .put(
                                new JSONObject()
                                        .put("name", frame)
                                        .put("pivot", new JSONArray().put(0).put(0).put(0)));
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            if (bone.optString("parent").isEmpty()) bone.put("parent", frame);
            mounted.put(bone);
        }
        geometry.put("bones", mounted);
        String alias = mount, clip = flight;
        while (aliases.has(alias)) alias += "_";
        while (clips.has(clip)) clip += "_";
        JSONArray order = desc.getJSONObject("scripts").getJSONArray("animate");
        order.put(move, new JSONObject().put("move", "!" + owner));
        order.put(new JSONObject().put(alias, owner));
        aliases.put(alias, clip);
        JSONObject transform =
                new JSONObject()
                        .put("scale", 0.7)
                        .put(
                                "rotation",
                                new JSONArray()
                                        .put("-query.target_x_rotation")
                                        .put("-query.target_y_rotation")
                                        .put(0));
        clips.put(
                clip,
                new JSONObject()
                        .put("loop", true)
                        .put("bones", new JSONObject().put(frame, transform)));
        return true;
    }
}
