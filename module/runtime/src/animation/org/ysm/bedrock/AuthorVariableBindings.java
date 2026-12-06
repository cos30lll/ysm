package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 为作者动画共享的标量建立初值，统一骨骼通道和时间轴读写的变量名。切换模型后由初始化标记控制何时重置。 */
final class AuthorVariableBindings {
    private static final Pattern variablePattern =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(?:v|variable)\\.([a-z_][a-z_0-9]*(?:\\.[a-z_][a-z_0-9]*)*)"
                            + "|(?<![\\w.])((?:q|query)\\.is_local_player)(?![\\w.])(?:\\s*\\(\\s*\\))?"
                            + "|(?<![\\w.])(?:q|query)\\.position\\s*\\(\\s*([012])\\s*\\)",
                    Pattern.CASE_INSENSITIVE);
    private final Set<String> scalars = new LinkedHashSet<>(),
            explicitDefaults = new LinkedHashSet<>();
    private boolean fishing, leftShoulder, rightShoulder;
    // 家族查询也能识别缺少实际 Actor 的角色预览。
    static final String localPlayerQuery = "query.has_any_family('ysm:local_player')";
    private static final String positionGuard = "(query.has_any_family('ysm:has_actor')?";
    private static final Pattern zeroFallback =
            Pattern.compile("\\s*[-+]?(?:0+(?:\\.0*)?|\\.0+)\\s*(?=$|[);,}\\]])");
    private static final Pattern generatedDefault =
            Pattern.compile("v\\.([a-z_][a-z_0-9]*)=v\\.\\1\\?\\?0;");

    static void prepare(File stage) throws Exception {
        AuthorVariableBindings state = new AuthorVariableBindings();
        File playerFile = new File(stage, "entity/player.entity.json");
        JSONObject player = new JSONObject(ResourcePackStore.read(playerFile));
        JSONObject desc =
                player.getJSONObject("minecraft:client_entity").getJSONObject("description");
        // 空的 sound_effects 会使游戏拒绝整份玩家定义，只在存在声音事件时保留它。
        for (String optional : new String[] {"sound_effects", "particle_effects"}) {
            JSONObject aliases = desc.optJSONObject(optional);
            if (aliases != null && aliases.length() == 0) desc.remove(optional);
        }
        JSONObject scripts = desc.getJSONObject("scripts");
        for (String path :
                new String[] {
                    "animations/ysm_player.animation.json",
                    "animation_controllers/ysm_player.controllers.json"
                }) {
            File file = new File(stage, path);
            if (!file.isFile()) continue;
            JSONObject resource = new JSONObject(ResourcePackStore.read(file));
            if (state.visit(resource)) write(file, resource);
        }
        state.visit(scripts);
        state.scalars.removeAll(state.explicitDefaults);
        JSONArray previous = scripts.getJSONArray("pre_animation");
        for (int i = 0; i < previous.length(); i++) {
            String line = previous.optString(i);
            if (!line.startsWith("v.ysm_init_pending?{")) continue;
            Matcher initialized = generatedDefault.matcher(line);
            while (initialized.find()) state.scalars.remove(initialized.group(1));
        }
        if (!state.scalars.isEmpty()) state.initialize(scripts);
        if (state.fishing || state.leftShoulder || state.rightShoulder) {
            JSONArray pre = scripts.getJSONArray("pre_animation");
            java.util.Map<String, String> inputs = new java.util.LinkedHashMap<>();
            if (state.fishing)
                inputs.put("variable.ysm_is_fishing", "query.has_any_family('ysm:fishing')");
            if (state.leftShoulder) inputs.put(ShoulderExpressions.left, shoulder("l"));
            if (state.rightShoulder) inputs.put(ShoulderExpressions.right, shoulder("r"));
            // 索引零由模型激活标记占用。紧接着采样，可以在姿势输入写入之前取得原值。
            JSONArray ordered = new JSONArray();
            int first =
                    pre.length() > 0 && pre.optString(0).startsWith("variable.ysm_init_pending = ")
                            ? 1
                            : 0;
            if (first == 1) ordered.put(pre.get(0));
            for (java.util.Map.Entry<String, String> entry : inputs.entrySet())
                ordered.put(entry.getKey() + " = " + entry.getValue() + ";");
            for (int i = first; i < pre.length(); i++) {
                String line = pre.getString(i);
                for (java.util.Map.Entry<String, String> entry : inputs.entrySet())
                    line =
                            line.replace(entry.getKey() + " = 0;", "")
                                    .replace(entry.getKey() + " = " + entry.getValue() + ";", "");
                if (!line.trim().isEmpty()) ordered.put(line);
            }
            scripts.put("pre_animation", ordered);
        }
        write(playerFile, player);
    }

    private static String shoulder(String side) {
        String prefix = "query.has_any_family('ysm:shoulder/" + side;
        return prefix + "0') + 2*" + prefix + "1') + 4*" + prefix + "2')";
    }

    private boolean visit(Object parent) throws Exception {
        boolean changed = false;
        if (parent instanceof JSONObject) {
            JSONObject obj = (JSONObject) parent;
            for (Iterator<String> it = obj.keys(); it.hasNext(); ) {
                String key = it.next();
                Object value = obj.get(key);
                if (value instanceof String) {
                    String result = expression((String) value);
                    if (!result.equals(value)) {
                        obj.put(key, result);
                        changed = true;
                    }
                } else changed |= visit(value);
            }
        } else if (parent instanceof JSONArray) {
            JSONArray a = (JSONArray) parent;
            for (int i = 0; i < a.length(); i++) {
                Object value = a.get(i);
                if (value instanceof String) {
                    String result = expression((String) value);
                    if (!result.equals(value)) {
                        a.put(i, result);
                        changed = true;
                    }
                } else changed |= visit(value);
            }
        }
        return changed;
    }

    private String expression(String text) {
        Matcher m = variablePattern.matcher(text);
        StringBuffer out = null;
        while (m.find()) {
            if (m.group(3) != null) {
                if (text.startsWith(positionGuard, m.start() - positionGuard.length())) continue;
                if (out == null) out = new StringBuffer();
                m.appendReplacement(out, positionGuard + "q.position(" + m.group(3) + "):0)");
                continue;
            }
            if (m.group(2) != null) {
                if (out == null) out = new StringBuffer();
                m.appendReplacement(out, localPlayerQuery);
                continue;
            }
            if (m.group(1) == null) continue;
            String name = m.group(1).toLowerCase(Locale.ROOT);
            if (name.equals("ysm_is_fishing")) fishing = true;
            if (name.equals("ysm_left_shoulder_colour")) leftShoulder = true;
            if (name.equals("ysm_right_shoulder_colour")) rightShoulder = true;
            if (name.startsWith("roaming.") && name.indexOf('.', "roaming.".length()) < 0) {
                // 导入器已把玩家处理器映射到这组标量。骨骼通道和时间轴赋值共用相同的变量名。
                name = "ysm_roaming_" + name.substring("roaming.".length());
                if (out == null) out = new StringBuffer();
                m.appendReplacement(out, "v." + name);
            }
            if (name.indexOf('.') >= 0
                    || (name.startsWith("ysm")
                            && !name.startsWith("ysm_roaming_")
                            && !name.startsWith("ysm_controller_spring_"))) continue;
            int end = m.end();
            while (end < text.length() && Character.isWhitespace(text.charAt(end))) end++;
            if (text.startsWith("??", end)) {
                // 一个片段的可选零值可能被另一片段直接读取，需提前建槽。其他后备值可能用来区分缺失状态，必须保留。
                if (!zeroFallback.matcher(text).region(end + 2, text.length()).lookingAt())
                    explicitDefaults.add(name);
            } else if (end >= text.length()
                    || text.charAt(end) != '='
                    || text.startsWith("==", end)) scalars.add(name);
        }
        return out == null ? text : m.appendTail(out).toString();
    }

    private void initialize(JSONObject scripts) throws Exception {
        JSONArray init = scripts.optJSONArray("initialize"),
                pre = scripts.getJSONArray("pre_animation");
        JSONArray cold = new JSONArray(), warm = new JSONArray();
        StringBuilder batch = new StringBuilder();
        for (String s : scalars) {
            batch.append("v.").append(s).append("=v.").append(s).append("??0;");
            if (batch.length() > 1200) {
                addBatch(cold, warm, batch);
            }
        }
        if (batch.length() > 0) addBatch(cold, warm, batch);
        if (init != null) for (int i = 0; i < init.length(); i++) cold.put(init.get(i));
        // initializeOnChange 首句记录当前实体是否已经见过此模型，该谓词应先于作者代码执行。
        JSONArray merged = new JSONArray();
        for (int i = 0; i < pre.length(); i++) {
            String line = pre.getString(i);
            merged.put(line);
            if (line.startsWith("variable.ysm_init_pending = "))
                for (int j = 0; j < warm.length(); j++) merged.put(warm.get(j));
        }
        scripts.put("initialize", cold).put("pre_animation", merged);
    }

    private static void addBatch(JSONArray cold, JSONArray warm, StringBuilder batch) {
        cold.put(batch.toString());
        warm.put("v.ysm_init_pending?{" + batch + "};");
        batch.setLength(0);
    }

    private static void write(File file, JSONObject doc) throws Exception {
        Files.write(file.toPath(), doc.toString().getBytes(StandardCharsets.UTF_8));
    }

    private AuthorVariableBindings() {}
}
