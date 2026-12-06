"""从 YSM spec 2 作者目录生成基岩版 1.19.70 资源包。"""

import argparse
import json
import zipfile
from pathlib import Path

from modelPack.builder import buildPack

__all__ = ["buildPack", "build_pack"]


def build_pack(folder, apk, output, texture=None, *, target="1.19.70", native_boat=False):
    """为已有的 1.19.70 批处理脚本提供 Python 入口。"""
    return buildPack(
        folder,
        apk,
        output,
        texture,
        target=target,
        nativeBoat=native_boat,
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--texture", help="Player texture name from ysm.json")
    parser.add_argument(
        "--target", choices=("1.19.70",), default="1.19.70", help="Target Bedrock resource version"
    )
    args = parser.parse_args()
    try:
        report = buildPack(args.model, args.apk, args.output, args.texture, target=args.target)
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Failed to build pack: {error}\n")
    print(json.dumps(report, ensure_ascii=True, indent=2))
