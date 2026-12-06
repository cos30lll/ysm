package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 按作者并行控制器的执行顺序，在前置车轮骨骼采样后推进车轮状态。 */
final class DistanceWheelAnimation {
    static final String version = "ysm_distance_wheel_version";
    static final String programs = "ysm_distance_wheels";
    private static final Pattern event =
            Pattern.compile(".*@player_ctrl_parallel_([0-7])\\.molang");

    static void bind(Directory root, JSONObject desc, JSONObject meta, Map<String, byte[]> files)
            throws Exception {
        JSONArray issues = meta.optJSONArray("ysm_function_issues");
        java.util.Set<String> authored = new java.util.HashSet<>();
        JSONObject names = meta.optJSONObject("ysm_controllers");
        if (names != null)
            for (java.util.Iterator<String> it = names.keys(); it.hasNext(); )
                authored.add(
                        names.getJSONObject(it.next())
                                .optString("name")
                                .replaceFirst("^controller\\.animation\\.", ""));
        JSONObject programs = new JSONObject();
        JSONObject controllerFile = null;
        boolean inspected = false;
        for (int i = 0; issues != null && i < issues.length(); i++) {
            String path = issues.getString(i).split(" · ", 2)[0];
            Matcher slot = event.matcher(path);
            if (!slot.matches()
                    || programs.has(slot.group(1))
                    || authored.contains("player.parallel_" + slot.group(1))) continue;
            String[] wheel;
            try {
                String source =
                        new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8)
                                .replace("\uFEFF", "");
                wheel =
                        (String[])
                                BoneFunctionSamples.runtime()
                                        .getMethod(
                                                "controllerDistanceWheel",
                                                String.class,
                                                String.class)
                                        .invoke(null, source, path);
                inspected = true;
            } catch (InvocationTargetException unknown) {
                inspected = true;
                continue;
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                continue;
            }
            String visible, gate;
            try {
                visible = CodedPreMainAnimation.expression(wheel[1], meta);
                gate = CodedPreMainAnimation.expression(wheel[2], meta);
            } catch (java.io.IOException unsupported) {
                continue;
            }
            if (controllerFile == null)
                controllerFile =
                        files.containsKey(AuthorControllers.path)
                                ? new JSONObject(
                                        new String(
                                                files.get(AuthorControllers.path),
                                                StandardCharsets.UTF_8))
                                : new JSONObject()
                                        .put("format_version", "1.10.0")
                                        .put("animation_controllers", new JSONObject());
            JSONObject scripts = desc.getJSONObject("scripts");
            JSONArray pre = scripts.getJSONArray("pre_animation");
            if (!pre.toString().contains("variable.ysm_ctrl_pose = 0;"))
                AuthorControllers.bindPose(pre);
            String alias = "ysm_distance_wheel_" + slot.group(1),
                    id = "controller.animation." + alias;
            String prefix = "variable." + alias + "_";
            JSONArray old = scripts.optJSONArray("initialize"),
                    init =
                            new JSONArray()
                                    .put(wheel[3] + " = 0;")
                                    .put(prefix + "clock = -1;")
                                    .put(prefix + "x = 0;")
                                    .put(prefix + "z = 0;");
            for (int j = 0; old != null && j < old.length(); j++) init.put(old.get(j));
            scripts.put("initialize", init);
            String step = frame(prefix, wheel[0], visible, gate, wheel[3], wheel[4]);
            JSONObject phases = new JSONObject();
            for (String phase : new String[] {"default", "next"})
                phases.put(
                        phase,
                        new JSONObject()
                                .put("on_entry", new JSONArray().put(step))
                                .put(
                                        "transitions",
                                        new JSONArray()
                                                .put(
                                                        new JSONObject()
                                                                .put(
                                                                        phase.equals("default")
                                                                                ? "next"
                                                                                : "default",
                                                                        "1"))));
            controllerFile
                    .getJSONObject("animation_controllers")
                    .put(id, new JSONObject().put("states", phases));
            desc.getJSONObject("animations").put(alias, id);
            JSONArray active = scripts.getJSONArray("animate"), ordered = new JSONArray();
            int insert = 0, number = Integer.parseInt(slot.group(1));
            while (insert < active.length()) {
                JSONObject item = active.optJSONObject(insert);
                String key = item == null ? "" : item.keys().next();
                if (key.matches("ysm_parallel[0-7]")
                        && key.charAt(key.length() - 1) - '0' >= number) break;
                ordered.put(active.get(insert++));
            }
            ordered.put(
                    new JSONObject()
                            .put(alias, "variable.ysm_is_local && !variable.map_face_icon"));
            while (insert < active.length()) ordered.put(active.get(insert++));
            scripts.put("animate", ordered);
            programs.put(
                    slot.group(1),
                    new JSONObject()
                            .put("source", path)
                            .put("angle", wheel[3])
                            .put("factor", Double.parseDouble(wheel[4])));
            if (wheel[5].isEmpty()) issues.remove(i--);
            else issues.put(i, path + " · 已适配水平位移和车轮角度，仍需作者脚本运行时的操作 " + wheel[5]);
        }
        if (inspected) meta.put(version, 1);
        if (controllerFile != null) {
            meta.put(DistanceWheelAnimation.programs, programs);
            files.put(
                    AuthorControllers.path,
                    controllerFile.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    static String frame(
            String prefix,
            String control,
            String visible,
            String gate,
            String angle,
            String factor) {
        String clock = prefix + "clock", x = prefix + "x", z = prefix + "z";
        // PositionComponent tracks successive interpolated positions. A repeated draw at the
        // same actor time retains the original sample, including the previous displacement.
        return control
                + " = "
                + visible
                + "; t.now = query.life_time; t.x = query.position(0); t.z = query.position(2); "
                + "t.dx = t.x - "
                + x
                + "; t.dz = t.z - "
                + z
                + "; t.distance = math.sqrt(t.dx*t.dx + t.dz*t.dz); "
                + "t.forward = t.dz*math.cos(variable.ysm_view_yaw) - t.dx*math.sin(variable.ysm_view_yaw); "
                + "t.step = t.distance * 3.14159265 * "
                + factor
                + " * (t.distance >= 0.0001 && t.forward < 0 ? -1 : 1); "
                + "t.rem = math.mod("
                + angle
                + " + t.step,360); "
                + angle
                + " = ("
                + clock
                + " >= 0 && t.now > "
                + clock
                + " && ("
                + gate
                + ")) ? "
                + "(t.rem + 360*((t.rem < -180) - (t.rem >= 180))) : "
                + angle
                + "; "
                + x
                + " = t.now != "
                + clock
                + " ? t.x : "
                + x
                + "; "
                + z
                + " = t.now != "
                + clock
                + " ? t.z : "
                + z
                + "; "
                + clock
                + " = t.now;";
    }
}
