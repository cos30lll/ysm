package org.ysm.bedrock;

import android.app.Activity;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** 从当前游戏 APK 读取原版实体和角色控制器。船体需合并基础定义与红树木船的增量贴图，替换模型时依然使用原版绑定。 */
final class GameAssets {
    static final String playerDefinitionPath =
            "resource_packs/vanilla_1.19.50/entity/player.entity.json";
    static final String personaControllerPath =
            "render_controllers/persona.render_controllers.json";
    private static final String cartDefinitionPath =
            "resource_packs/vanilla_1.17.0/entity/minecart.entity.json";

    static Map<EntityModels.Kind, byte[]> actorDefinitions(Activity game) throws Exception {
        Map<EntityModels.Kind, byte[]> actors = new EnumMap<>(EntityModels.Kind.class);
        for (EntityModels.Kind kind :
                Arrays.asList(
                        EntityModels.Kind.CART, EntityModels.Kind.HORSE, EntityModels.Kind.MULE)) {
            String path =
                    kind == EntityModels.Kind.CART
                            ? cartDefinitionPath
                            : "resource_packs/vanilla/entity/" + kind.host + "_v3.entity.json";
            try (InputStream in = game.getAssets().open(path)) {
                actors.put(kind, ModelSourceFiles.readBytes(in));
            }
        }
        try (InputStream original =
                        game.getAssets().open("resource_packs/vanilla/entity/boat.entity.json");
                InputStream mangrove =
                        game.getAssets()
                                .open("resource_packs/vanilla_1.19.0/entity/boat.entity.json")) {
            JSONObject boat =
                    new JSONObject(
                            new String(
                                    ModelSourceFiles.readBytes(original), StandardCharsets.UTF_8));
            JSONObject updated =
                    GameAssets.description(
                            new JSONObject(
                                    new String(
                                            ModelSourceFiles.readBytes(mangrove),
                                            StandardCharsets.UTF_8)));
            JSONObject textures = GameAssets.description(boat).getJSONObject("textures");
            for (Iterator<String> it = updated.getJSONObject("textures").keys(); it.hasNext(); ) {
                String key = it.next();
                textures.put(key, updated.getJSONObject("textures").getString(key));
            }
            actors.put(EntityModels.Kind.BOAT, boat.toString().getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream chest =
                game.getAssets()
                        .open("resource_packs/vanilla_1.19.0/entity/chest_boat.entity.json")) {
            actors.put(EntityModels.Kind.CHEST_BOAT, ModelSourceFiles.readBytes(chest));
        }
        for (EntityModels.Kind kind :
                Arrays.asList(
                        EntityModels.Kind.ARROW,
                        EntityModels.Kind.HOOK,
                        EntityModels.Kind.ROCKET,
                        EntityModels.Kind.TRIDENT)) {
            try (InputStream in = game.getAssets().open("resource_packs/vanilla/" + kind.path())) {
                actors.put(kind, ModelSourceFiles.readBytes(in));
            }
        }
        return actors;
    }

    static byte[] personaController(Activity game) throws Exception {
        try (InputStream in =
                game.getAssets().open("resource_packs/vanilla_1.19.50/" + personaControllerPath)) {
            JSONObject file =
                    new JSONObject(
                            new String(ModelSourceFiles.readBytes(in), StandardCharsets.UTF_8));
            JSONObject rc = file.getJSONObject("render_controllers");
            for (Iterator<String> it = rc.keys(); it.hasNext(); ) {
                String key = it.next();
                boolean first = key.endsWith(".first_person");
                if (!first && !key.endsWith(".third_person")) continue;
                JSONArray vis = rc.getJSONObject(key).getJSONArray("part_visibility");
                for (int i = 0; i < vis.length(); i++) {
                    JSONObject parts = vis.getJSONObject(i);
                    for (Iterator<String> names = parts.keys(); names.hasNext(); ) {
                        String bone = names.next();
                        Object show = parts.get(bone);
                        if (Boolean.FALSE.equals(show)) continue;
                        String flag = first ? "variable.ysm_show_arms" : "variable.ysm_is_local";
                        parts.put(
                                bone,
                                "(!"
                                        + flag
                                        + " || query.is_spectator) && ("
                                        + (Boolean.TRUE.equals(show) ? "1" : show)
                                        + ")");
                    }
                }
            }
            return file.toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    static JSONObject description(JSONObject entity) throws JSONException {
        return entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
    }
}
