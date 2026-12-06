package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Cross-check the converted resource graph and the ordering of emitted model-local cues. */
public final class AnimationRoutesCheck {
    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        File folder=Files.createTempDirectory("ysm-controller-regression").toFile();
        File file=new File(folder,"test.json");
        try {
            JSONObject still=new JSONObject().put("animations",new JSONArray().put("pose")
                    .put(new JSONObject().put("missing",0)).put("other"))
                    .put("transitions",new JSONArray().put(new JSONObject().put("moving","!ctrl.idle")));
            JSONObject walking=new JSONObject().put("animations",new JSONArray().put(new JSONObject()
                    .put("pose","ctrl.hold('mainhand', ':sword')")));
            JSONObject states=new JSONObject().put("default",still).put("moving",walking);
            JSONObject valid=new JSONObject().put("states",states);
            JSONObject invalid=new JSONObject().put("states",new JSONObject().put("default",
                    new JSONObject().put("animations",new JSONArray().put("unavailable_defined"))));
            JSONObject source=new JSONObject().put("animation_controllers",new JSONObject()
                    .put("player.parallel_2",valid).put("player.parallel_3",invalid));
            Files.write(file.toPath(),source.toString().getBytes(StandardCharsets.UTF_8));
            JSONObject clips=new JSONObject(),meta=new JSONObject();
            JSONArray active=new JSONArray().put(new JSONObject().put("ysm_parallel2","1"))
                    .put(new JSONObject().put("ysm_parallel3","1"));
            JSONObject desc=new JSONObject().put("animations",new JSONObject()).put("scripts",new JSONObject()
                    .put("animate",active).put("pre_animation",new JSONArray()));
            JSONObject model=new JSONObject().put("animation_controllers",new JSONArray().put("test.json"));
            Map<String,byte[]> files=new LinkedHashMap<>();
            try(Directory root=new Directory(folder.toPath())){
                JSONObject actions=new JSONObject().put("pose",new JSONObject().put("bones",new JSONObject()))
                        .put("other",new JSONObject().put("loop",true))
                        .put("unavailable_defined",new JSONObject().put("blend_weight","ysm.unknown"));
                AuthorControllers.bind(root,model,desc,clips,actions,new JSONObject(),meta,files);
            }
            JSONArray issues=meta.getJSONArray("ysm_controller_issues");
            check(issues.length()==2 && issues.toString().contains("missing") && issues.toString().contains("unavailable_defined"),
                    "Missing slot and unsupported authored animation have separate diagnostics");
            check(active.length()==2 && active.toString().contains("ysm_parallel3") && !active.toString().contains("ysm_parallel2"),
                    "Replace valid author slot only");
            JSONObject result=new JSONObject(new String(files.get(AuthorControllers.path),StandardCharsets.UTF_8))
                    .getJSONObject("animation_controllers");
            JSONObject converted=result.getJSONObject(result.keys().next()).getJSONObject("states");
            JSONArray slots=converted.getJSONObject("default").getJSONArray("animations");
            String absent=slots.getJSONObject(1).keys().next();
            check(slots.length()==3 && slots.getJSONObject(1).getInt(absent)==0
                    && !clips.getJSONObject(desc.getJSONObject("animations").getString(absent)).getBoolean("loop")
                    && clips.getJSONObject(desc.getJSONObject("animations").getString(slots.getString(2))).getBoolean("loop"),
                    "Missing slot stays finished, in place, with its weight and adjacent tracks");
            check(converted.getJSONObject("moving").toString().contains("diamond_sword"),"Item class lowering");
            check(converted.getJSONObject("default").toString().contains("variable.ysm_ctrl_pose"),"Pose lowering");
            String eating=EquipmentAnimations.condition("use","mainhand",":eat");
            check(eating!=null && eating.contains("sweet_berries"),"Full item class");
            active.put(new JSONObject().put("ysm_equipment_use_mainhand_eat",ActionBindings.view+" && "+eating));
            desc.getJSONObject("animations").put("ysm_equipment_use_mainhand_eat","animation.check.eat");
            EquipmentAnimations.bindHud(desc,meta);
            check(meta.getJSONArray("ysm_hud_layers").getString(0).equals("animation.check.eat"),"HUD clip map");
            check(EquipmentAnimations.compact(desc,result),"Item classifier was generated");
            JSONArray pre=desc.getJSONObject("scripts").getJSONArray("pre_animation");
            int itemChecks=0;
            for(int i=0;i<pre.length();i++){
                String line=pre.getString(i);
                if(!line.startsWith("variable.ysm_item_mainhand_eat = "))continue;
                check(line.length()<300,"Bounded item classifier");
                itemChecks+=line.split("get_equipped_item_name",-1).length-1;
            }
            check(itemChecks==38 && !EquipmentAnimations.compact(desc,result),"Item checks preserved once");
            check(BedrockExpressions.lower("(v.a?1)+(v.b?(v.c?2):3);",true)
                    .equals("(v.a?1 : 0)+(v.b?(v.c?2 : 0):3)"),"Explicit false branches");
            check(BedrockExpressions.lower("v.bv=q.speed>0?3",true)
                    .equals("v.bv=q.speed>0?3 : 0; return v.bv;"),"Numeric assignment channel");
            check(BedrockExpressions.lower("v.a=q.test?1;",false).equals("v.a=q.test?1 : 0;"),"Timeline statement");
            File functions=new File(folder,"functions");
            Files.createDirectories(functions.toPath());
            File handler=new File(functions,"physics@player_update.molang");
            File unsupported=new File(functions,"coded@player_ctrl_main.molang");
            try{
                Files.write(handler.toPath(),("v.force=q.vertical_speed; // previous assignment feeds the spring\n"
                        +"v.bone=ysm.second_order('tail',v.force,1.2,0.8,0);").getBytes(StandardCharsets.UTF_8));
                Files.write(unsupported.toPath(),"return 3;".getBytes(StandardCharsets.UTF_8));
                try(Directory root=new Directory(folder.toPath())){
                    AuthorPlayerScripts.bind(root,new JSONObject(),desc.getJSONObject("scripts"),meta,null);
                }
                String all=desc.getJSONObject("scripts").getJSONArray("pre_animation").toString();
                check(all.indexOf("v.force = q.vertical_speed;")<all.indexOf("variable.ysm_phy_step = v.force;")
                        && all.contains("v.bone = variable.ysm_spring_"),"Ordered player-update spring");
                check(meta.getJSONArray("ysm_function_issues").length()==1,"Unsupported script diagnostic");
            }finally{
                Files.deleteIfExists(handler.toPath());Files.deleteIfExists(unsupported.toPath());
                Files.deleteIfExists(functions.toPath());
            }
            JSONObject event=new JSONObject().put("effect","minecraft:heart").put("locator","LeftHand");
            JSONObject effectClip=new JSONObject().put("particle_effects",new JSONObject().put("0.2",event));
            ParticleBindings.bind(desc,new JSONObject().put("clip",effectClip));
            check(desc.getJSONObject("particle_effects").getString(event.getString("effect")).equals("minecraft:heart_particle")
                    && event.getString("locator").equals("LeftHand"),"Particle binding");
            JSONObject trail=new JSONObject().put("timeline",new JSONObject().put("0.1",new JSONArray()
                    .put("ysm.particle('minecraft:soul_fire_flame', 2, 3, 1, 0, -0.25, 0, 0.5, 0, 70);")
                    .put("v.counter=1;"))).put("particle_effects",new JSONObject().put("0.1",event));
            JSONObject lowered=ParticleBindings.lowerTimeline(trail);
            JSONArray events=lowered.getJSONObject("particle_effects").getJSONArray("0.1");
            check(events.length()==2 && events.getJSONObject(0).getString("locator").equals("LeftHand"),"Existing particle cue retained");
            JSONObject flame=events.getJSONObject(1);
            check(flame.getString("effect").equals("ysm:author_soul_fire_flame")
                    && flame.getString("pre_effect_script").contains("v.ysm_vy = -2.5;")
                    && flame.getString("pre_effect_script").contains("v.ysm_seconds = 3.5;"),"Emitter velocity and lifetime units");
            check(lowered.getJSONObject("timeline").getJSONArray("0.1").length()==1
                    && trail.getJSONObject("timeline").getJSONArray("0.1").length()==2,"Particle lowering preserves unrelated events and input");
            JSONObject notes=new JSONObject().put("timeline",new JSONObject().put("0.5",
                    "ysm.particle('minecraft:note', math.random(2, 5), math.random(-4, 2), math.random(6, 8), 0, 0, 0, 0.5, 1, 12);")
                    .put("1.0","ysm.particle('minecraft:lava', 2, 4, -3, 0.1, 0, 0, 0.25, 7, 40);")
                    .put("1.5","ysm.particle('minecraft:note',q.life_time,1,0);"));
            JSONObject noteClip=ParticleBindings.lowerTimeline(notes);
            JSONObject emitted=noteClip.getJSONObject("particle_effects");
            String note=emitted.getJSONArray("0.5").getJSONObject(0).getString("pre_effect_script");
            check(note.split("math.random",-1).length==4 && note.contains("v.ysm_px = v.ysm_arg_0;")
                    && note.contains("v.ysm_pz = v.ysm_arg_2;"),"Sample each author random once in order");
            String lava=emitted.getJSONArray("1.0").getJSONObject(0).getString("pre_effect_script");
            check(lava.contains("v.ysm_count = 7;") && lava.contains("v.ysm_seconds = 2.0;")
                    && lava.contains("v.ysm_spread_speed = 5.0;"),"Burst count, Gaussian speed and tick lifetime");
            check(noteClip.getJSONObject("timeline").length()==1 && noteClip.getJSONObject("timeline").has("1.5"),
                    "Unknown actor input stays in the source timeline");
            System.out.println("Author controller state graph, equipment, particle routing passed");
        } finally {
            Files.deleteIfExists(file.toPath());Files.deleteIfExists(folder.toPath());
        }
    }
}
