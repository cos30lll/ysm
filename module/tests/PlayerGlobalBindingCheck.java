package org.ysm.bedrock;

import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;
import org.json.JSONObject;

/** Compare both Elf uses of the upstream global scalar to the shared transform sampler. */
public final class PlayerGlobalBindingCheck {
    public static void main(String[] args) throws Exception {
        for(String spelling:new String[]{"O","o","o()","O()","global.o","Global.O ( )"}) {
            if(PreviewExpression.compile("2 + "+spelling,null).at(4,7)!=2)throw new AssertionError(spelling);
        }
        for(String invalid:new String[]{"o(1)","global.o(2)","other.o","oo","unknown"}) {
            try{PreviewExpression.compile(invalid,null);throw new AssertionError(invalid);}
            catch(IllegalArgumentException expected){}
        }
        try(ZipFile zip=new ZipFile(args[0])) {
            for(String[] path:new String[][]{{"animations/arm.animation.json","use_mainhand:shield","RightHandLocator"},
                    {"animations/iss.animation.json","iss:cast_t_pose","ysmGlowmofazhenL"}}) {
                JSONObject file=new JSONObject(new String(zip.getInputStream(zip.getEntry(path[0])).readAllBytes(),StandardCharsets.UTF_8));
                JSONObject clip=file.getJSONObject("animations").getJSONObject(path[1]);
                JSONObject bone=clip.getJSONObject("bones").getJSONObject(path[2]);
                if(!"O".equals(bone.getString("scale")))throw new AssertionError(path[1]);
                JSONObject isolated=new JSONObject().put("bones",new JSONObject().put(path[2],bone));
                for(PreviewPoseInputs inputs:new PreviewPoseInputs[]{null,new PreviewPoseInputs(new JSONObject(),true)}) {
                    TexturePreviewAnimation animation=TexturePreviewAnimation.parse(isolated,inputs);
                    float[] transform=new float[9];
                    if(!animation.sample(path[2],.25,transform)||transform[6]!=0||transform[7]!=0||transform[8]!=0)
                        throw new AssertionError(path[2]+" scale");
                }
            }
        }
        System.out.println("PASS global symbol aliases, arity and unknown names, exact authored shield and spell scale across both render inputs.");
    }
}
