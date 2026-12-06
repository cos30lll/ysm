"""将物品图标、方块六面和装备纹理合并为第三人称手持物图集。"""

from io import BytesIO

from PIL import Image, ImageChops

atlasWidth = 2048
texture = "textures/entity/ysm/world_held_items"
edgeNeighbors = ((0, -1), (0, 1), (-1, 0), (1, 0))
# 这些物品依赖动态几何、第二纹理层或状态颜色，静态贴图只收录调用方显式选择的静止外观。
specialItems = {
    "bow",
    "crossbow",
    "shield",
    "trident",
    "fishing_rod",
    "map",
    "filled_map",
    "empty_map",
    "clock",
    "compass",
    "lodestonecompass",
    "elytra",
    "broken_elytra",
    "potion",
    "splash_potion",
    "lingering_potion",
    "spawn_egg",
    "firework_star",
    "leather_boots",
    "leather_chestplate",
    "leather_helmet",
    "leather_leggings",
}
specialSprites = (
    "bow_",
    "crossbow_",
    "fishing_rod_",
    "map_",
    "clock_",
    "compass_",
    "lodestonecompass_",
    "potion_",
    "tipped_arrow",
    "spawn_egg_",
    "fireworks_charge",
)
# 仅在原版挂件随对应手骨消失时启用额外绘制，第 0、1 位分别表示主手和副手。
entityHands = {"shield": 0, "trident": 0}


def spriteStrip(image):
    """Base image followed by the opaque texels bordering air above, below, left and right."""
    tile = image.width
    strip = Image.new("RGBA", (5 * tile, tile))
    strip.paste(image, (0, 0))
    solid = image.getchannel("A").point(lambda a: 255 if a else 0)
    for slot, (dx, dy) in enumerate(edgeNeighbors, 1):
        neighbor = Image.new("L", image.size)
        neighbor.paste(solid, (-dx, -dy))
        border = ImageChops.subtract(solid, neighbor)
        strip.paste(image, (slot * tile, 0), border)
    return strip


def worldHeldAtlas(stock, sprites, blocks, idleItems=()):
    images = {}

    def image(path):
        if path not in images:
            with Image.open(BytesIO(stock.read("assets/" + path))) as source:
                images[path] = source.convert("RGBA")
        return images[path]

    rows, items, packed = [], {}, {}
    atlas = Image.new("RGBA", (atlasWidth, atlasWidth))
    x = y = shelfHeight = 0

    def place(kind, paths, firstFrame=False):
        nonlocal x, y, shelfHeight
        faces = [image(path) for path in paths]
        tile = faces[0].width
        crop = firstFrame and any(face.height != tile for face in faces)
        key = (kind, paths, crop)
        if key in packed:
            return packed[key]
        if crop and all(face.width == tile and face.height % tile == 0 for face in faces):
            faces = [face.crop((0, 0, tile, tile)) for face in faces]
        if tile not in (16, 32) or any(face.size != (tile, tile) for face in faces):
            packed[key] = -1
            return -1
        width = (6 if kind else 5) * tile
        if x + width > atlasWidth:
            x, y, shelfHeight = 0, y + shelfHeight, 0
        if y + tile > atlasWidth:
            raise ValueError(f"Held-item textures exceed the {atlasWidth}px atlas")
        if kind == 1:
            for side, face in enumerate(faces):
                atlas.paste(face, (x + side * tile, y))
        else:
            atlas.paste(spriteStrip(faces[0]), (x, y))
        row = len(rows)
        rows.append([kind, tile, x, y])
        packed[key] = row
        x += width
        shelfHeight = max(shelfHeight, tile)
        return row

    for item, path in sorted(sprites.items()):
        name = item.removeprefix("minecraft:")
        if name in specialItems or name.startswith(specialSprites) or item in blocks["variants"]:
            continue
        row = place(0, (path,))
        if row >= 0:
            items[item] = [row]

    def addBlock(item, variants):
        firstFrame = item.endswith("_stairs")
        indices = [
            place(1, tuple(blocks["textures"][n] for n in faces), firstFrame) if faces else -1
            for faces in variants
        ]
        if any(row >= 0 for row in indices):
            items[item] = indices

    blockItems = sorted(blocks["variants"].items())
    for item, variants in blockItems:
        if not item.endswith("_stairs"):
            addBlock(item, variants)

    # 把实体纹理放入已有行间隙，以保留旧模型缓存中已发布的索引与 UV 坐标。
    occupied = set()
    for kind, tile, px, py in rows:
        width = (6 if kind else 5) * tile
        occupied.update((u, v) for v in range(py, py + tile, 16) for u in range(px, px + width, 16))
    used = y + shelfHeight
    for kind, name in ((2, "shield"), (3, "trident")):
        skin = image(f"resource_packs/vanilla/textures/entity/{name}.png")
        w, h = skin.size
        if w % 16 or h % 16:
            raise ValueError(f"Unaligned {name} entity texture {skin.size}")
        slot = None
        for py in range(0, atlasWidth - h + 1, 16):
            for px in range(0, atlasWidth - w + 1, 16):
                cells = {(u, v) for v in range(py, py + h, 16) for u in range(px, px + w, 16)}
                if occupied.isdisjoint(cells):
                    slot = (px, py)
                    occupied.update(cells)
                    break
            if slot is not None:
                break
        if slot is None:
            raise ValueError(f"No aligned atlas rectangle for {name}")
        px, py = slot
        atlas.paste(skin, slot)
        items["minecraft:" + name] = [len(rows)]
        rows.append([kind, w, px, py, h, entityHands[name]])
        used = max(used, py + h)

    # 楼梯先复用已有立方体纹理，新增行只向后追加，避免改变旧缓存的采样坐标。
    x, y, shelfHeight = 0, used, 0
    for item, variants in blockItems:
        if item.endswith("_stairs"):
            addBlock(item, variants)
    for name in idleItems:
        item = "minecraft:" + name
        if item in sprites:
            row = place(0, (sprites[item],))
            if row >= 0:
                items[item] = [row]
    height = 1 << (max(1, y + shelfHeight) - 1).bit_length()
    output = BytesIO()
    atlas.crop((0, 0, atlasWidth, height)).save(output, format="PNG")
    return {
        "texture": texture,
        "width": atlasWidth,
        "height": height,
        "rows": rows,
        "items": items,
    }, output.getvalue()
