package org.ysm.bedrock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run with the official loose wedding ZIP, its previous cache and its freshly converted cache. */
public class ArrowCherryTrailCheck {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static JSONObject read(File pack, String path) throws Exception {
        return new JSONObject(Files.readString(new File(pack, path).toPath()));
    }

    public static void main(String[] args) throws Exception {
        File source = new File(args[0]), old = new File(args[1]), fresh = new File(args[2]);
        JSONObject authored;
        try (ZipFile archive = new ZipFile(source)) {
            authored = new JSONObject(new String(archive.getInputStream(
                    archive.getEntry("animations/arrow.animation.json")).readAllBytes(), StandardCharsets.UTF_8))
                    .getJSONObject("animations");
        }
        String original = authored.toString();
        JSONObject event = ParticleBindings.arrowCherryAir(authored);
        check(event != null && !event.has("bones") && !event.has("timeline"), "event-only air overlay");
        check(original.equals(authored.toString()), "source changed");
        JSONObject blocked = new JSONObject(original).put("ground", new JSONObject().put("bones",
                new JSONObject().put("Board", new JSONObject().put("position", new JSONArray("[1,0,0]")))));
        check(ParticleBindings.arrowCherryAir(blocked) == null, "overrode an independently discovered main");
        JSONObject mismatch = new JSONObject(original);
        mismatch.getJSONObject("air").getJSONObject("bones").getJSONObject("Board")
                .put("rotation", new JSONArray("[10,20,30]"));
        check(ParticleBindings.arrowCherryAir(mismatch) == null, "discarded a different air pose");
        String line = authored.getJSONObject("air").getJSONObject("timeline").getString("0.0");
        for (String alternative : new String[] {line.replace("100", "80"), line + line}) {
            JSONObject changed = new JSONObject(original);
            changed.getJSONObject("air").getJSONObject("timeline").put("0.0", alternative);
            check(ParticleBindings.arrowCherryAir(changed) == null, "changed count/lifetime or extra command accepted");
        }
        JSONObject occupied = new JSONObject().put("particle_effects",
                new JSONObject().put("ysm_particle_0", "minecraft:basic_smoke_particle"));
        ParticleBindings.bind(occupied, new JSONObject().put("trail", event));
        check(occupied.getJSONObject("particle_effects").getString("ysm_particle_1").equals(ParticleBindings.cherry)
                && event.getJSONObject("particle_effects").getJSONArray("0.0").getJSONObject(0)
                .getString("effect").equals("ysm_particle_1"), "stock particle alias collision");
        String anims = "animations/ysm_player.animation.json", air = "animation.ysm.arrow.air";
        JSONObject oldClips = read(old, anims).getJSONObject("animations");
        JSONObject freshClips = read(fresh, anims).getJSONObject("animations");
        check(!oldClips.has(air), "expected pre-upgrade arrow");
        JSONObject emitted = freshClips.getJSONObject(air);
        check(emitted.getBoolean("loop") && emitted.getDouble("animation_length") == 0.0167
                && !emitted.has("bones"), "air mesh or loop length changed");
        JSONObject desc = read(fresh, "entity/arrow.entity.json").getJSONObject("minecraft:client_entity")
                .getJSONObject("description");
        JSONObject spawn = emitted.getJSONObject("particle_effects").getJSONArray("0.0").getJSONObject(0);
        check(!spawn.getBoolean("bind_to_actor") && !spawn.has("locator") && desc.getJSONObject("particle_effects")
                .getString(spawn.getString("effect")).equals(ParticleBindings.cherry), "world-space arrow origin");
        JSONArray route = desc.getJSONObject("scripts").getJSONArray("animate");
        String routeText = route.toString();
        check(!routeText.contains("position_delta") && routeText.contains("query.shake_time")
                && routeText.contains("variable.ysm_arrow_moving"), "actor-incompatible movement query");
        String guard = "variable.ysm_projectile_owner && (" + ParticleBindings.cherryFlight + ")";
        boolean guarded = false;
        for (int i = 0; i < route.length(); i++) {
            JSONObject step = route.optJSONObject(i);
            if (step != null && guard.equals(step.optString("ysm_projectile_air"))) guarded = true;
        }
        check(guarded && desc.getJSONObject("animations").getString("ysm_projectile_air").equals(air), "owner or air guard");
        JSONObject priorMesh = oldClips.getJSONObject("animation.ysm.arrow.parallel0");
        JSONObject mesh = freshClips.getJSONObject("animation.ysm.arrow.parallel0");
        check(AuthorControllerCache.sameJson(priorMesh, mesh)
                && AuthorControllerCache.sameJson(authored.getJSONObject("parallel0"), mesh), "rendered arrow geometry changed");
        JSONObject bones = mesh.getJSONObject("bones");
        check(bones.getJSONObject("UpPl").getJSONArray("scale").getDouble(2) == 1.7
                && bones.getJSONObject("Board").getJSONArray("rotation").getDouble(0) == -67.47638,
                "static pose scaled or rotated twice");
        System.out.println("Verified arrow origin, detached petal, owned flight route, authored mesh and r64 cache upgrade");
    }
}
