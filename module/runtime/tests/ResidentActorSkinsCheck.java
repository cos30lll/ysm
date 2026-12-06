package org.ysm.bedrock;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Restage the 44 exported Android packs against the new persistent actor texture provider. */
public final class ResidentActorSkinsCheck {
    private static boolean listed(File pack,String name)throws Exception{
        JSONArray list=new JSONArray(ResourcePackStore.read(new File(pack,"textures/textures_list.json")));
        for(int i=0;i<list.length();i++)if(name.equals(list.getString(i)))return true;
        return false;
    }

    static final class Actor {
        final File definition, original;
        final String alias, name;
        final JSONObject expected;

        Actor(File pack,EntityModels.Kind kind) throws Exception {
            definition=new File(pack,kind.equine()?"entity/"+kind.host+"_v3.entity.json":kind.path());
            original=new File(pack,kind.skin()+".png");
            alias=kind.equine()?"ysm_mount":kind==EntityModels.Kind.CART?"ysm_cart":"ysm_projectile";
            StringBuilder hex=new StringBuilder();
            for(byte b:AuthorControllerCache.digest(original))hex.append(String.format(Locale.ROOT,"%02x",b&255));
            name=ResidentTexturePack.entryPrefix+hex;
            expected=new JSONObject(ResourcePackStore.read(definition));
            expected.getJSONObject("minecraft:client_entity").getJSONObject("description").getJSONObject("textures").put(alias,name);
        }

        void check(File pack,File resident)throws Exception{
            if(!expected.toString().equals(new JSONObject(ResourcePackStore.read(definition)).toString()))
                throw new AssertionError("Changed original controller, material or texture in "+definition);
            if(new File(pack,name+".png").exists() || !java.util.Arrays.equals(AuthorControllerCache.digest(original),
                    AuthorControllerCache.digest(new File(resident,name+".png"))))
                throw new AssertionError("Active pack does not resolve to the exact author pixels: "+name);
            if(!listed(resident,name) || listed(pack,name) || !listed(pack,"textures/entity/ysm/player"))
                throw new AssertionError("Texture list ownership: "+definition);
        }
    }

    public static void main(String[] args)throws Exception{
        File work=Files.createTempDirectory("ysm-actor-skins-").toFile();
        File resident=new File(work,"resident");
        // 空 APK 参数可在桌面 JVM 核对导入结果，第三个参数仍能指定含运输船的材质数。
        boolean verifyBundledTextures = args.length > 1 && !args[1].isEmpty();
        int packs=0;
        Map<EntityModels.Kind,Integer> counts=new EnumMap<>(EntityModels.Kind.class);
        try(Stream<Path> paths=Files.walk(new File(args[0]).toPath())){
            if(verifyBundledTextures){
                java.lang.reflect.Field module=Entry.class.getDeclaredField("modulePath");
                module.setAccessible(true);module.set(null,args[1]);
                Files.createDirectories(new File(work,".ysm-runtime").toPath());
                Files.createDirectories(new File(work,"resource_packs").toPath());
                resident=ResidentTexturePack.ensure(work);
            }
            Iterator<Path> items=paths.filter(p->p.toString().endsWith(".mcpack")).iterator();
            while(items.hasNext()){
                File source=items.next().toFile(),pack=new File(work,"pack");
                try(FileInputStream input=new FileInputStream(source)){ResourcePackStore.unpack(input,pack);}
                Map<EntityModels.Kind,Actor> actors=new HashMap<>();
                for(EntityModels.Kind kind:EntityModels.Kind.values()){
                    if(!new File(pack,kind.skin()+".png").isFile())continue;
                    Actor actor=new Actor(pack,kind);
                    actors.put(kind,actor);
                    if(verifyBundledTextures && (!new File(resident,actor.name+".png").isFile() || !listed(resident,actor.name)))
                        throw new AssertionError("Not registered at cold startup: "+actor.name);
                    counts.put(kind,counts.getOrDefault(kind,0)+1);
                }
                ActorTextureBindings.prepare(pack);
                ActorTextureBindings.prepare(pack);
                ResidentTexturePack.adopt(pack,resident);
                for(Actor actor:actors.values())actor.check(pack,resident);
                packs++;
                DocumentFiles.remove(pack);
            }
            int expectedChest=args.length>2?Integer.parseInt(args[2]):0;
            if(packs!=44 || counts.size()!=(expectedChest==0?8:9) || counts.get(EntityModels.Kind.CART)!=7
                    || counts.getOrDefault(EntityModels.Kind.CHEST_BOAT,0)!=expectedChest)
                throw new AssertionError("Incomplete pack set "+packs+" "+counts);
            System.out.println("Packs="+packs+" actor definitions="+counts);
        }finally{DocumentFiles.remove(work);}
    }
}
