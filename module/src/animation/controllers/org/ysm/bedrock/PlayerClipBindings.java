package org.ysm.bedrock;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将作者剪辑与姿势条件绑定到游戏动画。一次剪辑翻译成功后才提交弹簧绑定，跳过的剪辑不会占用通道。 */
final class PlayerClipBindings {
    static final int poseDefaultsVersion = 2;
    private static final String stockView =
            "variable.is_first_person || variable.map_face_icon || !variable.ysm_is_local";
    private static final Pattern authorQuery =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(ysm\\.[a-zA-Z0-9_]+)");
    static final String[][] poses = {
        {"death", "!query.is_alive"},
        {"ride_pig", "variable.ysm_locomotion == 4"},
        {"boat", "variable.ysm_locomotion == 5"},
        {"ride", "variable.ysm_locomotion == 6"},
        {"sit", "query.is_riding"},
        {"riptide", "variable.ysm_locomotion == 3"},
        {"sleep", "query.is_sleeping"},
        {"swim", "query.is_swimming"},
        {"ladder_up", "variable.ysm_locomotion == 2 && query.vertical_speed > 0"},
        {"ladder_down", "variable.ysm_locomotion == 2 && query.vertical_speed < 0"},
        {"ladder_stillness", "variable.ysm_locomotion == 2"},
        {"fly", "variable.ysm_locomotion == 1"},
        {"elytra_fly", "query.is_gliding"},
        {"swim_stand", "query.is_in_water && !query.is_on_ground"},
        {"attacked", "query.hurt_time > 0"},
        {"jump", "!query.is_on_ground && !query.is_in_water"},
        {"sneak", "query.is_on_ground && query.is_sneaking && " + PlayerGait.moving},
        {"sneaking", "query.is_on_ground && query.is_sneaking"},
        {"run", "query.is_on_ground && query.is_sprinting"},
        {"walk", "query.is_on_ground && " + PlayerGait.moving},
        {"idle", "1.0"}
    };

    static void configurePlayerPoses(
            JSONObject desc,
            JSONObject clips,
            JSONObject source,
            AuthorControllers.Sources library,
            JSONObject metadata)
            throws Exception {
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray stock = scripts.getJSONArray("animate");
        if (stock.length() != 1 || !"root".equals(stock.getString(0)))
            throw new IOException("Unknown animation root");
        JSONArray animate = new JSONArray().put(new JSONObject().put("root", stockView));
        scripts.put("animate", animate);
        JSONObject aliases = desc.getJSONObject("animations");
        ArrayList<String> predicates = new ArrayList<>();
        JSONArray inherited = new JSONArray();
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (String[] pose : poses) {
            String name = pose[0];
            // 先按游戏状态选姿势，再在作者主动画域查找。作者显式声明的空动画也会覆盖默认姿势。
            AuthorControllers.Group group = library.find(name);
            if (group == null) continue;
            JSONObject clip = translatedClip(group.clips(), name, springs);
            if (clip == null) continue;
            if (group.fallback) inherited.put(name);
            if (!clip.has("loop") || Boolean.FALSE.equals(clip.opt("loop")))
                clip.put("loop", "hold_on_last_frame");
            int index = predicates.size() + 1;
            predicates.add(
                    "variable.ysm_pose = (" + pose[1] + ") ? " + index + " : variable.ysm_pose;");
            bindClip(aliases, animate, clips, clip, name, "variable.ysm_pose == " + index);
        }
        if (inherited.length() != 0) metadata.put("ysm_inherited_player_poses", inherited);
        if (Entry.moduleFile() != null)
            metadata.put("ysm_player_pose_defaults_version", poseDefaultsVersion);
        JSONArray pre = scripts.getJSONArray("pre_animation");
        pre.put("variable.ysm_locomotion = 0;");
        pre.put("variable.ysm_pose = 0;");
        Collections.reverse(predicates);
        for (String predicate : predicates) pre.put(predicate);
        pre.put("variable.ysm_hud_pose = variable.ysm_pose;");
        pre.put("variable.ysm_pose = (" + stockView + ") ? 0 : variable.ysm_pose;");
        String thirdPerson = "!(" + stockView + ")";
        if (aliases.has("blink")) animate.put(new JSONObject().put("blink", thirdPerson));
        for (Iterator<String> keys = source.keys(); keys.hasNext(); ) {
            String name = keys.next();
            JSONObject raw = source.optJSONObject(name);
            if (!name.matches("parallel[0-9]+")
                    || raw == null
                    || raw.optJSONObject("bones") == null
                    || raw.getJSONObject("bones").length() == 0) continue;
            JSONObject clip = translatedClip(source, name, springs);
            if (clip != null) bindClip(aliases, animate, clips, clip, name, thirdPerson);
        }
        springs.appendTo(pre);
        RiderAnimations.bind(desc, clips, metadata, null, library.riderClips(), false);
    }

    static void bindClip(
            JSONObject aliases,
            JSONArray animate,
            JSONObject clips,
            JSONObject clip,
            String name,
            String condition)
            throws JSONException {
        String alias = "ysm_" + name;
        String id = "animation.ysm.player." + name;
        aliases.put(alias, id);
        clips.put(id, clip);
        animate.put(new JSONObject().put(alias, condition));
    }

    static JSONObject translatedClip(
            JSONObject source, String name, BedrockActionRuntime.Bindings springs)
            throws JSONException {
        JSONObject clip = source.optJSONObject(name);
        if (clip == null) return null;
        try {
            BedrockActionRuntime.Bindings candidate = new BedrockActionRuntime.Bindings(springs);
            JSONObject translated =
                    (JSONObject) translate(ParticleBindings.lowerTimeline(clip), candidate);
            springs.adopt(candidate);
            return translated;
        } catch (IllegalArgumentException unsupported) {
            Log.w("YsmBedrock", "Skipping " + name + ": " + unsupported.getMessage());
            return null;
        }
    }

    static Object translate(Object value, BedrockActionRuntime.Bindings springs)
            throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            JSONObject result = new JSONObject();
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                result.put(key, translate(object.get(key), springs));
            }
            return result;
        }
        if (value instanceof JSONArray) {
            JSONArray items = (JSONArray) value, result = new JSONArray();
            for (int i = 0; i < items.length(); i++) result.put(translate(items.get(i), springs));
            return result;
        }
        if (!(value instanceof String)) return value;
        Matcher matcher =
                authorQuery.matcher(springs.translate(PlayerFoodLevel.lower(PlayerItemExpressions.lower((String) value))));
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            if (matcher.group(1) == null) continue;
            String replacement;
            switch (matcher.group()) {
                case "ysm.ground_speed2":
                    replacement = "query.ground_speed";
                    break;
                case "ysm.has_mainhand":
                    replacement = "(query.get_equipped_item_name('main_hand') != '')";
                    break;
                case "ysm.has_offhand":
                    replacement = "(query.get_equipped_item_name('off_hand') != '')";
                    break;
                case "ysm.is_close_eyes":
                    replacement = "variable.is_blinking";
                    break;
                case "ysm.elytra_rot_z":
                    // Left wing roll from the original 1.16 elytra animation, in degrees.
                    replacement =
                            "(query.is_gliding ? math.lerp(-15,-90,(query.position_delta(1) < 0 ? 1-math.pow(-query.movement_direction(1),1.5) : 1)) : (query.is_sneaking ? -45 : -15))";
                    break;
                default:
                    throw new IllegalArgumentException("Unsupported expression " + matcher.group());
            }
            matcher.appendReplacement(buffer, replacement);
        }
        return matcher.appendTail(buffer).toString();
    }
}
