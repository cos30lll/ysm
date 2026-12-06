package org.ysm.bedrock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Compare the three Wedding gesture states, authored stage times and named Ogg files. */
public final class SwingControllerPackCheck {
    private static JSONObject json(File pack,String name)throws Exception{
        return new JSONObject(new String(Files.readAllBytes(new File(pack,name).toPath()),StandardCharsets.UTF_8));
    }
    private static void check(boolean good,String label){if(!good)throw new AssertionError(label);}
    private static byte[] sourceAudio(ZipFile zip,String name)throws Exception{
        Enumeration<? extends ZipEntry> entries=zip.entries();
        while(entries.hasMoreElements()){
            ZipEntry e=entries.nextElement();
            if(e.getName().endsWith("sounds/"+name+".ogg")){
                try(InputStream in=zip.getInputStream(e);ByteArrayOutputStream result=new ByteArrayOutputStream()){
                    byte[] bytes=new byte[4096];for(int n;(n=in.read(bytes))!=-1;)result.write(bytes,0,n);return result.toByteArray();
                }
            }
        }
        throw new AssertionError(name);
    }

    public static void main(String[] args)throws Exception{
        File pack;
        try(InputStream stock=new FileInputStream(args[0])) {
            pack=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),new File(args[1]),new File(args[2])).get(0);
        }
        JSONObject meta=json(pack,"YSM-model-metadata.json");
        String issues=meta.getJSONArray("ysm_function_issues").toString();
        check(!issues.contains("@player_ctrl_swing.molang") && issues.contains("@player_ctrl_use.molang"),issues);
        JSONObject desc=json(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject states=json(pack,AuthorControllers.path).getJSONObject("animation_controllers")
                .getJSONObject("controller.animation.ysm_coded_swing").getJSONObject("states");
        JSONObject aliases=desc.getJSONObject("animations"), clips=json(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
        check(aliases.has("ysm_equipment_swing_fishing_rod") && !aliases.has("ysm_equipment_swing_sword")
                && aliases.has("ysm_swing_hand") && aliases.has("ysm_coded_main"),"weapon and non-weapon fallbacks");
        String[] sounds={"swingswordtwo","swingswordspin","swingsword"};
        double[] events={.3333,.375,.3333};
        int[] next={3,1,2};
        JSONObject audio=json(pack,"audio/tracks.json");
        try(ZipFile wedding=new ZipFile(args[1])){
            for(int i=0;i<3;i++){
                String alias="ysm_coded_swing_clip_"+(i+1),clipId=aliases.getString(alias);
                JSONObject state=states.getJSONObject("swing_"+(i+1)),clip=clips.getJSONObject(clipId);
                check(state.getJSONArray("animations").getString(0).equals(alias)&&
                        Math.abs(state.getDouble("blend_transition")-.05)<.000001,"blend and active clip "+i);
                check(state.getJSONArray("transitions").length()==3 && state.toString().contains("query.all_animations_finished"),"reload and direct switches");
                String script=clip.getString("anim_time_update");
                check(!clip.has("timeline") && script.contains("query.anim_time < "+events[i]) &&
                        script.contains("? "+next[i]+" : variable.attackstage;") &&
                        script.contains("query.anim_time < 0.4583") && script.contains("? 0 : variable.attackstage;"),script);
                String track=script.substring("variable.ysm_audio_track = ".length(),script.indexOf(';'));
                JSONObject data=audio.getJSONObject(track);
                JSONArray cue=data.getJSONArray("cues").getJSONArray(0);
                check(cue.getDouble(0)==0 && cue.getString(2).equals(sounds[i]),"named cue");
                String digest=cue.getString(1).substring("ysm.audio.".length());
                byte[] published=Files.readAllBytes(new File(pack,"audio/"+digest).toPath());
                check(Arrays.equals(published,sourceAudio(wedding,sounds[i])),"original sound "+digest);
            }
        }
        JSONArray pre=desc.getJSONObject("scripts").getJSONArray("pre_animation");
        for (int stage : new int[]{0,1,2,3,4})for (int held=0;held<=1;held++){
            Map<String,Double> vars=new HashMap<>();
            vars.put("variable.attackstage",(double)stage);
            vars.put("variable.ysm_sword_swinging",(double)held);
            for(int i=0;i<pre.length();i++){
                String line=pre.getString(i),key="variable.ysm_swing_choice";
                if(line.startsWith(key+" = "))
                    vars.put(key,PreviewExpression.compile(line.substring(key.length()+3,line.length()-1),name->
                            vars.containsKey(name)?(t,e)->vars.get(name):null).at(0,0));
            }
            check(vars.get("variable.ysm_swing_choice")== (held==0?0:stage==2?1:stage==3?2:3),"stages at "+stage+"/"+held);
        }
        System.out.println("PASS official Wedding vanilla sword controller: three 50ms transitions, six timeline assignments, ten sword/stage combinations, matching Ogg contents, three noninterrupting named cues and ordinary item fallbacks");
    }
}
