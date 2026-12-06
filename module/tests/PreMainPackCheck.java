package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

/** Import the original Kluonoa author archive and evaluate the generated frame expressions. */
public final class PreMainPackCheck {
    private final Map<String,Double> vars=new HashMap<>();
    private final List<String> keys=new ArrayList<>();
    private final List<PreviewExpression.Value> values=new ArrayList<>();
    private final String car="variable.ysm_form_"+ActionBindings.code("variable.roaming.car");
    private final JSONObject names;
    private final int id;
    private static final String CHOICE="variable.ysm_pre_main_choice";

    private PreMainPackCheck(File pack) throws Exception {
        JSONObject meta=json(pack,"YSM-model-metadata.json");
        id=meta.getInt("ysm_pre_main_controller");
        names=meta.getJSONObject("ysm_controllers").getJSONObject(Integer.toString(id)).getJSONObject("states");
        String diagnostics=meta.getJSONArray("ysm_function_issues").toString();
        check(!diagnostics.contains("@player_ctrl_pre_main.molang") && diagnostics.contains("car_stuff@player_ctrl_parallel_6"),diagnostics);
        JSONObject scripts=json(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity")
                .getJSONObject("description").getJSONObject("scripts");
        JSONArray animate=scripts.getJSONArray("animate");
        check(animate.getJSONObject(0).has("root") && animate.getJSONObject(5).has("ysm_coded_pre_main")
                && animate.toString().contains("variable.ysm_pose =="),"pre_main/main layer order");
        JSONObject controllers=json(pack,AuthorControllers.path).getJSONObject("animation_controllers");
        JSONArray layers=controllers.getJSONObject("controller.animation.ysm_coded_pre_main")
                .getJSONObject("states").getJSONObject("default").getJSONArray("animations");
        JSONObject clips=json(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
        JSONArray refs=meta.getJSONArray("ysm_pre_main_clips");
        check(layers.length()==22 && names.length()==23 && refs.length()==22,names.toString());
        for (int i=0;i<layers.length();i++) {
            JSONObject state=controllers.getJSONObject("controller.animation."+layers.getString(i)).getJSONObject("states");
            check(state.getJSONObject("playing").getJSONArray("animations").getJSONObject(0)
                    .getString("ysm_pre_main_clip_"+(i+1)).equals("variable.ysm_pre_main_weight_"+(i+1)),"weight "+i);
            check(clips.getJSONObject(refs.getString(i)).getJSONObject("bones").length()>0,"clip "+i);
        }
        JSONArray pre=scripts.getJSONArray("pre_animation");
        formBoundaries(pre);
        check(pre.length()<128 && pre.getString(0).contains("variable.ysm_is_local = 0.0;") &&
                pre.getString(0).contains("variable.ysm_function_sample = 4;"),"first-frame function samples");
        String init=scripts.getJSONArray("initialize").toString();
        check(init.contains(CHOICE+" = 0;") && init.contains("variable.show_car = 0;")
                && init.contains("variable.ysm_ctrl_pose = 0;"),"first-frame controller defaults");
        for(String name:new String[]{"ysm_equip_event_0_time","ysm_equip_event_0_active","swing_sword",
                "ysm_hud_layer_0","ysm_hud_layer_26","ysm_spring_16277547"})
            check(init.contains("variable."+name+" = 0;"),"missing frame history "+name);
        boolean food=false;
        for (int i=0;i<pre.length();i++) for(String raw:pre.getString(i).split(";")) {
            String line=raw.trim()+";";
            if (line.equals("variable.ysm_food_level = -1;")) {food=true;continue;}
            if (!(line.startsWith("variable.show_car = ") || line.startsWith("variable.anim_ctrl = ")
                    || line.startsWith("variable.ysm_pre_main_") || line.startsWith("variable.ysm_controller_state = "))) continue;
            String[] statement=line.substring(0,line.length()-1).split(" = ",2);
            keys.add(statement[0]);
            values.add(PreviewExpression.compile(statement[1],name ->
                    name.startsWith("variable.") || name.equals("query.is_in_ui") ? (t,e)->vars.getOrDefault(name,0d) : null));
        }
        check(food,"food is not acquired");
    }

    static void formBoundaries(JSONArray frame) throws Exception {
        int keys=0,values=0,car=-1;
        for(int i=0;i<frame.length();i++) {
            String line=frame.getString(i);
            if(line.contains("variable.ysm_act_form_key = ")) {
                check(line.matches("(?s).*variable\\.ysm_act_form_key = [0-9]+;"),"form key was merged with a read: "+line);
                if(line.endsWith("variable.ysm_act_form_key = 5718871;"))car=i;
                keys++;
            }
            if(line.contains("variable.ysm_act_form_value = ")) {
                check(line.matches("variable\\.ysm_act_form_value = [-+0-9.]+;"),"form callback and mirror share one expression: "+line);
                values++;
            }
        }
        check(keys==10 && values==10 && car>=0 && frame.getString(car+2).startsWith(
                "variable.ysm_form_5718871 = variable.ysm_act_form_value;"),"car mirror read after callback");
    }

    private void frame(String pose,double hunger,boolean inventory,boolean vehicle,boolean extra,double time,String expected) throws Exception {
        int index=0;
        while (!PlayerClipBindings.poses[index][0].equals(pose)) index++;
        vars.put("variable.ysm_ctrl_pose",(double)(index+1));
        vars.put("variable.ysm_food_level",hunger);
        vars.put("query.is_in_ui",inventory?1d:0d);
        vars.put(car,vehicle?1d:0d);
        vars.put("variable.ysm_act_id",extra?1d:0d);
        for (int i=0;i<keys.size();i++) vars.put(keys.get(i),values.get(i).at(0,time));
        int choice=vars.get(CHOICE).intValue();
        String actual=names.getString(Integer.toString(choice+1));
        check(expected.equals(actual),pose+" food="+hunger+" "+expected+" / "+actual);
        check(vars.get("variable.anim_ctrl")== (choice==0?0:1),"anim_ctrl "+expected);
        check(vars.get("variable.ysm_controller_state")==id*4096+1+choice,"debug state");
    }

    private void weight(int i,double expected) {
        double actual=vars.get("variable.ysm_pre_main_weight_"+i);
        check(Math.abs(actual-expected)<0.0001,"weight "+i+" "+expected+" / "+actual);
    }

    private static void fallthrough(File cache) throws Exception {
        File folder=Files.createTempDirectory(cache.toPath(),"ordered-").toFile();
        String path="same@player_ctrl_pre_main.molang";
        String leaf="ctrl.set_animation('a'); ctrl.set_beginning_transition_length(0); return ctrl.state_continue;";
        String body="v.anim_ctrl=1; 1 ? {"+leaf+"}; 1 ? {"+leaf.replace("'a'","'b'")+"}; v.anim_ctrl=0; "
                +"ctrl.set_beginning_transition_length(0); return ctrl.state_bypass;";
        Files.write(new File(folder,path).toPath(),body.getBytes(StandardCharsets.UTF_8));
        JSONObject meta=new JSONObject().put("ysm_function_issues",new JSONArray().put(path));
        JSONObject model=new JSONObject().put("metadata",meta);
        JSONObject desc=new JSONObject().put("animations",new JSONObject()).put("scripts",new JSONObject()
                .put("pre_animation",new JSONArray()).put("animate",new JSONArray().put("root")));
        JSONObject clip=new JSONObject().put("bones",new JSONObject()), clips=new JSONObject();
        JSONObject source=new JSONObject().put("a",clip).put("b",clip);
        Map<String,byte[]> files=new HashMap<>();
        try (Directory root=new Directory(folder.toPath())) {
            CodedPreMainAnimation.bind(root,model,desc,clips,source,files);
            JSONArray pre=desc.getJSONObject("scripts").getJSONArray("pre_animation");
            double selected=0;
            for(int i=0;i<pre.length();i++) {
                String line=pre.getString(i);
                if (!line.startsWith(CHOICE+" = ")) continue;
                final double prior=selected;
                selected=PreviewExpression.compile(line.substring(CHOICE.length()+3,line.length()-1),
                        key->key.equals(CHOICE)?(t,e)->prior:null).at(0,0);
            }
            check(selected==1 && meta.has("ysm_pre_main_controller"),"overlapping predicates "+selected);
            String before=desc.toString(), priorClips=clips.toString();
            byte[] bytes=files.get(AuthorControllers.path);
            for (String bad:new String[]{body.replace("'b'","'missing'"),body.replace("v.anim_ctrl=0;","ysm.chat('unsupported');")}) {
                Files.write(new File(folder,path).toPath(),bad.getBytes(StandardCharsets.UTF_8));
                meta.put("ysm_function_issues",new JSONArray().put(path));
                CodedPreMainAnimation.bind(root,model,desc,clips,source,files);
                check(meta.getJSONArray("ysm_function_issues").getString(0).contains(" · ")
                        && before.equals(desc.toString()) && priorClips.equals(clips.toString())
                        && Arrays.equals(bytes,files.get(AuthorControllers.path)),"partial publication");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        File cache=new File(args[2]),pack;
        try (InputStream stock=new FileInputStream(args[0])) {
            pack=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),new File(args[1]),cache).get(0);
        }
        PreMainPackCheck test=new PreMainPackCheck(pack);
        test.frame("idle",20,false,false,false,10,"正常_待命");
        test.weight(1,0);
        test.frame("idle",20,false,false,false,10.05,"正常_待命");
        test.weight(1,.5);
        test.frame("idle",6,false,false,false,10.05,"低电量");
        test.weight(1,.5);
        test.frame("idle",6,false,false,false,10.10,"低电量");
        test.weight(1,.25);test.weight(2,.5);
        test.frame("idle",2,false,false,false,11,"电量过低");
        test.frame("idle",2,false,true,false,11.01,"开车_待命");
        test.weight(4,1);test.weight(3,0);test.weight(2,0);
        test.frame("idle",6,true,false,false,12,"bypass");
        test.weight(4,0);
        test.frame("idle",2,true,false,false,12,"bypass");
        test.frame("idle",20,true,false,false,12,"正常_待命");
        test.frame("idle",-1,false,false,false,12,"bypass");
        test.frame("idle",20,false,true,true,13,"正常_待命");
        String[] poses={"walk","run","jump","fly","elytra_fly","swim_stand","swim","attacked","death"};
        String[] labels={"行走","奔跑","跳跃","飞行","鞘翅飞行","水中漂浮","游泳","受伤","死亡"};
        for(int i=0;i<poses.length;i++) {
            test.frame(poses[i],20,false,false,false,14+i,"正常_"+labels[i]);
            test.frame(poses[i],20,false,true,false,14.2+i,"开车_"+labels[i]);
        }
        test.frame("ride",20,false,false,false,25,"bypass");
        fallthrough(cache);
        System.out.println("PASS official Kluonoa: all 22 authored clips, pre/main order, first-match, continue/bypass, car, UI and hunger thresholds, immediate and interrupted 100ms transitions; rejected handlers publish no resources");
    }

    private static JSONObject json(File pack,String name) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(new File(pack,name).toPath()),StandardCharsets.UTF_8));
    }
    private static void check(boolean value,String message) {if (!value) throw new AssertionError(message);}
}
