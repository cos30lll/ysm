package org.ysm.bedrock;

import android.app.Activity;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/** 管理当前模型的本地命令、表达式监视与采样字段。资源包切换和引擎重载结束后更新观测结果。 */
final class ModelDebugConsole {
    private static String writeField(String name) {

        String field = name.toLowerCase(Locale.ROOT);

        if (field.startsWith("v.")) field = "variable." + field.substring(2);

        return field.startsWith("variable.roaming.")
                ? "variable.ysm_form_" + ActionBindings.code(field)
                : field;
    }

    interface Binding {
        void write(File stage, List<Field> fields) throws Exception;
    }

    static final class Field {
        final int slot;
        final String name;
        final boolean post;

        Field(int slot, String name, boolean post) {
            this.slot = slot;
            this.name = name;
            this.post = post;
        }
    }

    private final Activity game;
    private final Runnable reload;
    private final Supplier<float[]> input;
    private final Binding binding;
    private final LinkedHashMap<String, Watch> watches = new LinkedHashMap<>();
    private final Map<String, Double> preValues = new HashMap<>(), postValues = new HashMap<>();
    private List<Field> fields = Collections.emptyList();
    private String modelFamily = "", modelName = "", signature = "", message = "";
    private JSONObject controllers = new JSONObject();
    private boolean bound;
    private Watch once;
    private long deadline;

    ModelDebugConsole(Activity game, JSONObject language, Runnable reload) {
        this(game, language, reload, () -> new float[0], (stage, fields) -> {});
    }

    ModelDebugConsole(
            Activity game,
            JSONObject language,
            Runnable reload,
            Supplier<float[]> input,
            Binding binding) {
        this.game = game;
        this.reload = reload;
        this.input = input;
        this.binding = binding;
    }

    private final class Watch {
        final boolean post;
        final String controller, colour;
        final LinkedHashSet<String> names = new LinkedHashSet<>();
        final PreviewExpression.Value expression;

        Watch(String source, boolean post, String controller) {
            this.post = post;
            this.controller = controller;
            source = source.trim();
            if (source.regionMatches(true, 0, "return ", 0, 7)) source = source.substring(7).trim();
            if (source.endsWith(";")) source = source.substring(0, source.length() - 1);
            colour = ShoulderExpressions.variantField(source);
            String translated =
                    colour != null
                            ? colour
                            : PlayerItemExpressions.lower(ShoulderExpressions.lower(source));
            expression =
                    PreviewExpression.compile(
                            translated,
                            name -> {
                                if (name.equals("q.anim_time") || name.equals("query.anim_time"))
                                    throw new IllegalArgumentException("动画时间需要指定当前动作");
                                String key =
                                        name.startsWith("v.")
                                                ? "variable." + name.substring(2)
                                                : name;
                                if (key.equals("q.life_time") || key.equals("query.life_time"))
                                    key = "variable.ysm_debug_clock";
                                if (!key.matches("variable\\.[a-z_][a-z0-9_.]*")) return null;
                                final String field = writeField(key);
                                names.add(field);
                                return (t, e) ->
                                        (post ? postValues : preValues)
                                                .getOrDefault(field, Double.NaN);
                            });
        }

        String value() {
            Map<String, Double> sample = post ? postValues : preValues;
            for (String key : names)
                if (!Double.isFinite(sample.getOrDefault(key, Double.NaN))) return null;
            double number = expression.at(0, 0);
            if (!Double.isFinite(number)) return null;
            if (controller != null) {
                int code = (int) number;
                JSONObject data = controllers.optJSONObject(Integer.toString(code / 4096));
                JSONObject states = data == null ? null : data.optJSONObject("states");
                if (states == null || !controller.equals(data.optString("name")) || code != number)
                    return null;
                return states.optString(Integer.toString(code % 4096), null);
            }
            return colour != null
                    ? ShoulderExpressions.name(number)
                    : String.format(Locale.ROOT, "%.6g", number);
        }
    }

    synchronized void selectModel(String family) {
        if (Objects.equals(modelFamily, family)) return;
        modelFamily = family == null ? "" : family;
        modelName = "";
        controllers = new JSONObject();
        bound = false;
        preValues.clear();
        postValues.clear();
        once = null;
        updateFields(false);
    }

    synchronized String revision() {
        return "/debug/" + signature;
    }

    private void readMetadata(File stage) throws Exception {
        File info = new File(stage, "YSM-model-metadata.json");
        JSONObject meta =
                info.isFile() ? new JSONObject(ResourcePackStore.read(info)) : new JSONObject();
        modelName = meta.optString("name");
        JSONObject states = meta.optJSONObject("ysm_controllers");
        controllers = states == null ? new JSONObject() : states;
    }

    synchronized void bind(File stage) throws Exception {
        readMetadata(stage);
        preValues.clear();
        postValues.clear();
        bound = false;
        binding.write(stage, fields);
        // 发布目录已就绪，引擎加载材质、动画和客户端实体还可能持续几秒。
    }

    synchronized void settled() {
        bound = true;
        if (once != null) deadline = System.nanoTime() + 8_000_000_000L;
    }

    private void updateFields(boolean publish) {
        ArrayList<Watch> all = new ArrayList<>(watches.values());
        if (once != null) all.add(once);
        ArrayList<Field> plan = new ArrayList<>();
        StringBuilder id = new StringBuilder();
        for (boolean post : new boolean[] {false, true}) {
            LinkedHashSet<String> names = new LinkedHashSet<>();
            for (Watch watch : all) if (watch.post == post) names.addAll(watch.names);
            for (String name : names) {
                plan.add(new Field(plan.size(), name, post));
                id.append(post ? '+' : '-').append(name).append('\n');
            }
        }
        if (plan.size() > 256) throw new IllegalArgumentException("最多可采样 256 个变量和阶段组合");
        String next =
                plan.isEmpty()
                        ? ""
                        : UUID.nameUUIDFromBytes(id.toString().getBytes(StandardCharsets.UTF_8))
                                .toString();
        if (signature.equals(next)) return;
        fields = Collections.unmodifiableList(plan);
        signature = next;
        bound = false;
        preValues.clear();
        postValues.clear();
        if (publish) reload.run();
    }

    private void add(String name, Watch watch) {
        if (watches.size() >= 64 && !watches.containsKey(name))
            throw new IllegalArgumentException("最多 64 个监视项");
        Watch previous = watches.put(name, watch);
        try {
            updateFields(true);
        } catch (RuntimeException error) {
            if (previous == null) watches.remove(name);
            else watches.put(name, previous);
            updateFields(false);
            throw error;
        }
    }

    private boolean hasController(String name) {
        for (Iterator<String> it = controllers.keys(); it.hasNext(); ) {
            JSONObject row = controllers.optJSONObject(it.next());
            if (row != null && name.equals(row.optString("name"))) return true;
        }
        return false;
    }

    synchronized String submit(String command) {
        String text = command.trim();
        if (text.equals("/ysmclient")) text = "";
        else if (text.startsWith("/ysmclient ")) text = text.substring(11).trim();
        try {
            if (text.startsWith("molang execute ")) {
                Watch previous = once;
                once = new Watch(text.substring(15), true, null);
                String initial = once.names.isEmpty() ? once.value() : null;
                if (once.names.isEmpty()) {
                    once = null;
                    message = "Molang = " + (initial == null ? "无有效数值" : initial);
                } else {
                    message = "等待当前模型的采样";
                    deadline = System.nanoTime() + 8_000_000_000L;
                }
                try {
                    updateFields(true);
                } catch (RuntimeException error) {
                    once = previous;
                    updateFields(false);
                    throw error;
                }
            } else if (text.startsWith("molang watch add pre ")
                    || text.startsWith("molang watch add post ")) {
                boolean post = text.startsWith("molang watch add post ");
                String prefix = post ? "molang watch add post " : "molang watch add pre ";
                String[] item =
                        LocalRoamingCommand.namedExpression(text.substring(prefix.length()));
                add(item[0], new Watch(item[1], post, null));
                message = "已添加 " + item[0];
            } else if (text.startsWith("watch var ")) {
                String name = text.substring(10).trim();
                add(name, new Watch(name, true, null));
                message = "已添加 " + name;
            } else if (text.startsWith("watch state ")) {
                String name = LocalRoamingCommand.argument(text.substring(12));
                if (!hasController(name)) throw new IllegalArgumentException("当前模型没有控制器 " + name);
                add(name, new Watch("variable.ysm_controller_state", true, name));
                message = "已添加 " + name;
            } else if (text.startsWith("molang watch remove ")) {
                String name = LocalRoamingCommand.argument(text.substring(20));
                message = watches.remove(name) != null ? "已移除 " + name : "没有监视项 " + name;
                updateFields(true);
            } else if (text.equals("watch clear") || text.equals("molang watch clear")) {
                if (text.equals("watch clear")) watches.clear();
                else watches.entrySet().removeIf(e -> e.getValue().controller == null);
                once = null;
                updateFields(true);
                message = "已清除监视项";
            } else if (text.startsWith("roaming clear ")) {
                String target = LocalRoamingCommand.argument(text.substring(14));
                if (modelFamily.isEmpty()
                        || !(target.equals("@s")
                                || target.equals(modelFamily)
                                || target.equals(modelName)))
                    throw new IllegalArgumentException("请指定当前模型名或 @s");
                String prefix = modelFamily + "/";
                SharedPreferences prefs =
                        game.getSharedPreferences("YsmBedrockForms", Activity.MODE_PRIVATE);
                Set<String> keys = LocalRoamingCommand.keys(prefs.getAll().keySet(), prefix);
                SharedPreferences.Editor changes = prefs.edit();
                for (String key : keys) changes.remove(key);
                changes.apply();
                ActorFormState.clear(modelFamily);
                if (!keys.isEmpty()) reload.run();
                message = "已还原 " + keys.size() + " 个 roaming 变量";
            } else {
                message =
                        "molang execute <表达式>\nwatch var <变量> · watch state <控制器>\n"
                                + "molang watch add pre|post <名称> <表达式>\nmolang watch remove <名称> · watch clear\nroaming clear @s";
            }
        } catch (IllegalArgumentException error) {
            message = error.getMessage();
        }
        return display();
    }

    synchronized String display() {
        float[] sample = null;
        if (bound && !fields.isEmpty()) {
            try {
                sample = input.get();
            } catch (RuntimeException | LinkageError error) {
                message = "当前没有可用的模型采样";
            }
        }
        preValues.clear();
        postValues.clear();
        for (Field field : fields)
            if (sample != null && field.slot < sample.length && Float.isFinite(sample[field.slot]))
                (field.post ? postValues : preValues).put(field.name, (double) sample[field.slot]);
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, Watch> entry : watches.entrySet()) {
            String value = entry.getValue().value();
            result.append(entry.getKey())
                    .append(" = ")
                    .append(value == null ? "未采样" : value)
                    .append('\n');
        }
        if (once != null) {
            String value = once.value();
            if (value != null || (bound && System.nanoTime() >= deadline)) {
                message = value == null ? "当前模型没有该标量的采样值" : "Molang = " + value;
                once = null;
                updateFields(true);
            }
        }
        return result.append(message).toString();
    }

    synchronized void enter() {
        if (modelName.isEmpty())
            try {
                for (File root : ResourcePackStore.storage(game)) {
                    File pack = ResourcePackStore.active(root);
                    if (new File(pack, "YSM-model-metadata.json").isFile()) {
                        readMetadata(pack);
                        break;
                    }
                }
            } catch (Exception error) {
                message = "当前没有可读的模型元数据";
            }
        if (message.isEmpty()) submit("debug");
    }

    void close() {
        synchronized (this) {
            watches.clear();
            once = null;
            updateFields(false);
            preValues.clear();
            postValues.clear();
            bound = false;
        }
    }
}
