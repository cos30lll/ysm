package org.ysm.bedrock;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Run with optional pairs of imported model directories and wheel clip names. */
public final class PreviewWheelPoseCheck {
    private static JSONObject read(Path path) throws Exception {
        return new JSONObject(Files.readString(path));
    }

    private static void write(Path path, String text) throws Exception {
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

    private static DataInputStream frames(Path model, String name) throws Exception {
        Class<?> type = Class.forName(MenuPreviewPoses.class.getName() + "$Bank");
        Constructor<?> constructor = type.getDeclaredConstructor(File.class, String.class, ModelActions.Selection.class);
        constructor.setAccessible(true);
        Object bank = constructor.newInstance(model.toFile(), name, null);
        Method write = type.getDeclaredMethod("write", DataOutputStream.class, int.class);
        write.setAccessible(true);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        write.invoke(bank, new DataOutputStream(buffer), 0);
        DataInputStream result = new DataInputStream(new ByteArrayInputStream(buffer.toByteArray()));
        if (result.readInt() != 0x59535031) throw new AssertionError("Invalid pose header");
        return result;
    }

    private static float[] bone(DataInputStream input) throws IOException {
        int mask = input.readUnsignedShort();
        float[] pose = {0, 0, 0, 0, 0, 0, 1, 1, 1};
        for (int i = 0; i < pose.length; i++) if ((mask & (1 << i)) != 0) pose[i] = input.readFloat();
        return pose;
    }

    private static void equal(float[] actual, float[] expected, String detail) {
        if (!Arrays.equals(actual, expected)) throw new AssertionError(detail + " " + Arrays.toString(actual));
    }

    private static void fixture() throws Exception {
        Path root = Files.createTempDirectory("ysm-wheel-pose");
        try {
            write(root.resolve("models/entity/ysm_player.geo.json"),
                    "{'minecraft:geometry':[{'bones':[{'name':'arm'},{'name':'leg'}]}]}");
            write(root.resolve("YSM-model-metadata.json"), "{'ysm_actions':{'clips':{'pose':1}}}");
            for (String mode : Arrays.asList("absent", "true", "false", "inactive")) {
                JSONObject clips = new JSONObject("{'idle':{'bones':{'arm':{'position':2},'leg':{'position':4}}},"
                        + "'parallel0':{'bones':{'arm':{'scale':3}}},'pose':{'bones':{'arm':{'rotation':7}}}}");
                JSONObject wheel = clips.getJSONObject("pose");
                if (!mode.equals("absent")) wheel.put("override_previous_animation", !mode.equals("false"));
                if (mode.equals("inactive")) wheel.put(TexturePreviewAnimation.slotConditionKey, 0);
                write(root.resolve("presentation/animations.json"), new JSONObject().put("animations", clips).toString());
                try (DataInputStream in = frames(root, "pose")) {
                    if (in.readInt() != 2 || in.readInt() != 31) throw new AssertionError("Fixture dimensions");
                    boolean additive = mode.equals("false") || mode.equals("inactive");
                    float r = mode.equals("inactive") ? 0 : 7, p = additive ? 2 : 0, s = additive ? 3 : 1;
                    equal(bone(in), new float[]{r,r,r,p,p,p,s,s,s}, mode + " arm");
                    equal(bone(in), new float[]{0,0,0,4,4,4,1,1,1}, mode + " leg");
                }
            }
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)
                    Files.delete(path);
            }
        }
    }

    private static int authored(Path model, String name) throws Exception {
        JSONObject source = PreviewPresentation.read(model.toFile()).animations.getJSONObject(name);
        if (!source.optBoolean("override_previous_animation", true))
            throw new IllegalArgumentException("Expected an overriding wheel clip: " + name);
        JSONObject metadata = read(model.resolve("YSM-model-metadata.json"));
        if (!metadata.getJSONObject("ysm_actions").getJSONObject("clips").has(name)) throw new AssertionError(name);
        JSONArray skeleton = read(model.resolve("models/entity/ysm_player.geo.json"))
                .getJSONArray("minecraft:geometry").getJSONObject(0).getJSONArray("bones");
        TexturePreviewAnimation track = TexturePreviewAnimation.parse(source, new PreviewPoseInputs(metadata, false));
        JSONObject tracks = source.getJSONObject("bones");
        int checked = 0;
        try (DataInputStream in = frames(model, name)) {
            if (in.readInt() != skeleton.length() || in.readInt() != 31) throw new AssertionError("Frame dimensions");
            for (int frame = 0; frame <= 30; frame++) {
                for (int i = 0; i < skeleton.length(); i++) {
                    float[] observed = bone(in);
                    String key = skeleton.getJSONObject(i).getString("name");
                    JSONObject authored = tracks.optJSONObject(key);
                    if (authored == null || authored.toString().toLowerCase(Locale.ROOT).contains("random")) continue;
                    float[] expected = new float[9];
                    track.sample(key, frame / 15.0, expected);
                    equal(observed, expected, name + " " + key + " frame " + frame);
                    checked++;
                }
            }
        }
        if (checked == 0) throw new AssertionError("No matching authored bones in " + name);
        return checked;
    }

    public static void main(String[] args) throws Exception {
        if (args.length % 2 != 0) throw new IllegalArgumentException("Pass model-directory / clip-name pairs");
        fixture();
        int checked = 0;
        for (int i = 0; i < args.length; i += 2) checked += authored(Paths.get(args[i]), args[i+1]);
        System.out.println("Passed four wheel composition modes and " + checked + " authored bone frames.");
    }
}
