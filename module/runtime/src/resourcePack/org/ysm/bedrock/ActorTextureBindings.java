package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Stream;

/** 把坐骑、矿车和投射物定义中的材质槽改为按内容命名的纹理，并汇总整个暂存包的预加载列表。 */
final class ActorTextureBindings {
    private ActorTextureBindings() {}

    private static File actorFile(File pack, EntityModels.Kind kind) {
        if (kind.equine()) {
            File current = new File(pack, "entity/" + kind.host + "_v3.entity.json");
            if (current.isFile()) return current;
        }
        return new File(pack, kind.path());
    }

    private static String textureSlot(EntityModels.Kind kind) {
        if (kind.equine()) return "ysm_mount";
        return kind == EntityModels.Kind.CART ? "ysm_cart" : "ysm_projectile";
    }

    static void prepare(File pack) throws Exception {
        Set<String> preloads = new LinkedHashSet<>();
        for (EntityModels.Kind kind : EntityModels.Kind.values()) {
            File actor = actorFile(pack, kind);
            if (!actor.isFile()) continue;
            JSONObject entity = new JSONObject(ResourcePackStore.read(actor));
            JSONObject textures = readTextureSlots(entity);
            if (textures != null && bind(pack, textures, textureSlot(kind), kind.host, preloads))
                Files.write(actor.toPath(), entity.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (preloads.isEmpty()) return;
        File index = new File(pack, ResidentTexturePack.indexPath);
        // 显式纹理列表覆盖整个包，人物、第一人称及其他纹理都应收录在同一个索引。
        try (Stream<Path> paths = Files.walk(index.getParentFile().toPath())) {
            for (Iterator<Path> it = paths.filter(Files::isRegularFile).sorted().iterator();
                    it.hasNext(); ) {
                String file =
                        pack.toPath()
                                .relativize(it.next())
                                .toString()
                                .replace(File.separatorChar, '/');
                if (file.endsWith(".png")) preloads.add(file.substring(0, file.length() - 4));
            }
        }
        JSONArray assets =
                index.isFile() ? new JSONArray(ResourcePackStore.read(index)) : new JSONArray();
        for (int i = 0; i < assets.length(); i++) preloads.remove(assets.getString(i));
        if (!preloads.isEmpty()) {
            for (String skin : preloads) assets.put(skin);
            Files.write(index.toPath(), assets.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static boolean bind(
            File pack, JSONObject textures, String alias, String kind, Set<String> preloads)
            throws Exception {
        String previous = textures.optString(alias);
        if (previous.startsWith(ResidentTexturePack.entryPrefix)) {
            preloads.add(previous);
            return false;
        }
        if (!previous.equals("textures/entity/ysm/" + kind)) return false;
        File original = new File(pack, previous + ".png");
        String name =
                ResidentTexturePack.entryPrefix
                        + ResidentTexturePack.hex(AuthorControllerCache.digest(original));
        File named = new File(pack, name + ".png");
        Files.createDirectories(named.getParentFile().toPath());
        if (!named.isFile())
            Files.copy(original.toPath(), named.toPath(), StandardCopyOption.REPLACE_EXISTING);
        textures.put(alias, name);
        preloads.add(name);
        return true;
    }

    static String readSkin(File pack, EntityModels.Kind kind) throws Exception {
        File actor = actorFile(pack, kind);
        if (!actor.isFile()) return "";
        JSONObject textures = readTextureSlots(new JSONObject(ResourcePackStore.read(actor)));
        return textures == null ? "" : textures.optString(textureSlot(kind));
    }

    private static JSONObject readTextureSlots(JSONObject entity) throws org.json.JSONException {
        return entity.getJSONObject("minecraft:client_entity")
                .getJSONObject("description")
                .optJSONObject("textures");
    }
}
