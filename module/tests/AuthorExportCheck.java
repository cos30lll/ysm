package org.ysm.bedrock;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.List;
import org.json.JSONObject;

/** Run against a disposable copy of the CC0 Default Boy author's directory on Android. */
final class AuthorExportCheck {
    static File run(File author, File output, File cache, InputStream stock) throws Exception {
        Files.write(new File(author,"EXTRA-NOTICE.txt").toPath(), new byte[]{65,10,0,90});
        byte[] sound = new byte[]{'R','I','F','F',38,0,0,0,'W','A','V','E','f','m','t',' ',16,0,0,0,
                1,0,1,0,0x40,0x1f,0,0,(byte)0x80,0x3e,0,0,2,0,16,0,'d','a','t','a',2,0,0,0,0,0};
        File audio = new File(author,"sounds/exportcue.wav");
        Files.createDirectories(audio.getParentFile().toPath());
        Files.write(audio.toPath(),sound);
        File clipFile = new File(author,"animations/main.animation.json");
        JSONObject animation = new JSONObject(new String(Files.readAllBytes(clipFile.toPath()),StandardCharsets.UTF_8));
        animation.getJSONObject("animations").getJSONObject("idle").put("sound_effects",
                new JSONObject().put("0.0",new JSONObject().put("effect","exportcue")));
        Files.write(clipFile.toPath(), animation.toString().getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream stockBytes = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (int n; (n = stock.read(block)) != -1;) stockBytes.write(block, 0, n);
        File created = AuthorModelExport.export(author,output,AuthorModelExport.Format.YSM);
        File zipped = AuthorModelExport.export(author, output, AuthorModelExport.Format.ZIP);
        List<File> variants = LooseModelImporter.convert(new ByteArrayInputStream(stockBytes.toByteArray()),java.util.Collections.emptyMap(), created, cache);
        List<File> zipVariants = LooseModelImporter.convert(new ByteArrayInputStream(stockBytes.toByteArray()),java.util.Collections.emptyMap(), zipped, cache);
        if (!variants.equals(zipVariants)) throw new AssertionError("ZIP and YSM must reconstruct the same model and skins");
        if (variants.size()!=2) throw new AssertionError("Expected both exported textures");
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(sound)) {
            hash.append(String.format(java.util.Locale.ROOT,"%02x", b & 255));
        }
        for (File variant : variants) {
            File cue = new File(variant,"audio/"+hash);
            if (!java.util.Arrays.equals(sound,Files.readAllBytes(cue.toPath()))) throw new AssertionError("Authored sound lost");
        }
        Files.write(new File(author,"another.ysm").toPath(), new byte[]{0});
        try {
            AuthorModelExport.export(author,output,AuthorModelExport.Format.YSM);
            throw new AssertionError("Accepted a nested published artifact");
        } catch (java.io.IOException expected) {
            if (!expected.getMessage().contains("another.ysm")) throw expected;
        }
        if (output.list().length!=2) throw new AssertionError("Partial output after rejection");
        return created;
    }
}

