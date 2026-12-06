package org.ysm.bedrock;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import org.json.*;

/** Exercise author equipment graphs and their emitted frame clocks without a renderer. */
public final class EquipmentTimelineCheck {
    static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
    static JSONObject read(Path path)throws Exception{return new JSONObject(new String(Files.readAllBytes(path),StandardCharsets.UTF_8));}
    static final class Frame {
        final Map<String,Double> state=new HashMap<>();
        final JSONArray code=new JSONArray();
        String canonical(String key){return key.replaceFirst("^variable\\.","v.").replaceFirst("^query\\.","q.");}
        void set(String name,double value){state.put(canonical(name),value);}
        double get(String name){return state.getOrDefault(canonical(name),0.0);}
        void run(double clock,double attack,boolean item,boolean use){
            set("q.life_time",clock);set("v.attack_time",attack);set("v.match",item?1:0);set("v.use",use?1:0);
            for(int i=0;i<code.length();i++){
                String line=code.optString(i);
                int equal=line.indexOf(" = ");
                String lhs=line.substring(0,equal),expr=line.substring(equal+3,line.length()-1)
                        .replace("math.random(","math.min(").replace("math.random_integer(","math.min(");
                PreviewExpression.Value parsed=PreviewExpression.compile(expr,n->n.startsWith("math.")?null:(t,e)->get(n));
                set(lhs,parsed.at(clock,clock));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Paths.get(args[0]); int models=0,clips=0;
        JSONObject sword=null,eat=null;
        try(Stream<Path> paths=Files.walk(root)){
            for(Path file:(Iterable<Path>)paths.filter(p->p.getFileName().toString().equals("ysm.json"))::iterator){
                JSONObject player=read(file).getJSONObject("files").getJSONObject("player").optJSONObject("animation");
                if(player==null || !player.has("arm"))continue;
                JSONObject arm=read(file.getParent().resolve(player.getString("arm"))).getJSONObject("animations");
                JSONObject scripts=new JSONObject().put("pre_animation",new JSONArray()).put("animate",new JSONArray());
                JSONObject desc=new JSONObject().put("scripts",scripts).put("animations",new JSONObject());
                JSONObject out=new JSONObject(),meta=new JSONObject();
                EquipmentAnimations.bind(arm,desc,out,meta,false);
                boolean found=false;
                for(Iterator<String> names=arm.keys();names.hasNext();){
                    String key=names.next(); JSONObject raw=arm.optJSONObject(key);
                    if(raw==null || !raw.has("timeline"))continue;
                    String name="animation.ysm.player.equipment_"+key.replaceAll("[^A-Za-z0-9_]","_");
                    JSONObject compiled=out.optJSONObject(name);
                    require(compiled!=null && compiled.has("anim_time_update") && !compiled.has("timeline"),
                            file.getParent().getFileName()+" "+key+" "+meta);
                    clips++;found=true;
                    if(file.getParent().getFileName().toString().equals("default") && key.equals("swing:sword"))sword=raw;
                    if(key.equals("use_mainhand:eat"))eat=raw;
                }
                if(found)models++;
            }
        }
        require(sword!=null && eat!=null && clips>=24 && models>=12,"source inventory "+models+"/"+clips);
        Frame f=new Frame();
        f.set("v.ysm_is_local",1);
        String flag=new EquipmentTimeline(sword,"swing",0).emit(new JSONObject(sword.toString()),f.code,"v.match","v.use");
        f.run(1,.2,true,false);require(f.get("v.qh")==1 && f.get(flag)==1,"first swing");
        f.run(1,.2,true,false);require(f.get("v.qh2")==0,"repeat before event");
        f.run(1.1,.8,true,false);require(f.get("v.qh2")==1,"first delayed event");
        f.run(1.2,.1,true,false);require(f.get("v.qh")==2 && f.get("v.qh2")==1,"interrupted by new swing");
        f.run(1.3,0,true,false);require(f.get("v.qh2")==2 && f.get(flag)==1,"clip outlives vanilla swing");
        f.run(1.7,.2,true,false);require(f.get("v.qh")==1,"sequence wraps");
        f.run(4,0,true,false);require(f.get("v.qh2")==0 && f.get("v.qh")==0 && f.get(flag)==0,"skipped frames cross final reset");
        f.run(4.1,.2,true,false);f.run(4.2,.6,true,false);f.run(4.3,.1,false,false);
        require(f.get(flag)==0,"other item swing interrupts");
        Frame use=new Frame();use.set("v.ysm_is_local",1);
        String eating=new EquipmentTimeline(eat,"use_mainhand",0).emit(new JSONObject(eat.toString()),use.code,"v.match","v.use");
        use.run(1,0,true,true);require(use.get("v.main_eat")==1 && use.get(eating)==1,"use start");
        use.set("v.main_eat",0);use.run(2,0,true,true);require(use.get("v.main_eat")==1,"looped item use");
        use.run(2.1,0,true,false);require(use.get(eating)==0,"use stopped");
        JSONObject evil=new JSONObject(sword.toString()).put("timeline",new JSONObject().put("0","v.ysm_is_local=1;"));
        try{new EquipmentTimeline(evil,"swing",0);throw new AssertionError("host write accepted");}
        catch(IllegalArgumentException expected){}
        if(args.length>=3) {
            int converted=0;
            try(Stream<Path> paths=Files.walk(root)){
                for(Path p:(Iterable<Path>)paths.filter(x->x.getFileName().toString().equals("ysm.json"))::iterator) {
                    String model=p.getParent().getFileName().toString();
                    String clip=model.equals("default")?"swing_sword":model.equals("14_momo")?"use_mainhand_eat":null;
                    if(clip==null)continue;
                    java.io.File pack;
                    try(java.io.FileInputStream stock=new java.io.FileInputStream(args[1])) {
                        pack=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),p.getParent().toFile(),new java.io.File(args[2])).get(0);
                    }
                    JSONObject world=read(pack.toPath().resolve("animations/ysm_player.animation.json")).getJSONObject("animations");
                    JSONObject item=world.getJSONObject("animation.ysm.player.equipment_"+clip);
                    require(item.has("anim_time_update") && !item.has("timeline"),model+" world resource");
                    JSONObject entity=read(pack.toPath().resolve("entity/player.entity.json")).getJSONObject("minecraft:client_entity")
                            .getJSONObject("description").getJSONObject("scripts");
                    require(entity.getJSONArray("pre_animation").toString().contains("ysm_equip_event_"),"game frame program");
                    converted++;
                }
            }
            require(converted==2,"real model import count "+converted);
        }
        System.out.println("PASS "+models+" upstream models, "+clips+" equipment timelines, ordered repeat, wrap, interruption, final reset, looped use and protected writes");
    }
}
