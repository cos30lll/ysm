package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Verify ordered call sites, inherited clips, host handoff and atomic controller conversion. */
public final class ControllerSpringClipsCheck {
    private static void check(boolean value,String message) {
        if(!value)throw new AssertionError(message);
    }

    private static void add(ZipOutputStream zip,String path,String json) throws Exception {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(json.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String id(JSONObject desc,int controller,String clip) throws Exception {
        return desc.getJSONObject("animations").getString("ysm_author_controller_"+controller
                +"_clip_"+Integer.toHexString(clip.hashCode()));
    }

    public static void main(String[] args) throws Exception {
        Path temp=Files.createTempDirectory("ysm-controller-springs");
        Path main=temp.resolve("main.json"), control=temp.resolve("control.json"), module=temp.resolve("module.apk");
        Field field=Entry.class.getDeclaredField("modulePath");
        field.setAccessible(true);
        Object saved=field.get(null);
        try {
            // Specify the actual resource order in text, independent of the JSON map implementation.
            String raw="{\"animations\":{"
                    +"\"hair\":{\"loop\":true,\"bones\":{\"Zulu\":{\"rotation\":["
                    +"\"q.is_moving?ysm.second_order('shared',ysm.head_yaw,1,0.3,0):0\",0,0]},"
                    +"\"First\":{\"position\":{\"0.0\":{\"post\":[0,0,\"ysm.second_order('shared',math.clamp(v.input,1,3),2,0.4,1)\"]}}}}},"
                    +"\"plain\":{\"bones\":{\"zTail\":{\"scale\":[1,1,1]},\"aTail\":{\"position\":[1,2,3]}}},"
                    +"\"simple\":{\"bones\":{\"Head\":{\"rotation\":[0,\"ysm.second_order('single',v.x,2,1,0)\",0]}}},"
                    +"\"damaged\":{\"blend_weight\":\"ysm.unsupported\"},"
                    +"\"empty\":{\"blend_weight\":\"ysm.unsupported\"}"
                    +"}}";
            Files.write(main,raw.getBytes(StandardCharsets.UTF_8));
            JSONObject references=new JSONObject();
            String[] names={"player.parallel_0","player.parallel_1","player.parallel_2","player.parallel_3"};
            String[][] tracks={{"plain","hair","fallback","missing"},{"simple"},{"simple","damaged"},{"empty"}};
            for(int i=0;i<names.length;i++){
                JSONArray slots=new JSONArray();
                for(String track:tracks[i])slots.put(track);
                references.put(names[i],new JSONObject().put("states",new JSONObject().put("default",
                        new JSONObject().put("animations",slots))));
            }
            Files.write(control,new JSONObject().put("animation_controllers",references).toString()
                    .getBytes(StandardCharsets.UTF_8));
            try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(module))){
                add(zip,"assets/controller_defaults/index.json","{\"fallback\":\"assets/author.json\",\"empty\":\"assets/author.json\"}");
                add(zip,"assets/author.json","{\"animations\":{\"fallback\":{\"loop\":true,\"animation_length\":3,"
                        +"\"bones\":{\"Default\":{\"scale\":[2,2,2]}}},\"empty\":{\"loop\":true}}}");
            }
            field.set(null,module.toString());
            JSONObject desc=new JSONObject("{scripts:{pre_animation:[],animate:[]},animations:{}}");
            JSONObject meta=new JSONObject(), clips=new JSONObject();
            Map<String,byte[]> files=new HashMap<>();
            try(Directory root=new Directory(temp)){
                AuthorControllers.bind(root,new JSONObject("{animation:{main:'main.json'},animation_controllers:['control.json']}"),
                        desc,clips,new JSONObject(raw).getJSONObject("animations"),new JSONObject(),meta,files);
            }
            JSONObject controllers=meta.getJSONObject("ysm_controllers"), programs=meta.getJSONObject(ControllerSpringClips.metadata);
            check(controllers.length()==2 && programs.length()==5 && clips.length()==5,"Rollback after a declared clip fails");
            int conflict=controllers.getJSONObject("1").getString("name").equals(names[0])?1:2, compatible=3-conflict;
            String hair=id(desc,conflict,"hair"), simple=id(desc,compatible,"simple");
            check(programs.getJSONObject(hair).getJSONArray("bones").toString().equals("[\"Zulu\",\"First\"]"),"Authored bone order");
            check(programs.getJSONObject(id(desc,conflict,"plain")).getJSONArray("bones").toString().equals("[\"zTail\",\"aTail\"]"),
                    "Retain bone encounter order on neighboring non-spring slots");
            JSONObject sites=programs.getJSONObject(hair).getJSONObject("calls");
            JSONObject bones=clips.getJSONObject(hair).getJSONObject("bones");
            String conditional=bones.getJSONObject("Zulu").getJSONArray("rotation").getString(0);
            String keyed=bones.getJSONObject("First").getJSONObject("position").getJSONObject("0.0").getJSONArray("post").getString(2);
            check(sites.length()==2 && sites.getJSONArray(keyed).getString(1).equals("math.clamp(v.input,1,3)")
                    && sites.getJSONArray(keyed).getString(3).equals("0.4"),"Independent parameters of a shared name in a keyframe");
            for(Iterator<String> it=sites.keys();it.hasNext();){
                String site=it.next();
                check(sites.getJSONArray(site).getString(0).equals("shared"),"Author spring name");
                if(!site.equals(keyed))
                    check(conditional.equals("q.is_moving?"+site+":0") && sites.getJSONArray(site).getString(1).equals("query.target_y_rotation"),
                            "Lazy call at the original expression location with lowered input");
            }
            String simpleSite=programs.getJSONObject(simple).getJSONObject("calls").keys().next();
            String pre=desc.getJSONObject("scripts").getJSONArray("pre_animation").toString();
            check(pre.contains(simpleSite+" = variable.ysm_spring_") && !pre.contains(keyed+" = "),"Legacy handoff for compatible clips only");
            JSONObject inherited=clips.getJSONObject(id(desc,conflict,"fallback"));
            check(inherited.getBoolean("loop") && inherited.getInt("animation_length")==3 && inherited.getJSONObject("bones").has("Default"),
                    "Use the official definition before treating a missing local slot as finished");
            check(!clips.getJSONObject(id(desc,conflict,"missing")).getBoolean("loop"),"Absent in both libraries");
            String issues=meta.getJSONArray("ysm_controller_issues").toString();
            check(issues.contains("无法载入动作 empty") && issues.contains("无法载入动作 damaged") && issues.contains("未定义动作 missing"),
                    "An invalid local definition shadows even a valid default with the same name");
            System.out.println("PASS ordered controller spring calls, transactional clips and official animation fallback");
        }finally{
            field.set(null,saved);
            Files.deleteIfExists(control);
            Files.deleteIfExists(main);
            Files.deleteIfExists(module);
            Files.deleteIfExists(temp);
        }
    }
}
