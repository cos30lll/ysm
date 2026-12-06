"""校验菜单图集、预览参考场景及作者粒子所引用的实际资源。"""

import json
import struct


def checkMenuResources(archive):
    library = "assets/runtime/"
    ui = "assets/native_ui/"
    for image in (
        "icon",
        "roulette",
        "default_pack_icon",
        "default_avatar",
        "equipment/atlas",
        "font/default8",
    ):
        if not archive.read(ui + image + ".png").startswith(b"\x89PNG\r\n\x1a\n"):
            raise ValueError("Missing native menu image " + image)
    for scene in ("ride", "ride_pig", "boat", "sleep"):
        if not json.loads(archive.read(ui + "reference/" + scene + ".json"))["bones"]:
            raise ValueError("Empty native preview scene " + scene)
    for effect in (
        "author_soul_fire_flame",
        "author_flame",
        "author_note",
        "author_lava",
        "wedding_deflect_lava",
        "wedding_deflect_cherry",
    ):
        filename = ("ysm_" if effect.startswith("author_") else "") + effect
        particle = json.loads(archive.read(library + "particles/" + filename + ".json"))["particle_effect"]
        description = particle["description"]
        if description["identifier"] != "ysm:" + effect:
            raise ValueError("Unexpected authored particle identifier for " + filename)
        if effect == "wedding_deflect_cherry":
            texture = description["basic_render_parameters"]["texture"]
            atlas = archive.read(library + texture + ".png")
            uv = particle["components"]["minecraft:particle_appearance_billboard"]["uv"]
            if atlas[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack_from(">II", atlas, 16) != (
                uv["texture_width"],
                uv["texture_height"],
            ):
                raise ValueError("Cherry petal atlas dimensions differ from the authored UVs")
