package org.ysm.bedrock;

import org.json.JSONObject;

/** 验证会导致基岩版拒绝整份人物动画的作者数据。 */
public final class ImportedAnimationSchemaCheck {
    public static void main(String[] args) throws Exception {
        JSONObject unlimited = new JSONObject().put("loop", true).put("animation_length", JSONObject.NULL);
        JSONObject finite = new JSONObject().put("animation_length", 1.25);
        JSONObject clips = new JSONObject().put("unlimited", unlimited).put("finite", finite);
        if (!BedrockAnimationChannels.normalize(clips) || unlimited.has("animation_length")
                || finite.getDouble("animation_length") != 1.25 || BedrockAnimationChannels.normalize(clips)) {
            throw new AssertionError("Unexpected handling of authored animation lengths");
        }

        String call = "ctrl.hold('mainhand', ':sword') ? 0 : 1";
        String translated = BedrockExpressions.lower(call, true);
        if (!translated.contains("'diamond_sword'") || translated.contains("ctrl.")
                || translated.contains("attack_time")) {
            throw new AssertionError(translated);
        }
        String offhand = PlayerItemExpressions.lower("CTRL.HOLD(\"offhand\", '$minecraft:shield')");
        if (!offhand.contains("get_equipped_item_name('off_hand') == 'shield'")) throw new AssertionError(offhand);
        String text = "\"ctrl.hold('mainhand', ':sword')\" + v.ctrl.hold('offhand', ':bow')";
        if (!PlayerItemExpressions.lower(text).equals(text)) throw new AssertionError("Modified quoted or unrelated names");
    }
}
