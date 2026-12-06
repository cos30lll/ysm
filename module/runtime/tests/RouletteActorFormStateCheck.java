package org.ysm.bedrock;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Replay the published wheel clock, including duplicate HUD and world draws. */
public final class RouletteActorFormStateCheck {
    private final Map<String,Double> vars=new HashMap<>();
    private int id, form, targetStarts, completions, cancellations;
    private boolean pending, visible, locked;

    private double input(String name) {
        if(!name.startsWith("wheel."))return vars.getOrDefault(name,0d);
        String key=name.substring(6);
        if(key.equals("sample"))return id==0?0:1;
        if(key.equals("world"))return 1;
        if(key.equals("hud"))return 0;
        if(key.equals("new")){boolean was=pending;pending=false;return was?1:0;}
        if(key.equals("locked"))return locked?1:0;
        if(key.equals("visible"))return visible?1:0;
        if(key.equals("started")){visible=true;targetStarts++;return 1;}
        if(key.equals("completed")){id=0;visible=false;completions++;return 1;}
        if(key.equals("interrupted")){id=0;visible=false;cancellations++;return 1;}
        if(key.startsWith("body_")){
            String command=key.substring(key.lastIndexOf('_')+1);
            int bit=command.charAt(0)=='a'?1:2;
            if(command.length()==1)return (form&bit)==0?0:1;
            if(command.endsWith("1"))form|=bit;else form&=~bit;
            return 1;
        }
        return id==Integer.parseInt(key)?1:0;
    }

    private double eval(String expr) {
        String e=expr.replace("??0","").replace("?? 0","").replace("variable.","v.")
                .replaceAll("q\\.has_any_family\\('ysm:(?:wheel_)?([a-z0-9_-]+)'\\)",
                        "wheel.$1");
        // UUIDs in the family keys are identifiers in MoLang string arguments.
        e=e.replaceAll("wheel.body_[0-9a-f-]+_","wheel.body_");
        return PreviewExpression.compile(e,name->name.startsWith("math.")?null:(t,d)->input(name)).at(0,0);
    }

    private void run(String code) {
        // Split assignment and conditional statements at the current brace depth.
        int offset=0;
        while(offset<code.length()){
            int end=offset,depth=0;
            for(;end<code.length();end++){
                char c=code.charAt(end);
                if(c=='{')depth++;
                if(c=='}')depth--;
                if(c==';' && depth==0)break;
            }
            String statement=code.substring(offset,end).trim();
            offset=end+1;
            if(statement.isEmpty())continue;
            int block=statement.indexOf("?{");
            if(block>=0){
                if(eval(statement.substring(0,block))!=0)
                    run(statement.substring(block+2,statement.lastIndexOf('}')));
            }else{
                int equals=statement.indexOf('=');
                String name=statement.substring(0,equals).trim().replace("variable.","v.");
                vars.put(name,eval(statement.substring(equals+1)));
            }
        }
    }

    private void request(int action,boolean lock){id=action;pending=action!=0;visible=false;locked=lock;}
    private void frame(String clock,String body,double time,boolean hud,boolean moving){
        vars.put("q.is_local_player",1d);vars.put("q.is_in_ui",hud?1d:0d);
        vars.put("q.life_time",time);vars.put("v.ysm_act_move",moving?1d:0d);
        run(clock);run(body);
    }
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private int playing(){return vars.getOrDefault("v.ysm_act_id",0d).intValue();}

    private void replay(String clock,String body,int action,double duration){
        request(action,true);
        frame(clock,body,42,true,false);frame(clock,body,42,false,false);
        check(playing()==0 && targetStarts==0,"missing restart gap");
        frame(clock,body,42,false,false);
        frame(clock,body,42.1,false,false);frame(clock,body,9000,true,true);
        check(playing()==action && targetStarts==1,"start or duplicate HUD draw");
        frame(clock,body,42.1+duration+.1,false,true);
        frame(clock,body,10000,true,false);
        check(playing()==0 && completions==1,"one-shot failed");
        if(!body.isEmpty())check(form==3,"missed crossed shape keys");
        request(action,false);
        frame(clock,body,60,false,false);frame(clock,body,60.1,false,false);
        frame(clock,body,60.1+Math.min(duration/3,.05),false,true);
        check(cancellations==1 && playing()==0,"movement cancellation");
        request(action,true);
        frame(clock,body,61,false,false);frame(clock,body,61.1,false,false);
        request(action,true);
        frame(clock,body,61.2,false,false);check(playing()==0,"same-clip reset");
        frame(clock,body,61.3,false,false);
        frame(clock,body,61.3+duration+.1,false,false);
        check(completions==2,"replay completion");
        if(!body.isEmpty())check(form==0,"return shape after replay");
        request(action,true);
        frame(clock,body,99,false,false);frame(clock,body,99.1,false,false);
        request(0,false);
        frame(clock,body,99.2,false,false);check(playing()==0,"manual stop");
    }

    public static void main(String[] args)throws Exception{
        JSONObject implicit=new JSONObject("{\"loop\":true,\"timeline\":{\"0.5\":\"v.fx=1;\"},\"bones\":{\"arm\":{\"rotation\":{\"1.25\":[10,0,0]}}}}");
        if(ModelActions.duration(implicit)!=1.25 || ModelActions.duration(new JSONObject())!=1)
            throw new AssertionError("implicit duration or static pose");
        File[] packs=new File(args[0]).listFiles(File::isDirectory);
        int count=0,actions=0,looping=0,forms=0;
        for(File pack:packs){
            ModelActions.apply(pack,null);ActorFormState.prepare(pack);
            File player=new File(pack,"entity/player.entity.json");
            String original=ResourcePackStore.read(player);
            ActorFormState.prepare(pack);
            if(!original.equals(ResourcePackStore.read(player)))throw new AssertionError("repeated body binding");
            JSONObject desc=new JSONObject(original).getJSONObject("minecraft:client_entity").getJSONObject("description");
            JSONArray pre=desc.getJSONObject("scripts").getJSONArray("pre_animation");
            String clock="",body="";
            for(int i=0;i<pre.length();i++){
                String line=pre.getString(i);
                int start=line.indexOf("t.ysm_live=");
                if(start>=0)clock=line.substring(start,line.indexOf(';',line.indexOf("variable.ysm_act_id =",start))+1);
                if(line.startsWith("q.is_local_player && !q.is_in_ui && !v.map_face_icon && (v.ysm_ui_pick??0)=="))
                    body+=line;
            }
            count++;
            if(clock.isEmpty())continue;
            JSONObject aliases=desc.getJSONObject("animations");
            JSONObject clips=new JSONObject(ResourcePackStore.read(new File(pack,"animations/ysm_player.animation.json"))).getJSONObject("animations");
            for(java.util.Iterator<String> it=aliases.keys();it.hasNext();){
                String key=it.next();
                if(!key.startsWith("ysm_extra_"))continue;
                JSONObject clip=clips.getJSONObject(aliases.getString(key));
                int id=Integer.parseInt(key.substring(10));
                String keys=body.contains("=="+id+" ")?body:"";
                if(!keys.isEmpty())forms++;
                if(clip.optBoolean("loop") || "hold_on_last_frame".equals(clip.optString("loop")))looping++;
                new RouletteActorFormStateCheck().replay(clock,keys,id,ModelActions.duration(clip));
                actions++;
            }
        }
        if(count==0 || actions==0 || looping==0 || forms==0)throw new AssertionError("missing authored fixtures");
        System.out.println(count+" appearances, "+actions+" wheel clips including "+looping+" looping/held and "+forms+" body transforms");
    }
}

