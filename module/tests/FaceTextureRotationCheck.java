package org.ysm.bedrock;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import org.json.*;

public final class FaceTextureRotationCheck {
    public static void main(String[] args) throws Exception {
        int[][] expected={{4,1,5,2,6,3},{6,5,4,3,2,1},{3,6,2,5,1,4},{6,3,5,2,4,1}};
        int[] turns={90,180,270,90};
        for(int n=0;n<turns.length;n++) {
            Bitmap original=Bitmap.createBitmap(3,2,Bitmap.Config.ARGB_8888);
            for(int y=0;y<2;y++)for(int x=0;x<3;x++)original.setPixel(x,y,0xff000000|((y*3+x+1)<<16));
            ByteArrayOutputStream png=new ByteArrayOutputStream();
            original.compress(Bitmap.CompressFormat.PNG,100,png); original.recycle();
            JSONObject face=new JSONObject().put("uv",new JSONArray().put(n==3 ? 3 : 0).put(0))
                    .put("uv_size",new JSONArray().put(n==3 ? -3 : 3).put(2)).put("uv_rotation",turns[n]);
            JSONObject cube=new JSONObject().put("uv",new JSONObject().put("south",face));
            JSONObject desc=new JSONObject().put("texture_width",3).put("texture_height",2);
            JSONObject model=new JSONObject().put("description",desc).put("bones",new JSONArray()
                    .put(new JSONObject().put("cubes",new JSONArray().put(cube))));
            byte[] atlas=FaceTextureRotation.bake(Collections.singletonList(model),png.toByteArray());
            Bitmap output=BitmapFactory.decodeByteArray(atlas,0,atlas.length);
            int left=face.getJSONArray("uv").getInt(0),top=face.getJSONArray("uv").getInt(1);
            int width=face.getJSONArray("uv_size").getInt(0);
            for(int i=0;i<6;i++)if(((output.getPixel(left+i%width,top+i/width)>>16)&255)!=expected[n][i])
                throw new AssertionError("Wrong texel for turn "+turns[n]+" at "+i);
            if(face.has("uv_rotation") || desc.getInt("texture_height")!=output.getHeight())throw new AssertionError();
            output.recycle();
        }
        System.out.println("PASS atlas quarter turns, rectangular faces, signed UVs, dimensions");
    }
}
