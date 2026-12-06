package org.ysm.bedrock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs on a desktop JVM with org.json or directly on Android ART. */
public final class LayerGeometryCheck {
    private static void write(File root,String name,JSONObject data) throws Exception {
        File file=new File(root,name);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),data.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static JSONObject bone(String name,String parent) throws Exception {
        JSONObject value=new JSONObject().put("name",name);
        if(parent!=null)value.put("parent",parent);
        return value;
    }
    public static void main(String[] args) throws Exception {
        File root=new File(args[0]); root.mkdirs();
        JSONObject passes=new JSONObject().put("controller.render.ysm.player.blend",
                new JSONObject().put("geometry","Geometry.ysm_blend"));
        write(root,"render_controllers/ysm_player.render_controllers.json",new JSONObject().put("render_controllers",passes));
        JSONObject desc=new JSONObject().put("geometry",new JSONObject().put("ysm","geometry.primary").put("ysm_blend","geometry.secondary"));
        write(root,"entity/player.entity.json",new JSONObject().put("minecraft:client_entity",new JSONObject().put("description",desc)));
        JSONArray source=new JSONArray().put(bone("root",null)).put(bone("arm","root"))
                .put(bone("tip","arm").put("locators",new JSONObject().put("spark",new JSONArray(Arrays.asList(0,1,0)))))
                .put(bone("pose","root")).put(bone("visible","pose").put("cubes",new JSONArray().put(new JSONObject())))
                .put(bone("decor","root")).put(bone("attachment","root").put("binding","q.item_slot_to_bone_name('main_hand')"));
        JSONArray meshes=new JSONArray();
        for(String mesh:Arrays.asList("geometry.primary","geometry.secondary"))meshes.put(
                new JSONObject().put("description",new JSONObject().put("identifier",mesh)).put("bones",source));
        File result=new File(root,"models/entity/ysm_player.geo.json");
        JSONObject geo=new JSONObject().put("minecraft:geometry",meshes);
        write(root,"models/entity/ysm_player.geo.json",geo);
        LayerGeometry.prepare(root);
        JSONArray out=new JSONObject(new String(Files.readAllBytes(result.toPath()),StandardCharsets.UTF_8)).getJSONArray("minecraft:geometry");
        if(out.getJSONObject(0).getJSONArray("bones").length()!=7)throw new AssertionError("primary skeleton");
        JSONArray kept=out.getJSONObject(1).getJSONArray("bones");
        if(kept.length()!=6 || kept.toString().contains("decor") || !kept.toString().contains("spark"))
            throw new AssertionError(kept.toString());
        write(root,"models/entity/ysm_player.geo.json",geo);
        write(root,"animations/ysm_player.animation.json",new JSONObject().put("test","q.bone_rotation('decor')"));
        byte[] before=Files.readAllBytes(result.toPath());
        LayerGeometry.prepare(root);
        if(!Arrays.equals(before,Files.readAllBytes(result.toPath())))throw new AssertionError("bone query");
        JSONObject faces=new JSONObject();
        for(String side:Arrays.asList("east","west","up","down","north","south"))
            faces.put(side,new JSONObject().put("uv",new JSONArray("[1,2]")).put("uv_size",new JSONArray("[-3,4]")));
        JSONArray cubes=new JSONArray();
        for(String size:Arrays.asList("[0,4,8]","[3,0,8]","[3,4,0]","[3,4,8]"))
            cubes.put(new JSONObject().put("size",new JSONArray(size)).put("uv",new JSONObject(faces.toString())));
        cubes.put(new JSONObject(cubes.getJSONObject(0).toString()).put("inflate",0.15));
        cubes.put(new JSONObject(cubes.getJSONObject(1).toString()).put("uv",new JSONArray("[12,9]")));
        source.getJSONObject(4).put("cubes",cubes);
        write(root,"models/entity/ysm_player.geo.json",geo);
        LayerGeometry.prepare(root);
        out=new JSONObject(new String(Files.readAllBytes(result.toPath()),StandardCharsets.UTF_8)).getJSONArray("minecraft:geometry");
        JSONArray resultCubes=out.getJSONObject(1).getJSONArray("bones").getJSONObject(4).getJSONArray("cubes");
        String[][] surfaces={{"east","west"},{"up","down"},{"north","south"}};
        for(int i=0;i<surfaces.length;i++) {
            JSONObject uv=resultCubes.getJSONObject(i).getJSONObject("uv");
            if(uv.length()!=2)throw new AssertionError("planar faces");
            for(String side:surfaces[i])
                if(!faces.getJSONObject(side).toString().equals(uv.getJSONObject(side).toString()))throw new AssertionError(side);
        }
        for(int i=3;i<cubes.length();i++)
            if(!cubes.getJSONObject(i).toString().equals(resultCubes.getJSONObject(i).toString()))throw new AssertionError("3D / inflated / box UV");
    }
}
