package org.ysm.bedrock;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 补齐作者实体粒子别名引用的发射器定义和纹理，确保资源包切换后粒子仍可用。 */
final class ModelParticles {
    private static final String cherry = "ysm:wedding_deflect_cherry";
    private static final String atlas = "textures/particle/ysm_wedding_cherry";

    static void prepare(File stage) throws Exception {
        File[] actors =
                new File(stage, "entity").listFiles((dir, name) -> name.endsWith(".entity.json"));
        if (actors == null) return;
        Set<String> effects = new LinkedHashSet<>();
        for (File actor : actors) {
            JSONObject entity =
                    new JSONObject(ResourcePackStore.read(actor))
                            .getJSONObject("minecraft:client_entity");
            JSONObject aliases =
                    entity.getJSONObject("description").optJSONObject("particle_effects");
            if (aliases == null) continue;
            for (java.util.Iterator<String> it = aliases.keys(); it.hasNext(); ) {
                String id = aliases.optString(it.next());
                if (definition(id) != null) effects.add(id);
            }
        }
        if (effects.isEmpty()) return;
        try (ZipFile apk = new ZipFile(Entry.moduleFile())) {
            for (String id : effects) {
                File effect = include(stage, apk, definition(id));
                if (id.equals(cherry)) {
                    JSONObject description =
                            new JSONObject(ResourcePackStore.read(effect))
                                    .getJSONObject("particle_effect")
                                    .getJSONObject("description");
                    String texture =
                            description
                                    .getJSONObject("basic_render_parameters")
                                    .optString("texture");
                    if (atlas.equals(texture)) include(stage, apk, atlas + ".png");
                }
            }
        }
    }

    private static String definition(String id) {
        switch (id) {
            case cherry:
            case "ysm:wedding_deflect_lava":
                return "particles/" + id.substring(4) + ".json";
            case "ysm:author_soul_fire_flame":
            case "ysm:author_flame":
            case "ysm:author_note":
            case "ysm:author_lava":
                return "particles/ysm_" + id.substring(4) + ".json";
            default:
                return null;
        }
    }

    private static File include(File stage, ZipFile apk, String path) throws IOException {
        File file = new File(stage, path);
        if (file.isFile()) return file;
        ZipEntry entry = apk.getEntry("assets/runtime/" + path);
        if (entry == null) throw new IOException("模块缺少粒子资源 " + path);
        Files.createDirectories(file.getParentFile().toPath());
        try (InputStream in = apk.getInputStream(entry)) {
            Files.copy(in, file.toPath());
        }
        return file;
    }
}
