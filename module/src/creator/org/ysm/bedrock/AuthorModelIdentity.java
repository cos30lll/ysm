package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 按 3ec7068 版 ModelParser.scanModelHash 的资源角色和编码顺序计算 ModelId。 */
final class AuthorModelIdentity {
    private static final String[] animations = {
        "main",
        "arm",
        "fp_arm",
        "extra",
        "tac",
        "carryon",
        "parcool",
        "swem",
        "slashblade",
        "tlm",
        "immersive_melodies",
        "irons_spell_books"
    };
    private final Directory source;
    private final Map<String, Map<String, byte[]>> roles = new TreeMap<>();
    private int count;
    private long total;

    private AuthorModelIdentity(Directory source) {
        this.source = source;
    }

    static String read(File author, File cache) throws Exception {
        try (Directory source = new Directory(author.toPath())) {
            AuthorModelIdentity model = new AuthorModelIdentity(source);
            String declared = model.collect();
            if (declared != null) return declared;
            Path encoding = Files.createTempFile(cache.toPath(), "ysm-model-id-", ".tmp");
            try {
                model.write(encoding);
                return "hash:"
                        + BinaryModels.blake3File(
                                encoding.toString().getBytes(StandardCharsets.UTF_8));
            } finally {
                Files.deleteIfExists(encoding);
            }
        }
    }

    private String collect() throws Exception {
        byte[] raw = add("manifest", "ysm.json");
        String text = new String(raw, StandardCharsets.UTF_8);
        JSONObject manifest = new JSONObject(text.startsWith("\ufeff") ? text.substring(1) : text);
        String declared = declaredId(manifest);
        JSONObject files = manifest.getJSONObject("files"), player = files.getJSONObject("player");
        JSONObject models = player.getJSONObject("model");
        add("model", models.getString("main"));
        add("model", models.getString("arm"));
        JSONObject animations = player.optJSONObject("animation");
        if (animations != null) {
            for (String key : AuthorModelIdentity.animations)
                if (animations.has(key)) add("animation", animations.getString(key));
        }
        JSONArray controls = player.optJSONArray("animation_controllers");
        for (int i = 0; controls != null && i < controls.length(); i++)
            add("controller", controls.getString(i));
        Object input = player.get("texture");
        JSONArray skins =
                input instanceof JSONArray ? (JSONArray) input : new JSONArray().put(input);
        for (int i = 0; i < skins.length(); i++) texture(skins.get(i));
        for (String kind : new String[] {"projectiles", "vehicles"}) {
            Object group = files.opt(kind);
            if (group instanceof JSONObject) {
                JSONObject entries = (JSONObject) group;
                for (Iterator<String> it = entries.keys(); it.hasNext(); )
                    replacement(entries.getJSONObject(it.next()), true);
            } else if (group instanceof JSONArray) {
                JSONArray entries = (JSONArray) group;
                for (int i = 0; i < entries.length(); i++)
                    replacement(entries.optJSONObject(i), false);
            }
        }
        replacement(files.optJSONObject("arrow"), false);
        JSONObject properties = manifest.optJSONObject("properties");
        if (properties != null) {
            referenced("gui-foreground", properties, "gui_foreground");
            referenced("gui-background", properties, "gui_background");
            for (String role : new String[] {"icon", "thumbnail"}) {
                String ref = properties.optString(role, "");
                if (!ref.trim().isEmpty() && source.hasFile(ref)) add(role, ref);
            }
        }
        JSONObject metadata = manifest.optJSONObject("metadata");
        JSONArray authors = metadata == null ? null : metadata.optJSONArray("authors");
        for (int i = 0; authors != null && i < authors.length(); i++)
            referenced("avatar", authors.getJSONObject(i), "avatar");
        tree(
                "sound",
                directory(files, "sound_path", directory(player, "sound_path", "sounds")),
                "");
        tree("molang-func", directory(files, "function_path", "functions"), ".molang");
        tree("language", directory(files, "language_path", "lang"), ".json");
        return declared;
    }

    static String declaredId(JSONObject root) throws Exception {
        if (!root.has("owner") && !root.has("name") && !root.has("sem-ver")) return null;
        String owner = string(root, "owner"), name = string(root, "name");
        String identifier = "[a-zA-Z_-][0-9a-zA-Z_-]{0,31}";
        if (!owner.matches(identifier) || !name.matches(identifier))
            throw new IOException("无效的模型 owner/name");
        if (!root.has("sem-ver")) return owner + "/" + name;
        String version = string(root, "sem-ver");
        String number = "(?:0|[1-9][0-9]*)";
        String part = "(?:0|[1-9][0-9]*|[0-9A-Za-z-]*[A-Za-z-][0-9A-Za-z-]*)";
        String format =
                number
                        + "\\."
                        + number
                        + "\\."
                        + number
                        + "(?:-"
                        + part
                        + "(?:\\."
                        + part
                        + ")*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?";
        if (version.length() > 128 || !version.matches(format))
            throw new IOException("无效的模型 sem-ver");
        return owner + "/" + name + "@" + version;
    }

    private static String string(JSONObject object, String field) throws Exception {
        Object value = object.opt(field);
        if (!(value instanceof String)) throw new IOException("模型身份字段需要字符串 " + field);
        return (String) value;
    }

    private void texture(Object ref) throws Exception {
        if (ref instanceof JSONObject) {
            JSONObject maps = (JSONObject) ref;
            add("texture", string(maps, "uv"));
            referenced("texture/normal", maps, "normal");
            referenced("texture/specular", maps, "specular");
        } else if (ref instanceof String) add("texture", (String) ref);
        else throw new IOException("缺少模型材质路径");
    }

    private void replacement(JSONObject target, boolean keyed) throws Exception {
        if (target == null) return;
        JSONArray matches = target.optJSONArray("match");
        if (!keyed && (matches == null || matches.length() == 0)) return;
        add("model", string(target, "model"));
        referenced("animation", target, "animation");
        referenced("controller", target, "controller");
        texture(target.get("texture"));
    }

    private void referenced(String role, JSONObject item, String field) throws Exception {
        if (item.isNull(field)) return;
        String path = string(item, field);
        if (!path.trim().isEmpty()) add(role, path);
    }

    private static String directory(JSONObject object, String field, String fallback) {
        String path = object.optString(field, "");
        if (path.trim().isEmpty()) return fallback;
        return path.replace('\\', '/').replaceAll("^/+|/+$", "");
    }

    private void tree(String role, String directory, String extension) throws Exception {
        String prefix = directory.isEmpty() ? "" : directory + "/";
        for (String name : source.listFiles(directory)) {
            if (name.toLowerCase(Locale.ROOT).endsWith(extension)) add(role, prefix + name);
        }
        for (String child : source.listDirectories(directory))
            tree(role, prefix + child, extension);
    }

    private byte[] add(String role, String path) throws Exception {
        if (path.indexOf('\\') >= 0
                || path.indexOf(0) >= 0
                || path.matches("^[A-Za-z]:/.*")
                || !StandardCharsets.UTF_8.newEncoder().canEncode(path))
            throw new IOException("无效的模型资源路径 " + path);
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals(".."))
                throw new IOException("无效的模型资源路径 " + path);
        }
        Map<String, byte[]> paths =
                roles.computeIfAbsent(role, k -> new TreeMap<>(AuthorModelIdentity::compareUtf8));
        if (paths.containsKey(path)) return paths.get(path);
        byte[] bytes = source.getFile(path);
        if (bytes == null) throw new IOException("缺少 " + role + " 文件 " + path);
        total += bytes.length;
        if (++count > 4096 || total > 128L * 1024 * 1024) throw new IOException("作者目录超出资源上限");
        paths.put(path, bytes);
        return bytes;
    }

    private static int compareUtf8(String a, String b) {
        // Valid Unicode scalar values have the same order as unsigned UTF-8.
        int left = 0, right = 0;
        while (left < a.length() && right < b.length()) {
            int x = a.codePointAt(left), y = b.codePointAt(right);
            if (x != y) return Integer.compare(x, y);
            left += Character.charCount(x);
            right += Character.charCount(y);
        }
        return Integer.compare(a.length() - left, b.length() - right);
    }

    private void write(Path output) throws IOException {
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(output))) {
            littleEndian(out, count, 4);
            for (Map.Entry<String, Map<String, byte[]>> role : roles.entrySet()) {
                byte[] type = role.getKey().getBytes(StandardCharsets.US_ASCII);
                for (Map.Entry<String, byte[]> item : role.getValue().entrySet()) {
                    littleEndian(out, type.length, 4);
                    out.write(type);
                    byte[] path = item.getKey().getBytes(StandardCharsets.UTF_8);
                    littleEndian(out, path.length, 4);
                    out.write(path);
                    littleEndian(out, item.getValue().length, 8);
                    out.write(item.getValue());
                }
            }
        }
    }

    private static void littleEndian(OutputStream out, long value, int length) throws IOException {
        for (int i = 0; i < length; i++) out.write((int) (value >>> (8 * i)) & 255);
    }
}
