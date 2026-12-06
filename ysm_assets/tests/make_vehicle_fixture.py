"""使用随包的 CC0 Default Boy 生成载具与投射物的目视对照样例。"""

import argparse
import io
import json
import zipfile
from pathlib import Path

from PIL import Image


def cube(origin, size):
    return {"origin": origin, "size": size, "uv": [0, 0]}


def marker(frame, scale=1):
    shapes = [
        ([-10, 2, -12], [20, 4, 24]),
        ([-10, 6, -12], [2, 32, 2]),
        ([-8, 27, -12], [13, 11, 2]),
        ([6, 6, 10], [4, 12, 2]),
    ]
    return {
        "format_version": "1.12.0",
        "minecraft:geometry": [
            {
                "description": {
                    "identifier": "geometry.ysm.visual_fixture",
                    "texture_width": 128,
                    "texture_height": 128,
                    "visible_bounds_width": 5,
                    "visible_bounds_height": 5,
                    "visible_bounds_offset": [0, 1, 0],
                },
                "bones": [
                    {
                        "name": frame,
                        "pivot": [0, 0, 0],
                        "cubes": [cube([v * scale for v in p], [v * scale for v in s]) for p, s in shapes],
                    }
                ],
            }
        ],
    }


def build(output):
    base = Path(__file__).resolve().parents[1] / "samples" / "default_boy"
    manifest = json.loads((base / "ysm.json").read_text("utf-8-sig"))
    manifest["metadata"]["name"] = "YSM Vehicle Flag QA"
    targets = [
        ("vehicles", "minecart", "bottom", (255, 0, 255), 1),
        ("vehicles", "boat", "boat", (0, 255, 255), 1),
        ("projectiles", "arrow", "body", (255, 196, 0), 0.55),
        ("projectiles", "fishing_bobber", "body", (0, 255, 32), 0.5),
        ("projectiles", "trident", "body", (64, 32, 255), 0.55),
        ("projectiles", "firework_rocket", "body", (255, 0, 32), 0.6),
    ]
    manifest["files"]["vehicles"], manifest["files"]["projectiles"] = [], []
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
        for file in sorted(base.rglob("*")):
            if file.is_file() and file != base / "ysm.json":
                archive.write(file, file.relative_to(base).as_posix())
        for group, name, frame, color, scale in targets:
            model, texture = "markers/" + name + ".json", "markers/" + name + ".png"
            archive.writestr(model, json.dumps(marker(frame, scale)))
            png = io.BytesIO()
            Image.new("RGB", (128, 128), color).save(png, "PNG")
            archive.writestr(texture, png.getvalue())
            manifest["files"][group].append(
                {"match": ["minecraft:" + name], "model": model, "texture": texture}
            )
        archive.writestr("ysm.json", json.dumps(manifest, ensure_ascii=False))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    build(parser.parse_args().output)
