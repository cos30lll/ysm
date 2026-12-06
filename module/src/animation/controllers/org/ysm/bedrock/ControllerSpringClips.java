package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 为控制器弹簧保留作者调用位置和骨骼声明顺序，供活动层按帧采样。 */
final class ControllerSpringClips {
    static final String metadata = "ysm_controller_springs";
    private static final Pattern token =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])ysm\\.second_order\\s*\\(",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern name = Pattern.compile("(['\"])([^'\"\\\\]+)\\1");

    private final JSONObject programs = new JSONObject();
    private final Map<String, Callable<JSONArray>> orders = new HashMap<>();
    final JSONArray hostCopies = new JSONArray();
    int nextCall;

    ControllerSpringClips(int firstCall) {
        nextCall = firstCall;
    }

    interface BoneOrder {
        JSONArray read(String clip) throws Exception;
    }

    void order(String id, Callable<JSONArray> read) {
        orders.put(id, read);
    }

    JSONObject finish() throws Exception {
        if (programs.length() != 0) {
            for (Map.Entry<String, Callable<JSONArray>> item : orders.entrySet()) {
                if (!programs.has(item.getKey()))
                    programs.put(
                            item.getKey(),
                            new JSONObject()
                                    .put("bones", item.getValue().call())
                                    .put("calls", new JSONObject()));
            }
        }
        return programs;
    }

    JSONObject translate(
            String id,
            String name,
            JSONObject raw,
            BoneOrder order,
            BedrockActionRuntime.Bindings springs)
            throws Exception {
        JSONObject bones = raw.optJSONObject("bones");
        JSONObject wrapper = new JSONObject().put(name, raw);
        if (bones == null
                || !bones.toString().toLowerCase(Locale.ROOT).contains("ysm.second_order"))
            return PlayerClipBindings.translatedClip(wrapper, name, springs);

        JSONObject copy = new JSONObject(raw.toString());
        JSONObject calls = new JSONObject();
        List<String> originals = new ArrayList<>();
        JSONObject tracks = copy.getJSONObject("bones");
        int start = nextCall;
        for (Iterator<String> keys = tracks.keys(); keys.hasNext(); ) {
            JSONObject bone = tracks.optJSONObject(keys.next());
            if (bone == null) continue;
            for (String axis : new String[] {"rotation", "position", "scale"}) {
                if (bone.has(axis)) bone.put(axis, rewrite(bone.get(axis), calls, originals));
            }
        }
        if (calls.length() == 0) return PlayerClipBindings.translatedClip(wrapper, name, springs);
        JSONObject translated =
                PlayerClipBindings.translatedClip(new JSONObject().put(name, copy), name, springs);
        if (translated == null) return null;
        programs.put(id, new JSONObject().put("bones", order.read(name)).put("calls", calls));

        // The host can draw simple clips during handoff. Keep its existing named spring
        // binding if the whole original clip could be published by the legacy importer.
        BedrockActionRuntime.Bindings legacy = new BedrockActionRuntime.Bindings(springs);
        try {
            PlayerClipBindings.translate(ParticleBindings.lowerTimeline(raw), legacy);
        } catch (IllegalArgumentException incompatible) {
            return translated;
        }
        List<String> proxies = new ArrayList<>();
        for (String original : originals) {
            String proxy = legacy.translate(original);
            if (!proxy.startsWith("variable.ysm_spring_")) return translated;
            proxies.add(proxy);
        }
        for (int i = 0; i < proxies.size(); i++)
            hostCopies.put(variable(start + i) + " = " + proxies.get(i) + ";");
        springs.adopt(legacy);
        return translated;
    }

    private Object rewrite(Object value, JSONObject calls, List<String> originals)
            throws Exception {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                object.put(key, rewrite(object.get(key), calls, originals));
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++)
                array.put(i, rewrite(array.get(i), calls, originals));
        } else if (value instanceof String) {
            return expression((String) value, calls, originals);
        }
        return value;
    }

    Object visualChannel(Object value, JSONObject calls) throws Exception {
        return rewrite(value, calls, new ArrayList<>());
    }

    private String expression(String input, JSONObject calls, List<String> originals)
            throws Exception {
        Matcher tokens = ControllerSpringClips.token.matcher(input);
        StringBuilder output = new StringBuilder();
        int consumed = 0;
        while (tokens.find(consumed)) {
            char first = input.charAt(tokens.start());
            output.append(input, consumed, tokens.start());
            consumed = tokens.end();
            if (first == '\'' || first == '"') {
                output.append(tokens.group());
                continue;
            }
            List<String> args = new ArrayList<>(5);
            consumed = readArguments(input, consumed, args);
            if (args.size() != 5) throw new IOException("second_order 需要名称和四个参数");
            Matcher name = ControllerSpringClips.name.matcher(args.get(0));
            if (!name.matches()) throw new IOException("second_order 需要固定的弹簧名称");
            JSONArray parameters = new JSONArray().put(name.group(2));
            for (int i = 1; i < args.size(); i++) {
                if (args.get(i).isEmpty()) throw new IOException("second_order 参数为空");
                String argument = expression(args.get(i), calls, originals);
                String lowered =
                        (String)
                                PlayerClipBindings.translate(
                                        argument, new BedrockActionRuntime.Bindings());
                parameters.put(BedrockExpressions.lower(lowered, true));
            }
            String variable = variable(nextCall++);
            calls.put(variable, parameters);
            originals.add(input.substring(tokens.start(), consumed));
            output.append(variable);
        }
        return output.append(input, consumed, input.length()).toString();
    }

    private static String variable(int ordinal) {
        return "variable.ysm_controller_spring_" + ordinal;
    }

    private static int readArguments(String input, int start, List<String> args)
            throws IOException {
        int depth = 0;
        char quote = 0;
        for (int i = start; i < input.length(); i++) {
            char c = input.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '\'' || c == '"') quote = c;
            else if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' && depth == 0) {
                args.add(input.substring(start, i).trim());
                return i + 1;
            } else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) {
                args.add(input.substring(start, i).trim());
                start = i + 1;
            }
        }
        throw new IOException("未闭合的 second_order");
    }

    // JSONObject implementations have different key order on Android and desktop.
    // Read names from the actual resource, preserving the order in which they appear.
    static Map<String, JSONArray> boneOrders(String document) throws Exception {
        JSONTokener reader = new JSONTokener(document);
        if (!seek(reader, "animations")) throw new IOException("找不到作者动画定义");
        Map<String, JSONArray> result = new HashMap<>();
        expect(reader, '{');
        if (reader.nextClean() == '}') return result;
        reader.back();
        do {
            String name = reader.nextValue().toString();
            expect(reader, ':');
            if (reader.nextClean() != '{') {
                reader.back();
                reader.nextValue();
                continue;
            }
            JSONArray order = new JSONArray();
            members(
                    reader,
                    (field, input) -> {
                        if (!field.equals("bones")) {
                            input.nextValue();
                            return;
                        }
                        if (input.nextClean() != '{') {
                            input.back();
                            input.nextValue();
                            return;
                        }
                        members(
                                input,
                                (bone, entry) -> {
                                    order.put(bone);
                                    entry.nextValue();
                                });
                    });
            result.put(name, order);
        } while (reader.nextClean() == ',');
        return result;
    }

    private interface Member {
        void read(String key, JSONTokener input) throws JSONException;
    }

    private static void members(JSONTokener reader, Member member) throws JSONException {
        if (reader.nextClean() == '}') return;
        reader.back();
        do {
            String key = reader.nextValue().toString();
            expect(reader, ':');
            member.read(key, reader);
        } while (reader.nextClean() == ',');
    }

    private static boolean seek(JSONTokener reader, String target) throws JSONException {
        expect(reader, '{');
        if (reader.nextClean() == '}') return false;
        reader.back();
        do {
            String key = reader.nextValue().toString();
            expect(reader, ':');
            if (key.equals(target)) return true;
            reader.nextValue();
        } while (reader.nextClean() == ',');
        return false;
    }

    private static void expect(JSONTokener reader, char token) throws JSONException {
        if (reader.nextClean() != token) throw reader.syntaxError("Expected " + token);
    }
}
