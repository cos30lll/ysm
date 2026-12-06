package org.ysm.bedrock;

import org.json.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;

/** 按作者编号执行玩家前置并行条件，再进入 pre_main 与 main 阶段。 */
final class PreParallelAnimations {
    static final String version = "ysm_pre_parallel_version";
    static final String visualBones = "visual_bones";
    private static final String number =
            "[-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?";
    private static final Pattern variable =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|\\b(?:v|variable)\\.((?:roaming\\.)?[a-z_][a-z_0-9]*)\\b(?:\\s*\\?\\?\\s*("
                            + PreParallelAnimations.number
                            + "))?",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern form =
            Pattern.compile(
                    "variable\\.ysm_act_form_(key|value)\\s*=\\s*("
                            + PreParallelAnimations.number
                            + ")\\s*;");
    private final JSONObject actions;
    private final Map<String, Double> defaults = new TreeMap<>();
    private final Map<Integer, Double> formDefaults = new HashMap<>();

    private PreParallelAnimations(JSONObject metadata) {
        actions = metadata.optJSONObject("ysm_actions");
    }

    // The 1.16 interpreter has scalar entity variables and cannot parse the author's ?? expression.
    // Put fallbacks in initialize once, leaving later writes (including an explicit zero)
    // effective.
    private String variables(String expression, boolean initialize) {
        Matcher m = variable.matcher(expression);
        StringBuffer result = new StringBuffer();
        while (m.find()) {
            if (m.group(1) == null) continue;
            String key = m.group(1).toLowerCase(Locale.ROOT);
            String route = "variable." + key;
            int form = ActionBindings.code(route);
            boolean isForm = actions != null && actions.has("default_" + form);
            String resolved =
                    isForm
                            ? "variable.ysm_form_" + form
                            : key.startsWith("roaming.")
                                    ? "variable.ysm_roaming_" + key.substring(8)
                                    : route;
            Double explicit = m.group(2) == null ? null : Double.valueOf(m.group(2));
            if (isForm && explicit != null) formDefaults.putIfAbsent(form, explicit);
            if (initialize && !isForm && !key.startsWith("ysm_")) {
                if (explicit != null) defaults.put(resolved, explicit);
                else defaults.putIfAbsent(resolved, 0d);
            }
            m.appendReplacement(result, Matcher.quoteReplacement(resolved));
        }
        return m.appendTail(result).toString();
    }

    private Object lower(Object value, boolean initialize) throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (Iterator<String> it = object.keys(); it.hasNext(); ) {
                String key = it.next();
                object.put(key, lower(object.get(key), initialize));
            }
        } else if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            for (int i = 0; i < a.length(); i++) a.put(i, lower(a.get(i), initialize));
        } else if (value instanceof String) return variables((String) value, initialize);
        return value;
    }

    static boolean bind(
            JSONObject source,
            JSONObject desc,
            JSONObject clips,
            JSONObject meta,
            JSONObject states,
            java.util.concurrent.Callable<String> mainDocument)
            throws Exception {
        PreParallelAnimations plan = new PreParallelAnimations(meta);
        JSONArray issues = new JSONArray();
        JSONObject scripts = desc.getJSONObject("scripts"),
                aliases = desc.getJSONObject("animations");
        JSONArray sequence = scripts.getJSONArray("animate");
        Map<String, Object> first = new TreeMap<>();
        JSONObject controllers = meta.optJSONObject("ysm_controllers");
        Map<String, String> overrides = new HashMap<>();
        for (Iterator<String> it =
                        controllers == null
                                ? Collections.<String>emptyList().iterator()
                                : controllers.keys();
                it.hasNext(); ) {
            String number = it.next(),
                    name =
                            controllers
                                    .getJSONObject(number)
                                    .optString("name")
                                    .replaceFirst("^controller\\.animation\\.", "");
            if (name.startsWith("player.pre_parallel_"))
                overrides.put(
                        "ysm_author_controller_" + number,
                        name.substring("player.pre_parallel_".length()));
        }
        for (int i = sequence.length() - 1; i >= 0; i--) {
            JSONObject entry = sequence.optJSONObject(i);
            if (entry == null || entry.length() != 1) continue;
            String key = entry.keys().next();
            if (overrides.containsKey(key)) {
                first.put(overrides.get(key), entry);
                sequence.remove(i);
            }
        }
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (int slot = 0; slot <= 7; slot++) {
            String name = "pre_parallel" + slot;
            JSONObject raw = source.optJSONObject(name);
            if (raw == null || first.containsKey(Integer.toString(slot))) continue;
            JSONObject clip = plan.clip(name, raw, springs, issues, false);
            if (clip == null) continue;
            String alias = "ysm_" + name, id = "animation.ysm.player." + name;
            clips.put(id, clip);
            aliases.put(alias, id);
            first.put(Integer.toString(slot), new JSONObject().put(alias, ActionBindings.view));
        }
        if (mainDocument != null && issues.toString().contains("Conflicting spring ")) {
            String document = mainDocument.call();
            Map<String, JSONArray> orders =
                    ControllerSpringClips.boneOrders(
                            document.startsWith("\uFEFF") ? document.substring(1) : document);
            for (int slot = 0; slot < 8; slot++) {
                if (overrides.containsValue(Integer.toString(slot))) continue;
                String name = "pre_parallel" + slot,
                        alias = "ysm_" + name,
                        id = "animation.ysm.player." + name;
                JSONObject raw = source.optJSONObject(name);
                if (raw == null
                        || !plan.visualSprings(
                                name, id, raw, orders.get(name), clips, meta, issues)) continue;
                aliases.put(alias, id);
                first.put(Integer.toString(slot), new JSONObject().put(alias, ActionBindings.view));
            }
        }
        meta.put(version, 1);
        if (issues.length() > 0) meta.put("ysm_pre_parallel_issues", issues);
        if (first.isEmpty()) return false;
        JSONArray ordered = new JSONArray();
        int index = 0;
        if (sequence.length() > 0
                && ("root".equals(sequence.optString(0))
                        || (sequence.optJSONObject(0) != null
                                && sequence.optJSONObject(0).has("root"))))
            ordered.put(sequence.get(index++));
        for (Object layer : first.values()) ordered.put(layer);
        while (index < sequence.length()) ordered.put(sequence.get(index++));
        scripts.put("animate", ordered);
        if (states != null) plan.lower(states, false);
        plan.formDefaults(scripts.getJSONArray("pre_animation"));
        JSONArray pre = scripts.getJSONArray("pre_animation"), springLines = new JSONArray();
        springs.appendTo(springLines);
        append(pre, CodedPreMainAnimation.batches(springLines));
        JSONArray initialize = new JSONArray();
        for (Map.Entry<String, Double> entry : plan.defaults.entrySet())
            initialize.put(entry.getKey() + " = " + entry.getValue() + ";");
        JSONArray packed = CodedPreMainAnimation.batches(initialize);
        append(packed, scripts.optJSONArray("initialize"));
        scripts.put("initialize", packed);
        return true;
    }

    private JSONObject clip(
            String name,
            JSONObject raw,
            BedrockActionRuntime.Bindings springs,
            JSONArray issues,
            boolean keepClock)
            throws Exception {
        JSONObject output = ParticleBindings.lowerTimeline(new JSONObject(raw.toString()));
        JSONObject rawBones = output.optJSONObject("bones"), bones = new JSONObject();
        output.remove("bones");
        // A timeline can read unavailable animation state even when its bone channels are
        // independent.
        for (Iterator<String> it = output.keys(); it.hasNext(); ) {
            String field = it.next();
            try {
                output.put(field, part(output.get(field), springs));
            } catch (IllegalArgumentException blocked) {
                issues.put(name + " / " + field + " · " + blocked.getMessage());
                if (!field.equals("timeline")) return null;
                it.remove();
            }
        }
        for (Iterator<String> it =
                        rawBones == null
                                ? Collections.<String>emptyList().iterator()
                                : rawBones.keys();
                it.hasNext(); ) {
            String nameOfBone = it.next();
            JSONObject rawTrack = rawBones.getJSONObject(nameOfBone), track = new JSONObject();
            for (Iterator<String> keys = rawTrack.keys(); keys.hasNext(); ) {
                String axis = keys.next();
                try {
                    Object value = part(rawTrack.get(axis), springs);
                    // Explicit vectors also work with the 1.16 expression-based uniform scale.
                    if (axis.equals("scale")
                            && (value instanceof Number
                                    || (value instanceof String
                                            && !((String) value).contains(";")
                                            && !((String) value).contains("random"))))
                        value = new JSONArray().put(value).put(value).put(value);
                    track.put(axis, value);
                } catch (IllegalArgumentException blocked) {
                    issues.put(
                            name
                                    + " / "
                                    + nameOfBone
                                    + " / "
                                    + axis
                                    + " · "
                                    + blocked.getMessage());
                }
            }
            if (track.length() > 0) bones.put(nameOfBone, track);
        }
        if (!keepClock
                && bones.length() == 0
                && !output.has("timeline")
                && !output.has("sound_effects")
                && !output.has("particle_effects")) return null;
        output.put("bones", bones).put("loop", true);
        return output;
    }

    // Keep one shared named solver across the active pre-parallel slots. A second occurrence may
    // change the solver's parameters even in channels the host importer accepted individually.
    private boolean visualSprings(
            String name,
            String id,
            JSONObject raw,
            JSONArray order,
            JSONObject clips,
            JSONObject meta,
            JSONArray issues)
            throws Exception {
        JSONObject original = raw.optJSONObject("bones");
        if (original == null
                || order == null
                || !original.toString().toLowerCase(Locale.ROOT).contains("ysm.second_order"))
            return false;
        JSONObject tracks = new JSONObject(original.toString()),
                overrides = new JSONObject(),
                calls = new JSONObject();
        ControllerSpringClips compiler = new ControllerSpringClips(0);
        for (int index = 0; index < order.length(); index++) {
            String bone = order.getString(index);
            JSONObject track = tracks.optJSONObject(bone);
            if (track == null) continue;
            for (String axis : new String[] {"rotation", "position", "scale"}) {
                Object value = track.opt(axis);
                if (value == null
                        || !value.toString().toLowerCase(Locale.ROOT).contains("ysm.second_order"))
                    continue;
                JSONObject staged = new JSONObject();
                try {
                    Object expr = compiler.visualChannel(value, staged);
                    if (staged.length() == 0) continue;
                    expr = part(expr, new BedrockActionRuntime.Bindings());
                    for (Iterator<String> sites = staged.keys(); sites.hasNext(); ) {
                        JSONArray args = staged.getJSONArray(sites.next());
                        for (int i = 1; i < args.length(); i++)
                            args.put(i, variables(args.getString(i), true));
                    }
                    PreviewPoseInputs inputs = new PreviewPoseInputs(meta, true);
                    if (!inputs.bindVisualSprings(staged, new ControllerSpringState())) continue;
                    JSONObject translated = new JSONObject().put(axis, expr);
                    JSONObject probe =
                            new JSONObject().put("bones", new JSONObject().put(bone, translated));
                    BedrockExpressions.prepare(new JSONObject().put(id, probe));
                    if (TexturePreviewAnimation.parse(probe, inputs).unsupportedExpressions != 0)
                        continue;
                    JSONObject accepted = overrides.optJSONObject(bone);
                    if (accepted == null) overrides.put(bone, accepted = new JSONObject());
                    accepted.put(axis, translated.get(axis));
                    for (Iterator<String> keys = staged.keys(); keys.hasNext(); ) {
                        String key = keys.next();
                        calls.put(key, staged.get(key));
                    }
                } catch (IllegalArgumentException | java.io.IOException unsupported) {
                    // The host's existing channel or its per-channel diagnostic remains
                    // authoritative.
                }
            }
        }
        if (calls.length() == 0) return false;
        if (!clips.has(id)) {
            // An entirely conflicted slot can still own a blend weight, timeline, or playback
            // clock.
            JSONObject envelope = new JSONObject(raw.toString());
            envelope.remove("bones");
            JSONObject host =
                    clip(
                            name,
                            envelope,
                            new BedrockActionRuntime.Bindings(),
                            new JSONArray(),
                            true);
            if (host == null) return false;
            clips.put(id, host);
        }
        JSONObject programs = meta.optJSONObject(ControllerSpringClips.metadata);
        if (programs == null) meta.put(ControllerSpringClips.metadata, programs = new JSONObject());
        programs.put(
                id,
                new JSONObject()
                        .put("bones", order)
                        .put("calls", calls)
                        .put(visualBones, overrides));
        for (int i = issues.length() - 1; i >= 0; i--) {
            String[] parts = issues.getString(i).split(" · Conflicting spring ", 2);
            if (parts.length != 2) continue;
            String[] path = parts[0].split(" / ", 3);
            if (path.length != 3 || !name.equals(path[0])) continue;
            JSONObject restored = overrides.optJSONObject(path[1]);
            if (restored != null && restored.has(path[2])) issues.remove(i);
        }
        return true;
    }

    private Object part(Object raw, BedrockActionRuntime.Bindings springs) throws Exception {
        BedrockActionRuntime.Bindings staged = new BedrockActionRuntime.Bindings(springs);
        Object value = PlayerClipBindings.translate(raw, staged);
        if (value.toString().contains("ctrl.")) throw new IllegalArgumentException("等待作者控制器输入");
        value = lower(value, true);
        springs.adopt(staged);
        return value;
    }

    private void formDefaults(JSONArray pre) throws JSONException {
        if (formDefaults.isEmpty()) return;
        for (Map.Entry<Integer, Double> e : formDefaults.entrySet())
            actions.put("default_" + e.getKey(), e.getValue());
        int key = 0;
        for (int i = 0; i < pre.length(); i++) {
            Matcher matcher = PreParallelAnimations.form.matcher(pre.getString(i));
            StringBuffer line = new StringBuffer();
            while (matcher.find()) {
                if (matcher.group(1).equals("key"))
                    key = (int) Double.parseDouble(matcher.group(2));
                else if (formDefaults.containsKey(key))
                    matcher.appendReplacement(
                            line, "variable.ysm_act_form_value = " + formDefaults.get(key) + ";");
            }
            pre.put(i, matcher.appendTail(line).toString());
        }
    }

    private static void append(JSONArray target, JSONArray from) throws JSONException {
        for (int i = 0; from != null && i < from.length(); i++) target.put(from.get(i));
    }

    static JSONObject read(File file) throws Exception {
        return new JSONObject(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }
}
