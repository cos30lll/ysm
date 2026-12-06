package org.ysm.bedrock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.*;

/** Check both routes and blend times of the original 18_wedding main controller. */
public final class CodedControllerPackCheck {
    public static void main(String[] args) throws Exception {
        File pack;
        try (FileInputStream stock = new FileInputStream(args[0])) {
            pack=LooseModelImporter.convert(stock,java.util.Collections.emptyMap(),new File(args[1]),new File(args[2])).get(0);
        }
        JSONObject meta=json(pack,"YSM-model-metadata.json");
        JSONObject states=json(pack,AuthorControllers.path).getJSONObject("animation_controllers")
                .getJSONObject("controller.animation.ysm_coded_main").getJSONObject("states");
        JSONObject base=states.getJSONObject("default"), override=states.getJSONObject("author");
        if (Math.abs(base.getDouble("blend_transition")-.2)>1e-6 ||
                Math.abs(override.getDouble("blend_transition")-.1)>1e-6 ||
                meta.getJSONArray("ysm_coded_base").length()!=base.getJSONArray("animations").length() ||
                !base.getJSONArray("transitions").getJSONObject(0).getString("author").contains("variable.ysm_input_vertical") ||
                !json(pack,"animations/ysm_player.animation.json").getJSONObject("animations").has(meta.getString("ysm_coded_main_clip")))
            throw new AssertionError(states);
        System.out.println("PASS imported official Wedding walkBack, ordinary poses, both fade durations and direction predicate");
    }
    private static JSONObject json(File root,String name) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(new File(root,name).toPath()),StandardCharsets.UTF_8));
    }
}
