"""把动作片段、背景、作者头像追加到外观包，供局内预览读取。"""

import json
import zipfile

from modelPack.source import loadJson, modelFile


def addPresentation(pack, folder, author):
    def write(archive, name, data):
        entry = zipfile.ZipInfo("presentation/" + name, (1980, 1, 1, 0, 0, 0))
        entry.create_system = 3
        entry.external_attr = 0o100644 << 16
        archive.writestr(entry, data, compress_type=zipfile.ZIP_DEFLATED)

    properties = author.get("properties", {})
    sources = author["files"]["player"].get("animation", {})
    clips = {}
    for group in ("main", "extra"):
        if references := sources.get(group):
            for reference in references if isinstance(references, list) else [references]:
                for name, clip in loadJson(modelFile(folder, reference))["animations"].items():
                    if not name.startswith("——"):
                        clips.setdefault(name, clip)

    presentation = dict(
        animations=clips,
        default=properties.get("preview_animation", "idle"),
        fixed_rotation=properties.get("disable_preview_rotation", False),
        gui_no_lighting=properties.get("gui_no_lighting", False),
    )
    with zipfile.ZipFile(pack, "a", compression=zipfile.ZIP_DEFLATED) as archive:
        converted = "animations/ysm_player.animation.json"
        if converted in archive.namelist():
            for key, clip in json.loads(archive.read(converted))["animations"].items():
                name = key.removeprefix("animation.ysm.player.")
                if name.startswith("fp_"):
                    clips.setdefault(name, clip)
        write(
            archive,
            "animations.json",
            json.dumps(presentation, ensure_ascii=False, separators=(",", ":")).encode(),
        )
        for layer in ("background", "foreground"):
            if reference := properties.get("gui_" + layer):
                source = modelFile(folder, reference)
                if source.is_file():
                    write(archive, layer, source.read_bytes())
        for index, entry in enumerate(author["metadata"].get("authors", [])):
            if reference := entry.get("avatar"):
                source = modelFile(folder, reference)
                if source.is_file():
                    write(archive, f"author-{index}.png", source.read_bytes())
