package org.ysm.bedrock;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.BitSet;
import java.util.Iterator;

/** 为每种模型材质生成兼容基岩版资源格式的镂空、自发光与半透明绘制层。 */
final class LayeredModelMaterials {
    private static final String[] passes = {"lit", "glow", "blend", "glow_blend"};

    static void bind(JSONArray geometries, JSONObject entity, JSONObject controllers, byte[] png)
            throws JSONException {
        AlphaMask mask = AlphaMask.read(png);
        layer(geometries, entity, controllers, "controller.render.ysm.player", "ysm", mask);
        layer(
                geometries,
                entity,
                controllers,
                "controller.render.ysm.first_person",
                "ysm_arm",
                mask);
    }

    static boolean layer(
            JSONArray geometries,
            JSONObject entity,
            JSONObject controllers,
            String controller,
            String alias,
            AlphaMask mask)
            throws JSONException {
        JSONObject originalPass = controllers.optJSONObject(controller);
        if (originalPass == null) return false;
        JSONObject names = entity.getJSONObject("geometry");
        String target = names.getString(alias);
        JSONObject original = null;
        for (int i = 0; i < geometries.length(); ++i) {
            JSONObject geometry = geometries.getJSONObject(i);
            if (target.equals(geometry.getJSONObject("description").getString("identifier"))) {
                original = geometry;
                break;
            }
        }
        if (original == null) throw new JSONException("Missing YSM geometry " + target);
        JSONArray bones = original.getJSONArray("bones");
        if (mask == null) {
            boolean hasGlow = false;
            for (int i = 0; i < bones.length(); ++i)
                if (bones.getJSONObject(i).getString("name").startsWith("ysmGlow")) {
                    hasGlow = true;
                    break;
                }
            if (!hasGlow) return false;
        }

        JSONArray[] variants = new JSONArray[passes.length];
        boolean[] used = new boolean[passes.length];
        for (int i = 0; i < variants.length; ++i) variants[i] = new JSONArray();
        JSONObject description = original.getJSONObject("description");
        double width = description.optDouble("texture_width", 64);
        double height = description.optDouble("texture_height", 64);
        for (int i = 0; i < bones.length(); ++i) {
            JSONObject bone = bones.getJSONObject(i);
            int light = bone.getString("name").startsWith("ysmGlow") ? 1 : 0;
            JSONObject transforms = copy(bone);
            transforms.remove("cubes");
            transforms.remove("poly_mesh");
            transforms.remove("texture_meshes");
            JSONObject[] draws = new JSONObject[passes.length];
            for (int j = 0; j < draws.length; ++j) {
                draws[j] = copy(transforms);
                variants[j].put(draws[j]);
            }
            JSONArray cubes = bone.optJSONArray("cubes");
            for (int j = 0; cubes != null && j < cubes.length(); ++j) {
                JSONObject cube = cubes.getJSONObject(j);
                int group = light + (mask != null && mask.cube(cube, width, height) ? 2 : 0);
                JSONArray pieces = draws[group].optJSONArray("cubes");
                if (pieces == null) {
                    pieces = new JSONArray();
                    draws[group].put("cubes", pieces);
                }
                pieces.put(cube);
                used[group] = true;
            }
            JSONObject mesh = bone.optJSONObject("poly_mesh");
            if (mesh != null && mesh.length() != 0) {
                int group = light + (mask != null && mask.mesh(mesh, width, height) ? 2 : 0);
                draws[group].put("poly_mesh", mesh);
                used[group] = true;
            }
            JSONArray textureMeshes = bone.optJSONArray("texture_meshes");
            if (textureMeshes != null && textureMeshes.length() != 0) {
                int group = light + (mask != null ? 2 : 0);
                draws[group].put("texture_meshes", textureMeshes);
                used[group] = true;
            }
        }
        int count = 0;
        for (boolean present : used) if (present) ++count;
        if (count == 0 || (count == 1 && used[0])) return false;
        JSONArray active = entity.getJSONArray("render_controllers");
        int first = 0;
        while (first < active.length()
                && !controller.equals(active.opt(first))
                && (active.optJSONObject(first) == null
                        || !active.getJSONObject(first).has(controller))) ++first;
        if (first == active.length())
            throw new JSONException("Missing YSM render condition " + controller);
        JSONObject rule = active.optJSONObject(first);
        int slot = first;
        for (int group = 0; group < passes.length; ++group) {
            if (!used[group]) continue;
            String suffix = passes[group];
            JSONObject pass = copy(originalPass);
            if (count > 1) {
                String identifier = target + "." + suffix;
                geometries.put(
                        copy(original)
                                .put("description", copy(description).put("identifier", identifier))
                                .put("bones", variants[group]));
                names.put(alias + "_" + suffix, identifier);
                pass.put("geometry", "Geometry." + alias + "_" + suffix);
            }
            if ((group & 1) != 0) pass.put("ignore_lighting", true);
            if (group >= 2) {
                entity.getJSONObject("materials").put("ysm_blend", "slime_outer");
                pass.put(
                        "materials",
                        new JSONArray().put(new JSONObject().put("*", "Material.ysm_blend")));
            }
            String name = slot == first ? controller : controller + "." + suffix;
            controllers.put(name, pass);
            if (slot != first) {
                for (int i = active.length(); i > slot; --i) active.put(i, active.get(i - 1));
                active.put(
                        slot,
                        rule == null ? name : new JSONObject().put(name, rule.get(controller)));
            }
            ++slot;
        }
        return true;
    }

    static JSONObject copy(JSONObject source) throws JSONException {
        JSONObject result = new JSONObject();
        for (Iterator<String> keys = source.keys(); keys.hasNext(); ) {
            String key = keys.next();
            result.put(key, source.get(key));
        }
        return result;
    }

    /**
     * A set bit identifies a texel with alpha 1..254. Opaque texels and cutout holes retain the
     * stock pass.
     */
    static final class AlphaMask {
        final int width, height;
        final BitSet partial;

        AlphaMask(int width, int height, BitSet partial) {
            this.width = width;
            this.height = height;
            this.partial = partial;
        }

        static AlphaMask read(byte[] png) {
            BitmapFactory.Options info = new BitmapFactory.Options();
            info.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(png, 0, png.length, info);
            if (info.outWidth <= 0 || info.outHeight <= 0)
                throw new IllegalArgumentException("Invalid PNG dimensions");
            // Avoid a second full-size image allocation for exceptionally large author atlases.
            if ((long) info.outWidth * info.outHeight > 16 * 1024 * 1024)
                return new AlphaMask(0, 0, null);
            Bitmap skin = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (skin == null) throw new IllegalArgumentException("Cannot decode YSM skin");
            try {
                if (!skin.hasAlpha()) return null;
                int w = skin.getWidth(), h = skin.getHeight();
                BitSet bits = new BitSet();
                int[] row = new int[w];
                for (int y = 0; y < h; ++y) {
                    skin.getPixels(row, 0, w, 0, y, w, 1);
                    for (int x = 0; x < w; ++x) {
                        int alpha = row[x] >>> 24;
                        if (alpha > 0 && alpha < 255) bits.set(y * w + x);
                    }
                }
                return bits.isEmpty() ? null : new AlphaMask(w, h, bits);
            } finally {
                skin.recycle();
            }
        }

        boolean region(double x, double y, double dx, double dy, double unitX, double unitY) {
            if (partial == null || unitX <= 0 || unitY <= 0) return true;
            double x0 = Math.min(x, x + dx) / unitX, x1 = Math.max(x, x + dx) / unitX;
            double y0 = Math.min(y, y + dy) / unitY, y1 = Math.max(y, y + dy) / unitY;
            if (x0 < 0 || y0 < 0 || x1 > 1 || y1 > 1) return true;
            int left = Math.min(width - 1, (int) Math.floor(x0 * width));
            int top = Math.min(height - 1, (int) Math.floor(y0 * height));
            int right = Math.max(left + 1, (int) Math.ceil(x1 * width));
            int bottom = Math.max(top + 1, (int) Math.ceil(y1 * height));
            for (int line = top; line < bottom; ++line) {
                int hit = partial.nextSetBit(line * width + left);
                if (hit < 0) return false;
                if (hit < line * width + right) return true;
            }
            return false;
        }

        boolean cube(JSONObject cube, double w, double h) throws JSONException {
            JSONArray size = cube.getJSONArray("size");
            double x = Math.abs(size.getDouble(0)),
                    y = Math.abs(size.getDouble(1)),
                    z = Math.abs(size.getDouble(2));
            JSONObject faces = cube.optJSONObject("uv");
            if (faces == null) {
                JSONArray uv = cube.optJSONArray("uv");
                double u = uv == null ? 0 : uv.getDouble(0), v = uv == null ? 0 : uv.getDouble(1);
                return region(u + z, v, 2 * x, z, w, h) || region(u, v + z, 2 * (x + z), y, w, h);
            }
            for (String side : new String[] {"north", "south", "east", "west", "up", "down"}) {
                JSONObject face = faces.optJSONObject(side);
                if (face == null) continue;
                JSONArray uv = face.optJSONArray("uv"), uvSize = face.optJSONArray("uv_size");
                double dx = ("east".equals(side) || "west".equals(side)) ? z : x;
                double dy = ("up".equals(side) || "down".equals(side)) ? z : y;
                if (region(
                        uv == null ? 0 : uv.getDouble(0),
                        uv == null ? 0 : uv.getDouble(1),
                        uvSize == null ? dx : uvSize.getDouble(0),
                        uvSize == null ? dy : uvSize.getDouble(1),
                        w,
                        h)) return true;
            }
            return false;
        }

        boolean mesh(JSONObject mesh, double w, double h) throws JSONException {
            JSONArray uv = mesh.optJSONArray("uvs");
            if (uv == null || uv.length() == 0) return true;
            double minX = Double.POSITIVE_INFINITY, minY = minX, maxX = -minX, maxY = -minX;
            for (int i = 0; i < uv.length(); ++i) {
                double x = uv.getJSONArray(i).getDouble(0), y = uv.getJSONArray(i).getDouble(1);
                minX = Math.min(x, minX);
                maxX = Math.max(x, maxX);
                minY = Math.min(y, minY);
                maxY = Math.max(y, maxY);
            }
            if (mesh.optBoolean("normalized_uvs")) {
                w = 1;
                h = 1;
            }
            return region(minX, minY, maxX - minX, maxY - minY, w, h);
        }
    }
}
