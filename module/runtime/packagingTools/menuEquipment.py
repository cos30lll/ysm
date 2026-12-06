"""将装备、地图变体及附魔光泽合入局内菜单的独立图集。"""

import json
from io import BytesIO

from buildTools.equipment.blockFaces import blockFaces
from buildTools.equipment.heldAtlas import worldHeldAtlas
from buildTools.stockResources import heldItemSprites
from PIL import Image


def writeMenuEquipment(archive, game, root):
    vanilla = "assets/resource_packs/vanilla/"
    sprites = heldItemSprites(game)
    aliases = {
        "book": "book_normal",
        "enchanted_book": "book_enchanted",
        "writable_book": "book_writable",
        "written_book": "book_written",
        "empty_map": "map_empty",
        "filled_map": "map_filled",
    }
    atlasConfig = json.loads(game.read(vanilla + "textures/item_texture.json"))["texture_data"]
    mapIcons = atlasConfig["map_filled"]["textures"]
    mapIds = tuple(dict.fromkeys(p.split("/")[-1] for p in mapIcons))
    for name, icon in aliases.items():
        sprites["minecraft:" + name] = sprites["minecraft:" + icon]
    catalog, atlas = worldHeldAtlas(
        game, sprites, blockFaces(game), idleItems=("bow", "crossbow", "fishing_rod", "empty_map", *mapIds)
    )
    catalog["items"]["minecraft:filled_map"] = [
        catalog["items"]["minecraft:" + icon.split("/")[-1]][0] for icon in mapIcons
    ]
    for key in ("shield", "trident"):
        shape = json.loads(game.read(vanilla + "models/entity/" + key + ".geo.json"))["minecraft:geometry"][0]
        catalog[key] = shape
    with (
        Image.open(BytesIO(atlas)) as source,
        Image.open(BytesIO(game.read(vanilla + "textures/misc/enchanted_item_glint.png"))) as glint,
    ):
        if glint.size != (128, 128):
            raise ValueError("Unexpected glint texture dimensions")
        # 前面已按物品类型排好 UV。光泽纹理放在图集尾部，避免改变原有装备坐标。
        bottom = max(row[3] + (row[4] if row[0] >= 2 else row[1]) for row in catalog["rows"])
        height = max(source.height, 1 << (bottom + glint.height - 1).bit_length())
        combined = Image.new("RGBA", (source.width, height))
        combined.paste(source, (0, 0))
        combined.paste(glint, (combined.width - glint.width, height - glint.height))
        catalog["height"] = height
        result = BytesIO()
        combined.save(result, format="PNG")
    archive.writestr(root + "equipment/atlas.png", result.getvalue())
    archive.writestr(root + "equipment/catalog.json", json.dumps(catalog, separators=(",", ":")).encode())
