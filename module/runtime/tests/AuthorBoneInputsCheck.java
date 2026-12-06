package org.ysm.bedrock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import org.ysm.creator.PlayerPrograms;

/** Run against a real unpacked Kluonoa Android import and the author's SemaWeave interpreter. */
public final class AuthorBoneInputsCheck {
    private static final String PLAN="presentation/bone-functions.json", PLAYER="entity/player.entity.json";
    private static final String FOOD="variable.ysm_food_level";
    private static void write(File root,String name,String value)throws Exception {
        File file=new File(root,name);Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(),value.getBytes(StandardCharsets.UTF_8));
    }
    private static String read(File root,String name)throws Exception {return ResourcePackStore.read(new File(root,name));}
    private static JSONObject scripts(JSONObject player)throws Exception {
        return player.getJSONObject("minecraft:client_entity").getJSONObject("description").getJSONObject("scripts");
    }
    public static void main(String[] args)throws Throwable {
        checkMotionBindings();
        File source=new File(args[0]),root=Files.createTempDirectory("ysm-halo-check-").toFile();
        try {
            String originalPlayer=read(source,PLAYER);
            JSONObject plan=new JSONObject(read(source,PLAN));
            write(root,PLAYER,originalPlayer);write(root,PLAN,plan.toString());
            AuthorBoneInputs.prepare(root);
            String updated=read(root,PLAYER);
            if(updated.equals(originalPlayer))throw new AssertionError("missing real bindings");
            AuthorBoneInputs.prepare(root);
            if(!updated.equals(read(root,PLAYER)))throw new AssertionError("second preparation changed data");
            JSONArray pre=scripts(new JSONObject(updated)).getJSONArray("pre_animation");
            StringBuilder joined=new StringBuilder();
            for(int i=0;i<pre.length();i++)joined.append(pre.getString(i)).append(' ');
            String actual=joined.toString();
            int first=actual.indexOf("variable.ysm_fn_0 = ");
            int food=actual.indexOf(FOOD+" = ");
            if(first<0 || food<0 || food>=first || actual.indexOf(FOOD+" = ",food+1)>=0 ||
                    actual.contains("variable.ysm_function_sample"))throw new AssertionError("incorrect assignment order");
            for(int bit=0;bit<5;bit++) {
                String input=(1<<bit)+"*query.has_any_family('ysm:food"+bit+"')";
                if(actual.indexOf(input)<food || actual.lastIndexOf(input)>first)throw new AssertionError(input);
            }
            String[] calls=new String[4],converted=new String[4];
            for(int i=0;i<4;i++){
                calls[i]=plan.getJSONArray("calls").getString(i);
                Matcher match=Pattern.compile("variable\\.ysm_fn_"+i+" = ([^;]+);").matcher(actual);
                if(!match.find())throw new AssertionError("missing slot "+i);
                converted[i]=match.group(1).replace(FOOD,"ysm.food_level");
            }
            Set<Float> times=new LinkedHashSet<>();
            times.add(0f);times.add(12.123f);times.add(14628.57f);
            for(float base:new float[]{0f,1f,2f,31f,164f,16384f}) {
                for(float part:new float[]{0f,.25f,.5f,.75f,1f}) {
                    float boundary=base+part;
                    if(boundary>0)times.add(Math.nextDown(boundary));
                    times.add(boundary);times.add(Math.nextUp(boundary));
                }
            }
            String name=plan.getJSONArray("names").getString(0),body=plan.getJSONArray("bodies").getString(0);
            try(PlayerPrograms expected=new PlayerPrograms(new String[]{name},new String[]{body},calls);
                PlayerPrograms generated=new PlayerPrograms(new String[0],new String[0],converted)){
                float[] left=new float[4],right=new float[4];
                for(int level=0;level<=20;level++)for(float time:times){
                    expected.sample(time,level,left);generated.sample(time,level,right);
                    if(!Arrays.equals(left,right))throw new AssertionError(level+" @ "+time+" "+Arrays.toString(left)+" vs "+Arrays.toString(right));
                }
            }
            // Some old caches already contain the target's live hunger query; row packing can vary.
            JSONObject before=new JSONObject(originalPlayer);JSONArray old=scripts(before).getJSONArray("pre_animation");
            EntityBindings.player(old);
            JSONArray split=new JSONArray();
            for(int i=0;i<old.length();i++) {
                String line=old.getString(i);
                if(!line.contains("variable.ysm_function_sample = 1;")){split.put(line);continue;}
                for(String statement:line.split(";"))if(!statement.trim().isEmpty())split.put(statement+";  ");
            }
            scripts(before).put("pre_animation",split);
            write(root,PLAYER,before.toString());AuthorBoneInputs.prepare(root);
            String separated=read(root,PLAYER);
            if(separated.contains("variable.ysm_function_sample") || !separated.contains("math.mod(query.life_time,0.5)"))throw new AssertionError("split + live input");
            write(root,PLAYER,originalPlayer);
            JSONObject changed=new JSONObject(plan.toString());changed.getJSONArray("bodies").put(0,body.replace("food_level>10","food_level>11"));
            write(root,PLAN,changed.toString());AuthorBoneInputs.prepare(root);
            String custom=read(root,PLAYER);
            if(custom.contains("variable.ysm_function_sample") || !custom.contains(" > 11)"))throw new AssertionError("custom halo threshold");
            write(root,PLAYER,originalPlayer);
            changed=new JSONObject(plan.toString());changed.getJSONArray("calls").put(2,"fn.halo_battery_indicator(v.test)");
            write(root,PLAN,changed.toString());AuthorBoneInputs.prepare(root);
            if(!originalPlayer.equals(read(root,PLAYER)))throw new AssertionError("dynamic call modified");
            external(root);
            System.out.println("SemaWeave 21 hunger levels x "+times.size()+" clocks x 4 author calls = "+(21*times.size()*4)+" equal results; ordering, batched/split rows, idempotence and same-name custom halo passed");
        }finally{DocumentFiles.remove(root);}
    }

    private static void external(File root)throws Throwable{
        String[] names={"outer","twice","birds","recursive","flags","unused","args","clock_rec","clock_text","invalid","list","saves","block","record"};
        String[] bodies={
                "t.n=0;loop(q.life_time,{t.n=t.n+1;t.n>5?break;});return fn.twice(t.n)+math.sin(q.life_time)+ysm.food_level;",
                "return args[0]*2;",
                "t.s=ysm.left_shoulder_parrot_variant;return t.s==ysm.right_shoulder_parrot_variant?7:2;",
                "args[0]>0?{return 1+fn.recursive(args[0]-1);};return ysm.food_level;",
                "return ysm.mainhand_charged_crossbow+2*ysm.offhand_charged_crossbow()+4*ysm.is_fishing;",
                "return v.unbound;","t.total=0;for_each(t.n,args,{t.total=t.total+t.n;});return t.total+args[q.life_time-1];",
                "return args[0]>q.life_time ? fn.clock_rec(args[0]-1)+1 : q.life_time;",
                "t.s=q.life_time>2 ? ysm.right_shoulder_parrot_variant : 'gray';return (t.s==ysm.left_shoulder_parrot_variant) + (args[q.life_time] ?? 3);",
                "return v.unsupported;","return args;",
                "t.saved=fn.list(1);t.i=0;loop(2,{t.l=fn.list(q.life_time+t.i);t.i==0?{t.saved=t.l;};t.i=t.i+1;});return t.saved[0];",
                "t.a=q.life_time;return (q.life_time>4?{return 3;}:{t.a+(t.a=2);})+1;",
                "t.s.at=q.life_time;t.s.name='bird';t.old=t.s;t.s.name='cat';return t.old.at+(t.old==t.s)+(t.old.name=='bird');"};
        String[] calls={"fn.outer()","fn.twice(-2.5)","fn.birds()","fn.recursive(4)","fn.flags()","fn.args(2,3)","fn.clock_rec(3)","fn.clock_text(4,5)","fn.saves()","fn.block()","fn.record()"};
        JSONArray pre=new JSONArray().put("t.text='variable.ysm_function_sample = 1;';");
        for(int i=0;i<calls.length+1;i++)pre.put("variable.ysm_function_sample = "+(i+1)+"; variable.ysm_fn_"+i+" = variable.ysm_function_sample;");
        JSONObject player=new JSONObject().put("minecraft:client_entity",new JSONObject().put("description",
                new JSONObject().put("scripts",new JSONObject().put("pre_animation",pre))));
        JSONObject plan=new JSONObject().put("names",new JSONArray(Arrays.asList(names))).put("bodies",new JSONArray(Arrays.asList(bodies)))
                .put("calls",new JSONArray(Arrays.asList(calls)).put("fn.invalid()"));
        write(root,PLAN,plan.toString());write(root,PLAYER,player.toString());write(root,"manifest.json","{}");
        AuthorBoneInputs.prepare(root);
        String updated=read(root,PLAYER);AuthorBoneInputs.prepare(root);
        if(!updated.equals(read(root,PLAYER)))throw new AssertionError("generic second publication");
        JSONArray rows=scripts(new JSONObject(updated)).getJSONArray("pre_animation");
        if(!rows.getString(0).equals(pre.getString(0)) || !rows.getString(rows.length()-1).contains("variable.ysm_fn_"+calls.length+" = 0;")
                || !read(root,"manifest.json").contains("fn.invalid()"))throw new AssertionError("quoted input or per-slot diagnostic");
        // Read the published rows back into the author engine with the live inputs supplied by the test.
        String[] generated=new String[calls.length],entry=new String[calls.length];
        for(int i=0;i<calls.length;i++){
            String marker="variable.ysm_fn_"+i+" = ";
            for(int j=0;j<rows.length();j++)if(rows.getString(j).contains(marker)){
                String row=rows.getString(j);
                String hungerEnd="query.has_any_family('ysm:food4');";
                int hunger=row.indexOf(hungerEnd);
                if(hunger>=0)row=row.substring(hunger+hungerEnd.length());
                generated[i]=row.replace(marker,"return ").replace(FOOD,"ysm.food_level")
                        .replace("variable.ysm_mainhand_charged_crossbow","ysm.mainhand_charged_crossbow")
                        .replace("variable.ysm_offhand_charged_crossbow","ysm.offhand_charged_crossbow")
                        .replace("variable.ysm_is_fishing","ysm.is_fishing")
                        .replace("variable.ysm_left_shoulder_colour",colour("left"))
                        .replace("variable.ysm_right_shoulder_colour",colour("right"));
            }
            entry[i]="fn.sample"+i+"()";
        }
        String[] aliases=new String[calls.length];
        for(int i=0;i<aliases.length;i++)aliases[i]="sample"+i;
        int samples=0;
        try(PlayerPrograms oracle=new PlayerPrograms(names,bodies,calls);PlayerPrograms actual=new PlayerPrograms(aliases,generated,entry)){
            float[] expected=new float[calls.length],result=new float[calls.length];
            for(int food:new int[]{0,4,10,20})for(float time:new float[]{0,.5f,1,2.5f,5.5f,8.125f,1234.5f})
                for(int left=0;left<6;left++)for(int right=0;right<6;right++)for(int flags=0;flags<8;flags++){
                    int birds=left|(right<<4);
                    oracle.sample(time,food,birds,flags,expected);actual.sample(time,food,birds,flags,result);
                    if(!Arrays.equals(result,expected))throw new AssertionError(Arrays.toString(expected)+" vs "+Arrays.toString(result));
                    samples+=result.length;
                }
        }
        System.out.println("External model "+samples+" equal samples; recursion, typed lists and strings, nested returns, argument evaluation order, shoulders, equipment and time-dependent loops");
    }

    private static void checkMotionBindings() throws Exception {
        File root = Files.createTempDirectory("ysm-motion-bindings-").toFile();
        try {
            write(root, "functions/sway.molang", "return ysm.second_order('fabric', "
                    + "ysm.input_vertical * args[0], 2, 0.4, 0) + math.sin(q.time_stamp);");
            String active = "animation.ysm.player.pre_parallel0";
            JSONArray good = new JSONArray().put("fn.sway(1)").put(0).put(0);
            JSONArray broken = new JSONArray().put("fn.sway(2)").put("fn.unknown()").put(0);
            JSONObject constant = new JSONObject().put("0.000000", new JSONObject()
                    .put("pre", good).put("post", good));
            JSONObject bones = new JSONObject().put("cape", new JSONObject().put("rotation", constant))
                    .put("invalid", new JSONObject().put("rotation", broken))
                    .put("conditional", new JSONObject().put("rotation",
                            new JSONArray().put("q.is_sneaking ? fn.sway(3) : 0")));
            JSONObject clips = new JSONObject().put(active, new JSONObject().put("loop", true).put("bones", bones))
                    .put("animation.ysm.player.optional", new JSONObject().put("loop", true).put("bones",
                            new JSONObject().put("optional", new JSONObject().put("rotation", good))));
            JSONArray pre = new JSONArray();
            String playing = "v.show_cape";
            JSONObject scripts = new JSONObject().put("pre_animation", pre)
                    .put("animate", new JSONArray().put(new JSONObject().put("ysm_pre_parallel0", playing)));
            JSONObject player = new JSONObject().put("scripts", scripts)
                    .put("animations", new JSONObject().put("ysm_pre_parallel0", active));
            JSONObject manifest = new JSONObject().put("metadata", new JSONObject()).put("files", new JSONObject());
            java.util.Map<String, byte[]> files = new java.util.HashMap<>();
            try (var source = new com.elfmcys.ysm.format.vfs.Directory(root.toPath())) {
                BoneFunctionSamples.bind(source, manifest, clips, player, files);
            }
            if (pre.length() != 1 || !pre.getString(0).startsWith("((" + playing + ")) ? {")
                    || !pre.getString(0).contains("variable.ysm_input_vertical")
                    || !pre.getString(0).contains("query.time_stamp")
                    || !bones.getJSONObject("cape").toString().contains("variable.ysm_motion_fn_0")
                    || manifest.getJSONObject("metadata").getJSONArray("ysm_function_issues").length() != 3)
                throw new AssertionError("Inactive or rejected tracks changed the shared spring plan: " + pre);
            if (!PlayerSpringBindings.bind(scripts) || !pre.getString(0).contains("q.is_in_ui")
                    || pre.getString(0).contains(" = variable.ysm_phy_step;"))
                throw new AssertionError("Spring call did not publish both view states");
        } finally {
            try (var files = Files.walk(root.toPath())) {
                for (var path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static String colour(String side){
        String[] variants={"red_blue","blue","green","yellow_blue","gray"};
        String value="0";
        for(int i=0;i<variants.length;i++)value="(ysm."+side+"_shoulder_parrot_variant == '"+variants[i]+"' ? "+(i+1)+" : "+value+")";
        return value;
    }
}
