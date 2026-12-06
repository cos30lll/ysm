package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** 根据轮盘动作条件和模型自己的同步事件，在本机播放作者鸣笛音效。 */
final class CarHornAudio {
    static final String card = "ysm_car_horn";
    static final String checked = "ysm_car_horn_inspected";
    private static final String noRandom =
            "variable.ysm_form_" + ActionBindings.code("variable.roaming.car_can_horn");
    private static final String noManual =
            "variable.ysm_form_" + ActionBindings.code("variable.roaming.car_can_horn1");
    private static final int walk = pose("walk"), run = pose("run"), jump = pose("jump");

    private static int pose(String name) {
        for (int i = 0; i < PlayerClipBindings.poses.length; i++)
            if (PlayerClipBindings.poses[i][0].equals(name)) return i + 1;
        throw new IllegalStateException("缺少人物姿势 " + name);
    }

    static boolean missing(JSONObject meta) {
        if (meta.has(checked) || !meta.has(DistanceWheelAnimation.programs)) return false;
        JSONArray issues = meta.optJSONArray("ysm_function_issues");
        for (int i = 0; issues != null && i < issues.length(); i++)
            if (path(issues, i).endsWith("@sync.molang")) return true;
        return false;
    }

    static void bind(
            Directory root, JSONObject manifest, JSONObject desc, Map<String, byte[]> output)
            throws Exception {
        JSONObject meta = manifest.getJSONObject("metadata");
        if (!missing(meta) || desc.getJSONObject("animations").has("ysm_automatic_horn")) return;
        JSONArray issues = meta.getJSONArray("ysm_function_issues");
        String receiver = null;
        for (int i = 0; i < issues.length(); i++)
            if (path(issues, i).endsWith("@sync.molang")) {
                if (receiver != null) {
                    meta.put(checked, 1);
                    return;
                }
                receiver = path(issues, i);
            }
        JSONObject wheels = meta.getJSONObject(DistanceWheelAnimation.programs);
        for (java.util.Iterator<String> it = wheels.keys(); it.hasNext(); ) {
            String source = wheels.getJSONObject(it.next()).getString("source");
            String[] cue;
            try {
                Class<?> reader =
                        BoneFunctionSamples.runtime()
                                .getClassLoader()
                                .loadClass("org.ysm.creator.CarHornProgram");
                cue =
                        (String[])
                                reader.getMethod(
                                                "read",
                                                String.class,
                                                String.class,
                                                String.class,
                                                String.class)
                                        .invoke(
                                                null,
                                                read(root, source),
                                                source,
                                                read(root, receiver),
                                                receiver);
            } catch (java.lang.reflect.InvocationTargetException unsupported) {
                continue;
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return;
            }
            Set<String> assets = new LinkedHashSet<>(Arrays.asList(cue[1], cue[8]));
            Map<String, String> sounds =
                    ModelAudio.register(root, manifest.getJSONObject("files"), assets, output);
            if (!sounds.keySet().containsAll(assets)) continue;
            JSONArray shortCue = new JSONArray().put(cue[0]).put(sounds.get(cue[1]));
            JSONArray heldCue = new JSONArray().put(cue[7]).put(sounds.get(cue[8]));
            JSONObject card =
                    new JSONObject()
                            .put("short", shortCue)
                            .put("manual", heldCue)
                            .put("period", Double.parseDouble(cue[2]))
                            .put("split", Double.parseDouble(cue[3]))
                            .put("low", Integer.parseInt(cue[4]))
                            .put("high", Integer.parseInt(cue[5]))
                            .put("threshold", Double.parseDouble(cue[6]))
                            .put("source", source)
                            .put("receiver", receiver);
            meta.put(CarHornAudio.card, card);
            for (int i = issues.length() - 1; i >= 0; i--) {
                String event = path(issues, i);
                if (event.equals(source)) issues.remove(i);
                else if (event.equals(receiver))
                    issues.put(i, receiver + " · 本地同步已适配，跨客户端同步需要服务器支持");
            }
            break;
        }
        meta.put(checked, 1);
    }

    private static String path(JSONArray issues, int i) {
        return issues.optString(i).split(" · ", 2)[0];
    }

    private static String read(Directory root, String path) throws Exception {
        return new String(ModelSourceFiles.readFile(root, path), StandardCharsets.UTF_8)
                .replace("\uFEFF", "");
    }
}
