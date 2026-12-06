"""编译随包作者模型，生成外观目录和常驻实体纹理索引。"""

import hashlib
import io
import json
import zipfile
from pathlib import Path

from buildTools.android import sha256
from modelPack.builder import buildPack
from modelPack.entities.minecart import findTarget
from modelPack.entities.projectiles import projectileAtlases
from package_catalog import modelLibrary

from .presentation import addPresentation


def authorFolders(root, work):
    models = {key: root / "ysm_assets/samples" / key for key in ("default_boy", "default")}
    with zipfile.ZipFile(modelLibrary) as library:
        for item in json.loads(library.read("index.json"))["models"]:
            folder = work / "sources" / item["key"]
            with zipfile.ZipFile(io.BytesIO(library.read(item["entry"]))) as source:
                source.extractall(folder)
            models[item["key"]] = folder
    return models


def writeAuthorSource(archive, key, folder, work):
    """保留完整作者源供 Android 导入器重编译，ZIP 条目排序及时间戳决定编译缓存的身份。"""
    sourcePath = work / "author.zip"
    with zipfile.ZipFile(sourcePath, "w", compression=zipfile.ZIP_DEFLATED) as source:
        for entry in sorted(path for path in folder.rglob("*") if path.is_file()):
            source.writestr(
                zipfile.ZipInfo(entry.relative_to(folder).as_posix()),
                entry.read_bytes(),
                compress_type=zipfile.ZIP_DEFLATED,
            )
    asset = "assets/authors/" + key + ".zip"
    archive.write(sourcePath, asset, compress_type=zipfile.ZIP_STORED)
    return asset


def textureNames(player):
    skins = player["texture"]
    if not isinstance(skins, list):
        skins = [skins]
    # 同一份作者源可能多次引用同一材质。目录沿用作者声明顺序。
    return dict.fromkeys(Path(skin["uv"] if isinstance(skin, dict) else skin).stem for skin in skins)


def vehicleTextures(pack, folder, files):
    with zipfile.ZipFile(pack) as compiled:
        for kind in ("horse", "mule", "minecart", "boat", "chest_boat"):
            path = f"textures/entity/ysm/{kind}.png"
            if path not in compiled.NameToInfo:
                continue
            pixels = compiled.read(path)
            target = findTarget(files.get("vehicles"), "minecraft:" + kind) or {}
            texture = target.get("texture", "")
            original = texture.get("uv", "") if isinstance(texture, dict) else texture
            yield pixels, bool(original) and (folder / original).read_bytes() != pixels


def writeCatalog(archive, apk, work, root):
    models = authorFolders(root, work)
    rows = []
    residentTextures = {}

    def addTexture(pixels, baked):
        # 多款外观可共享一张纹理。任一变体经烘焙生成，就为该摘要保留烘焙标记。
        digest = hashlib.sha256(pixels).hexdigest()
        if digest not in residentTextures:
            archive.writestr("assets/runtime/equine-textures/" + digest + ".png", pixels)
        residentTextures[digest] = residentTextures.get(digest, False) or baked

    for key, folder in models.items():
        author = json.loads((folder / "ysm.json").read_text("utf-8-sig"))
        files = author["files"]
        for pixels, baked in projectileAtlases(files, lambda path: (folder / path).read_bytes()):
            addTexture(pixels, baked)
        sourceAsset = writeAuthorSource(archive, key, folder, work)
        for name in textureNames(files["player"]):
            pack = work / "skin.mcpack"
            info = buildPack(folder, apk, pack, name, nativeBoat=True)
            addPresentation(pack, folder, author)
            asset = "assets/runtime/" + info["uuid"] + ".mcpack"
            archive.write(pack, asset, compress_type=zipfile.ZIP_STORED)
            for pixels, baked in vehicleTextures(pack, folder, files):
                addTexture(pixels, baked)
            rows.append(
                dict(
                    id=key + "/" + name,
                    name=info["name"],
                    texture=name,
                    family=key,
                    author=sourceAsset,
                    asset=asset,
                    revision=sha256(pack),
                )
            )
    archive.writestr("assets/runtime/catalog.json", json.dumps(rows, ensure_ascii=False).encode())
    archive.writestr(
        "assets/runtime/equine-textures/index.json", json.dumps(residentTextures, sort_keys=True).encode()
    )
    print(f"{len(models)} authors, {len(rows)} appearances")
