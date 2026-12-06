"""解析 YSM spec 2 作者目录，所有清单引用都在模型根目录下解析。"""

import json
import sys
from dataclasses import dataclass
from pathlib import Path


def modelFile(folder, reference):
    if not isinstance(reference, str) or not reference:
        raise ValueError("Missing asset reference in ysm.json")
    relative = Path(reference)
    resolved = (folder / relative).resolve()
    if relative.anchor or not resolved.is_relative_to(folder):
        raise ValueError(f"Asset outside the model directory: {reference}")
    return resolved


def loadJson(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def importLanguages(folder, manifest):
    metadata = manifest["metadata"]
    actions = metadata.get("ysm_actions")
    keys = {"metadata.name", "metadata.tips"}
    authors = metadata.get("authors")
    if isinstance(authors, list):
        keys.update(f"metadata.authors.{index}.name" for index in range(len(authors)))
    actionLocales, catalogLocales = {}, {}
    langDir = modelFile(folder, manifest["files"].get("language_path") or "lang")
    for language in sorted(langDir.glob("*.json")):
        try:
            translations = loadJson(modelFile(folder, str(language.relative_to(folder))))
            if not isinstance(translations, dict):
                raise ValueError(f"Expected a translation object in {language.name}")
        except (OSError, ValueError) as error:
            if actions is not None:
                raise
            print(f"Cannot read catalog translations in {language.name}: {error}", file=sys.stderr)
            continue
        code = language.stem.lower()
        terms = {k: v for k, v in translations.items() if k in keys and isinstance(v, str)}
        if terms:
            catalogLocales[code] = terms
        if actions is not None:
            terms = {
                k: v
                for k, v in translations.items()
                if k.startswith("properties.extra_animation") and isinstance(v, str)
            }
            if terms:
                actionLocales[code] = terms
    if catalogLocales:
        metadata["ysm_catalog_languages"] = catalogLocales
    if actionLocales:
        actions["language"] = actionLocales


def selectTexture(folder, manifest, choice):
    textures = manifest["files"]["player"]["texture"]
    entries = textures if isinstance(textures, list) else [textures]
    paths = [modelFile(folder, item["uv"] if isinstance(item, dict) else item) for item in entries]
    if not paths:
        raise ValueError("The model has no player textures")
    default = manifest.get("properties", {}).get("default_texture")
    chosen = choice or default
    if chosen:
        for path in paths:
            if chosen in (path.stem, path.name):
                return path
        if choice:
            raise ValueError(f"Unknown texture {choice}; choices: {[p.stem for p in paths]}")
    return paths[0]


@dataclass
class ModelSource:
    """一次编译使用一个模型和一张皮肤；多个实体共享相同的资源路径校验。"""

    folder: Path
    manifest: dict
    geometry: dict
    skin: Path
    pixels: bytes

    @property
    def player(self):
        return self.manifest["files"]["player"]

    def readJson(self, reference):
        return loadJson(modelFile(self.folder, reference))

    def readBytes(self, reference):
        return modelFile(self.folder, reference).read_bytes()

    def hasFile(self, reference):
        return bool(reference) and modelFile(self.folder, reference).is_file()


def loadModel(folder, texture):
    folder = Path(folder).resolve()
    manifest = loadJson(modelFile(folder, "ysm.json"))
    if manifest.get("spec") != 2:
        raise ValueError("Expected a loose YSM model with spec 2")
    geometry = loadJson(modelFile(folder, manifest["files"]["player"]["model"]["main"]))
    entries = geometry.get("minecraft:geometry", [])
    if (
        geometry.get("format_version") not in ("1.12.0", "1.21.0")
        or len(entries) != 1
        or not entries[0].get("bones")
    ):
        raise ValueError("Expected one Bedrock 1.12.0 or 1.21.0 geometry with bones in the main model")
    skin = selectTexture(folder, manifest, texture)
    pixels = skin.read_bytes()
    if not pixels.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError(f"Expected a PNG player texture: {skin}")
    return ModelSource(folder, manifest, geometry, skin, pixels)
