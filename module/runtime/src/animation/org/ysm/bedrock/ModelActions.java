package org.ysm.bedrock;

import android.app.Activity;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 把轮盘表单值写入资源包，向游戏播放一次性动作。表单保存在偏好设置中，动作的播放进度跟随当前玩家。 */
final class ModelActions {
    static native void request(int id, boolean locked, float duration);

    static void stop() {
        request(0, false, 0);
    }

    private static final String formAssignment = "variable.ysm_act_form_value = ";
    private static final String numberPattern =
            "[-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?";
    private static final Pattern binding =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|"
                            + "(?<![\\w.])variable\\.ysm_act_(id|form_key|form_value)\\s*=\\s*"
                            + "("
                            + numberPattern
                            + ")\\s*;");
    private static final Pattern initialValue =
            Pattern.compile(
                    "\\s*((?:v|variable)\\.[a-z_][a-z0-9_]*)\\s*=\\s*("
                            + numberPattern
                            + ")\\s*;\\s*",
                    Pattern.CASE_INSENSITIVE);

    static final class Selection {
        final Map<Integer, Float> forms;

        Selection(Map<Integer, Float> forms) {
            this.forms = Collections.unmodifiableMap(new TreeMap<>(forms));
        }

        String revisionSuffix() {
            if (forms.isEmpty()) return "";
            StringBuilder revision = new StringBuilder("/forms");
            for (Map.Entry<Integer, Float> field : forms.entrySet())
                revision.append('/').append(field.getKey()).append('=').append(field.getValue());
            return revision.toString();
        }
    }

    // 只持久化作者表单的值。重播动作必须由玩家重新点击轮盘。
    static Selection idle(Activity game, String modelId) {
        return new Selection(forms(game, modelId));
    }

    private static Map<Integer, Float> forms(Activity game, String modelId) {
        String prefix = modelId + "/";
        SharedPreferences prefs =
                game.getSharedPreferences("YsmBedrockForms", Activity.MODE_PRIVATE);
        Map<Integer, Float> values = new TreeMap<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (!entry.getKey().startsWith(prefix) || !(entry.getValue() instanceof Float))
                continue;
            String route = RouletteForms.route(entry.getKey().substring(prefix.length()));
            float value = (Float) entry.getValue();
            if (!route.isEmpty() && Float.isFinite(value))
                values.put(ActionBindings.code(route), value);
        }
        return values;
    }

    // 此时发布目录仍是私有的，可以一次性绑定脚本和轮盘。
    static void apply(File stagedPack, Selection selection) throws Exception {
        File player = new File(stagedPack, "entity/player.entity.json");
        JSONObject entity =
                new JSONObject(
                        new String(Files.readAllBytes(player.toPath()), StandardCharsets.UTF_8));
        JSONObject desc =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONArray pre = desc.getJSONObject("scripts").getJSONArray("pre_animation");
        File metadata = new File(stagedPack, "YSM-model-metadata.json");
        if (selection != null && !selection.forms.isEmpty() && metadata.isFile()) {
            JSONObject actions =
                    new JSONObject(ResourcePackStore.read(metadata)).optJSONObject("ysm_actions");
            Map<Integer, Float> values = new TreeMap<>(selection.forms);
            for (Map.Entry<Integer, Float> entry : values.entrySet())
                entry.setValue(RouletteForms.savedValue(actions, entry.getKey(), entry.getValue()));
            selection = new Selection(values);
        }
        String clock = wheelClock(stagedPack, desc.optJSONObject("animations"));
        if (clock.isEmpty() && (selection == null || selection.forms.isEmpty())) return;
        bind(pre, selection, clock);
        Files.write(player.toPath(), entity.toString().getBytes(StandardCharsets.UTF_8));
    }

    // 控制器可能稍后写入作者默认值。限制范围以外的合成零值会逐帧覆盖初始化结果，甚至把模型根骨骼缩为零。
    static void restoreRangeDefaults(File stage) throws Exception {
        File cardFile = new File(stage, "YSM-model-metadata.json");
        if (!cardFile.isFile()) return;
        JSONObject card = new JSONObject(ResourcePackStore.read(cardFile)),
                actions = card.optJSONObject("ysm_actions");
        JSONArray buttons =
                actions == null ? null : actions.optJSONArray("extra_animation_buttons");
        if (buttons == null) return;
        File playerFile = new File(stage, "entity/player.entity.json");
        JSONObject player = null;
        JSONArray scriptsInit = null, pre = null;
        Map<Integer, Float> restored = new TreeMap<>();
        for (int b = 0; b < buttons.length(); b++) {
            JSONObject button = buttons.optJSONObject(b);
            JSONArray forms = button == null ? null : button.optJSONArray("config_forms");
            for (int f = 0; forms != null && f < forms.length(); f++) {
                JSONObject form = forms.optJSONObject(f);
                if (form == null || !"range".equals(form.optString("type"))) continue;
                String route = RouletteForms.route(form.optString("value"));
                if (route.isEmpty()) continue;
                int id = ActionBindings.code(route);
                String key = "default_" + id;
                double current = actions.optDouble(key, Double.NaN),
                        min = form.optDouble("min", 0),
                        max = form.optDouble("max", 100);
                if (!Double.isFinite(current)
                        || !(form.optDouble("step", 1) > 0 && min <= max)
                        || (current >= min && current <= max)) continue;
                if (player == null) {
                    player = new JSONObject(ResourcePackStore.read(playerFile));
                    JSONObject scripts =
                            player.getJSONObject("minecraft:client_entity")
                                    .getJSONObject("description")
                                    .getJSONObject("scripts");
                    scriptsInit = scripts.optJSONArray("initialize");
                    pre = scripts.getJSONArray("pre_animation");
                }
                for (int i = scriptsInit == null ? -1 : scriptsInit.length() - 1; i >= 0; i--) {
                    Matcher match = initialValue.matcher(scriptsInit.optString(i));
                    if (!match.matches() || !route.equals(RouletteForms.route(match.group(1))))
                        continue;
                    float initial = Float.parseFloat(match.group(2));
                    if (Float.isFinite(initial) && initial >= min && initial <= max) {
                        restored.put(id, initial);
                        actions.put(key, initial);
                    }
                    break;
                }
            }
        }
        if (restored.isEmpty()) return;
        bind(pre, new Selection(restored), "");
        Files.write(playerFile.toPath(), player.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(cardFile.toPath(), card.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void bind(JSONArray pre, Selection selection, String clock) throws Exception {
        boolean bound = false;
        Float formValue = null;
        for (int i = 0; i < pre.length(); ++i) {
            String expression = pre.optString(i);
            if (!clock.isEmpty() && expression.contains(clock)) bound = true;
            Matcher match = binding.matcher(expression);
            StringBuffer updated = new StringBuffer();
            while (match.find()) {
                String kind = match.group(1);
                if (kind == null) continue;
                double value = Double.parseDouble(match.group(2));
                if ("form_key".equals(kind)) {
                    formValue = selection == null ? null : selection.forms.get((int) value);
                } else if ("form_value".equals(kind)) {
                    if (formValue != null)
                        match.appendReplacement(
                                updated,
                                Matcher.quoteReplacement(formAssignment + formValue + ";"));
                    formValue = null;
                } else if (!clock.isEmpty() && value == 0) {
                    match.appendReplacement(updated, Matcher.quoteReplacement(clock));
                    bound = true;
                }
            }
            pre.put(i, match.appendTail(updated).toString());
        }
        if (!clock.isEmpty() && !bound) throw new IOException("资源包缺少作者动作入口");
    }

    // 省略时长的动画在最后一个关键帧结束。无关键帧的静态姿势默认在轮盘中停留一秒。
    static double duration(JSONObject clip) {
        double natural = naturalDuration(clip);
        return natural > 0 ? natural : 1;
    }

    static double naturalDuration(JSONObject clip) {
        double declared = clip.optDouble("animation_length", 0);
        if (Double.isFinite(declared) && declared > 0) return declared;
        double last = 0;
        for (String section : new String[] {"timeline", "sound_effects", "particle_effects"})
            last = Math.max(last, lastKey(clip.optJSONObject(section)));
        JSONObject bones = clip.optJSONObject("bones");
        if (bones != null)
            for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
                JSONObject bone = bones.optJSONObject(it.next());
                if (bone != null)
                    for (String channel : new String[] {"position", "rotation", "scale"})
                        last = Math.max(last, lastKey(bone.optJSONObject(channel)));
            }
        return last;
    }

    private static double lastKey(JSONObject track) {
        double last = 0;
        if (track != null)
            for (Iterator<String> keys = track.keys(); keys.hasNext(); )
                try {
                    double time = Double.parseDouble(keys.next());
                    if (Double.isFinite(time)) last = Math.max(last, time);
                } catch (NumberFormatException ignored) {
                }
        return last;
    }

    private static String family(String key) {
        return "q.has_any_family('ysm:wheel_" + key + "')";
    }

    private static String wheelClock(File stage, JSONObject aliases) throws Exception {
        Map<Integer, String> actions = new TreeMap<>();
        if (aliases != null)
            for (Iterator<String> keys = aliases.keys(); keys.hasNext(); ) {
                String alias = keys.next();
                if (alias.matches("ysm_extra_[0-9]{1,8}"))
                    actions.put(Integer.parseInt(alias.substring(10)), aliases.getString(alias));
            }
        if (actions.isEmpty()) return "";
        JSONObject motion =
                new JSONObject(
                        ResourcePackStore.read(
                                new File(stage, "animations/ysm_player.animation.json")));
        JSONObject clips = motion.getJSONObject("animations");
        JSONObject lengths = new JSONObject();
        StringBuilder choose = new StringBuilder();
        for (Map.Entry<Integer, String> action : actions.entrySet()) {
            JSONObject clip = clips.optJSONObject(action.getValue());
            if (clip == null) continue;
            int id = action.getKey();
            lengths.put(Integer.toString(id), duration(clip));
            choose.append(family(Integer.toString(id)))
                    .append("?{v.ysm_ui_pick=")
                    .append(id)
                    .append(";v.ysm_ui_length=")
                    .append(duration(clip))
                    .append(";};");
        }
        if (choose.length() == 0) return "";
        File cardFile = new File(stage, "YSM-model-metadata.json");
        if (cardFile.isFile()) {
            JSONObject card = new JSONObject(ResourcePackStore.read(cardFile)),
                    wheel = card.optJSONObject("ysm_actions");
            if (wheel != null) {
                wheel.put("cycle_seconds", lengths);
                Files.write(cardFile.toPath(), card.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        // 世界时钟每个游戏时刻只推进一次。HUD 读取同一姿势，重复绘制时跳过时间轴事件。
        return "t.ysm_live="
                + family("sample")
                + " && !(v.map_face_icon??0);"
                + "t.ysm_world=t.ysm_live ? (q.is_in_ui ? "
                + family("hud")
                + " : "
                + family("world")
                + ") : 0;"
                + "t.ysm_new=t.ysm_live && t.ysm_world ? "
                + family("new")
                + " : 0;"
                + "t.ysm_new?{v.ysm_ui_pick=0;v.ysm_ui_pending=1;v.ysm_ui_probe=q.life_time;"
                + "v.ysm_ui_elapsed=0;v.ysm_ui_locked="
                + family("locked")
                + ";"
                + choose
                + "};"
                + "t.ysm_start=t.ysm_live && t.ysm_world && (v.ysm_ui_pending??0) && q.life_time!=v.ysm_ui_probe;"
                + "t.ysm_start?{v.ysm_ui_pending=0;v.ysm_ui_start=q.life_time;"
                + "v.ysm_ui_token=1+math.mod((v.ysm_ui_token??0),8388607);v.ysm_ui_event="
                + family("started")
                + ";};"
                + "t.ysm_running=t.ysm_live && t.ysm_world && !(v.ysm_ui_pending??0);"
                + "t.ysm_running?{v.ysm_ui_elapsed=math.max(0,q.life_time-v.ysm_ui_start);};"
                + "t.ysm_end=t.ysm_running && v.ysm_ui_elapsed>=v.ysm_ui_length;"
                + "t.ysm_move=t.ysm_running && !t.ysm_start && !v.ysm_ui_locked && v.ysm_act_move;"
                + "t.ysm_end?{v.ysm_ui_event="
                + family("completed")
                + ";};"
                + "t.ysm_move && !t.ysm_end?{v.ysm_ui_event="
                + family("interrupted")
                + ";};"
                + "variable.ysm_act_id = t.ysm_live && !t.ysm_end && !t.ysm_move && !(v.ysm_ui_pending??0) && !v.is_first_person && "
                + family("visible")
                + " ? (v.ysm_ui_pick??0) : 0;";
    }
}
