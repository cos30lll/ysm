package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 识别作者四邻格可替换方块检查，将其贴墙条件与持续手臂姿势导入游戏。 */
final class WallContactAnimation {
    static final String card = "ysm_wall_contact", checked = "ysm_wall_contact_inspected";
    static final String active = "variable.ysm_wall_active",
            mask = "variable.ysm_replaceable_neighbors";
    private static final Pattern tokenPattern = Pattern.compile("'[^']*'|[A-Za-z_0-9]+|[^\\s]");
    private static final Pattern begin =
            Pattern.compile("ctrl\\.set_beginning_transition_length\\(([0-9]+(?:\\.[0-9]+)?)\\)");
    private static final Pattern play =
            Pattern.compile("ctrl\\.set_animation\\('([a-zA-Z0-9_-]+)'\\)");
    private static final String[] directions = {"north", "south", "west", "east"};
    private static final String[] offsets = {"0,1.5,-1", "0,1.5,1", "-1,1.5,0", "1,1.5,0"};

    static boolean missing(JSONObject meta) {
        if (meta.has(checked)) return false;
        JSONArray issues = meta.optJSONArray("ysm_function_issues");
        for (int i = 0; issues != null && i < issues.length(); i++)
            if (issues.optString(i).split(" · ", 2)[0].endsWith("@player_ctrl_parallel_5.molang"))
                return true;
        return false;
    }

    static void bind(Directory root, JSONObject desc, JSONObject source, JSONObject meta)
            throws Exception {
        if (!missing(meta)) return;
        meta.put(checked, 1);
        JSONArray issues = meta.getJSONArray("ysm_function_issues");
        String path = null;
        int index = -1;
        for (int i = 0; i < issues.length(); i++) {
            String event = issues.getString(i).split(" · ", 2)[0];
            if (!event.endsWith("@player_ctrl_parallel_5.molang")) continue;
            if (path != null) return;
            path = event;
            index = i;
        }
        if (path == null) return;
        JSONObject controllers = meta.optJSONObject("ysm_controllers");
        for (Iterator<String> it = controllers == null ? null : controllers.keys();
                it != null && it.hasNext(); )
            if (controllers
                    .getJSONObject(it.next())
                    .optString("name")
                    .replaceFirst("^controller\\.animation\\.", "")
                    .equals("player.parallel_5")) return;
        String script = new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8);
        String[] spec = parse(script);
        if (spec == null) return;
        JSONObject clip = source.optJSONObject(spec[1]), pose = staticRotations(clip);
        if (pose == null || desc.getJSONObject("animations").has("ysm_parallel5")) return;
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        if (!pre.toString().contains("variable.ysm_ctrl_pose = 0;"))
            AuthorControllers.bindPose(pre);
        pre.put("variable.ysm_view_yaw = 0;");
        for (String program : framePrograms()) pre.put(program);
        meta.put(
                card,
                new JSONObject()
                        .put("begin_seconds", Double.parseDouble(spec[0]))
                        .put("clip", spec[1])
                        .put("rotations", pose));
        issues.remove(index);
    }

    private static java.util.List<String> framePrograms() throws Exception {
        java.util.List<String> programs = new java.util.ArrayList<>();
        programs.add(mask + " = 15;");
        for (int i = 0; i < 4; i++)
            programs.add(
                    "variable."
                            + directions[i]
                            + " = math.mod(math.floor("
                            + mask
                            + " / "
                            + (1 << i)
                            + "),2);");
        programs.add("variable.twoblocks = " + mask + " == 15 ? variable.twoblocks : 0;");
        programs.add(
                "t.side = math.mod(math.mod(math.floor(variable.ysm_view_yaw / 90 + 0.5),4)+4,4); "
                        + active
                        + " = ("
                        + AuthorControllers.expression("ctrl.run || ctrl.walk")
                        + ") && !(t.side == 0 ? variable.south : "
                        + "(t.side == 1 ? variable.west : (t.side == 2 ? variable.north : variable.east)));");
        return programs;
    }

    private static String tokens(String source) {
        Matcher parts =
                tokenPattern.matcher(source.replace("\uFEFF", "").replaceAll("//[^\\r\\n]*", ""));
        StringBuilder out = new StringBuilder();
        while (parts.find()) out.append(parts.group()).append(' ');
        return out.toString();
    }

    static String[] parse(String source) {
        String canonical = tokens(source);
        String compact = canonical.replace(" ", "");
        Matcher begin = WallContactAnimation.begin.matcher(compact),
                play = WallContactAnimation.play.matcher(compact);
        if (!begin.lookingAt() || !play.find()) return null;
        String duration = begin.group(1), clip = play.group(1);
        if (!Double.isFinite(Double.parseDouble(duration))) return null;
        StringBuilder expected = new StringBuilder(begin.group()).append(';');
        for (int i : new int[] {0, 2, 1, 3}) {
            String flag = "v." + directions[i];
            expected.append("query.relative_block_has_any_tag(")
                    .append(offsets[i])
                    .append(",'minecraft:replaceable')?{")
                    .append(flag)
                    .append("=true;}:{")
                    .append(flag)
                    .append("=false;v.twoBlocks=false;};");
        }
        expected.append("ctrl.run||ctrl.walk?{");
        for (int i : new int[] {3, 2, 0, 1}) {
            String test =
                    "(v." + directions[i] + "==false)&&(query.cardinal_facing_2d==" + (i + 2) + ")";
            expected.append(i == 3 ? "(" + test + ")" : test)
                    .append("?{ctrl.set_animation('")
                    .append(clip)
                    .append("');return ctrl.state_continue;};");
        }
        expected.append("};return ctrl.state_stop;");
        return canonical.equals(tokens(expected.toString())) ? new String[] {duration, clip} : null;
    }

    private static JSONObject staticRotations(JSONObject clip) throws Exception {
        if (clip == null
                || !"hold_on_last_frame".equals(clip.optString("loop"))
                || clip.length() != 3) return null;
        JSONObject bones = clip.optJSONObject("bones"), out = new JSONObject();
        if (bones == null || bones.length() == 0 || !(clip.optDouble("animation_length", 0) > 0))
            return null;
        for (Iterator<String> it = bones.keys(); it.hasNext(); ) {
            String bone = it.next();
            JSONObject channels = bones.getJSONObject(bone),
                    keys = channels.optJSONObject("rotation");
            if (channels.length() != 1 || keys == null || keys.length() == 0) return null;
            JSONArray uniform = null;
            for (Iterator<String> times = keys.keys(); times.hasNext(); ) {
                JSONObject point = keys.optJSONObject(times.next());
                if (point == null
                        || point.has("pre")
                        || point.length() != (point.has("lerp_mode") ? 2 : 1)) return null;
                JSONArray xyz = point.optJSONArray("post");
                if (xyz == null || xyz.length() != 3) return null;
                for (int axis = 0; axis < 3; axis++)
                    if (!(xyz.get(axis) instanceof Number)
                            || !Double.isFinite(xyz.getDouble(axis))
                            || (uniform != null && xyz.getDouble(axis) != uniform.getDouble(axis)))
                        return null;
                uniform = xyz;
            }
            out.put(bone, uniform);
        }
        return out;
    }
}
