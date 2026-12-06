package org.ysm.bedrock;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Compare imported arm surfaces and the stock first-person camera ancestry after staging. */
public final class CameraHandRigCheck {
    private static final String ENTITY="entity/player.entity.json", DRAW="render_controllers/ysm_player.render_controllers.json";
    private static JSONObject read(File pack,String path)throws Exception{
        return new JSONObject(ResourcePackStore.read(new File(pack,path)));
    }
    private static Map<String,JSONObject> bones(JSONObject geometry)throws Exception{
        Map<String,JSONObject> map=new HashMap<>();
        JSONArray bones=geometry.getJSONArray("bones");
        for(int i=0;i<bones.length();i++){
            JSONObject bone=bones.getJSONObject(i);map.put(bone.getString("name"),bone);
        }
        return map;
    }
    private static String mesh(JSONObject geometry,JSONObject pass)throws Exception{
        String binding=pass.getString("geometry");
        return geometry.getString(binding.substring("Geometry.".length()));
    }
    private static void cameraRoutes(File pack,boolean enabled,String missing)throws Exception{
        Path stage=Files.createTempDirectory("ysm-first-person-");
        try {
            for(String path:new String[]{ENTITY,DRAW}){
                Path file=stage.resolve(path);
                Files.createDirectories(file.getParent());Files.copy(pack.toPath().resolve(path),file);
            }
            JSONObject before=read(pack,ENTITY).getJSONObject("minecraft:client_entity").getJSONObject("description").getJSONObject("geometry");
            JSONObject oldPasses=read(pack,DRAW).getJSONObject("render_controllers");
            if(!missing.isEmpty()){
                JSONObject doc=read(stage.toFile(),DRAW);
                JSONObject camera=doc.getJSONObject("render_controllers").getJSONObject("controller.render.ysm.first_person");
                JSONArray parts=camera.getJSONArray("part_visibility");
                for(int i=parts.length()-1;i>=0;i--){
                    String name=parts.getJSONObject(i).keys().next();
                    if(name.toLowerCase(java.util.Locale.ROOT).startsWith(missing))parts.remove(i);
                }
                Files.write(stage.resolve(DRAW),doc.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            CameraHandRig.bindStockPass(stage.toFile(),enabled);
            JSONObject entity=read(stage.toFile(),ENTITY).getJSONObject("minecraft:client_entity").getJSONObject("description");
            JSONObject after=entity.getJSONObject("geometry");
            for(String key:new String[]{"cape","default"})if(!before.getString(key).equals(after.getString(key)))
                throw new AssertionError("native geometry "+key);
            String expected=enabled&&!missing.equals("right")?before.getString("ysm_arm"):before.getString("default");
            if(!expected.equals(after.getString("ysm")))throw new AssertionError("camera slot: "+expected);
            JSONObject passes=read(stage.toFile(),DRAW).getJSONObject("render_controllers");
            for(java.util.Iterator<String> it=passes.keys();it.hasNext();){
                String name=it.next();
                if(!name.startsWith("controller.render.ysm.player")&&!(enabled&&name.startsWith("controller.render.ysm.first_person")))continue;
                if(!mesh(before,oldPasses.getJSONObject(name)).equals(mesh(after,passes.getJSONObject(name))))
                    throw new AssertionError("pass changed physical mesh: "+name);
            }
            if(enabled){
                JSONObject defs=read(stage.toFile(),"render_controllers/player.render_controllers.json").getJSONObject("render_controllers");
                String ref="controller.render.ysm.first_person_item_reference";
                JSONObject reference=defs.getJSONObject(ref);
                if(!reference.getString("geometry").equals("Geometry.default") ||
                        reference.getJSONArray("part_visibility").length()!=1 ||
                        reference.getJSONArray("part_visibility").getJSONObject(0).getBoolean("*"))
                    throw new AssertionError("held item native pose reference");
                JSONArray routes=entity.getJSONArray("render_controllers");
                boolean bound=false;
                for(int i=0;i<routes.length();i++){
                    JSONObject route=routes.optJSONObject(i);
                    if(route==null||!route.has(ref))continue;
                    String condition=route.getString(ref);
                    bound=condition.contains("is_first_person") && condition.contains("'main_hand'") && condition.contains("'off_hand'");
                }
                if(!bound)throw new AssertionError("held item reference missing from camera");
                JSONObject camera=defs.getJSONObject("controller.render.player.first_person");
                String old=missing.equals("right")?before.getString("default"):mesh(before,oldPasses.getJSONObject("controller.render.ysm.first_person"));
                if(!old.equals(mesh(after,camera)))throw new AssertionError("wrong camera surface: "+old);
                for(String side:new String[]{"left","right"}){
                    String key="controller.render.ysm.native_"+side+"_arm";
                    if(defs.has(key)!=(side.equals("left")&&side.equals(missing)))throw new AssertionError("fallback: "+side);
                    if(!side.equals(missing))continue;
                    JSONArray nativeParts=(side.equals("right")?camera:defs.getJSONObject(key)).getJSONArray("part_visibility");
                    if(side.equals("right")&&!mesh(after,defs.getJSONObject("controller.render.ysm.authored_left_arm")).equals(before.getString("ysm_arm")))
                        throw new AssertionError("left author pass");
                    if(nativeParts.length()!=3 || !nativeParts.getJSONObject(0).has("*")
                        || !nativeParts.getJSONObject(1).has(side+"Arm") || !nativeParts.getJSONObject(2).has(side+"Sleeve"))
                        throw new AssertionError("partial native hand mask");
                }
            }
        } finally {DocumentFiles.remove(stage.toFile());}
    }
    public static void main(String[] args)throws Exception{
        java.lang.reflect.Field module=Entry.class.getDeclaredField("modulePath");
        module.setAccessible(true);module.set(null,args[1]);
        String mesh="models/entity/ysm_player.geo.json",entity="entity/player.entity.json";
        int count=0,passes=0,tracks=0;
        for(File pack:new File(args[0]).listFiles(File::isDirectory)){
            JSONObject old=read(pack,mesh);
            CameraHandRig.prepare(pack);
            JSONArray models=read(pack,mesh).getJSONArray("minecraft:geometry");
            for(int i=0;i<models.length();i++){
                JSONObject geometry=models.getJSONObject(i);
                String id=geometry.getJSONObject("description").getString("identifier");
                JSONObject original=old.getJSONArray("minecraft:geometry").getJSONObject(i);
                if(!id.startsWith("geometry.ysm.first_person")){
                    if(!original.toString().equals(geometry.toString()))throw new AssertionError("world geometry changed");
                    continue;
                }
                passes++;
                Map<String,JSONObject> before=bones(original),after=bones(geometry);
                if(!after.containsKey("head"))throw new AssertionError("missing head attachment");
                for(String winner:new String[]{"leftArm","rightArm"}){
                    if(!before.containsKey(winner))continue;
                    String side=winner.substring(0,winner.length()-3),socket=side+"Item";
                    JSONObject mount=after.get(socket);
                    if(mount==null)mount=after.get(side.equals("left")?"LeftItem":"RightItem");
                    if(mount==null || !winner.equals(mount.getString("parent")))throw new AssertionError("camera mount: "+socket);
                    JSONArray pivot=mount.getJSONArray("pivot");
                    if(pivot.getDouble(0)!=(side.equals("left")?6:-6)||pivot.getDouble(1)!=15||pivot.getDouble(2)!=1)
                        throw new AssertionError("camera mount pivot: "+mount);
                    String name=winner;
                    for(String ancestor:new String[]{"body","waist","root"}){
                        name=after.get(name).getString("parent");
                        if(!name.equals(ancestor))throw new AssertionError("camera ancestry: "+id);
                    }
                }
                for(String name:before.keySet()){
                    JSONObject source=before.get(name),actual=after.get(name);
                    for(String prop:new String[]{"cubes","poly_mesh","locators","pivot","rotation","binding"}){
                        if(prop.equals("pivot") && (name.equals("rightItem")||name.equals("leftItem")) &&
                                source.optString("parent").contains("HandLocator"))continue;
                        if(!source.optString(prop).equals(actual.optString(prop)))throw new AssertionError(name+"."+prop);
                    }
                }
            }
            JSONObject desc=read(pack,entity).getJSONObject("minecraft:client_entity").getJSONObject("description");
            JSONObject scripts=desc.getJSONObject("scripts");
            if(scripts.optString("scaleX").contains("(variable.is_first_person && variable.ysm_show_arms)"))
                throw new AssertionError("camera uses world scale");
            if(!desc.optString("animations").contains("first_person_empty_hand"))throw new AssertionError("missing stock hand pose");
            if(desc.optString("animations").contains("ysm_fp_"))tracks++;
            File path=new File(pack,mesh);
            byte[] once=Files.readAllBytes(path.toPath());
            CameraHandRig.prepare(pack);
            if(!java.util.Arrays.equals(once,Files.readAllBytes(path.toPath())))throw new AssertionError("repeat staging");
            cameraRoutes(pack,true,"");
            cameraRoutes(pack,false,"");
            if(count==0){cameraRoutes(pack,true,"left");cameraRoutes(pack,true,"right");}
            count++;
        }
        if(count==0 || passes<count)throw new AssertionError("missing catalog");
        System.out.println(count+" appearances; "+passes+" authored arm meshes; "+tracks+" appearances with first-person author tracks");
    }
}

