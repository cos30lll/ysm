"""生成设备端导入和审核玩家投射物所需的 UV 图集。"""

import json

from ..rendering.materials import bakeFaceRotations
from .minecart import findTarget


def projectileAtlases(files, read):
    """逐项生成 Android 1.19 导入器给投射物绑定的图集，并标识烘焙是否改变贴图。"""
    for kind in ("arrow", "fishing_bobber", "firework_rocket", "trident"):
        target = findTarget(files.get("projectiles"), "minecraft:" + kind)
        if target is None:
            continue
        texture = target["texture"]
        raw = read(texture["uv"] if isinstance(texture, dict) else texture)
        geometry = json.loads(read(target["model"]).decode("utf-8-sig"))["minecraft:geometry"][0]
        atlas = bakeFaceRotations(geometry, raw)
        yield atlas, atlas != raw
