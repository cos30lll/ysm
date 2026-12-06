package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 修复已知作者动画片段中的异常表达式和盾牌通道，避免单个片段使整份玩家动画文件无法加载。 */
final class ModelAnimationInputs {
    private static final String useShieldClip =
            "animation.ysm.player.equipment_use_mainhand_shield";
    private static final String holdShieldClip =
            "animation.ysm.player.equipment_hold_mainhand_shield";
    private static final String offhandShieldClip =
            "animation.ysm.player.equipment_use_offhand_shield";
    private static final Pattern maidQueryPattern =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(tlm\\.is_sitting)\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())",
                    Pattern.CASE_INSENSITIVE);

    private ModelAnimationInputs() {}

    static void prepare(File pack) throws Exception {
        File file = new File(pack, "animations/ysm_player.animation.json");
        if (!file.isFile()) return;
        String original = ResourcePackStore.read(file);
        if (!original.contains("\"O\"")
                && !original.toLowerCase(java.util.Locale.ROOT).contains("tlm.is_sitting")) return;
        JSONObject doc = new JSONObject(original);
        JSONObject clips = doc.getJSONObject("animations");
        boolean changed = false;
        // 精灵作者在持盾、使用副手及挥动时隐藏原版握点。这个匹配的通道将数字 0 误写成了字母 O。
        JSONObject grip = bone(clips, useShieldClip, "RightHandLocator");
        if (grip != null
                && "O".equals(grip.opt("scale"))
                && hidden(bone(clips, holdShieldClip, "RightHandLocator"))
                && hidden(bone(clips, offhandShieldClip, "LeftHandLocator"))) {
            grip.put("scale", new JSONArray().put(0).put(0).put(0));
            changed = true;
        }
        for (Iterator<String> names = clips.keys(); names.hasNext(); ) {
            JSONObject clip = clips.getJSONObject(names.next());
            JSONObject bones = clip.optJSONObject("bones");
            if (bones != null) changed |= bindMaid(bones);
        }
        if (changed) Files.write(file.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject bone(JSONObject clips, String name, String bone) {
        JSONObject clip = clips.optJSONObject(name),
                bones = clip == null ? null : clip.optJSONObject("bones");
        return bones == null ? null : bones.optJSONObject(bone);
    }

    private static boolean hidden(JSONObject bone) throws JSONException {
        Object raw = bone == null ? null : bone.opt("scale");
        if (raw instanceof Number) return ((Number) raw).doubleValue() == 0;
        if (!(raw instanceof JSONArray)) return false;
        JSONArray scale = (JSONArray) raw;
        return scale.length() == 3
                && scale.optDouble(0, Double.NaN) == 0
                && scale.optDouble(1, Double.NaN) == 0
                && scale.optDouble(2, Double.NaN) == 0;
    }

    private static boolean bindMaid(Object node) throws JSONException {
        boolean changed = false;
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object value = object.get(key);
                if (value instanceof String) {
                    String next = maid((String) value);
                    if (!next.equals(value)) {
                        object.put(key, next);
                        changed = true;
                    }
                } else changed |= bindMaid(value);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                Object value = array.get(i);
                if (value instanceof String) {
                    String next = maid((String) value);
                    if (!next.equals(value)) {
                        array.put(i, next);
                        changed = true;
                    }
                } else changed |= bindMaid(value);
            }
        }
        return changed;
    }

    // 女仆扩展在女仆实体上提供此变量。r111 求值器在玩家身上始终读取零，与坐姿无关。
    private static String maid(String value) {
        if (value.toLowerCase(java.util.Locale.ROOT).indexOf("tlm.is_sitting") < 0) return value;
        Matcher hit = maidQueryPattern.matcher(value);
        StringBuffer out = new StringBuffer();
        while (hit.find()) if (hit.group(1) != null) hit.appendReplacement(out, "0");
        return hit.appendTail(out).toString();
    }
}
