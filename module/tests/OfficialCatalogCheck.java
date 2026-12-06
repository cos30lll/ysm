package org.ysm.bedrock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Import the upstream built-in catalog on ART against the target APK's real entity definitions. */
public final class OfficialCatalogCheck {
    private static JSONObject json(Path path) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(path),StandardCharsets.UTF_8));
    }

    private static Set<String> targets(JSONObject files) throws Exception {
        Set<String> targets = new TreeSet<>();
        for (String group : new String[]{"vehicles","projectiles"}) {
            Object section = files.opt(group);
            if (section instanceof JSONObject) {
                ((JSONObject)section).keys().forEachRemaining(targets::add);
            } else if (section instanceof JSONArray) {
                JSONArray entries = (JSONArray)section;
                for (int i=0; i<entries.length(); i++) {
                    JSONArray match=entries.getJSONObject(i).getJSONArray("match");
                    for (int j=0; j<match.length(); j++) targets.add(match.getString(j));
                }
            }
        }
        return targets;
    }

    public static void main(String[] args) throws Exception {
        File stock=new File(args[0]), root=new File(args[1]), output=new File(args[2]);
        Map<EntityModels.Kind,byte[]> entities=new EnumMap<>(EntityModels.Kind.class);
        for(EntityModels.Kind kind:EntityModels.Kind.values())
            entities.put(kind,Files.readAllBytes(new File(stock,kind.path()).toPath()));
        List<Path> manifests=new ArrayList<>();
        try(java.util.stream.Stream<Path> files=Files.walk(root.toPath())) {
            files.filter(p->p.getFileName().toString().equals("ysm.json")).sorted().forEach(manifests::add);
        }
        int failures=0;
        for(Path manifest:manifests) {
            String name=root.toPath().relativize(manifest.getParent()).toString();
            try(InputStream player=new FileInputStream(new File(stock,"player.json"))) {
                List<File> variants=LooseModelImporter.convert(player,entities,manifest.getParent().toFile(),output);
                JSONObject files=json(manifest).getJSONObject("files");
                Set<String> requested=targets(files);
                Object texture=files.getJSONObject("player").get("texture");
                JSONArray skins=texture instanceof JSONArray ? (JSONArray)texture : new JSONArray().put(texture);
                int mapCount=0;
                for(File pack:variants) {
                    JSONObject meta=json(pack.toPath().resolve("YSM-model-metadata.json"));
                    JSONObject channels=null;
                    for(int i=0; i<skins.length(); i++) {
                        JSONObject candidate=skins.optJSONObject(i);
                        if(candidate!=null && meta.getString("ysm_texture_source").equals(candidate.getString("uv"))) {
                            channels=candidate; break;
                        }
                    }
                    for(String component:new String[]{"normal","specular"}) {
                        Path cache=pack.toPath().resolve("presentation/material/"+component+".png");
                        String ref=channels==null ? "" : channels.optString(component);
                        if(ref.isEmpty()) {
                            if(Files.exists(cache)) throw new IOException("Inherited another skin's "+component);
                        } else {
                            if(!Arrays.equals(Files.readAllBytes(cache),Files.readAllBytes(manifest.getParent().resolve(ref))))
                                throw new IOException("Changed "+ref);
                            mapCount++;
                        }
                    }
                }
                JSONArray prepared=new JSONArray();
                for(EntityModels.Kind kind:EntityModels.Kind.values()) {
                    if (!requested.remove(kind.source)) continue;
                    for (File pack:variants) {
                        Path path=pack.toPath();
                        JSONObject client=json(path.resolve(kind.path()));
                        JSONObject desc=client.getJSONObject("minecraft:client_entity").getJSONObject("description");
                        if (desc.getJSONArray("render_controllers").length()==0 || Files.size(path.resolve(kind.skin()+".png"))==0)
                            throw new IOException("Missing entity pass or texture: "+kind.source);
                        if (desc.getJSONObject("scripts").has("animate") && "1.8.0".equals(client.getString("format_version")))
                            throw new IOException("1.8 client entity with scripts.animate: "+kind.source);
                    }
                    prepared.put(kind.source);
                }
                JSONObject meta=json(variants.get(0).toPath().resolve("YSM-model-metadata.json"));
                int flameCount=0;
                if(name.replace('\\','/').equals("wine_fox/03_astronaut")) {
                    Path pack=variants.get(0).toPath();
                    JSONObject desc=json(pack.resolve("entity/player.entity.json")).getJSONObject("minecraft:client_entity")
                            .getJSONObject("description");
                    JSONObject clips=json(pack.resolve("animations/ysm_player.animation.json")).getJSONObject("animations");
                    for(String pose:new String[]{"fly","elytra_fly"}) {
                        JSONObject clip=clips.getJSONObject(desc.getJSONObject("animations").getString("ysm_"+pose));
                        JSONObject cues=clip.getJSONObject("particle_effects");
                        int count=0;
                        for(Iterator<String> it=cues.keys(); it.hasNext();) {
                            JSONArray events=cues.getJSONArray(it.next());
                            for(int i=0; i<events.length(); i++) {
                                JSONObject event=events.getJSONObject(i);
                                if(!desc.getJSONObject("particle_effects").getString(event.getString("effect")).equals("ysm:author_soul_fire_flame")
                                        || !event.getString("pre_effect_script").contains("v.ysm_seconds = 1.0;"))
                                    throw new IOException("Unresolved astronaut particle");
                                count++;
                            }
                        }
                        if(count!=(pose.equals("fly") ? 20 : 10)) throw new IOException("Missing astronaut particle cue");
                        flameCount+=count;
                    }
                }
                System.out.println(new JSONObject().put("source",name).put("variants",variants.size())
                        .put("materialMaps",mapCount).put("verifiedParticleCues",flameCount)
                        .put("entityResources",prepared).put("otherDeclaredTargets",new JSONArray(requested))
                        .put("scriptIssues",meta.optJSONArray("ysm_function_issues"))
                        .put("equipmentIssues",meta.optJSONArray("ysm_equipment_script_issues")).toString());
            } catch(Exception e) {
                failures++;
                System.out.println(new JSONObject().put("source",name).put("error",e.toString()));
            }
        }
        if(manifests.size()!=27 || failures!=0)throw new AssertionError(manifests.size()+" sources, "+failures+" failed");
    }
}
