package org.ysm.bedrock;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run against real Wedding archives previously generated on Android. */
public final class MotorRestageCheck {
    private static final String[] FILES={"entity/boat.entity.json","entity/horse_v3.entity.json"};
    private static final String GUARD="v.rpm=v.rpm??0;";

    private static JSONObject definition(File pack,String name)throws Exception {
        return new JSONObject(ResourcePackStore.read(new File(pack,name)));
    }

    private static JSONArray program(JSONObject entity)throws Exception {
        return entity.getJSONObject("minecraft:client_entity").getJSONObject("description")
                .getJSONObject("scripts").getJSONArray("pre_animation");
    }

    public static void main(String[] args)throws Exception {
        // The last archive comes from a fresh import using the current release.
        if(args.length<2)throw new IllegalArgumentException("Expected historical and fresh Wedding archives");
        for(int index=0;index<args.length;index++){
            File pack=Files.createTempDirectory("ysm-motor-restage-").toFile();
            try{
                try(FileInputStream stream=new FileInputStream(args[index])){ResourcePackStore.unpack(stream,pack);}
                JSONObject[] expected=new JSONObject[FILES.length];
                boolean fresh=index==args.length-1;
                for(int i=0;i<FILES.length;i++){
                    expected[i]=definition(pack,FILES[i]);
                    JSONArray original=program(expected[i]);
                    if(fresh!=GUARD.equals(original.getString(0)))
                        throw new AssertionError("Unexpected initial guard in "+args[index]+"/"+FILES[i]);
                    if(!fresh){
                        JSONArray next=new JSONArray().put(GUARD);
                        for(int j=0;j<original.length();j++)next.put(original.get(j));
                        expected[i].getJSONObject("minecraft:client_entity").getJSONObject("description")
                                .getJSONObject("scripts").put("pre_animation",next);
                    }
                }
                for(int pass=0;pass<2;pass++){
                    EntityBindings.restoreEntities(pack);
                    for(int i=0;i<FILES.length;i++)
                        if(!expected[i].toString().equals(definition(pack,FILES[i]).toString()))
                            throw new AssertionError("Unexpected change at "+args[index]+"/"+FILES[i]+" pass "+pass);
                }
                System.out.println((fresh?"Fresh":"Historical")+" archive "+args[index]+": boat and horse passed two restages");
            }finally{DocumentFiles.remove(pack);}
        }
    }
}
