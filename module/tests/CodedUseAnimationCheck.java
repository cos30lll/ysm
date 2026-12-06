package org.ysm.bedrock;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipFile;
import org.json.*;

/** Use coded_use_fixtures.py to make two independent source ZIPs from the official examples. */
public final class CodedUseAnimationCheck {
    static final String P="variable.ysm_use_program_";
    final Map<String,Double> values=new HashMap<>();
    final List<String> steps=new ArrayList<>();
    int cues;

    void line(String line,double clock,boolean pressed) {
        String[] parts=line.substring(0,line.length()-1).split(" = ",2);
        String name=parts[0],expr=parts[1];
        if(expr.contains("query.get_equipped_item_name")){
            check(expr.equals("query.is_using_item && !query.is_sleeping && ((query.get_equipped_item_name('main_hand') == 'bow'))"),expr);
            values.put(name,pressed?1d:0d);
            return;
        }
        double value=PreviewExpression.compile(expr,k->k.startsWith("variable.")?
                (t,e)->values.getOrDefault(k,0d):null).at(clock,clock);
        values.put(name,value);
        if(name.equals(P+"sound") && value==1)cues++;
    }
    void frame(double time,boolean pressed,int state,int clip,int count) {
        for(String step:steps)line(step,time,pressed);
        check(values.get(P+"state")==state && (state!=2 || values.get(P+"clip")==clip) && cues==count,values+" cues="+cues);
    }
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static JSONObject read(File pack,String path)throws Exception{return PreParallelAnimations.read(new File(pack,path));}
    static void verify(String[] args,int slot)throws Exception{
        boolean audio=slot==2;
        File zip=new File(args[slot]);
        List<File> fresh;
        try(InputStream stock=new FileInputStream(args[0])){fresh=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),zip,new File(args[3]));}
        File pack=fresh.get(0);
        JSONObject card=read(pack,"YSM-model-metadata.json"), desc=read(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity").getJSONObject("description");
        check(!card.optString("ysm_function_issues").contains("@player_ctrl_use.molang"),card.toString());
        CodedUseAnimationCheck run=new CodedUseAnimationCheck();
        JSONObject scripts=desc.getJSONObject("scripts");
        JSONArray init=scripts.getJSONArray("initialize"), pre=scripts.getJSONArray("pre_animation");
        for(int i=0;i<init.length();i++)if(init.getString(i).startsWith(P))run.line(init.getString(i),0,false);
        for(int i=0;i<pre.length();i++){
            String step=pre.getString(i);
            if(step.contains(P) && !step.startsWith("variable.ysm_hud_layer"))run.steps.add(step);
        }
        run.frame(0,false,5,0,0);
        run.frame(1,true,2,1,audio?1:0);
        run.frame(1,true,2,1,audio?1:0);
        run.frame(2,true,2,audio?1:2,audio?1:0);
        run.frame(3,true,audio?2:3,1,audio?1:0);
        run.frame(4,false,5,0,audio?1:0);
        run.frame(5,true,2,1,audio?2:0);
        JSONArray layers=card.getJSONArray("ysm_hud_layers");
        JSONObject clips=read(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
        for(int i=1;i<=(audio?1:2);i++){
            String id="animation.ysm.player.equipment_coded_use_"+i;
            check(layers.toString().contains(id) && clips.getJSONObject(id).getJSONObject("bones")
                    .getJSONObject("CopperLens").getJSONArray("position").getInt(0)==(i==1?7:-11),id);
        }
        if(audio){
            JSONArray cue=read(pack,CodedUseAnimation.audio).getJSONArray("events").getJSONArray(0);
            check(cue.getString(0).equals("pressed_unit") && cue.getInt(2)==3,cue.toString());
            try(ZipFile source=new ZipFile(zip);InputStream bytes=source.getInputStream(source.getEntry("sounds/chime_seven.ogg"))){
                check(Arrays.equals(bytes.readAllBytes(),Files.readAllBytes(new File(pack,"audio/"+cue.getString(1).substring(10)).toPath())),"sound bytes");
            }
        }
    }
    public static void main(String[] args)throws Exception {
        java.lang.reflect.Field path=Entry.class.getDeclaredField("modulePath");
        path.setAccessible(true);
        path.set(null,new File(System.getProperty("ysm.module","module/runtime/YsmModule-arm64.apk")).getAbsolutePath());
        verify(args,1);
        verify(args,2);
        System.out.println("PASS two independent use handlers, ordered clips, early returns, repeated passes, audio and optional prior skin migration");
    }
}
