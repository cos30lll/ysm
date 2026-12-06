package org.ysm.bedrock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Reads the real 1.19 Android importer outputs and verifies only the broken player channels change. */
public final class ModelAnimationInputsCheck {
    private static final String ANIM="animations/ysm_player.animation.json";
    private static final String SITTING="tlm.is_sitting";
    public static void main(String[] args)throws Exception {
        File stage=Files.createTempDirectory("ysm-track-").toFile();
        File animation=new File(stage,ANIM);
        Files.createDirectories(animation.getParentFile().toPath());
        int elf=0,maid=0,other=0;
        try{
            for(String p:args){
                String before;
                try(ZipFile z=new ZipFile(p);InputStream in=z.getInputStream(z.getEntry(ANIM))){
                    before=new String(ModelSourceFiles.readBytes(in),StandardCharsets.UTF_8);
                }
                Files.write(animation.toPath(),before.getBytes(StandardCharsets.UTF_8));
                ModelAnimationInputs.prepare(stage);String after=ResourcePackStore.read(animation);
                ModelAnimationInputs.prepare(stage);
                if(!after.equals(ResourcePackStore.read(animation)))throw new AssertionError("idempotence: "+p);
                if(p.contains("22_elf") || p.contains("b80b3957")){
                    JSONObject expected=new JSONObject(before);
                    JSONObject grip=expected.getJSONObject("animations").getJSONObject("animation.ysm.player.equipment_use_mainhand_shield")
                            .getJSONObject("bones").getJSONObject("RightHandLocator");
                    if(!"O".equals(grip.getString("scale")))throw new AssertionError(p);
                    grip.put("scale",new JSONArray("[0,0,0]"));
                    if(!expected.toString().equals(after))throw new AssertionError("unexpected elf change: "+p);elf++;
                }else if(p.contains("13_matured") || p.contains("ea9d087e")){
                    if(before.split(SITTING,-1).length!=49 || !new JSONObject(before.replace(SITTING,"0")).toString().equals(after))throw new AssertionError(p);
                    maid++;
                }else{
                    if(!before.equals(after))throw new AssertionError("changed unrelated pack: "+p);
                    other++;
                }
            }
            String sample="'tlm.is_sitting' == 'tlm.is_sitting' ? TLM.IS_SITTING() : (tlm.is_sitting || v.tlm.is_sitting || tlm.is_sitting_extra)";
            JSONObject clip=new JSONObject().put("bones",new JSONObject().put("RightHandLocator",new JSONObject().put("scale","O"))
                    .put("head",new JSONObject().put("rotation",new JSONArray().put(sample).put(0).put(0))));
            JSONObject doc=new JSONObject().put("animations",new JSONObject().put("animation.ysm.player.equipment_use_mainhand_shield",clip));
            Files.write(animation.toPath(),doc.toString().getBytes(StandardCharsets.UTF_8));ModelAnimationInputs.prepare(stage);
            JSONObject b=new JSONObject(ResourcePackStore.read(animation)).getJSONObject("animations").getJSONObject("animation.ysm.player.equipment_use_mainhand_shield").getJSONObject("bones");
            String result=b.getJSONObject("head").getJSONArray("rotation").getString(0);
            if(!result.equals("'tlm.is_sitting' == 'tlm.is_sitting' ? 0 : (0 || v.tlm.is_sitting || tlm.is_sitting_extra)")
                    || !"O".equals(b.getJSONObject("RightHandLocator").get("scale")))throw new AssertionError(result);
            System.out.println("Elf shield repaired="+elf+"; matured 48 queries repaired="+maid+"; byte-identical other packs="+other);
        }finally{DocumentFiles.remove(stage);}
    }
}
