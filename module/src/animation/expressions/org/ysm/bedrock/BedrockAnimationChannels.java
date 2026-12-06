package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/** 规范化提交给 1.16 的骨骼动画。没有骨骼轨道时省略字段，存在字段时至少保留一根骨骼。 */
final class BedrockAnimationChannels {
    static final String cacheKey = "ysm_animation_channels_version";
    private static final String[] transforms = {"position", "rotation", "scale"};
    private static final String[] events = {"timeline", "sound_effects", "particle_effects"};

    static boolean normalize(JSONObject clips) throws JSONException {
        if (clips.length() == 0) {
            // The module's anchor always supplies this resource, even for a static-only author.
            clips.put("animation.ysm.player.empty", new JSONObject().put("loop", false));
            return true;
        }
        boolean changed = false;
        for (Iterator<String> it = clips.keys(); it.hasNext(); ) {
            JSONObject clip = clips.optJSONObject(it.next());
            if (clip == null) continue;
            // 部分二进制模型以无限时长表示持续姿态，投影为 JSON 时得到 null。
            // 基岩版省略时长即可按关键帧计算，传入 null 会违反动画文件的数字类型要求。
            if (clip.has("animation_length") && clip.isNull("animation_length")) {
                clip.remove("animation_length");
                changed = true;
            }
            JSONObject bones = clip.optJSONObject("bones");
            if (bones != null) {
                for (Iterator<String> names = bones.keys(); names.hasNext(); ) {
                    JSONObject tracks = bones.optJSONObject(names.next());
                    if (tracks == null) continue;
                    for (String key : transforms) {
                        if (emptyContainer(tracks.opt(key))) {
                            tracks.remove(key);
                            changed = true;
                        }
                    }
                    if (tracks.length() == 0) {
                        if (clip.optBoolean("override_previous_animation"))
                            tracks.put("position", new JSONArray().put(0).put(0).put(0));
                        else names.remove();
                        changed = true;
                    }
                }
                if (bones.length() == 0) {
                    clip.remove("bones");
                    changed = true;
                }
            }
            for (String event : events) {
                if (emptyContainer(clip.opt(event))) {
                    clip.remove(event);
                    changed = true;
                }
            }
            if (clip.length() == 0) {
                clip.put("loop", false);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean emptyContainer(Object value) {
        return (value instanceof JSONObject && ((JSONObject) value).length() == 0)
                || (value instanceof JSONArray && ((JSONArray) value).length() == 0);
    }
}
