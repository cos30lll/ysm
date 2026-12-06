"""随模块发布本地导入所需的默认动作，按动作名称保存第一个匹配项。"""

import json

from .paths import projectRoot


def writeControllerDefaults(archive):
    directory = projectRoot / "ysm_assets/samples/default"
    manifest = json.loads((directory / "ysm.json").read_text(encoding="utf-8-sig"))
    index = {}
    for group, path in manifest["files"]["player"]["animation"].items():
        if group == "fp_arm":
            continue
        source = (directory / path).read_bytes()
        asset = "assets/controller_defaults/" + path
        archive.writestr(asset, source)
        for name in json.loads(source.decode("utf-8-sig"))["animations"]:
            index.setdefault(name, asset)
    archive.writestr(
        "assets/controller_defaults/index.json",
        json.dumps(index, ensure_ascii=False, separators=(",", ":")).encode(),
    )
