package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

/** 把导入时记录的作者骨骼采样写成游戏表达式。识别函数时核对源码摘要，避免同名自定义函数被当作内置实现。 */
final class AuthorBoneInputs {
    private static final String indicatorName = "halo_battery_indicator";
    // 以 LF 换行计算 wine_fox/15_kluonoa/functions/halo_battery_indicator.molang 的 SHA-256。
    private static final byte[] bodyHash =
            Base64.getDecoder().decode("spPlzRb8Zxr7KI5/ZVj8AJ7Yzrlsme7sOWZxKJdnbA8=");
    private static final String foodVariable = "variable.ysm_food_level";
    private static final String selector = "variable.ysm_function_sample";
    private static final String numberPattern =
            "[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d+)?";
    private static final Pattern callPattern =
            Pattern.compile(
                    "fn\\.[a-z_][a-z0-9_]*\\s*\\(\\s*(?:"
                            + numberPattern
                            + "(?:\\s*,\\s*"
                            + numberPattern
                            + ")*)?\\s*\\)",
                    Pattern.CASE_INSENSITIVE);

    private AuthorBoneInputs() {}

    static void prepare(File stage) throws Exception {
        File declaration = new File(stage, "presentation/bone-functions.json");
        if (!declaration.isFile()) return;
        JSONObject plan = new JSONObject(ResourcePackStore.read(declaration));
        JSONArray names = plan.optJSONArray("names"),
                bodies = plan.optJSONArray("bodies"),
                calls = plan.optJSONArray("calls");
        if (names == null
                || bodies == null
                || names.length() != bodies.length()
                || calls == null
                || calls.length() == 0) return;
        for (int i = 0; i < calls.length(); i++)
            if (!callPattern.matcher(calls.getString(i)).matches()) return;
        File player = new File(stage, "entity/player.entity.json");
        JSONObject document = new JSONObject(ResourcePackStore.read(player));
        JSONObject scripts =
                document.getJSONObject("minecraft:client_entity")
                        .getJSONObject("description")
                        .getJSONObject("scripts");
        JSONArray initial = scripts.getJSONArray("pre_animation");
        JSONArray issues = new JSONArray();
        JSONArray updated = bind(initial, names, bodies, calls, issues);
        if (updated != null) {
            scripts.put("pre_animation", updated);
            Files.write(player.toPath(), document.toString().getBytes(StandardCharsets.UTF_8));
            if (issues.length() > 0) {
                File manifest = new File(stage, "manifest.json");
                JSONObject pack = new JSONObject(ResourcePackStore.read(manifest));
                JSONObject meta = pack.optJSONObject("metadata");
                if (meta == null) {
                    meta = new JSONObject();
                    pack.put("metadata", meta);
                }
                JSONArray previous = meta.optJSONArray("ysm_function_issues");
                if (previous == null) {
                    previous = new JSONArray();
                    meta.put("ysm_function_issues", previous);
                }
                for (int i = 0; i < issues.length(); i++) previous.put(issues.get(i));
                Files.write(manifest.toPath(), pack.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static String[] strings(JSONArray list) throws Exception {
        String[] values = new String[list.length()];
        for (int i = 0; i < values.length; i++) values[i] = list.getString(i);
        return values;
    }

    private static String[][] compile(
            JSONArray names, JSONArray bodies, JSONArray calls, JSONArray issues) throws Exception {
        String[] declared = strings(names), sources = strings(bodies);
        boolean knownHalo = false;
        for (int i = 0; i < declared.length; i++)
            if (indicatorName.equals(declared[i])) {
                byte[] source = sources[i].replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
                knownHalo =
                        MessageDigest.isEqual(
                                bodyHash, MessageDigest.getInstance("SHA-256").digest(source));
            }
        Method compiler = null;
        String[][] slots = new String[calls.length()][];
        for (int i = 0; i < slots.length; i++) {
            String call = calls.getString(i);
            if (knownHalo)
                for (int n = 1; n <= 4; n++)
                    if (call.equals("fn." + indicatorName + "(" + n + ")")) {
                        slots[i] = new String[] {"", indicator(n)};
                        break;
                    }
            if (slots[i] != null) continue;
            if (compiler == null)
                compiler =
                        BoneFunctionSamples.runtime()
                                .getMethod(
                                        "bedrockBoneExpression",
                                        String[].class,
                                        String[].class,
                                        String.class);
            try {
                slots[i] = (String[]) compiler.invoke(null, declared, sources, call);
            } catch (InvocationTargetException error) {
                Throwable cause = error.getCause();
                if (cause instanceof Error) throw (Error) cause;
                issues.put(call + " · " + cause);
                slots[i] = new String[] {"", "0"};
            }
        }
        return slots;
    }

    private static final class Statement {
        final int row, start, end;
        final String text;
        String replacement;

        Statement(int row, String source, int start, int end) {
            this.row = row;
            this.start = start;
            this.end = end;
            this.text = source.substring(start, end).trim();
        }
    }

    // 导入器把多条语句打入一个数组项。只按顶层分号拆分，保留引号中的文字和条件块。
    private static List<Statement> statements(JSONArray pre) throws Exception {
        ArrayList<Statement> parsed = new ArrayList<>();
        for (int row = 0; row < pre.length(); row++) {
            String line = pre.getString(row);
            char quote = 0;
            int braces = 0, start = 0;
            for (int index = 0; index < line.length(); index++) {
                char ch = line.charAt(index);
                if (quote != 0) {
                    if (ch == '\\') index++;
                    else if (ch == quote) quote = 0;
                } else if (ch == '\'' || ch == '"') quote = ch;
                else if (ch == '{') braces++;
                else if (ch == '}') braces--;
                else if (ch == ';' && braces == 0) {
                    parsed.add(new Statement(row, line, start, index + 1));
                    start = index + 1;
                }
            }
            if (!line.substring(start).trim().isEmpty())
                parsed.add(new Statement(row, line, start, line.length()));
        }
        return parsed;
    }

    private static JSONArray bind(
            JSONArray pre, JSONArray names, JSONArray bodies, JSONArray calls, JSONArray issues)
            throws Exception {
        JSONArray canonical = new JSONArray().put(foodVariable + " = -1;");
        EntityBindings.player(canonical);
        String sample = canonical.getString(0);
        if (sample.equals(foodVariable + " = -1;")) return null;
        List<Statement> lines = statements(pre);
        int first = -1, food = -1;
        for (int i = 0; i < lines.size(); i++) {
            String text = lines.get(i).text;
            if (text.equals(selector + " = 1;")) {
                if (first >= 0) return null;
                first = i;
            }
            if (text.startsWith(foodVariable + " = ")) {
                if (food >= 0
                        || !(text.equals(sample)
                                || text.equals(foodVariable + " = 20;")
                                || text.equals(foodVariable + " = -1;"))) return null;
                food = i;
            }
        }
        if (first < 0 || first + 2 * calls.length() > lines.size()) return null;
        for (int slot = 0; slot < calls.length(); slot++) {
            Statement marker = lines.get(first + 2 * slot),
                    binding = lines.get(first + 2 * slot + 1);
            String output = "variable.ysm_fn_" + slot + " = ";
            if (!marker.text.equals(selector + " = " + (slot + 1) + ";")
                    || !binding.text.equals(output + selector + ";")) return null;
        }
        String[][] values = compile(names, bodies, calls, issues);
        boolean usesFood = false;
        for (String[] value : values) usesFood |= (value[0] + value[1]).contains(foodVariable);
        for (int slot = 0; slot < values.length; slot++) {
            Statement marker = lines.get(first + 2 * slot),
                    binding = lines.get(first + 2 * slot + 1);
            marker.replacement = slot == 0 && usesFood && (food < 0 || food > first) ? sample : "";
            binding.replacement =
                    values[slot][0] + "variable.ysm_fn_" + slot + " = " + values[slot][1] + ";";
        }
        if (usesFood && food >= 0) lines.get(food).replacement = food < first ? sample : "";
        StringBuilder[] rows = new StringBuilder[pre.length()];
        for (int i = 0; i < rows.length; i++) rows[i] = new StringBuilder(pre.getString(i));
        for (int i = lines.size() - 1; i >= 0; i--) {
            Statement statement = lines.get(i);
            if (statement.replacement != null)
                rows[statement.row].replace(
                        statement.start, statement.end, " " + statement.replacement);
        }
        JSONArray result = new JSONArray();
        for (StringBuilder row : rows)
            if (!row.toString().trim().isEmpty()) result.put(row.toString());
        return result;
    }

    private static String indicator(int number) {
        if (number == 4) return foodVariable + " > 10";
        if (number == 3) return foodVariable + " > 8";
        if (number == 2) return foodVariable + " > 6";
        return foodVariable
                + " > 6 ? 1 : ("
                + foodVariable
                + " > 2 ? math.mod(query.life_time,1) < 0.5 : math.mod(query.life_time,0.5) < 0.25)";
    }
}
