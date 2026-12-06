package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/** Verify per-vertex arm binding against the output of the upstream binary decoder. */
final class ArmMeshCheck {
    static int vertices(File archive, File temporary, JSONArray geometries) throws Exception {
        File source = Files.createTempDirectory(temporary.toPath(), "mesh-check").toFile();
        BinaryModels.stage(archive, source);
        if (!new File(source, "arm.json").isFile()) return 0;
        String json = new String(Files.readAllBytes(new File(source, "arm.json").toPath()), StandardCharsets.UTF_8);
        JSONArray authored = new JSONObject(json).getJSONArray("minecraft:geometry").getJSONObject(0).getJSONArray("bones");
        Map<String, JSONObject> original = index(authored);
        if (geometries.length() < 2) return 0;
        Map<String, JSONObject> mapped = index(geometries.getJSONObject(1).getJSONArray("bones"));
        int count = 0;
        for (Map.Entry<String, JSONObject> entry : original.entrySet()) {
            String name = entry.getKey(), root = name;
            while (original.containsKey(root) && !root.equalsIgnoreCase("leftArm") && !root.equalsIgnoreCase("rightArm")) {
                root = original.get(root).optString("parent", "");
            }
            if (!original.containsKey(root)) continue;
            JSONObject mesh = entry.getValue().optJSONObject("poly_mesh");
            if (mesh == null) continue;
            boolean left = root.equalsIgnoreCase("leftArm");
            JSONArray pivot = original.get(root).getJSONArray("pivot");
            double[] shift = {(left ? 5 : -5) - pivot.getDouble(0), 22 - pivot.getDouble(1), -pivot.getDouble(2)};
            String mappedName = name.equals(root) ? left ? "leftArm" : "rightArm" : name;
            JSONObject out = mapped.get(mappedName).getJSONObject("poly_mesh");
            for (String field : new String[]{"normals", "uvs", "polys"}) {
                if (!sameValues(mesh.getJSONArray(field), out.getJSONArray(field))) throw new AssertionError(field);
            }
            JSONArray before = mesh.getJSONArray("positions"), after = out.getJSONArray("positions");
            if (before.length() != after.length()) throw new AssertionError("vertex count");
            for (int i=0; i<before.length(); i++) {
                for (int axis=0; axis<3; axis++) {
                    double expected = before.getJSONArray(i).getDouble(axis) + shift[axis];
                    if (Math.abs(after.getJSONArray(i).getDouble(axis)-expected)>1e-7) throw new AssertionError("arm vertex");
                }
            }
            count += before.length();
        }
        return count;
    }

    private static boolean sameValues(JSONArray first, JSONArray second) throws Exception {
        if (first.length() != second.length()) return false;
        for (int i = 0; i < first.length(); i++) {
            if (first.optJSONArray(i) != null) {
                if (!sameValues(first.getJSONArray(i), second.getJSONArray(i))) return false;
            } else if (first.getDouble(i) != second.getDouble(i)) return false;
        }
        return true;
    }

    private static Map<String,JSONObject> index(JSONArray bones) throws Exception {
        Map<String,JSONObject> result = new HashMap<>();
        for (int i=0;i<bones.length();i++) {
            JSONObject bone = bones.getJSONObject(i);
            result.put(bone.getString("name"),bone);
        }
        return result;
    }
}

