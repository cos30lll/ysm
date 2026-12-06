package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 在作者骨骼姿势完成后，按局部骨骼坐标叠加玩家头部朝向。 */
final class PlayerHeadLook {
    static final String id = "animation.ysm.player.head_look";
    private static final String alias = "ysm_head_look";
    private static final Pattern headBone = Pattern.compile("Head[0-9]*");

    static boolean isHeadBone(String name) {
        return headBone.matcher(name).matches();
    }

    static JSONObject clip(Iterable<String> names) throws JSONException {
        JSONObject heads = new JSONObject();
        for (String name : names) {
            if (!isHeadBone(name)) continue;
            JSONArray rotation =
                    new JSONArray()
                            .put("query.target_x_rotation")
                            .put("math.clamp(query.target_y_rotation, -85, 85)")
                            .put(0);
            heads.put(name, new JSONObject().put("rotation", rotation));
        }
        return heads.length() == 0 ? null : new JSONObject().put("loop", true).put("bones", heads);
    }

    static JSONObject clip(JSONArray bones) throws JSONException {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < bones.length(); i++)
            names.add(bones.getJSONObject(i).getString("name"));
        return clip(names);
    }

    static void bind(JSONObject description, JSONObject clips, JSONObject look)
            throws JSONException {
        if (look == null || description.getJSONObject("animations").has(alias)) return;
        description.getJSONObject("animations").put(alias, id);
        description
                .getJSONObject("scripts")
                .getJSONArray("animate")
                .put(new JSONObject().put(alias, ActionBindings.view));
        clips.put(id, look);
    }
}
