package org.ysm.bedrock;

import android.util.Log;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;

/** 基于当前游戏提供的客户端实体模板编译作者载具和投射物的几何、动画与贴图。 */
final class EntityModels {
    enum Kind {
        CART("minecart", "minecart", "bottom", 6),
        ARROW("arrow", "arrow", "body", 1),
        HOOK("fishing_bobber", "fishing_hook", "", 0),
        ROCKET("firework_rocket", "fireworks_rocket", "body", 0),
        BOAT("boat", "boat", "", 0),
        TRIDENT("trident", "thrown_trident", "body", 0),
        HORSE("horse", "horse", "", 0),
        MULE("mule", "mule", "", 0),
        CHEST_BOAT("chest_boat", "chest_boat", "", 0);
        final String source, host, frame;
        final int pivotY;

        Kind(String source, String host, String frame, int pivotY) {
            this.source = "minecraft:" + source;
            this.host = host;
            this.frame = frame;
            this.pivotY = pivotY;
        }

        String path() {
            return "entity/" + host + (equine() ? "_v2" : "") + ".entity.json";
        }

        String skin() {
            return "textures/entity/ysm/" + host;
        }

        boolean equine() {
            return this == HORSE || this == MULE;
        }

        boolean boat() {
            return this == BOAT || this == CHEST_BOAT;
        }

        boolean vehicle() {
            return this == CART || boat() || equine();
        }

        boolean nativeRenderer() {
            return boat() || this == TRIDENT || equine();
        }
    }

    private static final String rider = "variable.ysm_vehicle_rider";
    static final String owned = "variable.ysm_projectile_owner";

    // Previously indexed packs can still contain the original broad player-rider query.

    private static String vehicleCondition(String pose) {
        return rider + " && (" + pose + ")";
    }

    private static void versionEntity(JSONObject client, JSONObject desc)
            throws org.json.JSONException {
        client.put("format_version", "1.10.0");
        desc.put("min_engine_version", "1.16.0");
    }

    private static void addRiderCondition(JSONObject scripts) throws org.json.JSONException {
        JSONArray pre = scripts.optJSONArray("pre_animation");
        if (pre == null) {
            pre = new JSONArray();
            scripts.put("pre_animation", pre);
        }
        pre.put(rider + " = 0.0;");
    }

    static void bind(
            Kind kind,
            Directory root,
            byte[] stock,
            Object vehicles,
            JSONArray geometries,
            JSONObject passes,
            JSONObject clips,
            JSONObject player,
            JSONObject metadata,
            Map<String, byte[]> files,
            MountMotor motor) {
        try {
            JSONObject candidate = target(vehicles, kind, false);
            if (candidate != null)
                attach(
                        kind,
                        root,
                        stock,
                        candidate,
                        geometries,
                        passes,
                        clips,
                        player,
                        metadata,
                        files,
                        motor);
        } catch (Exception error) {
            Log.w(Entry.logTag, kind.host + " uses stock resources: " + error);
        }
    }

    // Fresh imports keep the first matching declaration. Historical cache recovery needs a unique
    // source.
    static JSONObject target(Object definitions, Kind kind, boolean unique) {
        JSONObject found = null;
        if (definitions instanceof JSONArray) {
            JSONArray list = (JSONArray) definitions;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (!matches(item, kind.source)) continue;
                if (!unique) return item;
                if (found != null) return null;
                found = item;
            }
        } else if (definitions instanceof JSONObject) {
            JSONObject map = (JSONObject) definitions;
            for (Iterator<String> keys = map.keys(); keys.hasNext(); ) {
                String key = keys.next();
                JSONObject item = map.optJSONObject(key);
                if (item == null || (!sameEntity(key, kind.source) && !matches(item, kind.source)))
                    continue;
                if (!unique) return item;
                if (found != null) return null;
                found = item;
            }
        }
        return found;
    }

    private static boolean matches(JSONObject target, String id) {
        JSONArray matches = target == null ? null : target.optJSONArray("match");
        for (int i = 0; matches != null && i < matches.length(); ++i)
            if (sameEntity(matches.optString(i), id)) return true;
        return false;
    }

    private static boolean sameEntity(String name, String id) {
        return id.equals(name) || name.indexOf(':') < 0 && id.equals("minecraft:" + name);
    }

    static final class Art {
        final JSONObject geometry;
        final byte[] skin;

        Art(JSONObject geometry, byte[] skin) {
            this.geometry = geometry;
            this.skin = skin;
        }
    }

    static Art readArt(Kind kind, Directory root, JSONObject target) throws Exception {
        JSONObject model = ModelSourceFiles.readJson(root, target.getString("model"));
        JSONArray entries = model.getJSONArray("minecraft:geometry");
        if (!FaceTextureRotation.supported(model.getString("format_version"))
                || entries.length() != 1)
            throw new IOException("Expected one 1.12.0 or 1.21.0 entity geometry");
        JSONObject geometry = entries.getJSONObject(0);
        JSONArray bones = geometry.getJSONArray("bones");
        if (bones.length() == 0) throw new IOException("Empty entity geometry");
        boolean hostFrame = kind.frame.isEmpty();
        for (int i = 0; i < bones.length(); ++i)
            if (bones.getJSONObject(i).getString("name").equals(kind.frame)) hostFrame = true;
        if (!hostFrame && kind != Kind.ROCKET) {
            // Preserve the host animation anchor for rail slope and arrow direction.
            JSONArray withFrame =
                    new JSONArray()
                            .put(
                                    new JSONObject()
                                            .put("name", kind.frame)
                                            .put(
                                                    "pivot",
                                                    new JSONArray()
                                                            .put(0)
                                                            .put(kind.pivotY)
                                                            .put(0)));
            for (int i = 0; i < bones.length(); ++i) {
                JSONObject bone = bones.getJSONObject(i);
                if (bone.optString("parent").isEmpty()) bone.put("parent", kind.frame);
                withFrame.put(bone);
            }
            geometry.put("bones", withFrame);
        }
        String identifier = "geometry.ysm." + kind.host;
        geometry.getJSONObject("description").put("identifier", identifier);
        JSONObject texture = target.optJSONObject("texture");
        byte[] png =
                ModelSourceFiles.readPng(
                        root,
                        texture == null ? target.getString("texture") : texture.getString("uv"));
        png = FaceTextureRotation.bake(java.util.Collections.singletonList(geometry), png);
        return new Art(geometry, png);
    }

    private static void attach(
            Kind kind,
            Directory root,
            byte[] stock,
            JSONObject target,
            JSONArray geometries,
            JSONObject passes,
            JSONObject clips,
            JSONObject player,
            JSONObject metadata,
            Map<String, byte[]> files,
            MountMotor motor)
            throws Exception {
        Art art = readArt(kind, root, target);
        JSONObject geometry = art.geometry;
        byte[] png = art.skin;
        String identifier = geometry.getJSONObject("description").getString("identifier");
        JSONObject texture = target.optJSONObject("texture");
        JSONObject client = new JSONObject(new String(stock, StandardCharsets.UTF_8));
        JSONObject desc =
                client.getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONArray bindings = desc.optJSONArray("render_controllers");
        JSONArray active = new JSONArray();
        boolean cart = kind == Kind.CART;
        boolean nativeRenderer = kind.nativeRenderer();
        if (cart || nativeRenderer) versionEntity(client, desc);
        String condition = cart ? rider : owned;
        String alias = cart ? "ysm_cart" : kind.equine() ? "ysm_mount" : "ysm_projectile";
        String stockPass = "controller.render." + kind.host,
                customPass = "controller.render.ysm." + kind.host;
        String show =
                kind == Kind.ROCKET ? condition + " && !query.is_attached_to_entity" : condition;
        boolean bound = nativeRenderer;
        if (kind.equine()) {
            // The horse renderer also owns markings, armor and saddle overlays.
            // Preserve its original default geometry and texture table for other riders.
            active.put(new JSONObject().put(customPass, rider));
            active.put(new JSONObject().put("controller.render.horse", "!" + rider));
        } else if (kind.boat()) active.put(new JSONObject().put(customPass, rider));
        else if (nativeRenderer) active.put(customPass);
        for (int i = 0; !nativeRenderer && bindings != null && i < bindings.length(); ++i) {
            if (stockPass.equals(bindings.optString(i))) {
                active.put(new JSONObject().put(stockPass, "!" + condition))
                        .put(new JSONObject().put(customPass, show));
                bound = true;
            } else active.put(bindings.get(i));
        }
        if (!bound) throw new IOException("Missing stock render controller");
        desc.put("render_controllers", active);
        JSONObject names = desc.getJSONObject("geometry");
        names.put(
                cart
                        ? "ysm_anchor_minecart"
                        : nativeRenderer ? "ysm_anchor_native" : "ysm_anchor_projectile",
                names.get("default"));
        names.put(alias, identifier);
        desc.getJSONObject("textures").put(alias, kind.skin());
        JSONObject materials = desc.optJSONObject("materials");
        if (materials == null) {
            materials = new JSONObject();
            desc.put("materials", materials);
        }
        materials.put(alias, "entity_alphatest");
        if (kind.equine()) {
            materials
                    .put("default", "horse")
                    .put("horse_hair", "horse_hair")
                    .put("horse_saddle", "horse_saddle");
        }
        JSONObject pass =
                new JSONObject()
                        .put("geometry", "Geometry." + alias)
                        .put(
                                "materials",
                                new JSONArray().put(new JSONObject().put("*", "Material." + alias)))
                        .put("textures", new JSONArray().put("Texture." + alias));
        JSONObject scripts = desc.optJSONObject("scripts");
        if (scripts == null) {
            scripts = new JSONObject();
            desc.put("scripts", scripts);
        }
        if (kind.vehicle()) addRiderCondition(scripts);
        if (!cart && !nativeRenderer) {
            JSONArray init = scripts.optJSONArray("initialize");
            if (init == null) {
                init = new JSONArray();
                scripts.put("initialize", init);
            }
            init.put(owned + " = 0.0;").put("variable.ysm_crossbow = 0.0;");
        }
        JSONObject pending = new JSONObject();
        JSONArray limited = new JSONArray();
        JSONObject roaming = metadata.optJSONObject(RoamingAnimationInputs.channels);
        java.util.Set<String> sharedReads = new java.util.TreeSet<>();
        boolean motorVehicle = motor != null && motor.supports(kind, target.optString("animation"));
        if (!target.optString("animation").isEmpty()) {
            JSONObject source =
                    ModelSourceFiles.readJson(root, target.getString("animation"))
                            .getJSONObject("animations");
            for (Iterator<String> it = source.keys(); it.hasNext(); ) {
                String key = it.next(), pose = condition(key, kind.vehicle());
                JSONObject raw = source.getJSONObject(key);
                JSONObject clip =
                        kind == Kind.ARROW && key.equals("air")
                                ? ParticleBindings.arrowCherryAir(source)
                                : null;
                if (clip != null) {
                    pose = ParticleBindings.cherryFlight;
                    ParticleBindings.initializeArrowFlight(scripts);
                } else clip = ParticleBindings.lowerTimeline(raw);
                if ((kind.equine() || motorVehicle) && pose != null) {
                    clip =
                            new JSONObject(
                                    clip.toString()
                                            .replace("ysm.ground_speed2", "query.ground_speed"));
                    if (motorVehicle) {
                        if (key.equals("has_ride") || key.equals("not_ride"))
                            clip.remove("timeline");
                        String program =
                                clip.toString()
                                        .replaceAll("(?i)\\bv\\.realrpm\\b", MountMotor.result)
                                        .replaceAll(
                                                "(?i)\\bv\\.roaming\\.wheelRocate\\b",
                                                MountMotor.wheel);
                        // A boat is not a LivingEntity. Its author-side vertical travel input is
                        // zero.
                        if (kind.boat()) program = program.replaceAll("(?i)\\bysm\\.yya\\b", "0");
                        clip = new JSONObject(program);
                    }
                    if (clip.has("timeline")
                            && (clip.get("timeline").toString().contains("fn.")
                                    || clip.get("timeline").toString().contains("ysm."))) {
                        limited.put(kind.host + "/" + key + " · 时间线依赖作者载具脚本");
                        clip.remove("timeline");
                    }
                    JSONObject tracks = clip.optJSONObject("bones");
                    for (Iterator<String> trackNames = tracks == null ? null : tracks.keys();
                            trackNames != null && trackNames.hasNext(); ) {
                        String bone = trackNames.next();
                        JSONObject channels = tracks.optJSONObject(bone);
                        if (channels == null) continue;
                        for (Iterator<String> props = channels.keys(); props.hasNext(); ) {
                            String prop = props.next();
                            Object track =
                                    RoamingAnimationInputs.translate(
                                            channels.get(prop), roaming, sharedReads);
                            // Ground horses use a horizontal travel vector. Their charged jump
                            // changes velocity separately.
                            if (motorVehicle && kind.equine() && prop.equals("rotation"))
                                MountMotor.groundRotation(track);
                            String expr = track.toString();
                            if (expr.contains("ysm.")
                                    || expr.contains("v.roaming.")
                                    || expr.contains("v.realrpm")
                                    || expr.contains("fn.")) {
                                limited.put(
                                        kind.host
                                                + "/"
                                                + key
                                                + "/"
                                                + bone
                                                + "/"
                                                + prop
                                                + " · 需要作者载具输入或脚本状态");
                                props.remove();
                            } else channels.put(prop, track);
                        }
                        if (channels.length() == 0) trackNames.remove();
                    }
                }
                JSONObject tracks = clip.optJSONObject("bones");
                boolean hasMesh = tracks != null && tracks.length() > 0;
                if (pose == null
                        || (!hasMesh
                                && !clip.has("particle_effects")
                                && !(kind.equine() && clip.has("sound_effects")))) continue;
                if (!cart) {
                    String lowered =
                            clip.toString()
                                    .replaceAll(
                                            "ysm\\.shoot_item_id\\s*!=\\s*'minecraft:crossbow'",
                                            "!variable.ysm_crossbow")
                                    .replaceAll(
                                            "ysm\\.shoot_item_id\\s*==\\s*'minecraft:crossbow'",
                                            "variable.ysm_crossbow");
                    clip = new JSONObject(lowered);
                }
                if (clip.toString().contains("ysm.")
                        || (kind.equine() && clip.toString().contains("v.roaming."))) continue;
                String id = "animation.ysm." + kind.host + "." + key;
                pending.put(id, clip);
                JSONObject animations = desc.optJSONObject("animations");
                if (animations == null) {
                    animations = new JSONObject();
                    desc.put("animations", animations);
                }
                animations.put(alias + "_" + key, id);
                JSONArray animate = scripts.optJSONArray("animate");
                if (animate == null) {
                    animate = new JSONArray();
                    scripts.put("animate", animate);
                }
                animate.put(
                        new JSONObject()
                                .put(
                                        alias + "_" + key,
                                        kind.vehicle()
                                                ? vehicleCondition(pose)
                                                : nativeRenderer
                                                        ? pose
                                                        : condition + " && (" + pose + ")"));
            }
        }
        if (!sharedReads.isEmpty()) {
            if (!scripts.has("pre_animation")) scripts.put("pre_animation", new JSONArray());
            RoamingAnimationInputs.bindMount(
                    scripts.getJSONArray("pre_animation"), roaming, sharedReads);
        }
        if (kind == Kind.ROCKET && RocketAssembly.bind(geometry, desc, pending))
            metadata.put(RocketAssembly.version, 1);
        if (kind == Kind.TRIDENT) {
            String id = "animation.ysm.thrown_trident.flight";
            JSONObject bonesTrack =
                    new JSONObject()
                            .put(
                                    "body",
                                    new JSONObject()
                                            .put(
                                                    "rotation",
                                                    new JSONArray()
                                                            .put("90.0 - query.target_x_rotation")
                                                            .put("-query.target_y_rotation")
                                                            .put(0)));
            pending.put(id, new JSONObject().put("loop", true).put("bones", bonesTrack));
            JSONObject animations = desc.optJSONObject("animations");
            if (animations == null) {
                animations = new JSONObject();
                desc.put("animations", animations);
            }
            animations.put("ysm_flight", id);
            JSONArray animate = scripts.optJSONArray("animate");
            if (animate == null) {
                animate = new JSONArray();
                scripts.put("animate", animate);
            }
            animate.put("ysm_flight");
        }
        ParticleBindings.bind(desc, pending);
        // Commit only after every cart source is read. A broken vehicle leaves the player model
        // usable.
        for (Iterator<String> it = pending.keys(); it.hasNext(); ) {
            String key = it.next();
            clips.put(key, pending.get(key));
        }
        geometries.put(geometry);
        passes.put(customPass, pass);
        if (kind == Kind.TRIDENT || kind.equine()) {
            LayeredModelMaterials.layer(
                    geometries,
                    desc,
                    passes,
                    customPass,
                    alias,
                    LayeredModelMaterials.AlphaMask.read(png));
            metadata.put(EntityMaterials.versionKey(kind), 1);
        }
        if (motorVehicle) motor.bind(kind, scripts);
        if (limited.length() > 0) {
            JSONArray issues = metadata.optJSONArray("ysm_vehicle_script_issues");
            if (issues == null) {
                issues = new JSONArray();
                metadata.put("ysm_vehicle_script_issues", issues);
            }
            for (int i = 0; i < limited.length(); i++) issues.put(limited.get(i));
        }
        files.put(kind.path(), client.toString().getBytes(StandardCharsets.UTF_8));
        files.put(kind.skin() + ".png", png);
        EntityMaterialMaps.retain(root, kind, texture, metadata, files);
        if (kind == Kind.ARROW) metadata.put(ParticleBindings.arrowCherryChecked, 1);
        if (kind == Kind.ARROW)
            player.getJSONObject("scripts")
                    .getJSONArray("pre_animation")
                    .put(
                            "variable.ysm_draw_crossbow = query.get_equipped_item_name(0, 1) == 'crossbow';");
    }

    private static String condition(String key, boolean cart) {
        if (!cart) {
            switch (key) {
                case "air":
                    return "!query.is_on_ground && !query.is_in_water";
                case "fire":
                    return "query.is_on_fire";
                case "water":
                    return "query.is_in_water";
                case "ground":
                    return "query.is_on_ground";
                default:
                    return key.matches("(pre_)?parallel[0-7]") ? "1.0" : null;
            }
        }
        switch (key) {
            case "water":
                return "query.is_in_water";
            case "ground":
                return "query.is_on_ground && !query.is_in_water";
            case "fly":
                return "!query.is_on_ground && !query.is_in_water";
            // VehicleMovePredicate uses 0.05 blocks/tick. Bedrock reports horizontal metres/second.
            case "forward":
                return "query.ground_speed > 1.0";
            case "idle":
                return "query.ground_speed <= 1.0";
            case "has_ride":
                return "query.has_rider";
            case "not_ride":
                return "!query.has_rider";
            default:
                return key.matches("(pre_)?parallel[0-7]") ? "1.0" : null;
        }
    }
}
