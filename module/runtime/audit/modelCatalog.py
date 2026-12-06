"""对照作者源检查每款外观的模型、挂点、船与音效，并核对跨外观共享的纹理库。"""

import hashlib
import io
import json
import re
import zipfile
from pathlib import Path

from modelPack.entities.minecart import findTarget
from modelPack.entities.projectiles import projectileAtlases

from .archive import validateArchive


def checkPlayer(pack, row):
    """第一人称几何必须保留原版呼吸动画和作者手部插槽对应的物品骨骼。"""
    if not json.loads(pack.read("presentation/animations.json"))["animations"]:
        raise ValueError("Missing authored preview animations for " + row["id"])
    header = json.loads(pack.read("manifest.json"))["header"]
    if header["min_engine_version"] != [1, 19, 70] or header["uuid"] != Path(row["asset"]).stem:
        raise ValueError("Resource manifest mismatch for " + row["id"])
    player = json.loads(pack.read("entity/player.entity.json"))["minecraft:client_entity"]["description"]
    if player["animations"].get("first_person_breathing_bob") != "animation.player.first_person.breathing_bob":
        raise ValueError("Missing target first-person breathing animation in " + row["id"])

    geometries = json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"]
    meshes = {mesh["description"]["identifier"]: mesh for mesh in geometries}
    prefix = "geometry.ysm.first_person"
    for name, mesh in meshes.items():
        if name == prefix or name.startswith(prefix + "."):
            bones = {bone["name"].lower() for bone in mesh["bones"]}
            for side in ("left", "right"):
                hasLocator = any(re.fullmatch(side + r"handlocator[0-9]*", bone) for bone in bones)
                if hasLocator and side + "item" not in bones:
                    raise ValueError(f"{row['id']} {name} lacks its {side} first-person item socket")
    return meshes


def checkSounds(pack, selection, counts):
    path = "sounds/sound_definitions.json"
    if path not in pack.namelist():
        return
    document = json.loads(pack.read(path))
    if document.get("format_version") != "1.14.0":
        raise ValueError("Unexpected Bedrock sound definition format in " + selection)
    sounds = document["sound_definitions"]
    for sound, definition in sounds.items():
        for sample in definition["sounds"]:
            if not any(sample["name"] + suffix in pack.NameToInfo for suffix in (".ogg", ".wav")):
                raise ValueError(f"{selection} refers to missing audio {sound}")
    counts[selection] = len(sounds)


def checkBoats(pack, meshes, selection, declarations, counts):
    """按作者声明核对普通船与储物船的独立渲染通道；外观选择 ID 用于定位出错的模型。"""
    for kind, boneCounts in counts.items():
        path = f"entity/{kind}.entity.json"
        if (path in pack.NameToInfo) != (kind in declarations):
            raise ValueError(f"{selection} {kind} differs from the author's vehicle declarations")
        if kind not in declarations:
            continue
        boat = json.loads(pack.read(path))["minecraft:client_entity"]["description"]
        geometry = boat["geometry"]["ysm_projectile"]
        authorMesh = meshes[geometry]
        pack.getinfo(boat["textures"]["ysm_projectile"] + ".png")
        woods = {"oak", "spruce", "birch", "jungle", "acacia", "darkoak", "mangrove"}
        riderPass = {"controller.render.ysm." + kind: "query.has_rider"}
        if (
            boat["identifier"] != "minecraft:" + kind
            or boat["geometry"]["default"] != "geometry." + kind
            or geometry != "geometry.ysm." + kind
            or not woods.issubset(boat["textures"])
            or riderPass not in boat["render_controllers"]
        ):
            raise ValueError(f"{selection} {kind} lacks stock resources or its occupied render pass")
        boneCounts[selection] = len(authorMesh["bones"])


def checkCatalog(archive):
    catalog = json.loads(archive.read("assets/runtime/catalog.json"))
    if len({row["id"] for row in catalog}) != len(catalog):
        raise ValueError("Catalog contains duplicate selection IDs")

    sourceBoats = {}
    residentTextures = set()
    equineTextures = set()
    boats = {"boat": {}, "chest_boat": {}}
    sounds = {}
    for author in {row["author"] for row in catalog}:
        with zipfile.ZipFile(io.BytesIO(archive.read(author))) as source:
            validateArchive(source)
            files = json.loads(source.read("ysm.json").decode("utf-8-sig"))["files"]
            sourceBoats[author] = {
                kind for kind in boats if findTarget(files.get("vehicles"), "minecraft:" + kind)
            }
            for pixels, _ in projectileAtlases(files, source.read):
                residentTextures.add(hashlib.sha256(pixels).hexdigest())

    for row in catalog:
        content = archive.read(row["asset"])
        if hashlib.sha256(content).hexdigest() != row["revision"]:
            raise ValueError("Catalog checksum mismatch for " + row["id"])
        with zipfile.ZipFile(io.BytesIO(content)) as pack:
            validateArchive(pack)
            meshes = checkPlayer(pack, row)
            checkSounds(pack, row["id"], sounds)
            checkBoats(pack, meshes, row["id"], sourceBoats[row["author"]], boats)
            for kind in ("horse", "mule", "minecart", "boat", "chest_boat"):
                path = f"textures/entity/ysm/{kind}.png"
                if path in pack.NameToInfo:
                    digest = hashlib.sha256(pack.read(path)).hexdigest()
                    residentTextures.add(digest)
                    if kind in ("horse", "mule"):
                        equineTextures.add(digest)

    directory = "assets/runtime/equine-textures/"
    if set(json.loads(archive.read(directory + "index.json"))) != residentTextures:
        raise ValueError("Resident texture catalog differs from the authored actor skins")
    for digest in residentTextures:
        if hashlib.sha256(archive.read(directory + digest + ".png")).hexdigest() != digest:
            raise ValueError("Resident texture content mismatch: " + digest)
    return dict(
        residentEquineTextures=sorted(equineTextures),
        residentActorTextures=sorted(residentTextures),
        authors=len(sourceBoats),
        appearances=len(catalog),
        authorBoats=boats["boat"],
        authorChestBoats=boats["chest_boat"],
        authorSounds=sounds,
    )
