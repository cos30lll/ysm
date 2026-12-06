package org.ysm.bedrock;

import java.nio.file.Files;
import java.nio.file.Path;
import org.json.JSONArray;
import org.json.JSONObject;

/** Covers the author-state errors visible in the 44-model in-world pass. */
public final class AuthorVariableBindingsCheck {
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("ysm-author-state");
        Path entity=Files.createDirectories(root.resolve("entity")).resolve("player.entity.json");
        Path clips=Files.createDirectories(root.resolve("animations")).resolve("ysm_player.animation.json");
        try {
            JSONObject scripts=new JSONObject().put("initialize",new JSONArray().put(
                    "v.flag=q.is_local_player();v.quoted='q.is_local_player';"))
                    .put("pre_animation",new JSONArray().put("v.other=1;")
                    .put("variable.ysm_init_pending = (v.ysm_model_stamp??0)!=7;")
                    .put("variable.ysm_left_shoulder_colour = 0; variable.ysm_right_shoulder_colour = 0;"));
            JSONObject player=new JSONObject().put("scripts",scripts).put("sound_effects",new JSONObject())
                    .put("particle_effects",new JSONObject().put("custom","author:smoke"));
            Files.writeString(entity,new JSONObject().put("minecraft:client_entity",
                    new JSONObject().put("description",player)).toString());
            JSONObject expressions=new JSONObject().put("read","!v.roaming.car && v.z5 && (v.size??1) && v.momo_z")
                    .put("optional","v.momo_z=(v.momo_z ?? 0)+1;v.dynamic=(v.dynamic ?? 0 + 1);")
                    .put("naked","v.dynamic && v.size && v.momo_z")
                    .put("write","v.roaming.car=1;").put("literal","q.is_item_name_any('slot.weapon.mainhand','v.roaming.car')")
                    .put("position","query.position( 2 )-q.position(0)")
                    .put("equipment","v.ysm_is_fishing && v.ysm_left_shoulder_colour == v.ysm_right_shoulder_colour");
            Files.writeString(clips,expressions.toString());
            AuthorVariableBindings.prepare(root.toFile());
            JSONObject actual=new JSONObject(Files.readString(clips));
            if (!actual.getString("position").equals("(query.has_any_family('ysm:has_actor')?q.position(2):0)-(query.has_any_family('ysm:has_actor')?q.position(0):0)")
                    || !actual.getString("read").contains("!v.ysm_roaming_car")
                    || !actual.getString("write").equals("v.ysm_roaming_car=1;")
                    || !actual.getString("literal").equals(expressions.getString("literal")))
                throw new AssertionError("roaming reads, writes or quoted text");
            String once=Files.readString(entity);
            JSONObject desc=new JSONObject(once).getJSONObject("minecraft:client_entity").getJSONObject("description");
            JSONObject compiled=desc.getJSONObject("scripts");
            if (!compiled.getJSONArray("initialize").toString().contains("v.flag="+AuthorVariableBindings.localPlayerQuery+";v.quoted='q.is_local_player';")
                    || desc.has("sound_effects") || !desc.has("particle_effects") || once.contains("v.size=v.size??0")
                    || once.contains("v.dynamic=v.dynamic??0") || !once.contains("v.momo_z=v.momo_z??0;")
                    || !compiled.getJSONArray("initialize").toString().contains("v.z5=v.z5??0;")
                    || !compiled.getJSONArray("pre_animation").toString().contains("v.ysm_init_pending?{")
                    || !once.contains("ysm:fishing") || !once.contains("ysm:shoulder")
                    || once.contains("ysm_left_shoulder_colour = 0;"))
                throw new AssertionError("actor defaults or equipment inputs");
            AuthorVariableBindings.prepare(root.toFile());
            if (!once.equals(Files.readString(entity)) || !actual.toString().equals(new JSONObject(Files.readString(clips)).toString()))
                throw new AssertionError("second staging");
            System.out.println("Author roaming, declared defaults, live inputs and empty effect aliases passed");
        } finally {
            Files.deleteIfExists(entity); Files.deleteIfExists(clips);
            Files.deleteIfExists(entity.getParent()); Files.deleteIfExists(clips.getParent()); Files.deleteIfExists(root);
        }
    }
}
