package org.ysm.bedrock;


import com.elfmcys.ysm.format.parser.LegacyManifestBuilder;
import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 将作者模型编译为可独立选用的基岩版材质包。动画和几何先共享编译，再按作者声明的顺序发布每个外观。 */
final class LooseModelImporter {
    private static final String thirdPersonController = "controller.render.player.third_person";
    private static final String modelRenderController = "controller.render.ysm.player";

    static List<File> convert(
            InputStream stockPlayer,
            Map<EntityModels.Kind, byte[]> entities,
            File sourceDir,
            File cacheDirectory)
            throws Exception {
        return ModelSourceFiles.withSource(
                sourceDir,
                cacheDirectory,
                (root, displayName) ->
                        convertSource(stockPlayer, entities, root, cacheDirectory, displayName));
    }

    private static List<File> convertSource(
            InputStream stockPlayer,
            Map<EntityModels.Kind, byte[]> entities,
            Directory root,
            File cacheDirectory,
            String displayName)
            throws Exception {
        JSONObject manifest =
                root.hasFile("ysm.json")
                        ? ModelSourceFiles.readJson(root, "ysm.json")
                        : LegacyManifestBuilder.build(root, displayName);
        if (manifest.getInt("spec") != 2) throw new IOException("Expected YSM spec 2");
        JSONObject modelFiles = manifest.getJSONObject("files");
        JSONObject metadata = manifest.getJSONObject("metadata");
        JSONObject model = modelFiles.getJSONObject("player");
        JSONObject geometry =
                ModelSourceFiles.readJson(root, model.getJSONObject("model").getString("main"));
        JSONArray geos = geometry.getJSONArray("minecraft:geometry");
        if (!FaceTextureRotation.supported(geometry.getString("format_version"))
                || geos.length() != 1
                || geos.getJSONObject(0).getJSONArray("bones").length() == 0) {
            throw new IOException("Expected one 1.12.0 or 1.21.0 geometry with a player skeleton");
        }
        geos.getJSONObject(0).getJSONObject("description").put("identifier", "geometry.ysm.player");
        WorldHeldItems.bind(geos.getJSONObject(0).getJSONArray("bones"));
        JSONObject entity = ModelSourceFiles.parseJson(ModelSourceFiles.readBytes(stockPlayer));
        JSONObject desc =
                entity.getJSONObject("minecraft:client_entity").getJSONObject("description");
        desc.put("min_engine_version", "1.16.200");
        desc.getJSONObject("geometry").put("ysm", "geometry.ysm.player");
        desc.getJSONObject("textures").put("ysm", "textures/entity/ysm/player");
        replaceThirdPerson(desc.getJSONArray("render_controllers"));
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray stockPre = scripts.getJSONArray("pre_animation");
        JSONArray pre = new JSONArray().put("variable.ysm_is_local = 0.0;");
        pre.put("variable.ysm_debug_clock = query.life_time;");
        for (int i = 0; i < stockPre.length(); i++) pre.put(stockPre.get(i));
        scripts.put("pre_animation", pre);
        JSONObject clips = new JSONObject();
        JSONObject animations = model.optJSONObject("animation");
        JSONObject source = new JSONObject(), extra = new JSONObject();
        if (animations != null && animations.has("main")) {
            source =
                    ModelSourceFiles.readJson(root, animations.getString("main"))
                            .getJSONObject("animations");
        }
        if (animations != null && animations.has("extra")) {
            extra =
                    ModelSourceFiles.readJson(root, animations.getString("extra"))
                            .getJSONObject("animations");
        }
        JSONObject equipment;
        AuthorBoneRotations boneRotations;
        try (AuthorControllers.Sources library =
                new AuthorControllers.Sources(root, animations, source, extra)) {
            equipment = library.equipmentClips();
            boneRotations =
                    new AuthorBoneRotations(
                            geos.getJSONObject(0).getJSONArray("bones"),
                            source,
                            extra,
                            equipment,
                            model);
            boneRotations.translateClips();
            PlayerClipBindings.configurePlayerPoses(desc, clips, source, library, metadata);
            ActionBindings.configure(manifest, desc, clips, library, extra);
        }
        ActionBindings.languages(root, manifest);
        CodedSwingAnimation swing = CodedSwingAnimation.read(root, manifest, source);
        if (equipment.length() != 0)
            EquipmentAnimations.bind(
                    equipment, desc, clips, metadata, swing != null && swing.ready());
        JSONObject render =
                new JSONObject()
                        .put("geometry", "Geometry.ysm")
                        .put(
                                "materials",
                                new JSONArray().put(new JSONObject().put("*", "Material.default")))
                        .put("textures", new JSONArray().put("Texture.ysm"));
        JSONObject renderControllers = new JSONObject().put(modelRenderController, render);
        String arm = model.getJSONObject("model").optString("arm", "");
        if (!arm.isEmpty() && root.hasFile(arm)) {
            FirstPersonModels.bind(
                    ModelSourceFiles.readJson(root, arm), geos, desc, renderControllers);
            String armAnimation = animations == null ? "" : animations.optString("fp_arm");
            if (!armAnimation.isEmpty() && root.hasFile(armAnimation))
                FirstPersonModels.bindAnimations(
                        ModelSourceFiles.readJson(root, armAnimation).getJSONObject("animations"),
                        desc,
                        clips);
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        AuthorControllers.bind(root, model, desc, clips, source, extra, metadata, files);
        boneRotations.attach(clips, scripts.getJSONArray("pre_animation"), metadata);
        AuthorPlayerScripts.bind(root, modelFiles, scripts, metadata, boneRotations);
        boneRotations.finish(scripts, metadata);
        MountMotor motor = MountMotor.inspect(root, modelFiles, metadata, files);
        for (Map.Entry<EntityModels.Kind, byte[]> entry : entities.entrySet()) {
            EntityModels.Kind kind = entry.getKey();
            String group = kind.vehicle() ? "vehicles" : "projectiles";
            EntityModels.bind(
                    kind,
                    root,
                    entry.getValue(),
                    modelFiles.opt(group),
                    geos,
                    renderControllers,
                    clips,
                    desc,
                    metadata,
                    files,
                    motor);
        }
        if (motor != null) motor.finish(metadata, scripts);
        CodedMainAnimation.bind(root, manifest, desc, clips, source, files);
        if (swing != null) swing.bind(desc, clips, metadata, files);
        CodedPreMainAnimation.bind(root, manifest, desc, clips, source, files);
        CountdownAnimation.bind(root, desc, clips, source, metadata, files);
        WallContactAnimation.bind(root, desc, source, metadata);
        BowReleaseSound.bind(root, modelFiles, desc, metadata, files);
        ShieldCombo.bind(root, manifest, desc, source, clips, files);
        CodedUseAnimation.bind(root, manifest, desc, source, clips, files);
        JSONObject parallelStates =
                files.containsKey(AuthorControllers.path)
                        ? ModelSourceFiles.parseJson(files.get(AuthorControllers.path))
                        : null;
        PreParallelAnimations.bind(
                source,
                desc,
                clips,
                metadata,
                parallelStates,
                () ->
                        new String(
                                ModelSourceFiles.readFile(root, animations.getString("main")),
                                StandardCharsets.UTF_8));
        if (parallelStates != null) putJson(files, AuthorControllers.path, parallelStates);
        DistanceWheelAnimation.bind(root, desc, metadata, files);
        CarHornAudio.bind(root, manifest, desc, files);
        BoneFunctionSamples.bind(root, manifest, clips, desc.getJSONObject("scripts"), files);
        BedrockExpressions.adaptToHost(desc, clips, metadata);
        EquipmentAnimations.bindHud(desc, metadata);
        JSONObject authorStates =
                files.containsKey(AuthorControllers.path)
                        ? ModelSourceFiles.parseJson(files.get(AuthorControllers.path))
                        : null;
        ControllerEquipmentInputs.bind(authorStates, scripts);
        if (EquipmentAnimations.compact(desc, authorStates) && authorStates != null)
            putJson(files, AuthorControllers.path, authorStates);
        applyDimensions(
                manifest.optJSONObject("properties"),
                geos.getJSONObject(0).getJSONObject("description"),
                desc);
        ParticleBindings.bind(desc, clips);
        ModelAudio.bind(root, modelFiles, desc, clips, files);
        HostAnimationNames.bindSounds(desc, clips, HostAnimationNames.sounds(desc));
        PreviewPresentation.bind(
                root, manifest.optJSONObject("properties"), source, extra, clips, files);
        PlayerFoodLevel.bind(scripts, clips, metadata);
        BedrockExpressions.prepare(clips, metadata);
        EquipmentPoseValues.bind(desc, clips);
        LoopBoneHistory.bind(desc, clips);
        CodedPreMainAnimation.prepareFrame(desc);
        RoamingAnimationInputs.bindBodyVisibility(scripts, clips, metadata);
        ModelVariableDefaults.bind(desc, clips, authorStates);
        PlayerRelativeMovement.bind(
                scripts,
                clips,
                authorStates,
                metadata.optJSONObject(ControllerSpringClips.metadata));
        metadata.put(DynamicCubicKeyframes.cacheVersionKey, DynamicCubicKeyframes.cacheVersion);
        metadata.put(WorldHeldItems.version, 1);
        // 版本号写入资源包元数据，已有的导入缓存会据此选择材质修订。
        metadata.put("ysm_parallel_inputs_version", 3);
        BedrockAnimationChannels.normalize(clips);
        PlayerHeadLook.bind(
                desc, clips, PlayerHeadLook.clip(geos.getJSONObject(0).getJSONArray("bones")));
        metadata.put(BedrockAnimationChannels.cacheKey, 1);
        // 切换模型时引擎整组替换资源路径；静态模型也要发布一份合法的动画表。
        putJson(
                files,
                "animations/ysm_player.animation.json",
                new JSONObject().put("format_version", "1.8.0").put("animations", clips));
        putJson(files, "YSM-model-metadata.json", metadata);
        JSONArray authors = metadata.optJSONArray("authors");
        for (int i = 0; authors != null && i < authors.length(); ++i) {
            JSONObject author = authors.optJSONObject(i);
            String avatar = author == null ? "" : author.optString("avatar");
            if (!avatar.isEmpty() && root.hasFile(avatar)) {
                files.put(
                        "presentation/author-" + i + ".png",
                        ModelSourceFiles.readFile(root, avatar));
            }
        }
        JSONObject properties = manifest.optJSONObject("properties");
        String defaultTexture = properties == null ? "" : properties.optString("default_texture");
        ContinuousItemInputs.bind(desc, clips, authorStates, metadata);
        PlayerItemExpressions equipmentQueries =
                new PlayerItemExpressions(metadata, clips, scripts, authorStates);
        List<File> packs = new ArrayList<>();
        List<JSONObject> variants = textures(model.get("texture"), defaultTexture);
        if (metadata.has("ysm_bone_transparency") || metadata.has("ysm_bone_color")) {
            // 骨骼可见性和颜色属于作者模型。相同资源的多个材质共享状态，系统资源变化不应产生新身份。
            MessageDigest family = MessageDigest.getInstance("SHA-256");
            for (Map.Entry<String, byte[]> file : new java.util.TreeMap<>(files).entrySet())
                hashAsset(family, file.getKey(), file.getValue());
            for (JSONObject input :
                    new JSONObject[] {manifest, geometry, entity, renderControllers})
                hashAsset(family, "model", input.toString().getBytes(StandardCharsets.UTF_8));
            for (JSONObject variant : variants)
                for (String channel : new String[] {"uv", "normal", "specular"}) {
                    String path = variant.optString(channel);
                    if (!path.isEmpty())
                        hashAsset(family, path, ModelSourceFiles.readFile(root, path));
                }
            metadata.put(
                    "ysm_bone_transparency_family",
                    UUID.nameUUIDFromBytes(family.digest()).toString());
        }
        for (JSONObject channels : variants) {
            String textureRef = channels.getString("uv");
            File texture = new File(textureRef);
            byte[] pixels = ModelSourceFiles.readPng(root, textureRef);
            putRenderFiles(
                    files,
                    geometry,
                    entity,
                    renderControllers,
                    pixels,
                    equipmentQueries,
                    ModelSourceFiles.fileStem(texture));
            JSONObject components = new JSONObject();
            for (String channel : new String[] {"normal", "specular"}) {
                String asset = "presentation/material/" + channel + ".png";
                files.remove(asset);
                String ref = channels.optString(channel);
                if (!ref.isEmpty()) {
                    files.put(asset, ModelSourceFiles.readPng(root, ref));
                    components.put(channel, ref);
                }
            }
            if (components.length() == 0) metadata.remove("ysm_material_maps");
            else metadata.put("ysm_material_maps", components);
            metadata.put("ysm_texture_source", textureRef);
            putJson(files, "YSM-model-metadata.json", metadata);
            String title =
                    "YSM - "
                            + metadata.getString("name")
                            + " ("
                            + ModelSourceFiles.fileStem(texture)
                            + ")";
            packs.add(ModelPackCache.publish(cacheDirectory, title, files));
        }
        return packs;
    }

    private static void hashAsset(MessageDigest family, String name, byte[] data) throws Exception {
        family.update(name.getBytes(StandardCharsets.UTF_8));
        family.update((byte) 0);
        family.update(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static void putRenderFiles(
            Map<String, byte[]> files,
            JSONObject geometry,
            JSONObject entity,
            JSONObject controllers,
            byte[] pixels,
            PlayerItemExpressions equipmentQueries,
            String selectedTexture)
            throws Exception {
        JSONArray models = new JSONArray();
        JSONArray source = geometry.getJSONArray("minecraft:geometry");
        List<JSONObject> playerMeshes = new ArrayList<>();
        for (int i = 0; i < source.length(); ++i) {
            JSONObject mesh = source.getJSONObject(i);
            String id = mesh.getJSONObject("description").getString("identifier");
            if (id.equals("geometry.ysm.player") || id.equals("geometry.ysm.first_person")) {
                mesh = LayeredModelMaterials.copy(mesh);
                playerMeshes.add(mesh);
            }
            models.put(mesh);
        }
        pixels = FaceTextureRotation.bake(playerMeshes, pixels);
        files.put("textures/entity/ysm/player.png", pixels);
        // Skin variants share immutable source meshes, but UV alpha can change the drawn passes.
        JSONObject client = new JSONObject(entity.toString());
        JSONObject description =
                client.getJSONObject("minecraft:client_entity").getJSONObject("description");
        equipmentQueries.bind(description.getJSONObject("scripts"), selectedTexture);
        JSONObject passes = LayeredModelMaterials.copy(controllers);
        LayeredModelMaterials.bind(models, description, passes, pixels);
        putJson(files, "entity/player.entity.json", client);
        putJson(
                files,
                "models/entity/ysm_player.geo.json",
                LayeredModelMaterials.copy(geometry)
                        .put("format_version", "1.12.0")
                        .put("minecraft:geometry", models));
        putJson(
                files,
                "render_controllers/ysm_player.render_controllers.json",
                new JSONObject().put("format_version", "1.8.0").put("render_controllers", passes));
    }

    private static void applyDimensions(JSONObject properties, JSONObject geometry, JSONObject desc)
            throws Exception {
        JSONObject scripts = desc.getJSONObject("scripts");
        String stock = scripts.optString("scale", "1.0");
        String enabled =
                "!variable.map_face_icon && ((!variable.is_first_person && variable.ysm_is_local)";
        if (desc.getJSONObject("geometry").has("ysm_arm"))
            enabled += " || (variable.is_first_person && variable.ysm_show_arms)";
        enabled += ")";
        scripts.remove("scale");
        for (String axis : new String[] {"X", "Y", "Z"}) {
            String key = axis.equals("Y") ? "height_scale" : "width_scale";
            double value = properties == null ? .7 : properties.optDouble(key, .7);
            if (value == .7) value = geometry.optDouble("ysm_" + key, .7);
            if (!Double.isFinite(value)) throw new IOException("无效模型尺寸 " + key);
            scripts.put("scale" + axis, "(" + enabled + ") ? " + value + " : (" + stock + ")");
            geometry.put("ysm_" + key, value);
        }
    }

    private static void replaceThirdPerson(JSONArray controllers)
            throws JSONException, IOException {
        for (int i = 0; i < controllers.length(); i++) {
            JSONObject binding = controllers.optJSONObject(i);
            if (binding != null && binding.has(thirdPersonController)) {
                String condition = binding.getString(thirdPersonController);
                binding.put(thirdPersonController, condition + " && !variable.ysm_is_local");
                for (int j = controllers.length(); j > i + 1; j--)
                    controllers.put(j, controllers.get(j - 1));
                controllers.put(
                        i + 1,
                        new JSONObject()
                                .put(
                                        modelRenderController,
                                        condition + " && variable.ysm_is_local"));
                return;
            }
        }
        throw new IOException("Missing Bedrock third-person render controller");
    }

    private static List<JSONObject> textures(Object input, String preferred) throws Exception {
        JSONArray entries =
                input instanceof JSONArray ? (JSONArray) input : new JSONArray().put(input);
        Map<String, JSONObject> ordered = new LinkedHashMap<>();
        JSONObject first = null;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject texture = entries.optJSONObject(i);
            if (texture == null) texture = new JSONObject().put("uv", entries.getString(i));
            String reference = texture.getString("uv");
            File file = new File(reference);
            if (ordered.containsKey(reference)) continue;
            ordered.put(reference, texture);
            if (first == null
                    && (preferred.equals(file.getName())
                            || preferred.equals(ModelSourceFiles.fileStem(file)))) first = texture;
        }
        if (ordered.isEmpty()) throw new IOException("No player textures in ysm.json");
        ArrayList<JSONObject> files = new ArrayList<>(ordered.values());
        if (first != null) {
            files.remove(first);
            files.add(0, first);
        }
        return files;
    }

    private static void putJson(Map<String, byte[]> files, String path, JSONObject json) {
        files.put(path, json.toString().getBytes(StandardCharsets.UTF_8));
    }
}
