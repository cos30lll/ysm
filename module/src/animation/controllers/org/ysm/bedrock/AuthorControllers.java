package org.ysm.bedrock;

import com.elfmcys.ysm.format.vfs.Directory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 把作者状态机映射到游戏的动画控制器，保留作者动作域的解析顺序。 */
final class AuthorControllers {
    static final String path = "animation_controllers/ysm_player.controllers.json";
    static final String routesVersion = "ysm_author_controller_routes_version";
    private static final Pattern control = Pattern.compile("\\bctrl\\.([a-z_]+)\\b");
    private static final Pattern itemTest =
            Pattern.compile(
                    "\\bctrl\\.(hold|use|swing)\\(\\s*'(mainhand|offhand)'\\s*,\\s*'([^']+)'\\s*\\)");
    private static final Pattern actorQuery =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(?:ysm\\.(rendering_in_inventory|food_level|ground_speed2|weather|is_open_air)|ctrl\\.(playing_extra_animation))(?![\\w.])(?:\\s*\\(\\s*\\)|(?!\\s*\\())",
                    Pattern.CASE_INSENSITIVE);

    static void bind(
            Directory root,
            JSONObject player,
            JSONObject desc,
            JSONObject clips,
            JSONObject main,
            JSONObject extra,
            JSONObject metadata,
            Map<String, byte[]> files)
            throws Exception {
        JSONArray references = player.optJSONArray("animation_controllers");
        if (references == null || references.length() == 0) return;
        metadata.put(routesVersion, 1);
        try (Sources sources = new Sources(root, player.optJSONObject("animation"), main, extra)) {
            bind(root, references, sources, desc, clips, metadata, files);
        }
    }

    private static void bind(
            Directory root,
            JSONArray references,
            Sources sources,
            JSONObject desc,
            JSONObject clips,
            JSONObject metadata,
            Map<String, byte[]> files)
            throws Exception {
        JSONObject result = new JSONObject(), names = new JSONObject();
        JSONArray issues = new JSONArray();
        JSONObject springPrograms = new JSONObject();
        JSONArray hostSpringCopies = new JSONArray();
        int nextCall = 0;
        JSONObject scripts = desc.getJSONObject("scripts"),
                aliases = desc.getJSONObject("animations");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        bindPose(pre);
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (int f = 0; f < references.length(); f++) {
            String file = references.getString(f);
            JSONObject definitions = json(root, file).getJSONObject("animation_controllers");
            for (Iterator<String> it = definitions.keys(); it.hasNext(); ) {
                String name = it.next();
                if (name.startsWith("#")) continue;
                String slot = name.replaceFirst("^controller\\.animation\\.", "");
                if (!slot.startsWith("player.")) {
                    issues.put(file + " · " + name + " · 未适配的控制器目标");
                    continue;
                }
                try {
                    int ordinal = result.length() + 1;
                    String alias = "ysm_author_controller_" + ordinal;
                    JSONObject stagedClips = new JSONObject(), stagedAliases = new JSONObject();
                    JSONObject body = new JSONObject(definitions.getJSONObject(name).toString());
                    // An empty author definition replaces the built-in slot with an inert
                    // controller.
                    JSONObject states =
                            body.has("states") ? body.getJSONObject("states") : new JSONObject();
                    if (states.length() == 0) {
                        states.put(body.optString("initial_state", "default"), new JSONObject());
                        body.put("states", states);
                    }
                    if (!states.has(body.optString("initial_state", "default")))
                        throw new IOException("初始状态不存在");
                    BedrockActionRuntime.Bindings stagedSprings =
                            new BedrockActionRuntime.Bindings(springs);
                    ControllerSpringClips controllerSprings = new ControllerSpringClips(nextCall);
                    JSONArray stagedIssues = new JSONArray();
                    int stateCount = 0;
                    JSONObject stateNames = new JSONObject();
                    for (Iterator<String> keys = states.keys(); keys.hasNext(); ) {
                        String stateName = keys.next();
                        JSONObject state = states.getJSONObject(stateName);
                        bindState(
                                state,
                                states,
                                sources,
                                stagedClips,
                                stagedAliases,
                                alias,
                                stagedSprings,
                                controllerSprings,
                                stagedIssues,
                                file + " · " + name + " · " + stateName);
                        stateNames.put(Integer.toString(++stateCount), stateName);
                        JSONArray entry = state.optJSONArray("on_entry");
                        if (entry == null) {
                            entry = new JSONArray();
                            state.put("on_entry", entry);
                        }
                        entry.put(
                                "variable.ysm_controller_state = "
                                        + (ordinal * 4096 + stateCount)
                                        + ";");
                    }
                    if (stateCount > 4095 || ordinal > 4095) throw new IOException("控制器状态过多");
                    JSONObject stagedPrograms = controllerSprings.finish();
                    merge(clips, stagedClips);
                    merge(aliases, stagedAliases);
                    springs.adopt(stagedSprings);
                    merge(springPrograms, stagedPrograms);
                    append(hostSpringCopies, controllerSprings.hostCopies);
                    nextCall = controllerSprings.nextCall;
                    append(issues, stagedIssues);
                    String controllerId = "controller.animation." + alias;
                    result.put(controllerId, body);
                    aliases.put(alias, controllerId);
                    names.put(
                            Integer.toString(ordinal),
                            new JSONObject().put("name", name).put("states", stateNames));
                    JSONArray animate = scripts.getJSONArray("animate");
                    removeReplacedSlot(animate, slot.substring("player.".length()), states);
                    animate.put(new JSONObject().put(alias, ActionBindings.view));
                } catch (Exception error) {
                    issues.put(file + " · " + name + " · " + error.getMessage());
                }
            }
        }
        springs.appendTo(pre);
        append(pre, hostSpringCopies);
        if (springPrograms.length() > 0)
            metadata.put(ControllerSpringClips.metadata, springPrograms);
        if (issues.length() > 0) metadata.put("ysm_controller_issues", issues);
        if (result.length() > 0) {
            metadata.put("ysm_controllers", names);
            String conditions = result.toString();
            if (conditions.contains("variable.ysm_food_level"))
                pre.put("variable.ysm_food_level = -1;");
            for (String query : new String[] {"weather", "is_open_air"}) {
                String field = "variable.ysm_" + query;
                if (conditions.contains(field)) pre.put(field + " = 0;");
            }
            HostAnimationNames.bindStates(result);
            JSONObject output =
                    new JSONObject()
                            .put("format_version", "1.10.0")
                            .put("animation_controllers", result);
            files.put(AuthorControllers.path, output.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void bindState(
            JSONObject state,
            JSONObject states,
            Sources sources,
            JSONObject clips,
            JSONObject aliases,
            String prefix,
            BedrockActionRuntime.Bindings springs,
            ControllerSpringClips controllerSprings,
            JSONArray issues,
            String location)
            throws Exception {
        JSONArray animations = state.optJSONArray("animations");
        for (int i = 0; animations != null && i < animations.length(); i++) {
            JSONObject weighted = animations.optJSONObject(i);
            if (weighted != null && weighted.length() != 1) throw new IOException("动作槽需要一个动作和权重");
            String key = weighted == null ? animations.getString(i) : weighted.keys().next();
            String alias = prefix + "_clip_" + Integer.toHexString(key.hashCode());
            String id = "animation.ysm." + alias;
            String marker = alias + "_source";
            if (aliases.has(marker) && !key.equals(aliases.optString(marker)))
                throw new IOException("动作名称冲突");
            Group group = sources.find(key);
            if (!clips.has(id)) {
                JSONObject clip;
                if (group == null) {
                    // AnimationPlayer leaves an unresolved slot idle and finished.
                    clip = new JSONObject().put("loop", false);
                    controllerSprings.order(id, JSONArray::new);
                } else {
                    JSONObject raw = group.clips().optJSONObject(key);
                    if (raw == null) throw new IOException("无法载入动作 " + key + " · 动作定义无效");
                    try {
                        clip = controllerSprings.translate(id, key, raw, group::order, springs);
                    } catch (Exception failure) {
                        throw new IOException(
                                "无法载入动作 " + key + " · " + failure.getMessage(), failure);
                    }
                    if (clip == null) throw new IOException("无法载入动作 " + key);
                    controllerSprings.order(id, () -> group.order(key));
                }
                aliases.put(marker, key);
                aliases.put(alias, id);
                clips.put(id, clip);
            }
            if (group == null && !"empty".equals(key))
                issues.put(location + "[" + (i + 1) + "] · 未定义动作 " + key + "，已保留空槽");
            else if (group != null && group.fallback)
                issues.put(location + "[" + (i + 1) + "] · 已使用默认模型动作 " + key);
            if (weighted == null) animations.put(i, alias);
            else {
                Object weight = weighted.get(key);
                if (!(weight instanceof String || weight instanceof Number))
                    throw new IOException("动作权重无效 " + key);
                // An upstream slot has a boolean apply condition. Its clip has an independent blend
                // weight.
                Object condition =
                        weight instanceof Number
                                ? (((Number) weight).doubleValue() == 0 ? 0 : 1)
                                : "(" + expression((String) weight) + ") != 0";
                animations.put(i, new JSONObject().put(alias, condition));
            }
        }
        JSONArray transitions = state.optJSONArray("transitions");
        for (int i = 0; transitions != null && i < transitions.length(); i++) {
            JSONObject transition = transitions.getJSONObject(i);
            for (Iterator<String> keys = transition.keys(); keys.hasNext(); ) {
                String target = keys.next();
                if (!states.has(target)) {
                    // A true missing destination ends this frame's search without leaving the
                    // state.
                    // A last, read-only transition has no observable effect for either truth value.
                    if (i == transitions.length() - 1
                            && transition.length() == 1
                            && transition
                                    .getString(target)
                                    .trim()
                                    .matches("(?i)!?\\s*(?:v|variable)\\.[a-z_][a-z0-9_.]*")) {
                        transitions.remove(i);
                        break;
                    }
                    throw new IOException("缺少目标状态 " + target);
                }
                transition.put(target, expression(transition.getString(target)));
            }
        }
        for (String hook : new String[] {"on_entry", "on_exit"}) {
            JSONArray lines = state.optJSONArray(hook);
            for (int i = 0; lines != null && i < lines.length(); i++)
                lines.put(i, expression(lines.getString(i)));
        }
    }

    static void bindPose(JSONArray pre) {
        pre.put("variable.ysm_ctrl_pose = 0;");
        for (int i = PlayerClipBindings.poses.length - 1; i >= 0; i--) {
            String predicate = PlayerClipBindings.poses[i][1];
            pre.put(
                    "variable.ysm_ctrl_pose = ("
                            + predicate
                            + ") ? "
                            + (i + 1)
                            + " : variable.ysm_ctrl_pose;");
        }
    }

    static String expression(String source) throws IOException {
        Matcher items =
                itemTest.matcher(
                        lowerActorQueries(
                                PlayerItemExpressions.lower(
                                        ControllerEquipmentInputs.lower(source))));
        StringBuffer expanded = new StringBuffer();
        while (items.find()) {
            String check =
                    EquipmentAnimations.condition(items.group(1), items.group(2), items.group(3));
            if (check == null) throw new IOException("未适配的物品谓词 " + items.group());
            items.appendReplacement(expanded, Matcher.quoteReplacement(check));
        }
        Matcher m = control.matcher(items.appendTail(expanded).toString());
        StringBuffer output = new StringBuffer();
        while (m.find()) {
            int pose = 0;
            for (int i = 0; i < PlayerClipBindings.poses.length; i++)
                if (PlayerClipBindings.poses[i][0].equals(m.group(1))) {
                    pose = i + 1;
                    break;
                }
            if (pose == 0) throw new IOException("未适配的谓词 " + m.group());
            m.appendReplacement(output, "(variable.ysm_ctrl_pose == " + pose + ")");
        }
        String result = m.appendTail(output).toString();
        if (result.contains("ysm.")) throw new IOException("未适配的控制器表达式 " + result);
        return result;
    }

    static String lowerActorQueries(String source) {
        Matcher matches = actorQuery.matcher(source);
        StringBuffer result = new StringBuffer();
        while (matches.find()) {
            String name = matches.group(1);
            if (matches.group(2) != null)
                matches.appendReplacement(result, "(" + ActionBindings.id + " != 0)");
            else if (name != null)
                switch (name.toLowerCase(java.util.Locale.ROOT)) {
                    case "weather":
                        matches.appendReplacement(result, "variable.ysm_weather");
                        break;
                    case "is_open_air":
                        matches.appendReplacement(result, "variable.ysm_is_open_air");
                        break;
                    case "food_level":
                        matches.appendReplacement(result, "variable.ysm_food_level");
                        break;
                    case "ground_speed2":
                        matches.appendReplacement(result, "query.ground_speed");
                        break;
                    case "rendering_in_inventory":
                        matches.appendReplacement(result, "query.is_in_ui");
                        break;
                }
        }
        return matches.appendTail(result).toString();
    }

    private static boolean equipmentSlot(String slot, String alias) {
        if (slot.equals("hold_mainhand") || slot.equals("hold_offhand"))
            return alias.startsWith("ysm_equipment_" + slot + "_");
        if (slot.equals("use"))
            return alias.startsWith("ysm_equipment_use_")
                    || alias.equals("ysm_use_mainhand")
                    || alias.equals("ysm_use_offhand");
        if (slot.equals("swing"))
            return alias.startsWith("ysm_equipment_swing_") || alias.equals("ysm_swing_hand");
        if (slot.startsWith("armor_"))
            return alias.equals("ysm_equipment_" + slot.substring(6) + "_default");
        return false;
    }

    private static void removeReplacedSlot(JSONArray active, String slot, JSONObject states)
            throws Exception {
        JSONArray builtins = new JSONArray();
        for (int i = active.length() - 1; i >= 0; i--) {
            JSONObject entry = active.optJSONObject(i);
            if (entry == null) continue;
            String alias = entry.keys().next();
            if (equipmentSlot(slot, alias)) {
                builtins.put(active.remove(i));
            } else if (("main".equals(slot)
                            && entry.optString(alias).startsWith("variable.ysm_pose =="))
                    || alias.equals("ysm_" + slot.replace("parallel_", "parallel")))
                active.remove(i);
        }
        // HybridAnimationController suspends the ordinary predicate in authored states.
        // The reserved state explicitly resumes the original equipment slot.
        JSONObject builtin = states.optJSONObject("ysm-builtin");
        if (builtin != null && builtins.length() != 0) {
            JSONArray layers = new JSONArray();
            for (int i = builtins.length() - 1; i >= 0; i--) layers.put(builtins.get(i));
            builtin.put("animations", layers);
        }
    }

    private static void merge(JSONObject target, JSONObject additions) throws Exception {
        for (Iterator<String> it = additions.keys(); it.hasNext(); ) {
            String key = it.next();
            if (!key.endsWith("_source")) target.put(key, additions.get(key));
        }
    }

    private static void append(JSONArray target, JSONArray additions) throws Exception {
        for (int i = 0; i < additions.length(); i++) target.put(additions.get(i));
    }

    private interface Resource {
        String read() throws Exception;
    }

    static final class Group {
        final Resource resource;
        final boolean fallback;
        private JSONObject values;
        private String document;
        private Map<String, JSONArray> orders;

        Group(Resource resource, JSONObject processed, boolean fallback) {
            this.resource = resource;
            values = processed;
            this.fallback = fallback;
        }

        String document() throws Exception {
            if (document == null) document = resource.read();
            return document;
        }

        JSONObject clips() throws Exception {
            if (values == null) values = new JSONObject(document()).getJSONObject("animations");
            return values;
        }

        JSONArray order(String key) throws Exception {
            JSONObject bones = clips().getJSONObject(key).optJSONObject("bones");
            if (bones == null || bones.length() == 0) return new JSONArray();
            if (orders == null) orders = ControllerSpringClips.boneOrders(document());
            JSONArray order = orders.get(key);
            if (order == null || order.length() != bones.length())
                throw new IOException("找不到作者骨骼顺序 " + key);
            return order;
        }
    }

    static final class Sources implements AutoCloseable {
        private static final String[] mainGroups = {
            "main",
            "arm",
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
        private final List<Group> local = new ArrayList<>();
        private final Map<String, Group> defaults = new HashMap<>();
        private JSONObject defaultIndex;
        private ZipFile module;

        Sources(Directory root, JSONObject files, JSONObject main, JSONObject extra) {
            for (String group : mainGroups) {
                JSONObject processed =
                        "main".equals(group) ? main : "extra".equals(group) ? extra : null;
                String path = files == null ? "" : files.optString(group);
                if (processed == null && path.isEmpty()) continue;
                local.add(
                        new Group(
                                () -> text(ModelSourceFiles.readFile(root, path)),
                                processed,
                                false));
            }
        }

        Group find(String key) throws Exception {
            for (Group group : local) if (group.clips().has(key)) return group;
            if (Entry.moduleFile() == null) return null;
            String path = defaultNames().optString(key);
            if (path.isEmpty()) return null;
            Group group = defaults.get(path);
            if (group == null) {
                group = new Group(() -> resource(path), null, true);
                defaults.put(path, group);
            }
            if (!group.clips().has(key)) throw new IOException("默认动画资源缺少 " + key);
            return group;
        }

        private JSONObject defaultNames() throws Exception {
            if (defaultIndex == null) {
                module = new ZipFile(Entry.moduleFile());
                defaultIndex = new JSONObject(resource("assets/controller_defaults/index.json"));
            }
            return defaultIndex;
        }

        JSONObject equipmentClips() throws Exception {
            // ConditionManager registers names from the player's entire MAIN animation domain.
            // Resolve each through the same local-then-default lookup as an ordinary pose.
            java.util.Set<String> names = new java.util.LinkedHashSet<>();
            for (Group group : local) group.clips().keys().forEachRemaining(names::add);
            if (Entry.moduleFile() != null) defaultNames().keys().forEachRemaining(names::add);
            JSONObject clips = new JSONObject();
            for (String name : names) {
                if (!EquipmentAnimations.isBinding(name)) continue;
                Group group = find(name);
                clips.put(name, group.clips().getJSONObject(name));
            }
            return clips;
        }

        JSONObject riderClips() throws Exception {
            JSONObject result = new JSONObject();
            for (Group group : local) RiderAnimations.collect(result, group.clips());
            return result;
        }

        String resource(String path) throws Exception {
            ZipEntry entry = module.getEntry(path);
            if (entry == null) throw new IOException("缺少默认动画资源 " + path);
            try (InputStream input = module.getInputStream(entry);
                    Scanner scanner =
                            new Scanner(input, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
                String data = scanner.next();
                return data.startsWith("\uFEFF") ? data.substring(1) : data;
            }
        }

        @Override
        public void close() throws IOException {
            if (module != null) module.close();
        }
    }

    private static String text(byte[] bytes) {
        String data = new String(bytes, StandardCharsets.UTF_8);
        return data.startsWith("\uFEFF") ? data.substring(1) : data;
    }

    private static JSONObject json(Directory root, String path) throws Exception {
        byte[] data = root.getFile(path);
        if (data == null) throw new IOException("缺少控制器资源 " + path);
        return new JSONObject(text(data));
    }
}
