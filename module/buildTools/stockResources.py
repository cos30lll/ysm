"""读取游戏原包内的暂停界面与物品纹理，供 ARM64 运行资源和局内预览使用。"""

import json
import re


def readPauseScreen(stock):
    path = "ui/pause_screen.json"
    source = stock.read("assets/resource_packs/vanilla/" + path).decode("utf-8")
    # 暂停面板原有的皮肤人偶不读当前动作，改用库存界面的实时人物渲染器。
    panel = json.loads(re.sub(r"(?m)^[ \t]*//[^\r\n]*", "", source))
    viewer = panel["skin_viewer_panel"]["controls"]
    container = next(c["paper_doll_panel"] for c in viewer if "paper_doll_panel" in c)
    actor = next(c["paper_doll"] for c in container["controls"] if "paper_doll" in c)
    if actor["renderer"] != "paper_doll_renderer":
        raise ValueError("Unexpected renderer in the target pause panel")
    for key in ("camera_tilt_degrees", "starting_rotation", "rotation"):
        actor.pop(key, None)
    actor.update(
        renderer="live_player_renderer",
        property_bag={"#look_at_cursor": False, "#ysm_pause_turn": True},
        anchor_from="center",
        anchor_to="center",
        size=[30, 30],
        offset=[0, -36],
    )
    return path, json.dumps(panel, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def heldItemSprites(stock):
    """按原版资源包的覆盖优先级，解析物品标识对应的静态库存纹理。"""
    packs = {}
    for name in stock.namelist():
        match = re.fullmatch(r"assets/resource_packs/(vanilla(?:_([\d.]+))?)/(.+)", name)
        if match:
            version = tuple(map(int, match[2].split("."))) if match[2] else ()
            packs.setdefault(version, (match[1], []))[1].append(match[3])
    sprites, atlas, icons = {}, {}, {}
    for _, (pack, entries) in sorted(packs.items()):
        folder = "assets/resource_packs/" + pack + "/"
        for entry in entries:
            if re.fullmatch(r"textures/items/[^/]+\.png", entry):
                sprites[entry[:-4]] = folder[7:] + entry
            elif entry == "textures/item_texture.json":
                atlas.update(json.loads(stock.read(folder + entry))["texture_data"])
            elif re.fullmatch(r"items/[^/]+\.json", entry):
                item = json.loads(stock.read(folder + entry))["minecraft:item"]
                icon = item.get("components", {}).get("minecraft:icon")
                if isinstance(icon, str):
                    icons[item["description"]["identifier"].lower()] = icon
    result = {}
    for path, file in sprites.items():
        name = path.rsplit("/", 1)[1].lower()
        result["minecraft:" + name] = file
        tool = re.fullmatch(
            r"(wood|gold)_(sword|pickaxe|shovel|hoe|axe|helmet|chestplate|leggings|boots)", name
        )
        if tool:
            material = "wooden" if tool[1] == "wood" else "golden"
            result["minecraft:" + material + "_" + tool[2]] = file
    icons.update(
        {
            "minecraft:bow": "bow_standby",
            "minecraft:crossbow": "crossbow_standby",
            "minecraft:fishing_rod": "fishing_rod",
        }
    )
    for identifier, icon in icons.items():
        refs = atlas.get(icon, {}).get("textures")
        ref = refs[0] if isinstance(refs, list) and refs else refs
        if isinstance(ref, str) and ref in sprites:
            result[identifier] = sprites[ref]
    return result
