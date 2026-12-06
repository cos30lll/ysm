package org.ysm.bedrock;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run each converted appearance through the same preparation used when selecting it in the game. */
public final class PoseTransitionsCheck {
    private static final String PLAYER = "entity/player.entity.json";
    private static final String CLIPS = "animations/ysm_player.animation.json";
    private static final String CONTROLLERS = "animation_controllers/ysm_player.controllers.json";

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    public static void main(String[] args) throws Exception {
        Path scratch = Files.createTempDirectory("ysm-motion-check-");
        int normal = 0, coded = 0, wheel = 0, restoredLoops = 0;
        for (String path : args) {
            File stage = Files.createTempDirectory(scratch, "pack-").toFile();
            try (ZipFile zip = new ZipFile(path)) {
                for (String name : Arrays.asList(PLAYER, CLIPS, CONTROLLERS)) {
                    ZipEntry entry = zip.getEntry(name);
                    if (entry == null) continue;
                    Path output = stage.toPath().resolve(name);
                    Files.createDirectories(output.getParent());
                    try (java.io.InputStream source = zip.getInputStream(entry)) { Files.copy(source, output); }
                }
            }
            File player = new File(stage, PLAYER), clips = new File(stage, CLIPS), controllers = new File(stage, CONTROLLERS);
            JSONObject before = new JSONObject(ResourcePackStore.read(clips)).getJSONObject("animations");
            PoseTransitions.prepare(stage);
            JSONObject desc = new JSONObject(ResourcePackStore.read(player)).getJSONObject("minecraft:client_entity")
                    .getJSONObject("description");
            JSONArray animate = desc.getJSONObject("scripts").getJSONArray("animate");
            JSONObject definitions = new JSONObject(ResourcePackStore.read(controllers)).getJSONObject("animation_controllers");
            JSONArray base = animate;
            if (definitions.has("controller.animation.ysm_coded_main")) {
                base = definitions.getJSONObject("controller.animation.ysm_coded_main").getJSONObject("states")
                        .getJSONObject("default").getJSONArray("animations");
                coded++;
            } else normal++;
            check(base.toString().contains("ysm_motion_world") && base.toString().contains("ysm_motion_portrait"), path);
            for (String view : Arrays.asList("world", "portrait")) {
                JSONObject states = definitions.getJSONObject("controller.animation.ysm_motion_" + view).getJSONObject("states");
                for (String from : Arrays.asList("ysm_idle", "ysm_walk", "ysm_run", "ysm_sneaking", "ysm_jump")) {
                    JSONObject state = states.getJSONObject(from);
                    check(state.getDouble("blend_transition") == 0.1 && state.getBoolean("blend_via_shortest_path"), from);
                    check(state.getJSONArray("animations").getString(0).equals(from), from);
                    JSONArray edges = state.getJSONArray("transitions");
                    List<String> targets = new ArrayList<>();
                    for (int i = 0; i < edges.length(); i++) targets.add(edges.getJSONObject(i).keys().next());
                    check(!targets.contains(from) && targets.size() == states.length()-1, path + " " + from);
                }
            }
            JSONObject output = new JSONObject(ResourcePackStore.read(clips)).getJSONObject("animations");
            JSONObject aliases = desc.getJSONObject("animations");
            for (String[] pose : PlayerClipBindings.poses) {
                String name = pose[0], clip = aliases.optString("ysm_" + name);
                if (!clip.equals("animation.ysm.player." + name)) continue;
                JSONObject expected = before.getJSONObject(clip), actual = output.getJSONObject(clip);
                if (!name.equals("death") && !name.equals("attacked")) {
                    check(Boolean.TRUE.equals(actual.opt("loop")), path + " " + clip);
                    if (!Boolean.TRUE.equals(expected.opt("loop"))) restoredLoops++;
                    expected.put("loop", true);
                }
                check(expected.toString().equals(actual.toString()), "Changed author pose keys: " + clip);
            }
            boolean reachedWheel = false;
            for (int i = 0; i < animate.length(); i++) {
                JSONObject item = animate.optJSONObject(i);
                String alias = item == null ? "" : item.keys().next();
                if (!alias.startsWith("ysm_extra_")) {
                    check(!reachedWheel, path + " " + alias);
                    continue;
                }
                reachedWheel = true;
                String clip = desc.getJSONObject("animations").getString(alias);
                JSONObject expected = before.getJSONObject(clip), actual = output.getJSONObject(clip);
                if (expected.has("bones") && !expected.has("override_previous_animation")) {
                    check(actual.getBoolean("override_previous_animation"), clip);
                    actual.remove("override_previous_animation");
                }
                check(expected.toString().equals(actual.toString()), "Changed authored tracks or events: " + clip);
                wheel++;
            }
            List<String> first = Arrays.asList(ResourcePackStore.read(player), ResourcePackStore.read(controllers), ResourcePackStore.read(clips));
            PoseTransitions.prepare(stage);
            check(first.equals(Arrays.asList(ResourcePackStore.read(player), ResourcePackStore.read(controllers), ResourcePackStore.read(clips))), "Repeated staging " + path);
            Files.delete(player.toPath()); Files.delete(controllers.toPath()); Files.delete(clips.toPath());
            for (String dir : Arrays.asList("animation_controllers", "animations", "entity")) Files.delete(stage.toPath().resolve(dir));
            Files.delete(stage.toPath());
        }
        Files.delete(scratch);
        System.out.println(args.length + " appearances, " + normal + " direct main, " + coded
                + " coded fallbacks, " + wheel + " wheel bindings, " + restoredLoops + " restored pose loops");
    }
}
