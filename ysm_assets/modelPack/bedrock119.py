"""1.19.70 的原包模板、Molang 能力和实体渲染规则。"""

import json
import re

from .entities.minecart import findTarget

playerTemplate = "assets/resource_packs/vanilla_1.19.50/entity/player.entity.json"
personaTemplate = "assets/resource_packs/vanilla_1.19.50/render_controllers/persona.render_controllers.json"
resourcePrefix = "assets/resource_packs/vanilla/"
cartTemplate = "assets/resource_packs/vanilla_1.17.0/entity/minecart.entity.json"
boatDefinition = "entity/boat.entity.json"
# 1.19.70 将按玩家筛选乘员的查询标作实验功能，稳定模板使用通用乘员查询。
rider = "query.has_rider"
expressions = {
    "has_mainhand": "(query.get_equipped_item_name('main_hand') != '')",
    "has_offhand": "(query.get_equipped_item_name('off_hand') != '')",
    "has_helmet": "query.has_armor_slot(0)",
    "has_chest_plate": "query.has_armor_slot(1)",
    "has_leggings": "query.has_armor_slot(2)",
    "has_boots": "query.has_armor_slot(3)",
    "has_elytra": "query.is_item_name_any('slot.armor.chest', 'minecraft:elytra')",
    "ground_speed2": "query.ground_speed",
    "head_yaw": "query.target_y_rotation",
    "head_pitch": "query.target_x_rotation",
    "rendering_in_inventory": "query.is_in_ui",
    "food_level": "20",
}
quotedLiteral = r"'(?:\\.|[^'\\])*'" + "|" + r'"(?:\\.|[^"\\])*"'
inputPattern = re.compile(
    rf"{quotedLiteral}|(?<![\w.])ysm\.({'|'.join(expressions)})\b(?:\s*\(\s*\)|(?!\s*\())", re.I
)
textureName = r"(?<![\w.])ysm\.texture_name\b(?:\s*\(\s*\))?"
textureCompare = re.compile(
    rf"({textureName})\s*(==|!=)\s*({quotedLiteral})|({quotedLiteral})\s*(==|!=)\s*({textureName})|{quotedLiteral}",
    re.I,
)
customSymbolPattern = re.compile(rf"{quotedLiteral}|(?<![\w.])((?:ysm|ctrl|fn|function)\.[a-z_][\w.]*)", re.I)


def lowerInputs(value, limitations, texture=None):
    if isinstance(value, dict):
        return {key: lowerInputs(item, limitations, texture) for key, item in value.items()}
    if isinstance(value, list):
        return [lowerInputs(item, limitations, texture) for item in value]
    if not isinstance(value, str) or "ysm." not in value.lower():
        return value

    def replace(match):
        name = match[1].lower() if match[1] else None
        if name == "food_level":
            limitations.add("food_level: standalone resource packs use the normal, full-hunger pose")
        return expressions[name] if name else match[0]

    if texture is not None and "texture_name" in value.lower():

        def compare(match):
            _, leftOp, right, left, rightOp, _ = match.groups()
            literal = right or left
            if literal is None:
                return match[0]
            equal = literal[1:-1] == texture
            return "1.0" if equal == ((leftOp or rightOp) == "==") else "0.0"

        value = textureCompare.sub(compare, value)
    return inputPattern.sub(replace, value)


def translateAnimation(name, raw, skipped, translate):
    """某条骨骼通道缺少输入时保留其余通道，混合或播放输入缺失则影响整个片段。"""

    def part(value):
        if isinstance(value, list):
            return [part(item) for item in value]
        if isinstance(value, dict):
            return {key: part(item) for key, item in value.items()}
        if isinstance(value, str):
            lowered = translate(value)
            for symbol in customSymbolPattern.finditer(lowered):
                if symbol[1]:
                    raise ValueError("Unsupported expression " + symbol[1])
            return lowered
        return value

    result = {}
    for field, value in raw.items():
        if field == "bones":
            bones = {}
            for bone, track in value.items():
                channels = {}
                for channel, values in track.items():
                    try:
                        converted = part(values)
                        if channel == "scale" and isinstance(converted, (float, int)):
                            converted = [converted] * 3
                        channels[channel] = converted
                    except ValueError as error:
                        skipped.append(f"{name}/{bone}/{channel}: {error}")
                if channels or (not track and raw.get("override_previous_animation") is True):
                    bones[bone] = channels
            if bones:
                result[field] = bones
        elif field == "timeline" and isinstance(value, dict):
            events = {}
            for time, event in value.items():
                try:
                    events[time] = part(event)
                except ValueError as error:
                    skipped.append(f"{name}/timeline/{time}: {error}")
            if events:
                result[field] = events
        else:
            result[field] = part(value)
    if raw.get("bones") and not any(
        result.get(key) for key in ("bones", "timeline", "sound_effects", "particle_effects")
    ):
        raise ValueError("No playable channels")
    return result


def stockResources(apk, nativeBoat=False):
    # 此 APK 的最新稳定玩家定义来自 1.19.50，包含旁观者和附着物分支。
    player = json.loads(apk.read(playerTemplate))
    desc = player["minecraft:client_entity"]["description"]
    # 1.19.10 的根控制器仍引用呼吸动画，从当前 APK 的基础定义补齐 1.19.50 遗漏的别名。
    alias = "first_person_breathing_bob"
    if alias not in desc["animations"]:
        basePlayer = json.loads(apk.read(resourcePrefix + "entity/player.entity.json"))
        desc["animations"][alias] = basePlayer["minecraft:client_entity"]["description"]["animations"][alias]
    if not desc.get("enable_attachables") or not any(
        isinstance(rule, dict) and "controller.render.player.third_person_spectator" in rule
        for rule in desc["render_controllers"]
    ):
        raise ValueError("Missing target player spectator and attachable bindings")
    actors = {
        kind: apk.read(resourcePrefix + "entity/" + kind + "_v3.entity.json") for kind in ("horse", "mule")
    }
    if nativeBoat:
        base = json.loads(apk.read(resourcePrefix + boatDefinition))
        update = json.loads(apk.read("assets/resource_packs/vanilla_1.19.0/" + boatDefinition))
        desc = base["minecraft:client_entity"]["description"]
        desc["textures"].update(update["minecraft:client_entity"]["description"]["textures"])
        actors["boat"] = json.dumps(base).encode()
        actors["chest_boat"] = apk.read("assets/resource_packs/vanilla_1.19.0/entity/chest_boat.entity.json")
    return player, apk.read(cartTemplate), actors, json.loads(apk.read(personaTemplate))


def boatBindings(files, kind):
    path = f"entity/{kind}.entity.json"
    entity = json.loads(files[path])
    desc = entity["minecraft:client_entity"]["description"]
    desc["min_engine_version"] = "1.19.70"
    desc["render_controllers"] = [{"controller.render.ysm." + kind: rider}]
    # 船只、矿车和马匹的作者动画读取相同的乘员变量。
    pre = desc["scripts"]["pre_animation"]
    idx = pre.index("variable.ysm_vehicle_rider = 0.0;")
    pre[idx] = "variable.ysm_vehicle_rider = " + rider + ";"
    files[path] = json.dumps(entity, separators=(",", ":")).encode()


def playerBindings(desc, persona):
    # 角色创建器追加独立脸部和身体绘制层。作者模型启用时，需要同时隐藏这些层。
    for name, controller in persona["render_controllers"].items():
        if not name.endswith((".third_person", ".first_person")):
            continue
        local = "variable.ysm_is_local" if name.endswith(".third_person") else "variable.ysm_show_arms"
        for entry in controller["part_visibility"]:
            for bone, condition in entry.items():
                if condition is True:
                    condition = "1.0"
                if isinstance(condition, str):
                    entry[bone] = f"(!{local} || query.is_spectator) && ({condition})"

    inputs = desc["scripts"]["pre_animation"]
    for idx, line in enumerate(inputs):
        if line == "variable.ysm_is_local = 0.0;":
            inputs[idx] = "variable.ysm_is_local = query.is_local_player;"
        elif line == "variable.ysm_show_arms = 0.0;":
            inputs[idx] = "variable.ysm_show_arms = query.is_local_player;"
        elif line.startswith(
            "variable.ysm_mainhand_charged_crossbow = 0; variable.ysm_offhand_charged_crossbow = 0;"
        ):
            inputs[idx] = (
                "variable.ysm_mainhand_charged_crossbow = query.item_is_charged('main_hand')"
                " && query.get_equipped_item_name('main_hand') == 'crossbow'; "
                "variable.ysm_offhand_charged_crossbow = query.item_is_charged('off_hand')"
                " && query.get_equipped_item_name('off_hand') == 'crossbow';"
            )
        elif line == "variable.ysm_locomotion = 0;":
            inputs[idx] = "variable.ysm_locomotion = query.is_riding ? 6 : (query.is_wall_climbing ? 2 : 0);"


def equineBindings(kind, raw, prepared):
    path = "entity/" + kind + "_v2.entity.json"
    entity = json.loads(prepared.pop(path))
    desc = entity["minecraft:client_entity"]["description"]
    stock = json.loads(raw)["minecraft:client_entity"]["description"]
    desc["min_engine_version"] = "1.19.70"
    # 保留 V3 的完整材质、鞍与护甲定义，再追加作者模型的专属材质。
    desc["materials"] = {
        **stock["materials"],
        **{key: value for key, value in desc["materials"].items() if key.startswith("ysm_")},
    }
    hostPass = stock["render_controllers"][0]
    for entry in desc["render_controllers"]:
        if "controller.render.horse" in entry:
            entry[hostPass] = entry.pop("controller.render.horse")
    pre = desc["scripts"]["pre_animation"]
    pre[pre.index("variable.ysm_vehicle_rider = 0.0;")] = "variable.ysm_vehicle_rider = " + rider + ";"
    # 避免原版行走和尾巴轨道同时驱动作者模型内的同名骨骼。
    active = desc["scripts"]["animate"]
    for i, entry in enumerate(active):
        if isinstance(entry, str) and entry in stock["animations"]:
            active[i] = {entry: "!" + rider}
        elif isinstance(entry, dict):
            for alias in set(entry).intersection(stock["animations"]):
                entry[alias] = "!" + rider + " && (" + entry[alias] + ")"
    prepared["entity/" + kind + "_v3.entity.json"] = json.dumps(entity, separators=(",", ":")).encode()


def unsupportedEntities(manifest, nativeBoat=False):
    files = manifest["files"]
    limitations = []
    for kind in () if nativeBoat else ("boat", "chest_boat"):
        if findTarget(files.get("vehicles"), "minecraft:" + kind):
            limitations.append(kind + ": stock native hull retained on Bedrock 1.19.70")
    for kind in ("arrow", "firework_rocket", "fishing_bobber", "trident"):
        if findTarget(files.get("projectiles"), "minecraft:" + kind):
            limitations.append(kind + ": standalone resource pack retains the original projectile")
    return limitations
