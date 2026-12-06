package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从作者物品使用逻辑提取弓结束拉弦时的触发条件与音效。 */
final class BowReleaseSound {
    static final String file = "audio/bow-release.json";
    static final String checked = "ysm_bow_release_inspected";
    static final String marker = "variable.ysm_bow_release_";
    private static final String slot = "@player_ctrl_use.molang";
    private static final String use = "ctrl\\.use\\('(?:mainhand|offhand)',':bow'\\)";
    private static final Pattern script =
            Pattern.compile(
                    "\\((v\\.[A-Za-z_][A-Za-z0-9_]*)>("
                            + use
                            + ")\\)\\?\\{\\1=0;"
                            + "ysm\\.play_sound\\('([A-Za-z0-9_.-]+)','([A-Za-z0-9_./-]+)',([0-7])\\);"
                            + "returnctrl\\.state_continue;\\};\\1=\\2;");
    private static final Pattern token =
            Pattern.compile("'[^']*'|[A-Za-z_][A-Za-z_0-9]*|[0-9]+|[^\\s]");

    static boolean isUseLayer(String layer) {
        return layer.equals("animation.ysm.player.use_mainhand")
                || layer.equals("animation.ysm.player.use_offhand")
                || layer.startsWith("animation.ysm.player.equipment_use_mainhand_")
                || layer.startsWith("animation.ysm.player.equipment_use_offhand_");
    }

    static boolean missing(JSONObject card) {
        if (card.has(checked)) return false;
        JSONArray issues = card.optJSONArray("ysm_function_issues");
        for (int i = 0; issues != null && i < issues.length(); i++)
            if (issues.optString(i).split(" · ", 2)[0].endsWith(slot)) return true;
        return false;
    }

    static JSONObject parse(String source) throws Exception {
        String clean = source.replace("\uFEFF", "").replaceAll("//[^\\r\\n]*", "");
        Matcher tokens = token.matcher(clean);
        StringBuilder compact = new StringBuilder();
        while (tokens.find()) compact.append(tokens.group());
        Matcher m = script.matcher(compact);
        if (!m.matches()) return null;
        String hand = m.group(2).contains("'offhand'") ? "offhand" : "mainhand";
        String variable = m.group(1).substring(2);
        String expected =
                "("
                        + m.group(1)
                        + ">ctrl.use('"
                        + hand
                        + "',':bow'))?{"
                        + m.group(1)
                        + "=0;ysm.play_sound('"
                        + m.group(3)
                        + "','"
                        + m.group(4)
                        + "',"
                        + m.group(5)
                        + ");return ctrl.state_continue;};"
                        + m.group(1)
                        + "=ctrl.use('"
                        + hand
                        + "',':bow');";
        if (!tokens(clean).equals(tokens(expected))) return null;
        return new JSONObject()
                .put("hand", hand)
                .put("variable", "variable." + variable.toLowerCase(Locale.ROOT))
                .put("id", m.group(3))
                .put("sound", m.group(4))
                .put("mode", Integer.parseInt(m.group(5)));
    }

    private static String tokens(String source) {
        Matcher m = token.matcher(source);
        StringBuilder out = new StringBuilder();
        while (m.find()) out.append(m.group()).append(' ');
        return out.toString();
    }

    static void bind(
            Directory root,
            JSONObject source,
            JSONObject desc,
            JSONObject card,
            Map<String, byte[]> files)
            throws Exception {
        if (!missing(card)) return;
        card.put(checked, 1);
        JSONArray issues = card.getJSONArray("ysm_function_issues");
        int index = -1;
        String path = "";
        for (int i = 0; i < issues.length(); i++) {
            String event = issues.getString(i).split(" · ", 2)[0];
            if (!event.endsWith(slot)) continue;
            if (index >= 0) return;
            index = i;
            path = event;
        }
        if (index < 0) return;
        JSONObject sound =
                parse(new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8));
        if (sound == null) return;
        String cue = sound.getString("sound");
        String event =
                ModelAudio.register(root, source, Collections.singleton(cue), files).get(cue);
        if (event == null) return;
        sound.put("event", event);
        files.put(file, sound.toString().getBytes(StandardCharsets.UTF_8));
        JSONArray init = desc.getJSONObject("scripts").getJSONArray("initialize");
        init.put(marker + sound.getString("hand") + " = 1;");
        init.put(sound.getString("variable") + " = 0;");
        JSONArray pre = desc.getJSONObject("scripts").getJSONArray("pre_animation");
        pre.put(
                sound.getString("variable")
                        + " = query.is_using_item && !query.is_sleeping && ("
                        + EquipmentAnimations.item(sound.getString("hand"), ":bow")
                        + ");");
        card.put("ysm_bow_release", sound);
        issues.remove(index);
    }
}
