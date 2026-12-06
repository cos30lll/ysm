"""生成局内菜单所需的字库、装备图集与作者预览场景。"""

import json
import re
import zipfile
from pathlib import Path

from .menuEquipment import writeMenuEquipment


def boatGeometry():
    # 船体由引擎绘制。预览需依照原版 128×64 纹理，以像素重建几何、枢轴和 UV 原点。
    parts = [
        ("bottom", (0, 3, 1), (90, 0, 0), [((-14, -9, -3), (28, 16, 3), (0, 0))]),
        ("back", (-15, 4, 4), (0, 270, 0), [((-13, -7, -1), (18, 6, 2), (0, 19))]),
        ("front", (15, 4, 0), (0, 90, 0), [((-8, -7, -1), (16, 6, 2), (0, 27))]),
        ("right", (0, 4, -9), (0, 180, 0), [((-14, -7, -1), (28, 6, 2), (0, 35))]),
        ("left", (0, 4, 9), (0, 0, 0), [((-14, -7, -1), (28, 6, 2), (0, 43))]),
        (
            "paddle_l",
            (3, -5, 9),
            (-37.5, 37.87, 11.25),
            [((-1, 0, -5), (2, 2, 18), (62, 0)), ((-1.001, -3, 8), (1, 6, 7), (62, 0))],
        ),
        (
            "paddle_r",
            (3, -5, -9),
            (-37.5, 142.13, 11.25),
            [((-1, 0, -5), (2, 2, 18), (62, 20)), ((0.001, -3, 8), (1, 6, 7), (62, 20))],
        ),
    ]
    bones = []
    for name, (x, y, z), rotation, boxes in parts:
        cubes = []
        for (dx, dy, dz), size, uv in boxes:
            cubes.append(dict(origin=[x + dx, -y - dy - size[1], z + dz], size=size, uv=uv))
        bones.append(dict(name=name, pivot=[x, -y, z], rotation=rotation, cubes=cubes))
    return dict(texturewidth=128, textureheight=64, bones=bones)


def writeReferenceAssets(archive, game, root):
    vanilla = "assets/resource_packs/vanilla/"

    def geometry(file, key):
        return json.loads(game.read(vanilla + "models/" + file))[key]

    horse = geometry("entity/horse_v3.geo.json", "geometry.horse.v3")
    horse["bones"] = [
        b
        for b in horse["bones"]
        if not b["name"].startswith(("Mule", "Reins", "Bridle", "Bit", "Bag", "Saddle"))
    ]
    pig = geometry("entity/pig.geo.json", "geometry.pig.v1.8")
    # 旧格式的绑定姿势仅作用于当前骨骼的立方体，不能把旋转传给子骨骼。
    for b in pig["bones"]:
        if "bind_pose_rotation" in b:
            for cube in b.get("cubes", []):
                cube.update(pivot=b["pivot"], rotation=b["bind_pose_rotation"])
    refs = [
        ("ride", horse, "horse2/horse_brown"),
        ("ride_pig", pig, "pig/pig"),
        ("sleep", geometry("mobs.json", "geometry.bed"), "bed/red"),
        ("boat", boatGeometry(), "boat/boat_oak"),
    ]
    for clip, mesh, texture in refs:
        path = root + "reference/" + clip
        body = dict(
            description=dict(texture_width=mesh["texturewidth"], texture_height=mesh["textureheight"]),
            bones=mesh["bones"],
        )
        archive.writestr(path + ".json", json.dumps(body, separators=(",", ":")).encode())
        archive.writestr(path + ".png", game.read(vanilla + "textures/entity/" + texture + ".png"))


def writeMenuAssets(archive, gameApk):
    artwork = Path(__file__).resolve().parents[2] / "upstream" / "gui"
    root = "assets/native_ui/"
    for name in ("icon.png", "roulette.png", "default_pack_icon.png", "default_avatar.png"):
        archive.write(artwork / "texture" / name, root + name)
    for name in ("zh_cn.json", "en_us.json"):
        archive.write(artwork / name, root + name)
    with zipfile.ZipFile(gameApk) as game:
        writeReferenceAssets(archive, game, root)
        writeMenuEquipment(archive, game, root)
        blocks = "assets/resource_packs/vanilla/textures/blocks/"
        for name in ("grass_carried.png", "grass_side_carried.png", "tallgrass.png", "flower_tulip_red.png"):
            archive.writestr(root + name, game.read(blocks + name))
        folder = "assets/resource_packs/vanilla/font/"
        for name in sorted(game.namelist()):
            if name.startswith(folder) and re.fullmatch(
                r"(glyph_[0-9A-Fa-f]{2}|default8)\.png", name[len(folder) :]
            ):
                archive.writestr(root + "font/" + name[len(folder) :], game.read(name))
