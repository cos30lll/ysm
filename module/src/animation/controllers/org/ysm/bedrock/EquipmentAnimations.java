package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 将作者手部轨道和物品控制器的装备过滤条件绑定到同一套输入。 */
final class EquipmentAnimations {
    private static final java.util.regex.Pattern binding =
            java.util.regex.Pattern.compile(
                    "(?:(?:hold|use|swing)_(?:mainhand|offhand)|swing|head|chest|legs|feet)[:$#].+");

    static boolean isBinding(String name) {
        return EquipmentAnimations.binding.matcher(name).matches();
    }

    static String item(String hand, String filter) {
        if (!hand.equals("mainhand") && !hand.equals("offhand")) return null;
        String item =
                hand.equals("mainhand")
                        ? "query.get_equipped_item_name('main_hand')"
                        : "query.get_equipped_item_name('off_hand')";
        if (filter.equals("empty") || filter.equals(":empty")) return item + " == ''";
        if (filter.startsWith("$minecraft:") && filter.substring(11).matches("[a-z0-9_]+"))
            return item + " == '" + filter.substring(11) + "'";
        if (!filter.startsWith(":")) return null;
        String type = filter.substring(1);
        List<String> items = new ArrayList<>();
        switch (type) {
            case "sword":
            case "pickaxe":
            case "shovel":
            case "axe":
            case "hoe":
                for (String material :
                        new String[] {"wooden", "stone", "iron", "golden", "diamond", "netherite"})
                    items.add(material + "_" + type);
                break;
            case "spear":
                items.add("trident");
                break;
            case "throwable_potion":
                items.addAll(Arrays.asList("splash_potion", "lingering_potion"));
                break;
            case "drink":
                items.addAll(Arrays.asList("potion", "milk_bucket", "honey_bottle"));
                break;
            case "eat":
                items.addAll(
                        Arrays.asList(
                                "apple",
                                "golden_apple",
                                "appleenchanted",
                                "bread",
                                "mushroom_stew",
                                "rabbit_stew",
                                "beetroot_soup",
                                "suspicious_stew",
                                "porkchop",
                                "cooked_porkchop",
                                "beef",
                                "cooked_beef",
                                "chicken",
                                "cooked_chicken",
                                "muttonraw",
                                "muttoncooked",
                                "rabbit",
                                "cooked_rabbit",
                                "fish",
                                "cooked_fish",
                                "salmon",
                                "cooked_salmon",
                                "clownfish",
                                "pufferfish",
                                "cookie",
                                "melon",
                                "dried_kelp",
                                "carrot",
                                "golden_carrot",
                                "potato",
                                "baked_potato",
                                "poisonous_potato",
                                "pumpkin_pie",
                                "rotten_flesh",
                                "spider_eye",
                                "chorus_fruit",
                                "beetroot",
                                "sweet_berries"));
                break;
            case "shield":
            case "bow":
            case "fishing_rod":
            case "crossbow":
            case "spyglass":
                items.add(type);
                break;
            case "charged_crossbow":
                return "(" + item + " == 'crossbow' && " + charged(hand) + ")";
            default:
                return null;
        }
        List<String> tests = new ArrayList<>();
        for (String id : items) tests.add(item + " == '" + id + "'");
        return "(" + String.join(" || ", tests) + ")";
    }

    private static String charged(String hand) {
        return hand.equals("mainhand") ? PlayerItemExpressions.main : PlayerItemExpressions.off;
    }

    static String condition(String operation, String hand, String filter) {
        boolean fishing =
                operation.equals("hold") && hand.equals("mainhand") && filter.equals(":fishing");
        String matches = fishing ? PlayerItemExpressions.fishing : item(hand, filter);
        if (matches == null) return null;
        String mainUse = "query.main_hand_item_use_duration > 0.0";
        String using =
                "(query.is_using_item && "
                        + (hand.equals("mainhand") ? mainUse : "!(" + mainUse + ")")
                        + ")";
        if (operation.equals("hold"))
            return "(!" + using + " && variable.attack_time <= 0 && " + matches + ")";
        if (operation.equals("use"))
            return "(" + using + " && !query.is_sleeping && " + matches + ")";
        if (operation.equals("swing") && hand.equals("mainhand"))
            return "(variable.attack_time > 0 && !query.is_sleeping && " + matches + ")";
        return null;
    }

    private static String selectionGuard(
            JSONObject source, String slot, String filter, String matches) {
        // A charged crossbow and a deployed hook precede ordinary main-hand item selection.
        if (slot.equals("hold_mainhand") && source.has("hold_mainhand:fishing")) {
            if (filter.equals(":fishing"))
                return source.has("hold_mainhand:charged_crossbow")
                        ? " && !" + charged("mainhand")
                        : "";
        }
        StringBuilder guard = new StringBuilder();
        if (slot.equals("hold_mainhand")
                && source.has("hold_mainhand:fishing")
                && !filter.equals(":charged_crossbow"))
            guard.append(" && !").append(PlayerItemExpressions.fishing);
        if (matches == null || !filter.startsWith(":") || filter.equals(":charged_crossbow"))
            return guard.toString();
        // ConditionalHold/Use/Swing test an exact item ID before its class.
        String hand = slot.endsWith("_offhand") ? "offhand" : "mainhand";
        for (Iterator<String> names = source.keys(); names.hasNext(); ) {
            String exact = names.next();
            if (!exact.startsWith(slot + "$minecraft:")) continue;
            String predicate = item(hand, exact.substring(slot.length()));
            if (predicate != null && matches.contains(predicate))
                guard.append(" && !(").append(predicate).append(')');
        }
        return guard.toString();
    }

    static void bind(
            JSONObject source,
            JSONObject desc,
            JSONObject clips,
            JSONObject metadata,
            boolean codedSword)
            throws Exception {
        JSONObject aliases = desc.getJSONObject("animations"),
                scripts = desc.getJSONObject("scripts");
        JSONArray active = scripts.getJSONArray("animate");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        java.util.Set<String> stockNames = EquipmentTimeline.stockNames(scripts);
        int eventClips = 0;
        Map<String, List<String>> specialized = new LinkedHashMap<>();
        BedrockActionRuntime.Bindings springs = new BedrockActionRuntime.Bindings();
        for (Iterator<String> it = source.keys(); it.hasNext(); ) {
            String key = it.next();
            int split = key.indexOf('$');
            if (split < 0) split = key.indexOf(':');
            if (split < 1) continue;
            String slot = key.substring(0, split), filter = key.substring(split);
            if (filter.equals(":spyglass") && !aliases.has("holding_spyglass")) continue;
            if (codedSword
                    && (slot.equals("swing") || slot.equals("swing_mainhand"))
                    && filter.equals(":sword")) continue;
            int armor = Arrays.asList("head", "chest", "legs", "feet").indexOf(slot);
            String test = null;
            if (armor >= 0 && filter.equals(":default"))
                test = "query.has_armor_slot(" + armor + ")";
            else {
                String[] parts = slot.split("_", 2);
                if (parts.length == 2) test = condition(parts[0], parts[1], filter);
                else if (slot.equals("swing")) test = condition("swing", "mainhand", filter);
                if (test != null
                        && filter.equals(":crossbow")
                        && source.has(slot + ":charged_crossbow"))
                    test += " && !" + charged(parts.length == 2 ? parts[1] : "mainhand");
            }
            if (test == null) continue;
            String matches = item(slot.endsWith("_offhand") ? "offhand" : "mainhand", filter);
            String priority = selectionGuard(source, slot, filter, matches);
            test += priority;
            JSONObject raw = source.optJSONObject(key);
            EquipmentTimeline timeline = null;
            if (raw != null && raw.has("timeline")) {
                try {
                    timeline = new EquipmentTimeline(raw, slot, eventClips);
                    timeline.validateHostNames(stockNames);
                } catch (IllegalArgumentException error) {
                    JSONArray issues = metadata.optJSONArray("ysm_equipment_script_issues");
                    if (issues == null) {
                        issues = new JSONArray();
                        metadata.put("ysm_equipment_script_issues", issues);
                    }
                    issues.put(key + " · " + error.getMessage());
                    continue;
                }
            }
            JSONObject clip = PlayerClipBindings.translatedClip(source, key, springs);
            if (clip == null) {
                if (timeline != null) {
                    JSONArray issues = metadata.optJSONArray("ysm_equipment_script_issues");
                    if (issues == null) {
                        issues = new JSONArray();
                        metadata.put("ysm_equipment_script_issues", issues);
                    }
                    issues.put(key + " · 骨骼动作含未适配的表达式");
                }
                continue;
            }
            if (timeline != null) {
                test = timeline.emit(clip, pre, matches + priority, test);
                eventClips++;
            }
            if (!slot.startsWith("swing") && !clip.has("loop")) clip.put("loop", true);
            String name = "equipment_" + key.replaceAll("[^A-Za-z0-9_]", "_");
            PlayerClipBindings.bindClip(
                    aliases, active, clips, clip, name, ActionBindings.view + " && (" + test + ")");
            String generic =
                    slot.equals("swing") || slot.equals("swing_mainhand") ? "swing_hand" : slot;
            if (aliases.has("ysm_" + generic)
                    && (generic.startsWith("use_") || generic.equals("swing_hand"))) {
                String hand = generic.equals("use_offhand") ? "offhand" : "mainhand";
                String match = item(hand, filter);
                if (match != null)
                    specialized.computeIfAbsent(generic, k -> new ArrayList<>()).add(match);
            }
        }
        for (Map.Entry<String, List<String>> group : specialized.entrySet()) {
            String flag = "variable.ysm_equipped_" + group.getKey();
            pre.put(flag + " = 0;");
            for (String match : group.getValue())
                pre.put(flag + " = " + flag + " || " + match + ";");
            String alias = "ysm_" + group.getKey();
            for (int i = 0; i < active.length(); i++) {
                JSONObject entry = active.optJSONObject(i);
                if (entry != null && entry.has(alias))
                    entry.put(alias, "(" + entry.getString(alias) + ") && !" + flag);
            }
        }
        springs.appendTo(pre);
    }

    static void bindHud(JSONObject desc, JSONObject metadata) throws Exception {
        JSONObject scripts = desc.getJSONObject("scripts"),
                aliases = desc.getJSONObject("animations");
        JSONArray active = scripts.getJSONArray("animate"),
                pre = scripts.getJSONArray("pre_animation");
        JSONArray layers = new JSONArray();
        for (int i = 0; i < active.length() && layers.length() < 4096; i++) {
            JSONObject binding = active.optJSONObject(i);
            if (binding == null) continue;
            String name = binding.keys().next();
            if (!name.startsWith("ysm_equipment_")
                    && !name.equals("ysm_swing_hand")
                    && !name.equals("ysm_use_mainhand")
                    && !name.equals("ysm_use_offhand")) continue;
            String condition = binding.getString(name);
            if (!condition.contains(ActionBindings.view)) continue;
            String flag = "variable.ysm_hud_layer_" + layers.length();
            pre.put(flag + " = " + condition.replace(ActionBindings.view, "1.0") + ";");
            pre.put(
                    "variable.ysm_hud_layer = "
                            + (layers.length() * 2)
                            + " + ("
                            + flag
                            + " ? 1 : 0);");
            binding.put(name, ActionBindings.view + " && " + flag);
            layers.put(aliases.getString(name));
        }
        if (layers.length() > 0) metadata.put("ysm_hud_layers", layers);
    }

    // All imported and previously cached packs pass through this last lowering step.
    // Evaluate a shared item class once per hand in bounded expressions.
    static boolean compact(JSONObject desc, JSONObject controllers) throws Exception {
        JSONObject scripts = desc.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation");
        JSONArray animate = scripts.getJSONArray("animate");
        JSONArray prefix = new JSONArray();
        for (String hand : new String[] {"mainhand", "offhand"}) {
            for (String category :
                    new String[] {"eat", "sword", "pickaxe", "shovel", "axe", "hoe"}) {
                String original = item(hand, ":" + category);
                String flag = "variable.ysm_item_" + hand + "_" + category;
                boolean used = replace(animate, original, flag) | replace(pre, original, flag);
                if (controllers != null) used |= replace(controllers, original, flag);
                if (!used) continue;
                String[] terms = original.substring(1, original.length() - 1).split(" \\|\\| ");
                for (int start = 0; start < terms.length; start += 3) {
                    StringBuilder line = new StringBuilder(flag).append(" = ");
                    if (start > 0) line.append(flag).append(" || ");
                    line.append(
                            String.join(
                                    " || ",
                                    Arrays.copyOfRange(
                                            terms, start, Math.min(terms.length, start + 3))));
                    prefix.put(line.append(';').toString());
                }
            }
        }
        if (prefix.length() == 0) return false;
        for (int i = 0; i < pre.length(); i++) prefix.put(pre.get(i));
        scripts.put("pre_animation", prefix);
        return true;
    }

    // The scalar mesh sampler cannot call Bedrock's string-valued equipment queries.
    // Expose only the hand predicates used by weighted controller layers on this model.

    private static boolean replace(Object value, String from, String to) throws Exception {
        boolean changed = false;
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                Object child = array.get(i);
                if (child instanceof String && ((String) child).contains(from)) {
                    array.put(i, ((String) child).replace(from, to));
                    changed = true;
                } else if (!(child instanceof String)) changed |= replace(child, from, to);
            }
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object child = object.get(key);
                if (child instanceof String && ((String) child).contains(from)) {
                    object.put(key, ((String) child).replace(from, to));
                    changed = true;
                } else if (!(child instanceof String)) changed |= replace(child, from, to);
            }
        }
        return changed;
    }
}
