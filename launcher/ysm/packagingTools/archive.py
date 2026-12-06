"""按既有 DEX 槽位与资源路径组装启动器 ZIP，保留宿主原有条目的压缩方式。"""

import io
import re
import zipfile

from PIL import Image

from .manifest import manifest


def writeEntry(archive, name, data, compression=zipfile.ZIP_DEFLATED):
    # 固定文件属性。每次构建相同的资源时无需把本地时间编码进 ZIP。
    entry = zipfile.ZipInfo(name, (2000, 1, 1, 0, 0, 0))
    entry.external_attr = 0o100644 << 16
    archive.writestr(entry, data, compress_type=compression)


def copyHostContents(archive, base, gameVersion, unified, logoPath):
    logo = Image.open(logoPath).convert("RGBA")
    with zipfile.ZipFile(base) as original:
        for entry in original.infolist():
            name = entry.filename
            if re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|EC|DSA))", name, re.I):
                continue
            data = original.read(entry)
            if name == "AndroidManifest.xml":
                data = manifest(data, gameVersion, unified)
            elif re.fullmatch(r"res/(?:drawable|mipmap-[^/]+)/(?:ic_launcher|ic_launcher_round)\.png", name):
                with Image.open(io.BytesIO(data)) as icon:
                    output = io.BytesIO()
                    logo.resize(icon.size, Image.Resampling.NEAREST).save(output, "PNG")
                    data = output.getvalue()
            writeEntry(archive, name, data, entry.compress_type)


def copyModelPayload(archive, path):
    # 前两个 DEX 属于 BlackBox，第三个是启动器。模块以单独 DEX 随包加载。
    writeEntry(archive, "assets/runtime/module-dex.txt", b"classes4.dex\n")
    with zipfile.ZipFile(path) as payload:
        for entry in payload.infolist():
            name = "classes4.dex" if entry.filename == "classes.dex" else entry.filename
            if name in archive.NameToInfo or name.lower().endswith(".apk"):
                raise ValueError("重复或无效的模块文件 " + name)
            writeEntry(archive, name, payload.read(entry), entry.compress_type)
