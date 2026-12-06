package org.ysm.bedrock;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;

/** Import five encodings of a known swatch through the author-directory path on Android. */
public final class AuthorTextureCheck {
    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        List<File> variants;
        try (FileInputStream stock=new FileInputStream(args[1])) {
            variants=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),new File(args[2]),new File(args[3]));
        }
        if(variants.size()!=5) throw new AssertionError("missing texture variants");
        for(File pack:variants) {
            Path root=pack.toPath();
            JSONObject meta=new JSONObject(new String(Files.readAllBytes(root.resolve("YSM-model-metadata.json")),StandardCharsets.UTF_8));
            String ref=meta.getString("ysm_texture_source");
            byte[] png=Files.readAllBytes(root.resolve("textures/entity/ysm/player.png"));
            Bitmap image=BitmapFactory.decodeByteArray(png,0,png.length);
            if(image==null || image.getWidth()!=64 || image.getHeight()!=64) throw new AssertionError(ref+" dimensions");
            int pixel=image.getPixel(12,20);
            image.recycle();
            int tolerance=ref.endsWith("jpg") || ref.endsWith("avif") ? 4 : 0;
            int[] rgb={42,103,188};
            for(int i=0;i<3;i++)
                if(Math.abs(((pixel>>(16-8*i))&255)-rgb[i])>tolerance) throw new AssertionError(ref+" color "+Integer.toHexString(pixel));
            if((pixel>>>24)!=255) throw new AssertionError(ref+" alpha");
            byte[] material=Files.readAllBytes(root.resolve("presentation/material/normal.png"));
            if(!Arrays.equals(material,Files.readAllBytes(root.resolve("presentation/material/specular.png"))))
                throw new AssertionError("same source must give the same normal and specular pixels");
            if(ref.endsWith("png") && !Arrays.equals(png,Files.readAllBytes(new File(args[2],ref).toPath())))
                throw new AssertionError("original PNG changed");
            System.out.println("PASS "+ref+" "+Integer.toHexString(pixel));
        }
        try {
            BinaryModels.texturePng(new byte[]{1,2,3});
            throw new AssertionError("invalid texture accepted");
        } catch(java.io.IOException expected) {}
    }
}
