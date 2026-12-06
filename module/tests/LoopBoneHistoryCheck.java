package org.ysm.bedrock;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Import both official timing variants, then replay their generated event programs with exact and skipped ends. */
public final class LoopBoneHistoryCheck {
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}

    private static void run(JSONArray lines,Map<String,Double> values)throws Exception {
        for(int i=0;i<lines.length();i++) {
            String line=lines.getString(i).toLowerCase(Locale.ROOT).replaceAll("\\bvariable\\.","v.").trim();
            if(line.contains("? {")) {
                int branch=line.indexOf('?');
                if(values.get(line.substring(0,branch).trim())==0)continue;
                line=line.substring(line.indexOf('{')+1,line.lastIndexOf('}'));
            }
            for(String write:line.split(";")) {
                if(write.trim().isEmpty())continue;
                String[] pair=write.split("=",2);
                double result=PreviewExpression.compile(pair[1].trim(),name->(t,e)->{
                    if(!values.containsKey(name))throw new AssertionError("Unknown source field "+name);
                    return values.get(name);
                }).at(0,0);
                values.put(pair[0].trim(),result);
            }
        }
    }

    private static JSONObject sampleLoop()throws Exception {
        JSONObject timeline=new JSONObject()
                .put("0",new JSONArray().put("v.now = v.ysm_previous_bone_2;").put("v.delta = v.now - v.old;"))
                .put("1",new JSONArray().put("v.old = v.now;"));
        return new JSONObject().put("loop",true).put("animation_length",1).put("timeline",timeline);
    }

    private static void maintainOtherTimelines()throws Exception {
        JSONObject description=new JSONObject().put("scripts",new JSONObject()
                .put("initialize",new JSONArray().put("v.old = 13;")));
        JSONObject unrelated=new JSONObject().put("single",sampleLoop().put("loop",false))
                .put("midpoint",sampleLoop().put("animation_length",2));
        JSONObject ordinary=sampleLoop(), mixed=sampleLoop();
        ordinary.getJSONObject("timeline").getJSONArray("0").put(0,"v.now = q.ground_speed;");
        mixed.getJSONObject("timeline").getJSONArray("1").put("v.also = 1;");
        unrelated.put("ordinary",ordinary).put("mixed",mixed);
        String clipsBefore=unrelated.toString(), descBefore=description.toString();
        LoopBoneHistory.bind(description,unrelated);
        check(clipsBefore.equals(unrelated.toString()) && descBefore.equals(description.toString()),
                "modified unrelated timeline");
        JSONObject matches=new JSONObject().put("hair",sampleLoop());
        LoopBoneHistory.bind(description,matches);
        Map<String,Double> values=new HashMap<>();
        run(description.getJSONObject("scripts").getJSONArray("initialize"),values);
        values.put("v.ysm_previous_bone_2",20.0);
        run(matches.getJSONObject("hair").getJSONObject("timeline").getJSONArray("0"),values);
        check(values.get("v.delta")==7,"overwrote explicit previous sample");
        System.out.println("PASS unrelated timelines unchanged, author's initial sample retained");
    }

    private static void compare(Path pack,boolean reachable)throws Exception {
        JSONObject desc=PreParallelAnimations.read(pack.resolve("entity/player.entity.json").toFile())
                .getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject clips=PreParallelAnimations.read(pack.resolve("animations/ysm_player.animation.json").toFile())
                .getJSONObject("animations");
        String axis=reachable?"hp":"mhair1", x="v."+axis+"_x", z="v."+axis+"_z";
        JSONObject hair=null;
        for(Iterator<String> it=clips.keys();it.hasNext();) {
            JSONObject candidate=clips.getJSONObject(it.next());
            if(candidate.optString("timeline").toLowerCase(Locale.ROOT).contains(axis+"_x_1"))hair=candidate;
        }
        check(hair!=null,"missing hair timeline");
        JSONObject timeline=hair.getJSONObject("timeline");
        check(hair.getDouble("animation_length")== (reachable?.0101:.01),"changed animation period");
        check(timeline.has("0.0101")==reachable,"unreachable tail retained / reachable tail removed");
        JSONArray head=timeline.getJSONArray("0.0");
        String before=clips.toString()+desc.toString();
        LoopBoneHistory.bind(desc,clips);
        check(before.equals(clips.toString()+desc.toString()),"duplicated cached conversion");
        String ready=head.getString(0).split(" ")[0].replace("variable.","v.");
        JSONArray init=desc.getJSONObject("scripts").getJSONArray("initialize");
        Map<String,Double> values=new HashMap<>();
        for(int i=0;i<init.length();i++) {
            String line=init.getString(i).toLowerCase(Locale.ROOT).trim().replace("variable.","v.");
            for(String statement:line.split(";")) {
                String lhs=statement.split("=",2)[0].trim();
                if(lhs.equals(ready)||lhs.equals(x+"_1")||lhs.equals(z+"_1"))
                    run(new JSONArray().put(statement+";"),values);
            }
        }
        check(values.get(ready)==0 && values.get(x+"_1")==0 && values.get(z+"_1")==0,"history defaults");
        JSONObject meta=PreParallelAnimations.read(pack.resolve("YSM-model-metadata.json").toFile());
        JSONArray reads=meta.getJSONArray(AuthorBoneRotations.shared);
        String bone=reachable?"BackHairA1":"HairA1";
        String[] inputs=new String[3];
        for(int i=0;i<reads.length();i++) {
            JSONArray read=reads.getJSONArray(i);
            if(bone.equals(read.getString(0)))inputs[read.getInt(1)]="v.ysm_previous_bone_"+read.getInt(2);
        }
        double prevX=0,prevZ=0;
        for(int i=0;i<6;i++) {
            double nowX=10*Math.cos(i),nowZ=-5*Math.sin(i);
            values.put(inputs[0],nowX); values.put(inputs[2],nowZ);
            run(head,values);
            check(values.get(x)==nowX-prevX && values.get(z)==nowZ-prevZ,"delta "+i);
            check(values.get(x+"_1")==prevX && values.get(z+"_1")==prevZ,"previous sample "+i);
            // Alternate an exact terminal hit and a direct wrap. Duplicate writes must not pollute the next sample.
            if(reachable && i%2==1) {
                run(timeline.getJSONArray("0.0101"),values);
                check(values.get(x+"_1")==nowX && values.get(ready)==0,"delivered terminal");
            }
            prevX=nowX; prevZ=nowZ;
        }
        System.out.println("PASS "+bone+" six loop samples, reachable end="+reachable);
    }

    public static void main(String[] args)throws Exception {
        maintainOtherTimelines();
        Path work=Path.of(args[2]);
        Files.createDirectories(work);
        try(ZipFile catalog=new ZipFile(args[0])){
            for(String member:new String[]{"misc/4_default_controllers","wine_fox/15_kluonoa"}){
                Path zip=work.resolve(member.substring(member.indexOf('/')+1)+".zip");
                try(InputStream data=catalog.getInputStream(catalog.getEntry("models/"+member+".zip"))) {
                    Files.copy(data,zip,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                try(InputStream stock=Files.newInputStream(Path.of(args[1]))) {
                    File pack=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),zip.toFile(),work.toFile()).get(0);
                    compare(pack.toPath(),member.startsWith("misc/"));
                }
            }
        }
    }
}
