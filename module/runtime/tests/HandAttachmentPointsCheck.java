package org.ysm.bedrock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Checks the generated hand markers against independently compiled author packs. */
public final class HandAttachmentPointsCheck {
    public static void main(String[] args) throws Exception {
        trimmedLayer();
        int multi=0,singles=0,markers=0,layered=0;
        for (String arg:args) {
            File stage=new File(arg),geo=new File(stage,"models/entity/ysm_player.geo.json");
            byte[] before=Files.readAllBytes(geo.toPath());
            JSONArray original=new JSONObject(new String(before,StandardCharsets.UTF_8)).getJSONArray("minecraft:geometry");
            JSONObject desc=new JSONObject(ResourcePackStore.read(new File(stage,"entity/player.entity.json")))
                    .getJSONObject("minecraft:client_entity").getJSONObject("description");
            String pass=new JSONObject(ResourcePackStore.read(new File(stage,"render_controllers/ysm_player.render_controllers.json")))
                    .getJSONObject("render_controllers").getJSONObject("controller.render.ysm.player").getString("geometry");
            String active=desc.getJSONObject("geometry").getString(pass.substring("Geometry.".length()));
            if(!active.equals("geometry.ysm.player"))layered++;
            JSONArray author=null;
            for(int i=0;i<original.length();i++)if("geometry.ysm.player".equals(original.getJSONObject(i).getJSONObject("description").getString("identifier")))
                author=original.getJSONObject(i).getJSONArray("bones");
            if(author==null)throw new AssertionError("missing source");
            HandAttachmentPoints.prepare(stage);
            byte[] after=Files.readAllBytes(geo.toPath());
            HandAttachmentPoints.prepare(stage);
            if (!Arrays.equals(after,Files.readAllBytes(geo.toPath()))) throw new AssertionError("not idempotent");
            JSONArray out=new JSONObject(new String(after,StandardCharsets.UTF_8)).getJSONArray("minecraft:geometry");
            if (out.length()!=original.length()) throw new AssertionError("added mesh");
            Set<String> expected=new HashSet<>();
            boolean multiple=false;
            for (int i=0;i<out.length();i++) {
                JSONObject m=out.getJSONObject(i),source=original.getJSONObject(i);
                if (!m.getJSONObject("description").getString("identifier").equals(active)){
                    if (!m.toString().equals(source.toString())) throw new AssertionError("changed extra view");
                    continue;
                }
                JSONArray bn=m.getJSONArray("bones"),old=source.getJSONArray("bones");
                for(boolean left:new boolean[]{false,true}){
                    Set<String> names=new HashSet<>();
                    for(int j=0;j<author.length();j++){
                        String name=author.getJSONObject(j).getString("name");
                        if(HeldItemMesh.locatorSuffix(name,left)!=null) names.add(name);
                    }
                    if(names.size()>1) multiple=true;
                    expected.addAll(names);
                }
                for(int j=0;j<old.length();j++)
                    if(!old.getJSONObject(j).toString().equals(bn.getJSONObject(j).toString())) throw new AssertionError("changed authored bone");
                Set<String> bound=new HashSet<>();
                for(int j=old.length();j<bn.length();j++){
                    JSONObject b=bn.getJSONObject(j);
                    if(b.has("cubes") || b.has("poly_mesh") || b.has("texture_meshes"))throw new AssertionError(b.toString());
                    if(b.getString("name").startsWith("ysmgrip"))bound.add(b.getString("parent"));
                }
                if(!expected.equals(bound))throw new AssertionError(arg+bound);
            }
            File mark=new File(stage,HandAttachmentPoints.markerFileName);
            if(expected.isEmpty()){
                if(mark.exists() || !Arrays.equals(before,after))throw new AssertionError("single grip changed");
            }else{
                if(!mark.isFile())throw new AssertionError("missing model marker");
                if(multiple)multi++;else singles++;
                markers+=expected.size();
                JSONObject entity=new JSONObject(ResourcePackStore.read(new File(stage,"entity/player.entity.json")))
                        .getJSONObject("minecraft:client_entity").getJSONObject("description");
                JSONArray pre=entity.getJSONObject("scripts").getJSONArray("pre_animation");
                String guard=pre.getString(pre.length()-1);
                if(!guard.contains("(query.is_in_ui || !variable.is_first_person)") || !guard.contains("(query.is_in_ui ? 2 : 1)")
                        || !guard.contains("variable.ysm_is_local") || !guard.contains("get_equipped_item_name"))
                    throw new AssertionError(guard);
            }
        }
        System.out.println("appearances="+args.length+" layeredPrimary="+layered+" multiple="+multi+" single="+singles+" boundLocators="+markers);
        if(args.length==44 && (multi!=24 || singles!=20 || markers!=141 || layered!=22))throw new AssertionError("catalog coverage");
    }

    private static void write(File root,String path,JSONObject data)throws Exception{
        File file=new File(root,path);Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),data.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject model(String id,JSONArray bones)throws Exception{
        return new JSONObject().put("description",new JSONObject().put("identifier",id)).put("bones",bones);
    }

    private static void trimmedLayer()throws Exception{
        File root=Files.createTempDirectory("ysm-trimmed-grip-").toFile();
        try{
            JSONObject source=new JSONObject().put("name","root").put("pivot",new JSONArray("[4,8,3]"));
            JSONObject fore=new JSONObject().put("name","forearm").put("parent","root")
                    .put("rotation",new JSONArray("[20,30,40]")).put("cubes",new JSONArray().put(new JSONObject()));
            JSONObject alternate=new JSONObject().put("name","RightHandLocator2").put("parent","forearm")
                    .put("pivot",new JSONArray("[1,2,3]"));
            JSONArray full=new JSONArray().put(source).put(fore).put(alternate);
            String geometry="models/entity/ysm_player.geo.json";
            write(root,geometry,new JSONObject().put("minecraft:geometry",new JSONArray().put(model("geometry.ysm.player",full))
                    .put(model("geometry.ysm.player.lit",new JSONArray().put(source)))));
            JSONObject desc=new JSONObject().put("geometry",new JSONObject().put("default","geometry.humanoid").put("lit","geometry.ysm.player.lit"))
                    .put("scripts",new JSONObject().put("pre_animation",new JSONArray()))
                    .put("render_controllers",new JSONArray().put(new JSONObject().put("controller.render.ysm.player","1")));
            write(root,"entity/player.entity.json",new JSONObject().put("minecraft:client_entity",new JSONObject().put("description",desc)));
            write(root,"render_controllers/ysm_player.render_controllers.json",new JSONObject().put("render_controllers",
                    new JSONObject().put("controller.render.ysm.player",new JSONObject().put("geometry","Geometry.lit"))));
            HandAttachmentPoints.prepare(root);
            JSONArray models=new JSONObject(ResourcePackStore.read(new File(root,geometry))).getJSONArray("minecraft:geometry");
            JSONArray bones=models.getJSONObject(1).getJSONArray("bones");
            if(!models.getJSONObject(0).getJSONArray("bones").toString().equals(full.toString()) || bones.length()!=4
                    || bones.getJSONObject(1).has("cubes") || !bones.getJSONObject(1).getJSONArray("rotation").toString().equals("[20,30,40]")
                    || !"forearm".equals(bones.getJSONObject(2).getString("parent"))
                    || !"RightHandLocator2".equals(bones.getJSONObject(3).getString("parent")))throw new AssertionError(bones);
        }finally{DocumentFiles.remove(root);}
    }
}
