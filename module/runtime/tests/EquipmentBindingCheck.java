package org.ysm.bedrock;

import android.os.Looper;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercise the actual source importer with a missing hand file and an authored override. */
public final class EquipmentBindingCheck {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        File scratch = new File(args[0]);
        Files.createDirectories(scratch.toPath());
        ModelArtworkCheck.AssetsActivity game =
                new ModelArtworkCheck.AssetsActivity(scratch, args[1]);
        Field module = Entry.class.getDeclaredField("modulePath");
        module.setAccessible(true);
        module.set(null, args[2]);
        Set<String> pending = new HashSet<>(Arrays.asList("default", "default_boy", "misc/4_default_controllers"));
        int tested = 0;
        try (ZipFile apk = new ZipFile(args[2]);
             InputStream input = apk.getInputStream(apk.getEntry("assets/runtime/catalog.json"))) {
            JSONArray catalog = new JSONArray(new String(ModelSourceFiles.readBytes(input), java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < catalog.length(); i++) {
                JSONObject row = catalog.getJSONObject(i);
                String name = row.getString("family");
                if (!pending.remove(name)) continue;
                File source = new File(scratch, "source.zip");
                try (InputStream author = apk.getInputStream(apk.getEntry(row.getString("author")))) {
                    Files.copy(author, source.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                File output = GameModelImporter.convert(game, source, new File(scratch, name));
                for (File file : output.listFiles((dir, path) -> path.endsWith(".mcpack"))) {
                    try (ZipFile pack = new ZipFile(file)) {
                        JSONObject player = ModelArtworkCheck.read(pack, "entity/player.entity.json")
                                .getJSONObject("minecraft:client_entity").getJSONObject("description");
                        JSONObject clips = ModelArtworkCheck.read(pack, "animations/ysm_player.animation.json")
                                .getJSONObject("animations");
                        JSONObject aliases = player.getJSONObject("animations");
                        String active = player.getJSONObject("scripts").getJSONArray("animate").toString();
                        for (String key : Arrays.asList("swing_hand", "use_mainhand", "use_offhand",
                                "equipment_hold_mainhand_sword", "equipment_hold_mainhand_fishing",
                                "equipment_use_mainhand_bow", "equipment_hold_mainhand_spear")) {
                            String alias = "ysm_" + key;
                            if (!active.contains("\"" + alias + "\"") ||
                                    clips.getJSONObject(aliases.getString(alias)).getJSONObject("bones").length() == 0)
                                throw new AssertionError(name + " missing " + key);
                        }
                        String pre = player.getJSONObject("scripts").getJSONArray("pre_animation").toString();
                        if (!pre.contains(PlayerItemExpressions.fishing))
                            throw new AssertionError(name + " has no fishing predicate");
                        boolean ownOffhand = name.equals("misc/4_default_controllers");
                        if (active.contains("\"ysm_equipment_hold_offhand_sword\"") == ownOffhand)
                            throw new AssertionError(name + " wrong offhand controller ownership");
                        double sword = clips.getJSONObject(aliases.getString("ysm_equipment_hold_mainhand_sword"))
                                .getDouble("animation_length");
                        double authored = name.equals("misc/4_default_controllers") ? 0.75 : 0.2917;
                        // The hold clock may reserve a final tick for the clamped end pose.
                        if (Math.abs(sword - authored) > 1e-6 && Math.abs(sword - authored - 0.05) > 1e-6)
                            throw new AssertionError(name + " wrong sword clip " + sword);
                        tested++;
                    }
                }
            }
        }
        if (!pending.isEmpty() || tested != 5) throw new AssertionError(pending + " / " + tested);
        System.out.println("PASS inherited and authored hand actions on " + tested + " appearances");
    }
}
