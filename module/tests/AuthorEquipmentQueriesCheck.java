package org.ysm.bedrock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;

/** Run against freshly converted Magical, MoMo, Kluonoa and Saint packs, including both MoMo skins. */
public final class AuthorEquipmentQueriesCheck {
    private static final String PREFIX="animation.ysm.player.";
    private static final String[] SLOTS={"has_helmet","has_chest_plate","has_leggings","has_boots"};

    private static void check(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }

    private static JSONObject read(File pack,String path) throws Exception {
        byte[] data=Files.readAllBytes(new File(pack,path).toPath());
        return new JSONObject(new String(data,StandardCharsets.UTF_8));
    }

    private static void playable(JSONObject clips,String name,JSONObject metadata) throws Exception {
        TexturePreviewAnimation motion=TexturePreviewAnimation.parse(clips.getJSONObject(PREFIX+name),new PreviewPoseInputs(metadata,true));
        check(motion.unsupportedExpressions==0,name+" lost "+motion.unsupportedExpressions+" expressions");
    }

    private static void checkMomo(JSONObject motion,JSONObject metadata,String frame) throws Exception {
        JSONObject bones=motion.getJSONObject(PREFIX+"parallel1").getJSONObject("bones");
        String sum=bones.getJSONObject("huhuyao").getJSONObject("rotation").getJSONObject("0.0").getJSONArray("post").getString(0);
        sum=sum.substring(sum.indexOf('=')+1,sum.indexOf(';'));
        for(int slot=0;slot<SLOTS.length;slot++)
            check(frame.contains("variable.ysm_"+SLOTS[slot]+" = query.has_armor_slot("+slot+");"),SLOTS[slot]);
        for(int mask=0;mask<16;mask++) {
            final int worn=mask;
            PreviewExpression.Value count=PreviewExpression.compile(sum,field->{
                for(int i=0;i<SLOTS.length;i++)if(field.equals("variable.ysm_"+SLOTS[i])) {
                    int bit=1<<i;
                    return (t,e)->(worn&bit)==0 ? 0 : 1;
                }
                return null;
            });
            check(count.at(0,0)==Integer.bitCount(worn),"equipped slots "+mask);
        }
        boolean pink=metadata.getString("ysm_texture_source").endsWith("/skin_pink.png");
        check(frame.contains(PlayerItemExpressions.skin+"skin_pink = "+(pink?1:0)+";"),"per-skin host field");
        String eyes=bones.getJSONObject("RightStyle0Eye").getJSONObject("position").getJSONObject("0.0").getJSONArray("post").getString(2);
        double value=new PreviewPoseInputs(metadata,false).compile(eyes.replace("v.roaming.eyestyle","1")).at(0,0);
        check(value==(pink?-1:0),"per-skin author eye curve");
        playable(motion,"parallel1",metadata);
    }

    public static void main(String[] args) throws Exception {
        int pink=0,green=0,magical=0,saint=0,kluonoa=0;
        for(String path:args) {
            File pack=new File(path);
            JSONObject metadata=read(pack,"YSM-model-metadata.json");
            JSONObject motion=read(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
            String frame=read(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity").getJSONObject("description")
                    .getJSONObject("scripts").getJSONArray("pre_animation").toString();
            if(frame.contains(PlayerItemExpressions.skin+"skin_pink = ")) {
                checkMomo(motion,metadata,frame);
                if(metadata.getString("ysm_texture_source").endsWith("/skin_pink.png"))pink++;else green++;
            } else if(frame.contains(PlayerItemExpressions.armor+" = 0;")) {
                JSONObject bones=motion.getJSONObject(PREFIX+"parallel4").getJSONObject("bones");
                check(bones.has("PointerArmor") && bones.has("PointerFuel"),"gauge bones");
                String gauge="math.clamp("+PlayerItemExpressions.armor+"*-11.25,-225,0)";
                check(frame.contains("variable.ysm_phy_step = "+gauge+";"),"actual defense drives armor spring");
                for(int points:new int[]{0,1,4,7,15,20,25}) {
                    double angle=PreviewExpression.compile(gauge,name->name.equals(PlayerItemExpressions.armor)?(t,e)->points:null).at(0,0);
                    check(angle==-Math.min(points,20)*11.25,"gauge "+points);
                }
                playable(motion,"parallel4",metadata);
                kluonoa++;
            } else if(frame.contains(PlayerItemExpressions.elytra+" = 0;")) {
                String wings=motion.getJSONObject(PREFIX+"pre_parallel0").getJSONObject("bones").getJSONObject("wings").toString();
                check(wings.contains(PlayerItemExpressions.elytra),"elytra wing scale");
                playable(motion,"parallel0",metadata);
                playable(motion,"parallel3",metadata);
                saint++;
            } else if(motion.has(PREFIX+"parallel3") && motion.getJSONObject(PREFIX+"parallel3").getJSONObject("bones").has("witchcap2")) {
                check(frame.contains("variable.ysm_has_helmet = query.has_armor_slot(0);"),"witch cap armor slot");
                playable(motion,"parallel3",metadata);
                magical++;
            }
        }
        check(pink==1 && green==1 && magical==6 && saint==2 && kluonoa==1,"missing expected skin");
        String guarded="'ysm.has_helmet' + ysm.has_boots(1) + fake.ysm.has_leggings + ysm.armor_value_x";
        check(PlayerItemExpressions.lower(guarded).equals(guarded),"unrelated tokens");
        System.out.println("Passed 11 official skins, 16 armor combinations, 7 gauge values, selected-skin eye and wing conditions.");
    }
}
