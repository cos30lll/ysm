package org.ysm.bedrock;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run against per-model results from the frozen v1 and current desktop catalog conversions. */
public final class PlayerFoodIdleCheck {
    private static final String ID="animation.ysm.player.idle";
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static JSONObject read(File folder,String path)throws Exception{
        return PreParallelAnimations.read(new File(folder,path));
    }
    private static JSONArray results(File folder)throws Exception{
        return new JSONArray(new String(java.nio.file.Files.readAllBytes(new File(folder,"results.json").toPath()),
                java.nio.charset.StandardCharsets.UTF_8));
    }

    public static void main(String[] args)throws Exception{
        File sourceRoot=new File(args[2]);
        JSONArray old=results(new File(args[0])), current=results(new File(args[1]));
        int restored=0,existing=0,skins=0,inputs=0;
        for(int i=0;i<current.length();i++){
            JSONObject row=current.getJSONObject(i), prior=old.getJSONObject(i);
            String source=row.getString("source");
            check(source.equals(prior.getString("source")),source);
            check(row.getJSONObject("compileFailures").length()==0,"shared scene failed "+source);
            JSONArray variants=row.getJSONArray("packs"),previous=prior.getJSONArray("packs");
            check(variants.length()==previous.length(),"skin count "+source);
            File first=new File(variants.getString(0)), last=new File(previous.getString(0));
            JSONObject fresh=read(first,"animations/ysm_player.animation.json").getJSONObject("animations");
            JSONObject former=read(last,"animations/ysm_player.animation.json").getJSONObject("animations");
            for(String[] pose:PlayerClipBindings.poses){
                String name="animation.ysm.player."+pose[0];
                check(fresh.has(name),source+" "+name);
                if(former.has(name)){
                    check(AuthorControllerCache.sameJson(former.get(name),fresh.get(name)),source+" changed existing "+name);
                    existing++;
                }
            }
            if(former.has(ID))continue;
            JSONObject preview=read(first,"presentation/animations.json").getJSONObject("animations").getJSONObject("idle");
            String original=preview.toString();
            int calls=original.split("ysm\\.food_level",-1).length-1;
            check(calls>0 && AuthorControllerCache.sameJson(preview,read(last,"presentation/animations.json")
                    .getJSONObject("animations").getJSONObject("idle")),"preserve full authored idle "+source);
            JSONObject expected=new JSONObject(original.replace("ysm.food_level",PlayerFoodLevel.value));
            JSONObject testClips=new JSONObject().put(ID,expected);
            BedrockExpressions.prepare(testClips);
            BedrockAnimationChannels.normalize(testClips);
            check(AuthorControllerCache.sameJson(testClips.get(ID),fresh.get(ID)),"idle channels, values and times "+source);
            List<File> candidates=new ArrayList<>();
            for(int j=0;j<variants.length();j++)candidates.add(new File(variants.getString(j)));
            for(int j=0;j<candidates.size();j++){
                File pack=candidates.get(j),before=new File(previous.getString(j));
                JSONObject desc=read(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity").getJSONObject("description");
                String frame=desc.getJSONObject("scripts").getJSONArray("pre_animation").toString();
                check(desc.getJSONObject("animations").optString("ysm_idle").equals(ID) && frame.contains(PlayerFoodLevel.request),"host input and binding");
                skins++;
            }
            inputs+=calls;
            restored++;
        }
        check(restored==14 && existing==553 && inputs>0,"catalog totals");
        String expr=PlayerFoodLevel.lower("YSM.Food_Level() <= 6 ? -25 : 0");
        for(int sample:new int[]{-1,0,6,7,20}){
            double actual=PreviewExpression.compile(expr,name->name.equals(PlayerFoodLevel.sample)?(t,e)->sample:null).at(0,0);
            check(actual==(sample>=0 && sample<=6?-25:0),"hunger sample "+sample);
        }
        check(new PreviewPoseInputs(new JSONObject(),false).compile(expr).at(0,0)==0,"unavailable portrait sample treated as fed");
        check(PlayerFoodLevel.lower("'ysm.food_level' + ysm.food_level(1) + ysm.food_level_other")
                .equals("'ysm.food_level' + ysm.food_level(1) + ysm.food_level_other"),"match only the actual zero-argument query");
        System.out.println("PASS restored "+restored+" idle clips, "+inputs+" source expressions, "+skins+" v1 skins, "+existing+" unchanged poses");
    }
}
