package org.ysm.bedrock;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.os.Looper;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Standalone app_process test; reads APK assets and confines all writes to its test directory. */
public final class ModelArtworkCheck {
    static final class AssetsActivity extends Activity {
        final File root; final AssetManager assets;
        AssetsActivity(File root,String gameApk)throws Exception{
            this.root=root;
            assets=AssetManager.class.getDeclaredConstructor().newInstance();
            Object cookie=AssetManager.class.getMethod("addAssetPath",String.class).invoke(assets,gameApk);
            if(((Integer)cookie)==0)throw new IOException("Target APK assets unavailable");
        }
        @Override public Context getApplicationContext(){return this;}
        @Override public File getCacheDir(){return root;}
        @Override public File getCodeCacheDir(){return root;}
        @Override public AssetManager getAssets(){return assets;}
        @Override public ApplicationInfo getApplicationInfo(){
            ApplicationInfo info=new ApplicationInfo();info.nativeLibraryDir=root.getPath();return info;
        }
    }
    static JSONObject read(ZipFile zip,String entry)throws Exception{
        try(InputStream in=zip.getInputStream(zip.getEntry(entry))){
            return new JSONObject(new String(ModelSourceFiles.readBytes(in),StandardCharsets.UTF_8));
        }
    }
    static void checkStockHull(AssetsActivity game,File output,JSONObject result)throws Exception{
        File stage=Files.createTempDirectory(game.getCacheDir().toPath(),"hull-").toFile();
        try{
            try(InputStream in=new FileInputStream(output)){ResourcePackStore.unpack(in,stage);}
            JSONObject animations=new JSONObject(ResourcePackStore.read(new File(stage,"animations/ysm_player.animation.json"))).getJSONObject("animations");
            JSONObject transform=animations.optJSONObject("animation.ysm.player.extra_5142012");
            if(transform!=null && transform.optString("timeline").contains("variable.ysm_body_commit_a") && animations.has("animation.ysm.arrow.parallel1")){
                ActorFormState.prepare(stage);
                ActorFormState.prepare(stage);
                String prefix="ysm:body_"+ResourcePackStore.read(new File(stage,".ysm-body-form"))+"_";
                JSONObject shape=new JSONObject(ResourcePackStore.read(new File(stage,"animations/ysm_player.animation.json")))
                        .getJSONObject("animations").getJSONObject("animation.ysm.player.extra_5142012").getJSONObject("timeline");
                if(!shape.getString("1.2083").contains(prefix+"a1'")||!shape.getString("1.25").contains(prefix+"b1'"))
                    throw new AssertionError("Author body form keyframes");
                String arrow=ResourcePackStore.read(new File(stage,"entity/arrow.entity.json"));
                if(arrow.indexOf(prefix+"arrow'")<0 || arrow.indexOf(prefix+"arrow'")!=arrow.lastIndexOf(prefix+"arrow'"))
                    throw new AssertionError("Arrow owner form route");
            }
            EntityBindings.prepareBoat(stage);
            for(String kind:Arrays.asList("boat","chest_boat")) {
                File actor=new File(stage,"entity/"+kind+".entity.json");
                if(!actor.isFile())continue;
                File fallback=new File(stage,"entity/ysm_stock_"+kind+".entity.json");
                JSONObject stock=new JSONObject(ResourcePackStore.read(fallback))
                        .getJSONObject("minecraft:client_entity").getJSONObject("description");
                JSONObject textures=stock.getJSONObject("textures"), host=new JSONObject();
                List<String> layers=kind.equals("boat")?Arrays.asList("vanilla","vanilla_1.19.0"):Collections.singletonList("vanilla_1.19.0");
                for(String layer:layers){
                    try(InputStream in=game.getAssets().open("resource_packs/"+layer+"/entity/"+kind+".entity.json")){
                        JSONObject original=new JSONObject(new String(ModelSourceFiles.readBytes(in),StandardCharsets.UTF_8))
                                .getJSONObject("minecraft:client_entity").getJSONObject("description").getJSONObject("textures");
                        for(Iterator<String> it=original.keys();it.hasNext();){String key=it.next();host.put(key,original.get(key));}
                    }
                }
                if(!stock.getString("identifier").equals("ysm:stock_"+kind) || !stock.getJSONObject("geometry").getString("default").equals("geometry."+kind)
                        || textures.length()!=host.length())throw new AssertionError("Stock hull contract: "+kind);
                for(Iterator<String> it=host.keys();it.hasNext();){String k=it.next();if(!textures.getString(k).equals(host.getString(k)))throw new AssertionError(k);}
                JSONObject canonical=new JSONObject(ResourcePackStore.read(actor)).getJSONObject("minecraft:client_entity").getJSONObject("description");
                JSONObject meshes=canonical.getJSONObject("geometry");
                if(!meshes.getString("default").equals("geometry.ysm."+kind) || !meshes.getString("default").equals(meshes.getString("ysm_projectile")))
                    throw new AssertionError("Canonical hull must match authored skeleton: "+kind);
                result.put(kind.equals("boat")?"stockBoatTextureSlots":"stockChestBoatTextureSlots",textures.length());
            }
        }finally{DocumentFiles.remove(stage);}
    }
    public static void main(String[] args)throws Exception{
        Looper.prepareMainLooper();
        File root=new File(args[0]), scratch=new File(root,"art");
        Files.createDirectories(scratch.toPath());
        AssetsActivity game=new AssetsActivity(scratch,args[1]);
        Field module=Entry.class.getDeclaredField("modulePath");module.setAccessible(true);module.set(null,args[2]);
        try(ZipFile apk=new ZipFile(args[2])){
            JSONArray variants;
            try(InputStream list=apk.getInputStream(apk.getEntry("assets/runtime/catalog.json"))){
                variants=new JSONArray(new String(ModelSourceFiles.readBytes(list),StandardCharsets.UTF_8));
            }
            Map<String,String> authors=new LinkedHashMap<>();
            for(String first:Arrays.asList("wine_fox/16_tactics","wine_fox/18_wedding"))authors.put(first,null);
            for(int i=0;i<variants.length();i++){
                JSONObject row=variants.getJSONObject(i);authors.put(row.getString("family"),row.getString("author"));
            }
            JSONArray report=new JSONArray();int errors=0;
            for(Map.Entry<String,String> source:authors.entrySet()){
                String key=source.getKey();JSONObject row=new JSONObject().put("source",key);report.put(row);
                try{
                    File zip=new File(root,"source.zip");
                    try(InputStream in=apk.getInputStream(apk.getEntry(source.getValue()))){
                        Files.copy(in,zip.toPath(),StandardCopyOption.REPLACE_EXISTING);
                    }
                    File folder=GameModelImporter.convert(game,zip,new File(root,"outputs/"+key));
                    JSONArray packs=new JSONArray();row.put("packs",packs);
                    for(File card:folder.listFiles((dir,n)->n.endsWith(".json"))){
                        JSONObject detail=new JSONObject(ResourcePackStore.read(card));
                        File output=new File(folder,detail.getString("file"));
                        try(ZipFile pack=new ZipFile(output)){
                            JSONObject desc=read(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity").getJSONObject("description");
                            JSONObject clips=read(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
                            JSONObject result=new JSONObject().put("texture",detail.getString("texture")).put("file",output.getPath())
                                    .put("revision",detail.getString("revision")).put("animations",clips.length())
                                    .put("local",desc.getJSONObject("scripts").getJSONArray("pre_animation").toString().contains("query.is_local_player"));
                            if(pack.getEntry("entity/boat.entity.json")!=null || pack.getEntry("entity/chest_boat.entity.json")!=null)checkStockHull(game,output,result);
                            if(key.equals("default")) {
                                if(!result.has("stockChestBoatTextureSlots"))throw new AssertionError("Default storage boat omitted");
                                JSONObject names=desc.getJSONObject("animations");
                                String program=desc.getJSONObject("scripts").getJSONArray("pre_animation").toString();
                                for(String hand:Arrays.asList("mainhand","offhand")){
                                    String alias="ysm_equipment_use_"+hand+"_spyglass";
                                    if(!clips.has(names.getString(alias)))throw new AssertionError(alias);
                                    String slot=hand.equals("mainhand")?"main_hand":"off_hand";
                                    if(!program.contains("query.item_is_charged('"+slot+"')"))throw new AssertionError(slot);
                                }
                                if(!program.contains("variable.is_holding_spyglass") || !program.contains("((query.blocking) && !query.is_sleeping"))
                                    throw new AssertionError("Target spyglass and shield predicates");
                            }
                            if(key.equals("wine_fox/01_taisho_maid")) {
                                JSONObject passes=read(pack,"render_controllers/ysm_player.render_controllers.json").getJSONObject("render_controllers");
                                for(String kind:Arrays.asList("horse","mule"))for(String suffix:Arrays.asList("",".glow")){
                                    JSONObject pass=passes.getJSONObject("controller.render.ysm."+kind+suffix);
                                    JSONArray tex=pass.getJSONArray("textures");
                                    if(!tex.getString(0).equals("Texture.ysm_mount") || !tex.getString(1).equals("Texture.markings_none") ||
                                            !tex.getString(2).equals("Texture.armor_none") ||
                                            !pass.getJSONArray("materials").getJSONObject(0).getString("*").equals("Material.default"))
                                        throw new AssertionError(kind+suffix);
                                }
                            }
                            if(key.endsWith("/16_tactics")){
                                JSONObject mask=clips.getJSONObject("animation.ysm.player.pre_parallel1").getJSONObject("bones").getJSONObject("Mask");
                                result.put("mask",mask.get("scale"));
                                JSONObject marker=clips.getJSONObject("animation.ysm.player.parallel0").getJSONObject("bones").getJSONObject("dingwei");
                                result.put("floorMarker",marker.get("scale"));
                                for(JSONArray scale:Arrays.asList(mask.getJSONArray("scale"),marker.getJSONArray("scale")))
                                    for(int axis=0;axis<3;axis++)if(scale.getDouble(axis)!=0)throw new AssertionError("Tactics hidden bone");
                            }
                            packs.put(result);
                        }
                    }
                    System.out.println("ART_OK "+key+" "+packs.length());
                }catch(Throwable failure){row.put("error",failure.toString());System.out.println("ART_FAILED "+key);failure.printStackTrace();errors++;}
                Files.write(new File(root,"report.json").toPath(),report.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            System.out.println("ART_DONE "+authors.size()+" errors="+errors);
            System.exit(errors==0?0:1);
        }
    }
}
