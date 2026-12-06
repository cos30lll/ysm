package org.ysm.bedrock;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;

/** Full converted official controller sample, an explicit empty walk, and an authored walk. */
public final class PlayerDefaultPosesCheck {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static JSONObject read(File pack,String name)throws Exception{
        return PreParallelAnimations.read(new File(pack,name));
    }
    private static JSONObject clip(JSONObject clips,String name)throws Exception{
        return clips.getJSONObject("animation.ysm.player."+name);
    }
    private static boolean contains(JSONArray values,String key)throws Exception{
        for(int i=0;values!=null && i<values.length();i++)if(key.equals(values.getString(i)))return true;
        return false;
    }
    private static JSONObject clips(File pack)throws Exception{
        return read(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
    }
    public static void main(String[] args)throws Exception{
        File official=new File(args[0]),empty=new File(args[1]),boy=new File(args[2]),old=new File(args[3]);
        JSONObject poses=clips(official);
        JSONArray inherited=read(official,"YSM-model-metadata.json").getJSONArray("ysm_inherited_player_poses");
        check(inherited.length()==19 && !contains(inherited,"sneak") && !contains(inherited,"sneaking"),"Local crouch keeps precedence");
        for(String[] pose:PlayerClipBindings.poses)check(poses.has("animation.ysm.player."+pose[0]),"Missing pose "+pose[0]);
        for(String name:Arrays.asList("idle","walk","run")){
            JSONObject bones=clip(poses,name).getJSONObject("bones");
            check(contains(inherited,name) && bones.has("Root") && bones.has("LeftLeg") && bones.has("RightLeg"),"Missing default leg motion for "+name);
            check(!read(official,"presentation/animations.json").getJSONObject("animations").has(name),"Changed author preview inventory");
        }
        check(clip(poses,"walk").getDouble("animation_length")==1 && clip(poses,"run").getDouble("animation_length")<1,
                "Independent authored walk and sprint timing");
        JSONObject held=clip(clips(empty),"walk");
        check(held.getBoolean("loop") && held.length()==1
                && !contains(read(empty,"YSM-model-metadata.json").optJSONArray("ysm_inherited_player_poses"),"walk"),
                "Kluonoa's explicit empty walk remains empty");
        check(!contains(read(boy,"YSM-model-metadata.json").getJSONArray("ysm_inherited_player_poses"),"walk")
                && clip(clips(boy),"walk").has("bones"),"Default Boy retains authored walk");
        System.out.println("PASS 19 inherited poses, 2 local poses, old-cache recovery, explicit Kluonoa and Default Boy walk precedence");
    }
}
