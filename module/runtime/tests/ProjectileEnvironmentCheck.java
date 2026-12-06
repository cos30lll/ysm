package org.ysm.bedrock;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercise the published inputs on the exact 44 archives in the ART report. */
public final class ProjectileEnvironmentCheck {
    static JSONObject resource(ZipFile pack,String path) throws Exception {
        try(InputStream in=pack.getInputStream(pack.getEntry(path))) {
            return new JSONObject(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }
    }
    static JSONObject desc(ZipFile pack,String path) throws Exception {
        return resource(pack,path).getJSONObject("minecraft:client_entity").getJSONObject("description");
    }
    public static void main(String[] args) throws Exception {
        JSONArray sources=new JSONArray(java.nio.file.Files.readString(Paths.get(args[0])));
        Path root=Paths.get(args[1]);
        int appearances=0,arrows=0,crossbows=0,trails=0,weather=0;
        for(int i=0;i<sources.length();i++) {
            JSONArray packs=sources.getJSONObject(i).getJSONArray("packs");
            for(int j=0;j<packs.length();j++) {
                String file=packs.getJSONObject(j).getString("file").split("/outputs/",2)[1];
                try(ZipFile pack=new ZipFile(root.resolve(file).toFile())) {
                    appearances++;
                    JSONArray pre=desc(pack,"entity/player.entity.json").getJSONObject("scripts").getJSONArray("pre_animation");
                    EntityBindings.player(pre);
                    if(pre.toString().contains("variable.ysm_weather = ")) {
                        if(!pre.toString().contains("ysm:thunder") || !pre.toString().contains("ysm:open_air")
                                || pre.toString().contains("variable.ysm_weather = 0;"))throw new AssertionError(file);
                        weather++;
                    }
                    String arrow="entity/arrow.entity.json";
                    if(pack.getEntry(arrow)==null)continue;
                    arrows++;
                    JSONObject entity=desc(pack,arrow);
                    EntityBindings.entity(entity,arrow);
                    String once=entity.toString();
                    EntityBindings.entity(entity,arrow);
                    if(!once.equals(entity.toString()))throw new AssertionError("duplicate arrow inputs: "+file);
                    String scripts=entity.getJSONObject("scripts").getJSONArray("pre_animation").toString();
                    JSONObject animations=resource(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
                    boolean usesWeapon=false;
                    for(String name:animations.keySet())if(name.startsWith("animation.ysm.arrow.") &&
                            animations.get(name).toString().contains("ysm_crossbow"))usesWeapon=true;
                    if(usesWeapon) {
                        if(!scripts.contains("ysm:owner_crossbow") || !scripts.contains("ysm_weapon_sampled"))throw new AssertionError(file);
                        crossbows++;
                    }
                    boolean particle=once.contains("variable.ysm_arrow_moving > 0");
                    if(particle!=scripts.contains("v.ysm_arrow_tick = q.time_stamp;"))throw new AssertionError(file);
                    if(particle)trails++;
                }
            }
        }
        if(appearances!=44 || arrows!=13 || crossbows!=2 || trails!=1 || weather!=1)
            throw new AssertionError(appearances+"/"+arrows+"/"+crossbows+"/"+trails+"/"+weather);
        System.out.printf("Passed %d appearances, %d arrows, %d crossbow appearances, %d moving trail, %d weather controller%n",
                appearances,arrows,crossbows,trails,weather);
    }
}
