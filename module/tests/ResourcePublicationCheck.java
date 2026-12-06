package org.ysm.bedrock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Exercise the same 1.19 source index, action bindings and resource publisher used by the selector. */
public final class ResourcePublicationCheck {
    static void require(boolean ok,String detail) {if(!ok)throw new AssertionError(detail);}
    static void write(File file,String content)throws Exception{
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),content.getBytes(StandardCharsets.UTF_8));
    }
    static void entry(ZipOutputStream out,String path,String value)throws Exception{
        out.putNextEntry(new ZipEntry(path));out.write(value.getBytes(StandardCharsets.UTF_8));out.closeEntry();
    }
    static JSONArray pre(File pack)throws Exception{
        return new JSONObject(ResourcePackStore.read(new File(pack,"entity/player.entity.json"))).getJSONObject("minecraft:client_entity")
                .getJSONObject("description").getJSONObject("scripts").getJSONArray("pre_animation");
    }
    static void prepare(File dir)throws Exception{
        File apk=new File(dir,"ui.zip");
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(apk))){
            entry(z,"assets/runtime/ui/hud_screen.json","{}");entry(z,"assets/runtime/ui/pause_screen.json","{}");
            entry(z,"assets/runtime/equine-textures/index.json","{}");
        }
        java.lang.reflect.Field module=Entry.class.getDeclaredField("modulePath");
        module.setAccessible(true);module.set(null,apk.getCanonicalPath());
    }
    static void sources(File dir)throws Exception{
        File origin=new File(dir,"source-123"), a=new File(origin,"v1"),b=new File(origin,"v2");
        for(File family:Arrays.asList(a,b)){
            for(int i=0;i<2;i++){
                String uuid=(family==b && i==1)?"new":Integer.toString(i);
                JSONObject detail=new JSONObject().put("id",uuid).put("name","Kit").put("texture","textures/"+i+".png")
                        .put("file",uuid+".mcpack").put("revision",uuid).put("variant",i);
                write(new File(family,uuid+".json"),detail.toString());write(new File(family,uuid+".mcpack"),uuid);
            }
        }
        File legacy=new File(dir,"z-old-cache");Files.createDirectories(legacy.toPath());
        for(File prior:a.listFiles())Files.copy(prior.toPath(),new File(legacy,prior.getName()).toPath());
        require(!GameModelImporter.familyName(a).equals(GameModelImporter.familyName(b)),"only the second texture changed");
        GameModelImporter.selectSourceFamily(origin,a,"Kit.zip");
        List<ModelVariant> initial=ModelLibraryIndex.importedChoices(dir);
        require(initial.size()==2 && initial.get(0).variant==0 && initial.get(1).variant==1,"legacy dedup and author order");
        GameModelImporter.selectSourceFamily(origin,b,"Kit v2.zip");
        List<ModelVariant> updated=ModelLibraryIndex.importedChoices(dir);
        require(updated.size()==2 && updated.get(1).sourceLabel.equals("Kit v2.zip"),"updated name and suppressed historical family");
        require(initial.get(1).id.equals(updated.get(1).id) && !initial.get(1).revision.equals(updated.get(1).revision),"stable selected variant");
        try {GameModelImporter.selectSourceFamily(origin,new File(origin,"bad"),"broken");throw new AssertionError("invalid family");}
        catch(IOException expected){}
        require(ModelLibraryIndex.importedChoices(dir).get(1).revision.equals("new"),"failed reimport kept current family");
    }
    static void publisher(File dir)throws Exception{
        JSONObject desc=new JSONObject().put("scripts",new JSONObject().put("animate",new JSONArray()).put("pre_animation",new JSONArray()
                .put("v.before=1; variable.ysm_act_form_key = 45; variable.ysm_act_form_value = 1e0; variable.ysm_act_form_key = 77;")
                .put("variable.ysm_act_form_value = -0.1; variable.ysm_is_local = query.is_local_player; variable.ysm_show_arms = query.is_local_player;")
                .put("v.note='variable.ysm_act_id = 0.0;'; variable.ysm_act_id = 0; v.after=1;")))
                .put("animations",new JSONObject().put("ysm_extra_25","animation.ysm.extra_25"));
        File asset=new File(dir,"skin.mcpack");
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(asset))){
            entry(z,"entity/player.entity.json",new JSONObject().put("minecraft:client_entity",new JSONObject().put("description",desc)).toString());
            for(String kind:Arrays.asList("minecart","horse_v3","mule_v3","arrow","fishing_hook","fireworks_rocket","thrown_trident")){
                JSONObject actor=new JSONObject().put("identifier","minecraft:"+kind);
                entry(z,"entity/"+kind+".entity.json",new JSONObject().put("minecraft:client_entity",
                        new JSONObject().put("description",actor)).toString());
            }
            JSONObject boat=new JSONObject().put("identifier","minecraft:boat")
                    .put("textures",new JSONObject().put("oak","textures/entity/boat/boat_oak").put("ysm_body","textures/entity/ysm/boat"))
                    .put("geometry",new JSONObject().put("default","geometry.boat").put("ysm_projectile","geometry.ysm.boat"));
            entry(z,"entity/boat.entity.json",new JSONObject().put("minecraft:client_entity",new JSONObject().put("description",boat)).toString());
            entry(z,"render_controllers/ysm_player.render_controllers.json","{\"render_controllers\":{}}");
            entry(z,"animations/ysm_player.animation.json","{\"animations\":{\"animation.ysm.extra_25\":{\"animation_length\":2}}}");
            entry(z,"YSM-model-metadata.json","{}");
            entry(z,"manifest.json","{\"format_version\":2,\"header\":{\"name\":\"Fixture\",\"uuid\":\"11f4a6a1-05d7-4578-bff8-aba513dacd34\",\"version\":[1,0,0]},"
                    +"\"modules\":[{\"type\":\"resources\",\"uuid\":\"e24c2a5c-9242-4817-9168-69508cffca40\",\"version\":[1,0,0]}]}");
        }
        Map<Integer,Float> forms=new HashMap<>();forms.put(45,0f);forms.put(77,0.75f);
        ModelActions.Selection action=new ModelActions.Selection(forms);
        File root=new File(dir,"games/com.mojang"), selected=ResourcePackStore.active(root);
        File global=new File(root,"minecraftpe/global_resource_packs.json");write(global,"[{\"pack_id\":\"separate\"}]");
        ResourcePackStore.select(root,"1",()->new FileInputStream(asset),action,new PackViewSettings(false,false,false,false,false,0,null),null);
        String rules=pre(selected).toString();
        for(String check:Arrays.asList("variable.ysm_act_form_value = 0.0;","variable.ysm_act_form_value = 0.75;",
                "v.note='variable.ysm_act_id = 0.0;'","t.ysm_start","v.after=1;","variable.ysm_is_local = 0.0;","variable.ysm_show_arms = 0.0;"))
            require(rules.contains(check),check);
        require(!new File(selected,"entity/boat.entity.json").exists() && !new File(selected,"entity/fishing_hook.entity.json").exists()
                && !new File(selected,"ui/hud_screen.json").exists(),"settings suppress only selected resources");
        require(new File(selected,"ui/pause_screen.json").isFile(),"pause page retained");
        try{ResourcePackStore.select(root,"bad",()->new ByteArrayInputStream(new byte[0]),null,new PackViewSettings(true,true,true,true,true,100,null),null);
            throw new AssertionError("bad pack accepted");}catch(IOException expected){}
        require(pre(selected).toString().equals(rules),"failed generation left active files untouched");
        ResourcePackStore.select(root,"stock",null,null,new PackViewSettings(true,true,true,true,true,100,null),null);
        require(!new File(selected,"entity").exists() && !new File(selected,"ui").exists(),"neutral pack has no model or UI override");
        require(new JSONObject(ResourcePackStore.read(new File(selected,"manifest.json"))).getJSONObject("header").getString("uuid").equals(ResourcePackStore.packId),"same registered UUID");
        JSONArray stack=new JSONArray(ResourcePackStore.read(global));
        require(stack.length()==3 && stack.getJSONObject(0).getString("pack_id").equals(ResourcePackStore.packId)
                && stack.getJSONObject(1).getString("pack_id").equals(ResidentTexturePack.packId)
                && stack.getJSONObject(2).getString("pack_id").equals("separate"),"both packs keep priority, unrelated pack preserved");
        ResourcePackStore.select(root,"2",()->new FileInputStream(asset),null,new PackViewSettings(true,true,true,true,true,100,null),null);
        require(new File(selected,"ui/hud_screen.json").isFile() && new File(selected,"entity/arrow.entity.json").isFile()
                && new File(selected,"entity/boat.entity.json").isFile(),"restore original selections after neutral");
        JSONObject stockBoat=new JSONObject(ResourcePackStore.read(new File(selected,"entity/ysm_stock_boat.entity.json")))
                .getJSONObject("minecraft:client_entity").getJSONObject("description");
        require(stockBoat.getString("identifier").equals("ysm:stock_boat") && stockBoat.getJSONObject("geometry").getString("default").equals("geometry.boat")
                && stockBoat.getJSONObject("textures").length()==1 && stockBoat.getJSONObject("textures").has("oak"),"independent stock hull");
        JSONObject authoredBoat=new JSONObject(ResourcePackStore.read(new File(selected,"entity/boat.entity.json")))
                .getJSONObject("minecraft:client_entity").getJSONObject("description");
        require(authoredBoat.getJSONObject("geometry").getString("default").equals("geometry.ysm.boat"),"actor definition keeps author hull");
    }
    /** 直接构造上个版本写出的目录，检查作者原件、索引及生成资源分别得到正确处理。 */
    static void upgradeOldInstallation(File dir) throws Exception {
        File files = new File(dir, "files");
        File oldIndex = new File(files, "ysm119/imported/source-test/current");
        write(oldIndex,"{\"family\":\"Family\",\"label\":\"Model.zip\",\"variantIds\":[\"Skin\"]}");
        File source = new File(oldIndex.getParent(), "Family/author-source/Model.zip");
        write(source,"作者原件中有自定义文字 ysm119:");
        LegacyStorageMigration.migrateImports(files);
        LegacyStorageMigration.migrateImports(files);
        File movedFamily=new File(files, "ysmModels/imported/source-test");
        require(ResourcePackStore.read(new File(movedFamily,"Family/author-source/Model.zip")).equals("作者原件中有自定义文字 ysm119:"),"retained author file");
        require(new JSONObject(ResourcePackStore.read(new File(movedFamily,"current"))).getString("family").equals("Family"),"relative import index");

        File root=new File(dir,"game"), legacy=new File(root,"resource_packs/ysm_player_119");
        write(new File(legacy,"manifest.json"),new JSONObject().put("header",new JSONObject().put("uuid",ResourcePackStore.packId)).toString());
        String oldProgram = "{\"pre_animation\":[\"v.ysm119_world_grips=q.has_any_family('ysm119:local_player');\"]}";
        write(new File(legacy,"entity/player.entity.json"),oldProgram);
        write(new File(legacy,"animations/ysm119_mount_motor.animation.json"),"{\"animation.ysm119.test\":\"ysm119gripl\"}");
        write(new File(legacy,".ysm119-world-grips"),"1 2");
        write(new File(legacy,"YSM-model-metadata.json"),"{\"description\":\"作者文字 ysm119:\"}");
        LegacyStorageMigration.migratePacks(root);
        File active=ResourcePackStore.active(root);
        LegacyStorageMigration.upgradeBindings(active);
        LegacyStorageMigration.migratePacks(root);
        LegacyStorageMigration.upgradeBindings(active);
        require(!legacy.exists() && new File(active,HandAttachmentPoints.markerFileName).isFile(),"moved pack and grip marker");
        require(ResourcePackStore.read(new File(active,"entity/player.entity.json")).equals(oldProgram.replace("ysm119","ysm")),"family and variable");
        require(ResourcePackStore.read(new File(active,"animations/ysm_mount_motor.animation.json")).contains("ysmgripl"),"migrated animation name and grip");
        require(ResourcePackStore.read(new File(active,"YSM-model-metadata.json")).contains("作者文字 ysm119:"),"unchanged author metadata");

        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream archived=new ZipOutputStream(bytes)){
            entry(archived,"entity/player.entity.json",oldProgram);
        }
        File extracted=new File(dir,"legacy-skin");
        ResourcePackStore.unpack(new ByteArrayInputStream(bytes.toByteArray()),extracted);
        require(ResourcePackStore.read(new File(extracted,"entity/player.entity.json")).contains("ysm:local_player"),"fallback for imported packs without author sources");
    }
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("ysm-flow-").toFile();
        try {prepare(dir);sources(new File(dir,"imported"));publisher(dir);upgradeOldInstallation(new File(dir,"upgrade"));}
        finally{DocumentFiles.remove(dir);}
        System.out.println("Batched action and form statements, source reimport, settings, failed publish, vanilla and restore passed");
    }
}
