package org.ysm.bedrock;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/** 将 1.21 模型面上的 90 度 UV 旋转烘焙到 1.16 可用的材质图集。 */
final class FaceTextureRotation {
    static boolean supported(String version) {
        return "1.12.0".equals(version) || "1.21.0".equals(version);
    }

    private static final class Face {
        final JSONObject uv;
        final double width, height;
        final int turn;
        int x, y, w, h, left, top, sourceW, sourceH;

        Face(JSONObject uv, JSONObject desc, int angle) throws JSONException {
            this.uv = uv;
            width = desc.getDouble("texture_width");
            height = desc.getDouble("texture_height");
            turn = angle;
        }

        void measure(int atlasW, int atlasH) throws Exception {
            JSONArray origin = uv.getJSONArray("uv"), span = uv.getJSONArray("uv_size");
            x = pixel(origin.getDouble(0) * atlasW / width);
            y = pixel(origin.getDouble(1) * atlasH / height);
            sourceW = pixel((origin.getDouble(0) + span.getDouble(0)) * atlasW / width) - x;
            sourceH = pixel((origin.getDouble(1) + span.getDouble(1)) * atlasH / height) - y;
            if (Math.min(x, x + sourceW) < 0
                    || Math.max(x, x + sourceW) > atlasW
                    || Math.min(y, y + sourceH) < 0
                    || Math.max(y, y + sourceH) > atlasH) throw new IOException("旋转面 UV 超出材质");
            w = Math.abs(turn == 180 ? sourceW : sourceH);
            h = Math.abs(turn == 180 ? sourceH : sourceW);
        }

        private int pixel(double value) throws IOException {
            if (!Double.isFinite(value) || Math.abs(value - Math.rint(value)) > 0.001)
                throw new IOException("旋转面 UV 未对齐原始纹素");
            return (int) Math.rint(value);
        }

        void draw(Bitmap source, Bitmap target) throws JSONException {
            int[] row = new int[w];
            for (int j = 0; j < h; j++) {
                for (int i = 0; i < w; i++) {
                    int u = turn == 90 ? j : turn == 180 ? w - 1 - i : h - 1 - j;
                    int v = turn == 90 ? w - 1 - i : turn == 180 ? h - 1 - j : i;
                    row[i] =
                            source.getPixel(
                                    sourceW > 0 ? x + u : x - 1 - u,
                                    sourceH > 0 ? y + v : y - 1 - v);
                }
                if (w > 0) target.setPixels(row, 0, w, left, top + j, w, 1);
            }
            uv.put(
                    "uv",
                    new JSONArray()
                            .put(left * width / source.getWidth())
                            .put(top * height / source.getHeight()));
            uv.put(
                    "uv_size",
                    new JSONArray()
                            .put(w * width / source.getWidth())
                            .put(h * height / source.getHeight()));
            uv.remove("uv_rotation");
        }
    }

    static byte[] bake(List<JSONObject> models, byte[] png) throws Exception {
        List<Face> faces = new ArrayList<>();
        for (JSONObject model : models) {
            JSONArray bones = model.getJSONArray("bones");
            for (int b = 0; b < bones.length(); b++) {
                JSONArray cubes = bones.getJSONObject(b).optJSONArray("cubes");
                for (int c = 0; cubes != null && c < cubes.length(); c++) {
                    JSONObject sides = cubes.getJSONObject(c).optJSONObject("uv");
                    if (sides == null) continue;
                    for (Iterator<String> it = sides.keys(); it.hasNext(); ) {
                        JSONObject uv = sides.optJSONObject(it.next());
                        if (uv == null || !uv.has("uv_rotation")) continue;
                        double degrees = uv.getDouble("uv_rotation");
                        if (!Double.isFinite(degrees) || degrees % 90 != 0)
                            throw new IOException("无效的面 UV 旋转 " + degrees);
                        int angle = (int) ((degrees % 360 + 360) % 360);
                        if (angle == 0) uv.remove("uv_rotation");
                        else faces.add(new Face(uv, model.getJSONObject("description"), angle));
                    }
                }
            }
        }
        if (faces.isEmpty()) return png;
        Bitmap source = BitmapFactory.decodeByteArray(png, 0, png.length), target = null;
        if (source == null) throw new IOException("无法读取旋转 UV 的材质");
        try {
            int width = source.getWidth(),
                    height = source.getHeight(),
                    left = 0,
                    top = height,
                    rowHeight = 0;
            for (Face face : faces) {
                face.measure(width, height);
                if (face.w > width) throw new IOException("旋转面宽于目标图集");
                if (left + face.w > width) {
                    top += rowHeight;
                    left = 0;
                    rowHeight = 0;
                }
                face.left = left;
                face.top = top;
                left += face.w;
                rowHeight = Math.max(rowHeight, face.h);
            }
            int factor = (top + rowHeight + height - 1) / height,
                    outputHeight = Math.multiplyExact(height, factor);
            if ((long) width * outputHeight > 16 * 1024 * 1024)
                throw new IOException("旋转 UV 图集超过 16 百万像素");
            target = Bitmap.createBitmap(width, outputHeight, Bitmap.Config.ARGB_8888);
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                source.getPixels(row, 0, width, 0, y, width, 1);
                target.setPixels(row, 0, width, 0, y, width, 1);
            }
            for (Face face : faces) face.draw(source, target);
            for (JSONObject model : models) {
                JSONObject desc = model.getJSONObject("description");
                desc.put("texture_height", desc.getDouble("texture_height") * factor);
                JSONArray bones = model.getJSONArray("bones");
                for (int b = 0; b < bones.length(); b++) {
                    JSONObject mesh = bones.getJSONObject(b).optJSONObject("poly_mesh");
                    if (mesh == null || !mesh.optBoolean("normalized_uvs", false)) continue;
                    JSONArray uvs = mesh.getJSONArray("uvs");
                    for (int i = 0; i < uvs.length(); i++) {
                        JSONArray pair = uvs.getJSONArray(i);
                        pair.put(1, pair.getDouble(1) / factor);
                    }
                }
            }
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            if (!target.compress(Bitmap.CompressFormat.PNG, 100, encoded))
                throw new IOException("无法保存 UV 图集");
            return encoded.toByteArray();
        } finally {
            source.recycle();
            if (target != null) target.recycle();
        }
    }
}
