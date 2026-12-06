package org.ysm.bedrock;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.stream.Stream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run against the forty-four Android imports from before the slider migration. */
public final class RangeDefaultsCheck {
    private static final int SIZE=ActionBindings.code("variable.player_size");
    private static final String CARD="YSM-model-metadata.json",PLAYER="entity/player.entity.json",
            CLIPS="animations/ysm_player.animation.json";

    private static float bound(Path player)throws Exception {
        JSONArray pre=new JSONObject(Files.readString(player)).getJSONObject("minecraft:client_entity")
                .getJSONObject("description").getJSONObject("scripts").getJSONArray("pre_animation");
        for(int i=1;i<pre.length();i++)
            if(pre.getString(i-1).equals("variable.ysm_act_form_key = "+SIZE+";")) {
                String value=pre.getString(i);
                return Float.parseFloat(value.substring(value.indexOf('=')+1,value.indexOf(';')).trim());
            }
        throw new AssertionError("Missing player size binding");
    }

    private static void check(Path pack,boolean momo)throws Exception {
        Path stage=Files.createTempDirectory("ysm-range-");
        try(ZipFile archive=new ZipFile(pack.toFile())) {
            for(String name:Arrays.asList(CARD,PLAYER,CLIPS)) {
                ZipEntry entry=archive.getEntry(name);
                Path output=stage.resolve(name);
                Files.createDirectories(output.getParent());
                try(InputStream bytes=archive.getInputStream(entry)){Files.copy(bytes,output);}
            }
            Path card=stage.resolve(CARD),player=stage.resolve(PLAYER);
            byte[] beforeCard=Files.readAllBytes(card),beforePlayer=Files.readAllBytes(player);
            ModelActions.restoreRangeDefaults(stage.toFile());
            if(!momo) {
                if(!Arrays.equals(beforeCard,Files.readAllBytes(card)) || !Arrays.equals(beforePlayer,Files.readAllBytes(player)))
                    throw new AssertionError("Unexpected changes: "+pack);
                return;
            }
            JSONObject actions=new JSONObject(Files.readString(card)).getJSONObject("ysm_actions");
            if(actions.getDouble("default_"+SIZE)!=1 || bound(player)!=1)throw new AssertionError("Default");
            byte[] onceCard=Files.readAllBytes(card),oncePlayer=Files.readAllBytes(player);
            ModelActions.restoreRangeDefaults(stage.toFile());
            if(!Arrays.equals(onceCard,Files.readAllBytes(card)) || !Arrays.equals(oncePlayer,Files.readAllBytes(player)))
                throw new AssertionError("Repeated migration");
            for(float saved:new float[]{0,6,.2f,1,2.4f,5}) {
                float expected=saved>=.2f && saved<=5?saved:1;
                ModelActions.apply(stage.toFile(),new ModelActions.Selection(Collections.singletonMap(SIZE,saved)));
                if(bound(player)!=expected || RouletteForms.savedValue(actions,SIZE,saved)!=expected)
                    throw new AssertionError("Saved player size "+saved);
            }
            JSONObject edit=new JSONObject().put("min",.2).put("max",5).put("type","range").put("value","v.player_size");
            JSONObject radio=new JSONObject().put("type","radio").put("labels",new JSONObject().put("hide","v.player_size=0;"));
            JSONArray forms=new JSONArray().put(edit).put(radio);
            JSONObject multi=new JSONObject().put("default_"+SIZE,1).put("extra_animation_buttons",
                    new JSONArray().put(new JSONObject().put("config_forms",forms)));
            if(RouletteForms.savedValue(multi,SIZE,0)!=0)throw new AssertionError("Author radio assignment");
        } finally {
            for(String name:Arrays.asList(PLAYER,CARD,CLIPS,"animations","entity"))Files.deleteIfExists(stage.resolve(name));
            Files.delete(stage);
        }
    }

    public static void main(String[] args)throws Exception {
        int packs=0,momo=0;
        try(Stream<Path> paths=Files.walk(new File(args[0]).toPath())) {
            for(java.util.Iterator<Path> it=paths.filter(p->p.toString().endsWith(".mcpack")).iterator();it.hasNext();) {
                Path pack=it.next();boolean isMomo=pack.toString().replace(File.separatorChar,'/').contains("/14_momo/");
                check(pack,isMomo);packs++;if(isMomo)momo++;
            }
        }
        if(packs!=44 || momo!=2)throw new AssertionError("Incomplete catalog");
        System.out.println("Checked 44 cached appearances, both Momo defaults, persisted slider bounds, radio overrides and repeat migrations.");
    }
}
