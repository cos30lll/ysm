"""从原版资源包解析手持方块各变种的六面纹理，供图集按固定面序采样。"""

import json
import re

faceOrder = ("north", "south", "west", "east", "up", "down")
# blocks.json 还包含楼梯和植物。这里登记可按六面绘制的手持方块，变种数量指物品附加值。
singleVariantBlocks = """
ancient_debris basalt bedrock blackstone blue_ice bone_block bookshelf brick_block carved_pumpkin
chiseled_nether_bricks chiseled_polished_blackstone clay coal_block coal_ore cobblestone crafting_table
cracked_nether_bricks cracked_polished_blackstone_bricks crimson_nylium crimson_stem stripped_crimson_stem
warped_stem stripped_warped_stem crying_obsidian diamond_block
diamond_ore dispenser dried_kelp_block dropper emerald_block emerald_ore end_bricks end_stone furnace
gilded_blackstone glass glowstone gold_block gold_ore grass gravel hardened_clay hay_block honeycomb_block
iron_block iron_ore lapis_block lapis_ore lit_pumpkin magma melon_block mossy_cobblestone mycelium
nether_brick nether_gold_ore nether_wart_block netherite_block netherrack smooth_stone obsidian
packed_ice polished_basalt polished_blackstone polished_blackstone_bricks purpur_block quartz_bricks
quartz_ore red_nether_brick redstone_block redstone_ore seaLantern smithing_table snow soul_sand soul_soil
stripped_acacia_log stripped_birch_log stripped_dark_oak_log stripped_jungle_log stripped_oak_log
stripped_spruce_log tnt warped_nylium warped_wart_block
barrel beehive bee_nest blast_furnace cartography_table fletching_table observer piston redstone_lamp
shroomlight smoker sticky_piston target warped_planks crimson_planks
"""
variantCounts = {
    "concrete": 16,
    "concretePowder": 16,
    "dirt": 2,
    "log": 4,
    "log2": 2,
    "planks": 6,
    "prismarine": 3,
    "quartz_block": 4,
    "red_sandstone": 4,
    "sand": 2,
    "sandstone": 4,
    "sponge": 2,
    "stained_glass": 16,
    "stained_hardened_clay": 16,
    "stone": 7,
    "stonebrick": 4,
    "wool": 16,
}


def blockFaces(stock):
    textures, atlas, blocks = {}, {}, {}
    packs = {}
    for name in stock.namelist():
        match = re.fullmatch(r"assets/resource_packs/(vanilla(?:_([\d.]+))?)/(.+)", name)
        if match:
            version = tuple(map(int, match[2].split("."))) if match[2] else ()
            packs.setdefault(version, []).append((name, match[3]))
    for version in sorted(packs):
        for name, path in packs[version]:
            if path.startswith("textures/blocks/") and path.endswith(".png"):
                textures[path[:-4]] = name[len("assets/") :]
            elif path in ("blocks.json", "textures/terrain_texture.json"):
                # 原版纹理路径和键均为本地名字，允许先剥离文件中的行注释。
                raw = re.sub(r"//[^\r\n]*", "", stock.read(name).decode("utf-8-sig"))
                data = json.loads(raw)
                if path == "blocks.json":
                    blocks.update(data)
                else:
                    atlas.update(data["texture_data"])

    def textureRef(ref, value):
        if ref == "grass_carried":
            # 草方块的手持侧面使用已合并颜色与覆盖层的原版 PNG。
            return textures.get("textures/blocks/grass_side_carried")
        texture = atlas.get(ref, {}).get("textures")
        if isinstance(texture, list):
            if value >= len(texture):
                return None
            texture = texture[value]
        return textures.get(texture) if isinstance(texture, str) else None

    variants, indices = {}, {}
    cubeNames = singleVariantBlocks.split() + [key for key in blocks if key.endswith("_glazed_terracotta")]
    stairNames = sorted(key for key in blocks if key.endswith("_stairs"))
    for name, count in {**dict.fromkeys(cubeNames, 1), **variantCounts, **dict.fromkeys(stairNames, 1)}.items():
        block = blocks.get(name, {})
        faces = block.get("carried_textures", block.get("textures"))
        if not faces:
            continue
        refs = [faces if isinstance(faces, str) else faces.get(face, faces.get("side")) for face in faceOrder]
        meshes = []
        for aux in range(count):
            paths = [
                textureRef(ref, 1 if name == "lit_pumpkin" and ref == "pumpkin_face" else aux) for ref in refs
            ]
            meshes.append([indices.setdefault(path, len(indices)) for path in paths] if all(paths) else None)
        if any(meshes):
            variants["minecraft:" + name.lower()] = meshes
    return {"textures": list(indices), "variants": variants}
