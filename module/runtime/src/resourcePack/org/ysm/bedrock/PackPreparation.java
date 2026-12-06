package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 在私有暂存目录中准备本轮发布的资源。玩家骨骼与作者动画先就绪，再绑定世界握点和第一人称绘制通道。 */
final class PackPreparation {
    static void prepare(
            File stage,
            File resident,
            ModelActions.Selection action,
            PackViewSettings options,
            ModelDebugConsole debug)
            throws Exception {
        ModelAnimationInputs.prepare(stage);
        ModelActions.restoreRangeDefaults(stage);
        ModelActions.apply(stage, action);
        CameraHandRig.prepare(stage);
        if (new File(stage, "audio/tracks.json").isFile()
                && !new File(stage, "sounds/sound_definitions.json").isFile())
            AuthorAudio.restore(stage);
        else AuthorAudio.restoreMotor(stage);
        AuthorAudio.volume(stage, options.volume);
        AuthorAudio.engineFormat(stage);
        EntityBindings.restoreEntities(stage);
        ActorFormState.prepare(stage);
        EquineMaterials.prepare(stage);
        ActorTextureBindings.prepare(stage);
        ResidentTexturePack.adopt(stage, resident);
        configureViews(stage, options);
        ModelParticles.prepare(stage);
        AuthorBoneInputs.prepare(stage);
        HandStateBindings.prepare(stage);
        PoseTransitions.prepare(stage);
        EntityBindings.prepareBoat(stage);
        if (options.hud && options.layout != null) options.layout.write(stage);
        LayerGeometry.prepare(stage);
        AuthorVariableBindings.prepare(stage);
        if (options.body) HandAttachmentPoints.prepare(stage);
        CameraHandRig.bindStockPass(stage, options.arms);
        if (debug != null) debug.bind(stage);
    }

    private static void configureViews(File stage, PackViewSettings options) throws Exception {
        File f = new File(stage, "entity/player.entity.json");
        JSONObject entity = new JSONObject(ResourcePackStore.read(f));
        JSONObject player =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        boolean changed = VariantArchiveWriter.restoreFirstPersonAlias(player);
        JSONObject scripts = player.getJSONObject("scripts");
        changed |= EntityBindings.player(scripts.getJSONArray("pre_animation"));
        changed |= PlayerSpringBindings.bind(scripts);
        JSONObject source =
                new JSONObject(ResourcePackStore.read(new File(stage, "manifest.json")))
                        .getJSONObject("header");
        changed |= EntityBindings.initializeOnChange(player, source.getString("uuid"));
        if (!options.body || !options.arms) {
            JSONArray pre = player.getJSONObject("scripts").getJSONArray("pre_animation");
            for (int i = 0; i < pre.length(); i++) {
                String line = pre.optString(i);
                if (!options.body)
                    line =
                            line.replace(
                                    "variable.ysm_is_local = query.is_local_player;",
                                    "variable.ysm_is_local = 0.0;");
                if (!options.arms)
                    line =
                            line.replace(
                                    "variable.ysm_show_arms = query.is_local_player;",
                                    "variable.ysm_show_arms = 0.0;");
                pre.put(i, line);
            }
            changed = true;
        }
        if (changed) Files.write(f.toPath(), entity.toString().getBytes(StandardCharsets.UTF_8));
        if (!options.vehicles)
            for (String id : Arrays.asList("boat", "chest_boat", "minecart", "horse_v3", "mule_v3"))
                Files.deleteIfExists(new File(stage, "entity/" + id + ".entity.json").toPath());
        if (!options.projectiles)
            for (String id :
                    Arrays.asList("arrow", "fishing_hook", "fireworks_rocket", "thrown_trident"))
                Files.deleteIfExists(new File(stage, "entity/" + id + ".entity.json").toPath());
        Files.createDirectories(new File(stage, "ui").toPath());
        try (ZipFile apk = new ZipFile(Entry.moduleFile())) {
            if (options.body) {
                final String prefix = "assets/runtime/attachables/";
                File directory = new File(stage, "attachables");
                Files.createDirectories(directory.toPath());
                for (Enumeration<? extends ZipEntry> entries = apk.entries();
                        entries.hasMoreElements(); ) {
                    ZipEntry entry = entries.nextElement();
                    if (!entry.getName().startsWith(prefix)
                            || !entry.getName().endsWith(".player.json")) continue;
                    File target =
                            DocumentFiles.child(
                                    directory, entry.getName().substring(prefix.length()));
                    try (InputStream in = apk.getInputStream(entry)) {
                        Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            for (String path : Arrays.asList("ui/pause_screen.json", "ui/hud_screen.json")) {
                if (!options.hud && path.endsWith("hud_screen.json")) continue;
                try (InputStream in = apk.getInputStream(apk.getEntry("assets/runtime/" + path))) {
                    Files.copy(
                            in,
                            new File(stage, path).toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
