"""按内容计算资源包身份，在同一目录写临时 ZIP 后原子替换目标。"""

import hashlib
import json
import tempfile
import uuid
import zipfile
from pathlib import Path


def addManifest(packed, name, textureName):
    # 排序并分别散列文件名及原始数据，避免遍历顺序或压缩器设置改变包身份。
    digest = hashlib.sha256()
    for key, data in sorted(packed.items()):
        digest.update(key.encode() + b"\x00" + hashlib.sha256(data).digest())
    identity = uuid.uuid5(uuid.NAMESPACE_URL, "ysm-bedrock/" + digest.hexdigest())
    packManifest = {
        "format_version": 2,
        "header": {
            "name": f"YSM - {name} ({textureName})",
            "description": "YSM player model",
            "version": [1, 0, 0],
            "min_engine_version": [1, 19, 70],
            "uuid": str(identity),
        },
        "modules": [
            {"type": "resources", "version": [1, 0, 0], "uuid": str(uuid.uuid5(identity, "resources"))}
        ],
    }
    packed["manifest.json"] = json.dumps(packManifest, indent=2, ensure_ascii=False).encode()
    return identity


def writeArchive(output, packed):
    # ZipInfo 使用固定时间戳；失败时旧文件保持完整，重试同一输入可复现相同 ZIP。
    output = Path(output).resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=output.parent, delete=False) as temporary:
        staging = Path(temporary.name)
    try:
        with zipfile.ZipFile(staging, "w") as archive:
            for filename, data in sorted(packed.items()):
                info = zipfile.ZipInfo(filename)
                archive.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED)
        staging.replace(output)
    finally:
        staging.unlink(missing_ok=True)
    return output
