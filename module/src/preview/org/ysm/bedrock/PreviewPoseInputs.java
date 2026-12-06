package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 汇总物品栏头像或实时玩家小人所需的作者姿势变量。 */
final class PreviewPoseInputs {
    private static final String[] playerQueries = {
        "target_x_rotation",
        "target_y_rotation",
        "ground_speed",
        "health",
        "max_health",
        "modified_distance_moved",
        "modified_move_speed",
        "is_riding",
        "vertical_speed",
        "yaw_speed",
        "is_on_ground",
        "is_moving",
        "is_jumping",
        "is_sneaking",
        "is_sprinting",
        "is_swimming",
        "is_in_water",
        "is_sleeping",
        "is_on_fire",
        "hurt_time"
    };
    private static final Pattern worldCall =
            Pattern.compile(
                    "('(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\")|(?<![\\w.])((?:q|query)\\.time_stamp|tlm\\.is_sitting)\\s*\\(\\s*\\)",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern bodyYaw =
            Pattern.compile(
                    "(?i)(?<![\\w.])(?:query|q)\\.body_y_rotation\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())");
    private static final Pattern indexedHeadX =
            Pattern.compile(
                    "(?i)(?<![\\w.])(?:query|q)\\.head_x_rotation\\s*\\(\\s*0(?:\\.0+)?\\s*\\)");
    private static final Pattern positionQuery =
            Pattern.compile(
                    "(?i)(?<![\\w.])(?:query|q)\\.position\\s*\\(\\s*([012])(?:\\.0+)?\\s*\\)");
    private static final Pattern headYaw =
            Pattern.compile(
                    "(?i)(?<![\\w.])(?:query|q)\\.head_y_rotation(?:\\s*\\(\\s*0(?:\\.0+)?\\s*\\)|(?![\\w.]|\\s*\\())");
    private static final String mainHand = "preview_has_mainhand", offHand = "preview_has_offhand";
    // A nonzero second argument asks for the rendered item, which can differ from the equipped
    // stack.
    private static final Pattern handPresent =
            Pattern.compile(
                    "'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"|(?<![\\w.])(?:q|query)\\.get_equipped_item_name\\s*\\(\\s*"
                            + "(?:(?:(['\"])(main_hand|off_hand)\\1|([01]))\\s*(?:,\\s*0\\s*)?)?\\)\\s*(!=|==)\\s*(?:''|\"\")"
                            + "|(?<![\\w.])ysm\\.has_(mainhand|offhand)\\b(?:\\s*\\(\\s*\\)|(?![\\w.]|\\s*\\())",
                    Pattern.CASE_INSENSITIVE);

    private static final Pattern defaultAssignment =
            Pattern.compile(
                    "(?i)\\b((?:v|variable)\\.[a-z_][a-z0-9_.]*)\\s*\\?\\?\\s*([-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d+)?)");
    private final JSONObject defaults;
    private final JSONObject continuousItems;
    private final String skin;
    private final String[] heldItems;
    private final boolean live;
    private final java.util.Random random;
    private final Map<String, Float> savedForms = new HashMap<>();
    private Map<String, PreviewExpression.Value> springCalls;
    private PreviewBoneFunctions previewFunctions;

    void bindFunctions(PreviewBoneFunctions functions) {
        previewFunctions = functions;
    }

    PreviewPoseInputs(JSONObject metadata, boolean live) {
        this(metadata, live, null);
    }

    PreviewPoseInputs(JSONObject metadata, Map<Integer, Float> savedForms) {
        this(metadata, false);
        for (Map.Entry<Integer, Float> form : savedForms.entrySet()) {
            int channel = form.getKey();
            this.savedForms.put(
                    Integer.toString(channel), RouletteForms.savedValue(defaults, channel, form.getValue()));
        }
    }

    PreviewPoseInputs(JSONObject metadata, boolean live, String[] heldItems) {
        this(metadata, live, heldItems, new java.util.Random());
    }

    PreviewPoseInputs(
            JSONObject metadata, boolean live, String[] heldItems, java.util.Random random) {
        this.random = random;
        this.heldItems = heldItems;
        this.defaults = metadata.optJSONObject("ysm_actions");
        this.continuousItems = metadata.optJSONObject(ContinuousItemInputs.metadata);
        String path = metadata.optString("ysm_texture_source");
        String name = path.substring(path.lastIndexOf('/') + 1);
        int extension = name.lastIndexOf('.');
        this.skin = extension < 0 ? name : name.substring(0, extension);
        this.live = live;
    }

    // Bind calls to expressions, so branches and absent model bones never mutate the solver.

    boolean bindVisualSprings(JSONObject calls, ControllerSpringState physics)
            throws JSONException {
        // The importer numbers an inner call before its enclosing call. JSONObject
        // member iteration alone does not preserve this dependency across runtimes.
        String prefix = "variable.ysm_controller_spring_";
        java.util.TreeMap<Integer, String> ordered = new java.util.TreeMap<>();
        for (java.util.Iterator<String> it = calls.keys(); it.hasNext(); ) {
            String slot = it.next();
            if (!slot.startsWith(prefix))
                throw new JSONException("Invalid controller spring slot " + slot);
            try {
                ordered.put(Integer.parseInt(slot.substring(prefix.length())), slot);
            } catch (NumberFormatException invalid) {
                throw new JSONException("Invalid controller spring slot " + slot);
            }
        }
        springCalls = new HashMap<>();
        boolean complete = true;
        for (String slot : ordered.values()) {
            JSONArray args = calls.getJSONArray(slot);
            String name = args.getString(0);
            try {
                PreviewExpression.Value input = compile(args.get(1).toString());
                PreviewExpression.Value frequency = compile(args.get(2).toString());
                PreviewExpression.Value damping = compile(args.get(3).toString());
                PreviewExpression.Value response = compile(args.get(4).toString());
                springCalls.put(
                        slot,
                        (t, e) ->
                                physics.sample(
                                        name,
                                        (float) input.at(t, e),
                                        (float) frequency.at(t, e),
                                        (float) damping.at(t, e),
                                        (float) response.at(t, e)));
            } catch (IllegalArgumentException outsidePreview) {
                // Compatible clips publish this call's evaluated output during host pre_animation.
                // A read also lets enclosing calls consume it without advancing the solver twice.
                springCalls.put(slot, variable(slot, 0, true));
                complete = false;
            }
        }
        return complete;
    }

    // The paper doll reads the actor's evaluated values on Android's UI thread.

    PreviewExpression.Value compile(String source) {
        if (previewFunctions != null) source = previewFunctions.lower(source);
        if (source.indexOf('(') >= 0) source = worldCall.matcher(source).replaceAll("$1$2");
        source = handChecks(source);
        source =
                PlayerRelativeMovement.lower(
                        PlayerItemExpressions.lower(ShoulderExpressions.lower(source)));
        source =
                bodyYaw.matcher(source)
                        .replaceAll("math.min_angle(variable.ysm_portrait_body_y_rotation)");
        source = indexedHeadX.matcher(source).replaceAll("variable.ysm_portrait_head_x_rotation");
        source = positionQuery.matcher(source).replaceAll("variable.ysm_portrait_position_$1");
        source = headYaw.matcher(source).replaceAll("variable.ysm_portrait_head_y_rotation");
        Map<String, PreviewExpression.Value> optional = new HashMap<>();
        Matcher m = defaultAssignment.matcher(source);
        StringBuffer prepared = new StringBuffer();
        while (m.find()) {
            String alias = "preview_optional_" + optional.size();
            optional.put(
                    alias,
                    variable(
                            m.group(1).toLowerCase(java.util.Locale.ROOT),
                            Double.parseDouble(m.group(2)),
                            true));
            m.appendReplacement(prepared, alias);
        }
        m.appendTail(prepared);
        return PreviewExpression.compile(
                prepared.toString(),
                name -> {
                    if (name.equals(mainHand) || name.equals(offHand)) {
                        int slot = name.equals(mainHand) ? 0 : 1;
                        // The slot is updated together with its displayed mesh before sampling this
                        // frame.
                        return (t, e) ->
                                heldItems != null
                                                && heldItems[slot] != null
                                                && !heldItems[slot].isEmpty()
                                        ? 1
                                        : 0;
                    }
                    if (springCalls != null) {
                        PreviewExpression.Value call = springCalls.get(name);
                        if (call != null) return call;
                    }
                    if (previewFunctions != null) {
                        PreviewExpression.Value value = previewFunctions.value(name);
                        if (value != null) return value;
                    }
                    if (name.equals("ysm.food_level")
                            || name.equals("variable.ysm_food_level")
                            || name.equals("v.ysm_food_level"))
                        return variable("variable.ysm_food_level", 20, true);
                    if (name.startsWith("v.") || name.startsWith("variable."))
                        return variable(name, 0, false);
                    if (name.equals("ysm.rendering_in_inventory")
                            || name.equals("q.is_in_ui")
                            || name.equals("query.is_in_ui")) return (t, e) -> live ? 0 : 1;
                    // TlmClientCompat.addEmptyBinding returns false for a player without the maid
                    // mod.
                    if (name.equals("tlm.is_sitting")) return (t, e) -> 0;
                    if (name.startsWith("q.") || name.startsWith("query.")) {
                        String query = name.substring(name.indexOf('.') + 1);
                        // WorldBuiltins uses level.getDayTime(). The Bedrock query of the same name
                        // reads getCurrentTick() and continues advancing with daylight frozen.
                        if (query.equals("time_stamp"))
                            return variable("variable.ysm_portrait_day_time", 0, true);
                        if (live && query.equals("life_time"))
                            return variable("variable.ysm_debug_clock", 0, true);
                        for (String supported : playerQueries)
                            if (query.equals(supported)) {
                                double fallback =
                                        query.equals("health") || query.equals("max_health")
                                                ? 20
                                                : 0;
                                return variable("variable.ysm_portrait_" + query, fallback, true);
                            }
                    }
                    return optional.get(name);
                },
                random);
    }

    private static String handChecks(String source) {
        String lower = source.toLowerCase(java.util.Locale.ROOT);
        if (!lower.contains("get_equipped_item_name") && !lower.contains("ysm.has_")) return source;
        Matcher checks = handPresent.matcher(source);
        StringBuffer result = new StringBuffer();
        while (checks.find()) {
            String comparison = checks.group(4), author = checks.group(5);
            if (comparison == null && author == null) continue;
            boolean offhand =
                    "off_hand".equalsIgnoreCase(checks.group(2))
                            || "1".equals(checks.group(3))
                            || "offhand".equalsIgnoreCase(author);
            String input = offhand ? offHand : mainHand;
            checks.appendReplacement(result, "==".equals(comparison) ? "(!" + input + ")" : input);
        }
        return checks.appendTail(result).toString();
    }

    private PreviewExpression.Value variable(String alias, double fallback, boolean explicit) {
        String name = alias.startsWith("v.") ? "variable." + alias.substring(2) : alias;
        if (name.startsWith(PlayerItemExpressions.skin)) {
            boolean matches = name.substring(PlayerItemExpressions.skin.length()).equals(skin);
            return (t, e) -> matches ? 1 : 0;
        }
        if (continuousItems != null && name.startsWith("variable.roaming.")) {
            String input = continuousItems.optString(name.substring("variable.roaming.".length()));
            if (!input.isEmpty()) name = input;
        }
        // Older imports may still contain the author predicate and have no corresponding host
        // variable.
        if (live && heldItems != null && name.startsWith(PlayerItemExpressions.named)) {
            Matcher item = PlayerItemExpressions.namedField.matcher(name);
            if (item.matches()) {
                int slot = "mainhand".equals(item.group(1)) ? 0 : 1;
                String path = item.group(2), id = "minecraft:" + path;
                return (t, e) -> id.equals(heldItems[slot]) || path.equals(heldItems[slot]) ? 1 : 0;
            }
        }
        int key = ActionBindings.code(name);
        String routed = name.startsWith("variable.roaming.") ? "variable.ysm_form_" + key : name;
        String prefix = "variable.ysm_form_";
        String encoded =
                routed.startsWith(prefix)
                        ? routed.substring(prefix.length())
                        : Integer.toString(key);
        Float saved = savedForms.get(encoded);
        if (saved != null) return (t, e) -> saved;
        double initial =
                explicit || defaults == null
                        ? fallback
                        : defaults.optDouble("default_" + encoded, fallback);
        return (t, e) -> initial;
    }
}
