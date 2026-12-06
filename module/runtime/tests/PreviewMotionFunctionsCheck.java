package org.ysm.bedrock;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Reads real catalog pose frames for NaytoTime's original nt_hair branches at neutral player inputs. */
public final class PreviewMotionFunctionsCheck {
    public static void main(String[] args) throws Exception {
        checkClockDrivenSpring();
        Path root = Paths.get(args[0]);
        JSONObject clips = PreviewPresentation.read(root.toFile()).animations;
        JSONObject tracks = clips.getJSONObject("pre_parallel1").getJSONObject("bones");
        JSONArray skeleton = new JSONObject(Files.readString(root.resolve("models/entity/ysm_player.geo.json")))
                .getJSONArray("minecraft:geometry").getJSONObject(0).getJSONArray("bones");
        Class<?> type = Class.forName(MenuPreviewPoses.class.getName() + "$Bank");
        Constructor<?> make = type.getDeclaredConstructor(File.class, String.class, ModelActions.Selection.class);
        Method write = type.getDeclaredMethod("write", DataOutputStream.class, int.class);
        make.setAccessible(true);
        write.setAccessible(true);
        Map<Integer, List<Float>> seen = new HashMap<>();
        int checked = 0;
        try (AutoCloseable bank = (AutoCloseable) make.newInstance(root.toFile(), "@default", null)) {
            for (int block : new int[]{0, 1, 9, 0, 9, 1}) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                write.invoke(bank, new DataOutputStream(buffer), block);
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(buffer.toByteArray()));
                if (in.readInt() != 0x59535031 || in.readInt() != skeleton.length() || in.readInt() != 31)
                    throw new AssertionError("Wrong frame header");
                List<Float> samples = new ArrayList<>();
                for (int j = 0; j < 31; j++) {
                    int tick = (int)Math.floor(((block * 30 + j) / 15.0f) * 20f);
                    double wave = 5 * Math.cos(Math.toRadians(6 * tick));
                    for (int i = 0; i < skeleton.length(); i++) {
                        String name = skeleton.getJSONObject(i).getString("name");
                        int mask = in.readUnsignedShort();
                        float[] pose = {0,0,0,0,0,0,1,1,1};
                        for (int axis = 0; axis < 9; axis++) if ((mask & (1 << axis)) != 0) pose[axis] = in.readFloat();
                        if (!name.equals("BackHairLeftPart")) continue;
                        String expression = tracks.getJSONObject(name).getJSONArray("rotation").getString(0);
                        if (!expression.replace(" ", "").equals("-fn.nt_hair(0,-1,0,0.2,0.3)"))
                            throw new AssertionError("Unexpected source " + expression);
                        if (Math.abs(pose[0] - 0.02 * wave) > 0.001 || Math.abs(pose[2] + 0.2 * wave) > 0.001)
                            throw new AssertionError("Frame " + tick + " rotation " + Arrays.toString(pose));
                        samples.add(pose[0]);
                        samples.add(pose[2]);
                        checked++;
                    }
                }
                List<Float> previous = seen.put(block, samples);
                if (previous != null && !previous.equals(samples)) throw new AssertionError("Seek mismatch");
            }
        }
        if (checked != 186) throw new AssertionError("Missing hair bone");
        System.out.println("Passed " + checked + " real catalog hair poses, including repeated reverse and forward seeks.");
    }

    private static void checkClockDrivenSpring() throws Exception {
        Path root = Files.createTempDirectory("ysm-preview-spring");
        Path file = root.resolve(BoneFunctionSamples.file);
        try {
            Files.createDirectories(file.getParent());
            JSONObject declaration = new JSONObject()
                    .put("names", new JSONArray().put("bounce"))
                    .put("bodies", new JSONArray().put("return ysm.second_order('bounce', math.sin(query.time_stamp*6), 1, 0.5, 0);"))
                    .put("preview_motion", new JSONArray().put("fn.bounce()"));
            Files.writeString(file, declaration.toString());
            try (PreviewBoneFunctions motion = PreviewBoneFunctions.read(root.toFile())) {
                PreviewExpression.Value actual = motion.value(motion.lower("fn.bounce()"));
                motion.start();
                ControllerSpringState reference = new ControllerSpringState();
                double atTwenty = 0;
                for (int frame = 0; frame <= 60; frame++) {
                    if (frame != 0) reference.advance(1f / 15);
                    int tick = (int)Math.floor(frame / 15f * 20f);
                    float target = (float)Math.sin(Math.toRadians(tick * 6));
                    float expected = reference.sample("bounce", target, 1, 0.5f, 0);
                    motion.frame(frame, 15);
                    double sampled = actual.at(0,0);
                    if (Math.abs(sampled - expected) > 0.0001) throw new AssertionError("Spring frame " + frame);
                    if (frame == 20) atTwenty = sampled;
                }
                motion.frame(9000, 15);
                double far = actual.at(0,0);
                motion.frame(20, 15);
                if (atTwenty == 0 || actual.at(0,0) != atTwenty) throw new AssertionError("Rewind spring");
                motion.frame(9000, 15);
                if (actual.at(0,0) != far) throw new AssertionError("Jump spring");
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.getParent());
            Files.deleteIfExists(root);
        }
    }
}
