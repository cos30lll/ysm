package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将带倒计时的作者控制器转换为单次播放请求，倒计时随条件求值推进。 */
final class CountdownAnimation {
    private static final Pattern event =
            Pattern.compile(".*@player_ctrl_pre_parallel_([0-7])\\.molang");
    private static final Pattern clock = Pattern.compile("variable\\.ysm_countdown_[0-7]_time");
    private static final String inspectedHandlersKey = "ysm_countdown_handlers";
    private static final String[] stateNames = {"default", "first", "second"};

    static boolean usesControllerClock(JSONObject clip) {
        return clock.matcher(clip.optString("anim_time_update")).matches();
    }

    static Map<String, String> missing(JSONObject metadata) {
        Map<String, String> slots = new HashMap<>();
        JSONArray issues = metadata.optJSONArray("ysm_function_issues");
        JSONObject inspected = metadata.optJSONObject(inspectedHandlersKey);
        for (int i = 0; issues != null && i < issues.length(); i++) {
            String path = issues.optString(i).split(" · ", 2)[0];
            Matcher event = CountdownAnimation.event.matcher(path);
            if (event.matches() && (inspected == null || !inspected.has(path)))
                slots.put(path, event.group(1));
        }
        return slots;
    }

    static void bind(
            Directory root,
            JSONObject desc,
            JSONObject clips,
            JSONObject source,
            JSONObject meta,
            Map<String, byte[]> files)
            throws Exception {
        Map<String, String> paths = missing(meta);
        if (paths.isEmpty()) return;
        JSONObject inspected = new JSONObject();
        JSONArray issues = meta.getJSONArray("ysm_function_issues");
        for (int i = 0; i < issues.length(); i++) {
            String path = issues.getString(i).split(" · ", 2)[0], slot = paths.get(path);
            if (slot == null) continue;
            try {
                if (java.util.Collections.frequency(paths.values(), slot) != 1
                        || overrides(meta, slot)) {
                    inspected.put(path, 0);
                    continue;
                }
                String text =
                        new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8)
                                .replace("\uFEFF", "");
                String[] row =
                        (String[])
                                BoneFunctionSamples.runtime()
                                        .getMethod(
                                                "countdownController", String.class, String.class)
                                        .invoke(null, text, path);
                int id = install(desc, clips, source, meta, files, slot, row);
                inspected.put(path, id);
                if (id != 0) issues.remove(i--);
            } catch (InvocationTargetException unrecognized) {
                inspected.put(path, 0);
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                /* Revisit when the author runtime is available. */
            }
        }
        if (inspected.length() > 0) meta.put(inspectedHandlersKey, inspected);
    }

    private static boolean overrides(JSONObject meta, String slot) {
        String name = "player.pre_parallel_" + slot;
        JSONObject controllers = meta.optJSONObject("ysm_controllers");
        if (controllers != null)
            for (Iterator<String> it = controllers.keys(); it.hasNext(); ) {
                JSONObject info = controllers.optJSONObject(it.next());
                if (info != null
                        && name.equals(
                                info.optString("name")
                                        .replaceFirst("^controller\\.animation\\.", "")))
                    return true;
            }
        JSONArray issues = meta.optJSONArray("ysm_controller_issues");
        for (int i = 0; issues != null && i < issues.length(); i++) {
            String[] parts = issues.optString(i).split(" · ", 3);
            if (parts.length == 3
                    && name.equals(parts[1].replaceFirst("^controller\\.animation\\.", "")))
                return true;
        }
        return false;
    }

    private static int install(
            JSONObject desc,
            JSONObject clips,
            JSONObject source,
            JSONObject meta,
            Map<String, byte[]> files,
            String slot,
            String[] row)
            throws Exception {
        JSONObject[] assets = new JSONObject[2];
        float[] lengths = new float[2];
        String prefix = "variable.ysm_countdown_" + slot + "_";
        JSONObject names = meta.optJSONObject("ysm_controllers");
        int id = names == null ? 1 : names.length() + 1;
        if (id >= 4096) return 0;
        for (int i = 0; i < 2; i++) {
            BedrockActionRuntime.Bindings bindings = new BedrockActionRuntime.Bindings();
            JSONObject clip = PlayerClipBindings.translatedClip(source, row[6 + i], bindings);
            JSONArray springs = new JSONArray();
            bindings.appendTo(springs);
            if (clip == null
                    || springs.length() != 0
                    || !clip.has("bones")
                    || clip.has("anim_time_update")
                    || !clip.optString("loop", "false").equals("false")
                    || clip.has("start_delay")
                    || clip.has("loop_delay")
                    || clip.has("timeline")
                    || clip.has("sound_effects")
                    || clip.has("particle_effects")) return 0;
            lengths[i] = (float) clip.optDouble("animation_length", Double.NaN);
            if (!Float.isFinite(lengths[i]) || lengths[i] <= 0) return 0;
            Object weight = clip.opt("blend_weight");
            clip.put(
                    "blend_weight",
                    weight == null ? prefix + "weight" : "(" + weight + ") * " + prefix + "weight");
            clip.put("anim_time_update", prefix + "time");
            assets[i] = clip;
        }
        JSONObject document =
                files.containsKey(AuthorControllers.path)
                        ? new JSONObject(
                                new String(
                                        files.get(AuthorControllers.path), StandardCharsets.UTF_8))
                        : new JSONObject()
                                .put("format_version", "1.10.0")
                                .put("animation_controllers", new JSONObject());
        String alias = "ysm_author_controller_" + id, controller = "controller.animation." + alias;
        JSONObject states = new JSONObject(), labels = new JSONObject();
        JSONArray steps = frame(prefix, row, lengths);
        JSONObject aliases = desc.getJSONObject("animations"),
                scripts = desc.getJSONObject("scripts");
        for (int i = 0; i < stateNames.length; i++) {
            JSONObject state =
                    new JSONObject()
                            .put(
                                    "on_entry",
                                    new JSONArray()
                                            .put(
                                                    "variable.ysm_controller_state = "
                                                            + (id * 4096 + i + 1)
                                                            + ";"));
            if (i > 0) {
                String name = alias + "_clip_" + i, asset = "animation.ysm." + name;
                clips.put(asset, assets[i - 1]);
                aliases.put(name, asset);
                state.put("animations", new JSONArray().put(name));
            }
            // Bedrock evaluates transitions in order. Execute the predicate once in this exact
            // slot before testing any destination, including frames that stay in the same state.
            JSONArray transitions = new JSONArray();
            for (int n = 0; n < steps.length(); n++)
                transitions.put(
                        new JSONObject().put(stateNames[i], steps.getString(n) + " return 0;"));
            for (int target = 0; target < stateNames.length; target++)
                if (target != i)
                    transitions.put(
                            new JSONObject().put(stateNames[target], prefix + "show == " + target));
            states.put(stateNames[i], state.put("transitions", transitions));
            labels.put(Integer.toString(i + 1), i == 0 ? "default" : row[5 + i]);
        }
        document.getJSONObject("animation_controllers")
                .put(controller, new JSONObject().put("states", states));
        files.put(AuthorControllers.path, document.toString().getBytes(StandardCharsets.UTF_8));
        aliases.put(alias, controller);
        scripts.getJSONArray("animate")
                .put(
                        new JSONObject()
                                .put(alias, "variable.ysm_is_local && !variable.map_face_icon"));
        JSONArray old = scripts.optJSONArray("initialize"),
                init = new JSONArray().put(row[0] + " = 0;").put(row[1] + " = 0;");
        for (String key :
                new String[] {"phase", "last", "clip", "start", "end", "time", "weight", "show"})
            init.put(prefix + key + " = 0;");
        for (int j = 0; old != null && j < old.length(); j++) init.put(old.get(j));
        scripts.put("initialize", init);
        if (names == null) {
            names = new JSONObject();
            meta.put("ysm_controllers", names);
        }
        names.put(
                Integer.toString(id),
                new JSONObject().put("name", "player.pre_parallel_" + slot).put("states", labels));
        return id;
    }

    static JSONArray frame(String prefix, String[] row, float[] lengths) {
        String phase = prefix + "phase",
                last = prefix + "last",
                clip = prefix + "clip",
                timer = row[0],
                choice = row[1];
        String cont = prefix + "continue",
                request = prefix + "request",
                changed = prefix + "changed",
                start = prefix + "begin";
        String ended = prefix + "finished",
                stop = prefix + "stop",
                now = "query.life_time",
                age = "(" + now + " - " + prefix + "start)";
        String length = "(" + clip + " == 1 ? " + lengths[0] + " : " + lengths[1] + ")";
        JSONArray steps = new JSONArray();
        steps.put(
                cont
                        + " = "
                        + timer
                        + " > 0; "
                        + prefix
                        + "draw = !"
                        + cont
                        + " && "
                        + phase
                        + " != 2;");
        steps.put(
                timer
                        + " = "
                        + cont
                        + " ? "
                        + timer
                        + " - 1 : ("
                        + prefix
                        + "draw ? math.random_integer("
                        + row[2]
                        + ","
                        + row[3]
                        + ") : "
                        + timer
                        + ");");
        steps.put(
                choice
                        + " = "
                        + prefix
                        + "draw ? math.random_integer("
                        + row[4]
                        + ","
                        + row[5]
                        + ") : "
                        + choice
                        + ";");
        steps.put(
                request
                        + " = "
                        + choice
                        + " ? 2 : 1; "
                        + changed
                        + " = !"
                        + cont
                        + " && "
                        + request
                        + " != "
                        + last
                        + ";");
        steps.put(
                start + " = " + cont + " && " + phase + " == 1; " + stop + " = !" + cont + " && !"
                        + changed + " && " + phase + " == 2;");
        steps.put(
                ended + " = " + cont + " && " + phase + " == 2 && " + age + " >= " + length + ";");
        // The ending transition snapshots the last evaluated pose. A new set_animation clears
        // the old queues immediately, but does not consume its pending request until CONTINUE.
        steps.put(
                prefix
                        + "time = "
                        + start
                        + " ? 0 : ("
                        + cont
                        + " && "
                        + phase
                        + " == 2 && !"
                        + ended
                        + " ? "
                        + age
                        + " : "
                        + prefix
                        + "time);");
        steps.put(
                prefix
                        + "start = "
                        + start
                        + " ? "
                        + now
                        + " : "
                        + prefix
                        + "start; "
                        + prefix
                        + "end = ("
                        + ended
                        + " || "
                        + stop
                        + ") ? "
                        + now
                        + " : "
                        + prefix
                        + "end;");
        steps.put(
                phase
                        + " = "
                        + changed
                        + " ? 1 : ("
                        + start
                        + " ? 2 : (("
                        + ended
                        + " || "
                        + stop
                        + ") ? 3 : ("
                        + phase
                        + " == 3 && ("
                        + now
                        + " - "
                        + prefix
                        + "end) >= 0.15 ? 0 : "
                        + phase
                        + ")));");
        steps.put(
                last + " = " + changed + " ? " + request + " : (" + stop + " ? 0 : " + last + "); "
                        + clip + " = " + changed + " ? " + request + " : " + clip + ";");
        steps.put(
                prefix
                        + "weight = "
                        + phase
                        + " == 3 ? math.clamp(1 - ("
                        + now
                        + " - "
                        + prefix
                        + "end) / 0.15,0,1) : 1;");
        steps.put(prefix + "show = " + phase + " >= 2 ? " + clip + " : 0;");
        return steps;
    }
}
