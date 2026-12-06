package org.ysm.bedrock;

import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.zip.*;
import org.json.*;

/** Start with a neutral pack and then publish a previously unseen model in the same ART process. */
public final class TextureProviderCheck {
    private static void expect(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    private static void put(File file,byte[] data)throws Exception{
        Files.createDirectories(file.getParentFile().toPath());Files.write(file.toPath(),data);
    }
    private static String hash(byte[] bytes)throws Exception{
        StringBuilder name=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))name.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return name.toString();
    }
    private static void makeImportedVariant(File maid,File target,byte[] image)throws Exception{
        Files.createDirectories(target.getParentFile().toPath());
        try(ZipFile from=new ZipFile(maid);ZipOutputStream out=new ZipOutputStream(new FileOutputStream(target))){
            for(Enumeration<? extends ZipEntry> it=from.entries();it.hasMoreElements();){
                ZipEntry old=it.nextElement();
                out.putNextEntry(new ZipEntry(old.getName()));
                if(old.getName().matches("textures/entity/ysm/(horse|mule)\\.png"))out.write(image);
                else try(InputStream stream=from.getInputStream(old)){out.write(ModelSourceFiles.readBytes(stream));}
                out.closeEntry();
            }
        }
    }
    public static void main(String[] args)throws Exception{
        Field module=Entry.class.getDeclaredField("modulePath");module.setAccessible(true);module.set(null,args[0]);
        File root=Files.createTempDirectory("ysm-resident-").toFile();
        String maid="c9cf3a835c2abea847a937b0479243661b1df29b18a0d965e75aa692b2e65b1a";
        try{
            File global=new File(root,"minecraftpe/global_resource_packs.json");
            put(global,("[{\"pack_id\":\"first\"},{\"pack_id\":\""+ResidentTexturePack.packId+"\"},{\"pack_id\":\"second\"}]").getBytes(StandardCharsets.UTF_8));
            ResourcePackStore.bootstrap(root);
            JSONArray stack=new JSONArray(ResourcePackStore.read(global));
            for(int i=0;i<4;i++)expect(stack.getJSONObject(i).getString("pack_id")
                    .equals(Arrays.asList(ResourcePackStore.packId,ResidentTexturePack.packId,"first","second").get(i)),"global priority "+i);
            File resident=new File(root,"resource_packs/"+ResidentTexturePack.directoryName),index=new File(resident,"textures/textures_list.json");
            String name=ResidentTexturePack.entryPrefix+maid;
            expect(new File(resident,name+".png").isFile() && ResourcePackStore.read(index).contains(maid),"ART-encoded Taisho atlas preloaded before any model");
            String initial=ResourcePackStore.read(index);
            ResourcePackStore.select(root,"maid",()->new FileInputStream(args[1]),null,new PackViewSettings(true,true,true,true,false,100,null),null);
            File active=ResourcePackStore.active(root),mule=new File(active,"entity/mule_v3.entity.json");
            JSONObject desc=new JSONObject(ResourcePackStore.read(mule)).getJSONObject("minecraft:client_entity").getJSONObject("description");
            expect(desc.getJSONObject("textures").getString("ysm_mount").equals(name) && !new File(active,name+".png").exists(),"active references only resident's hashed atlas");
            expect(!ResidentTexturePack.takeRestartNotice(active),"bundled vehicle requires no restart notice");
            String revision=ResourcePackStore.read(new File(active,".ysm-revision"));
            ResourcePackStore.bootstrap(root);
            expect(ResourcePackStore.read(new File(active,".ysm-revision")).equals(revision) && mule.isFile(),"early registration retains current model");
            expect(!ResourcePackStore.read(new File(active,"textures/textures_list.json")).contains(maid) && initial.equals(ResourcePackStore.read(index)),"no new registration for previously warmed maid");
            File temp=new File(root,"custom-stage");
            byte[] extra=Files.readAllBytes(new File(resident,name+".png").toPath());
            // PNG readers allow trailing data; the changed bytes give this external resource a new identity.
            byte[] custom=Arrays.copyOf(extra,extra.length+1);
            String added=ResidentTexturePack.entryPrefix+hash(custom);
            File family=new File(root,"external-family"),variant=new File(family,"variant.mcpack");
            makeImportedVariant(new File(args[1]),variant,custom);
            ResidentTexturePack.rememberImported(family,resident);
            expect(new File(resident,added+".png").isFile() && ResourcePackStore.read(index).contains(hash(custom)),"newly imported equine image registered before first selection");
            ResourcePackStore.select(root,"external-disabled",()->new FileInputStream(variant),null,new PackViewSettings(true,true,false,true,false,100,null),null);
            expect(!ResidentTexturePack.takeRestartNotice(active),"disabled vehicle does not consume notice");
            ResourcePackStore.select(root,"external",()->new FileInputStream(variant),null,new PackViewSettings(true,true,true,true,false,100,null),null);
            expect(ResidentTexturePack.takeRestartNotice(active) && !ResidentTexturePack.takeRestartNotice(active),"first use of new texture gives exactly one notice");
            ResidentTexturePack.rememberImported(family,resident);
            expect(!ResidentTexturePack.takeRestartNotice(active),"same external image reimport gives no further notice");
            File upgrade=new File(root,"old-install"),before=ResourcePackStore.active(upgrade);
            try(InputStream in=new FileInputStream(variant)){ResourcePackStore.unpack(in,before);}
            JSONObject manifest=new JSONObject(ResourcePackStore.read(new File(before,"manifest.json")));
            manifest.getJSONObject("header").put("uuid",ResourcePackStore.packId);
            put(new File(before,"manifest.json"),manifest.toString().getBytes(StandardCharsets.UTF_8));
            String oldEntity=ResourcePackStore.read(new File(before,"entity/mule_v3.entity.json"));
            ResourcePackStore.bootstrap(upgrade);
            File previousLibrary=new File(upgrade,"resource_packs/"+ResidentTexturePack.directoryName);
            expect(new File(previousLibrary,added+".png").isFile() && oldEntity.equals(ResourcePackStore.read(new File(before,"entity/mule_v3.entity.json"))),"old custom model warms its image on upgrade without overwriting actor");
            put(new File(temp,added+".png"),custom);
            put(new File(temp,"textures/textures_list.json"),new JSONArray().put(added).put("textures/other").toString().getBytes(StandardCharsets.UTF_8));
            ResidentTexturePack.adopt(temp,resident);
            expect(new File(resident,added+".png").isFile() && !new File(temp,added+".png").exists() &&
                    ResourcePackStore.read(index).contains(hash(custom)) && ResourcePackStore.read(new File(temp,"textures/textures_list.json")).contains("other"),"new external image published and unrelated entry retained");
            ResourcePackStore.select(root,"boot-again",null,null,new PackViewSettings(true,true,true,true,false,100,null),null);
            expect(new File(resident,added+".png").isFile(),"external remains resident on deselect");
            File foreign=Files.createTempDirectory(root.toPath(),"foreign-").toFile();
            File sentinel=new File(foreign,"resource_packs/"+ResidentTexturePack.directoryName+"/keep");
            put(sentinel,custom);
            try{ResourcePackStore.select(foreign,"neutral",null,null,new PackViewSettings(true,true,true,true,false,100,null),null);throw new AssertionError("overwrote foreign directory");}
            catch(IOException expected){expect(sentinel.isFile(),"foreign content protected");}
            System.out.println("Resident checks passed. Preloaded "+initial+" before selecting the maid; early startup, old selection, pre-registration, first-use notice, disabled vehicles, extra source, ownership and priority passed.");
        }finally{DocumentFiles.remove(root);}
    }
}
