"""按本地启动界面实际用到的码点生成点阵字形，图集的行列布局与 home/HomeScreen.cpp 一致。"""

import io
import re
import struct
import zipfile

from PIL import Image


def artwork(game, output, native, logoPath):
    source = (native / "home/HomeScreen.cpp").read_text("utf-8")
    labels = re.findall(r'U"([^"]*)"', source)
    # 安装版本在运行时显示，数字与分隔点需要独立加入图集。
    chars = sorted({ord(c) for label in [*labels, "0123456789."] for c in label})
    with zipfile.ZipFile(game) as apk:
        fontRoot = "assets/resource_packs/vanilla/font/"
        asciiPage = Image.open(io.BytesIO(apk.read(fontRoot + "default8.png"))).convert("RGBA")
        pages = {}
        atlas = Image.new("RGBA", (256, ((len(chars) + 15) // 16) * 16))
        entries = []
        for index, codePoint in enumerate(chars):
            if codePoint < 128:
                page = asciiPage
            else:
                pageId = codePoint >> 8
                if pageId not in pages:
                    pageData = apk.read(fontRoot + f"glyph_{pageId:02X}.png")
                    pages[pageId] = Image.open(io.BytesIO(pageData)).convert("RGBA")
                page = pages[pageId]
            cell = page.width // 16
            x = codePoint % 16 * cell
            y = ((codePoint & 255) // 16) * cell
            glyph = page.crop((x, y, x + cell, y + cell)).resize((16, 16), Image.Resampling.NEAREST)
            bounds = glyph.getchannel("A").getbbox()
            if bounds is None:
                if codePoint != 32:
                    raise ValueError(f"缺少启动器字形 U+{codePoint:04X}")
                width = 7
            else:
                width = min(16, bounds[2] - bounds[0] + (2 if codePoint < 128 else 1))
                glyph = glyph.crop((bounds[0], 0, bounds[2], 16))
            atlas.paste(glyph, (index % 16 * 16, index // 16 * 16))
            entries.append((codePoint, width))
        header = struct.pack("<III", atlas.width, atlas.height, len(entries))
        metrics = b"".join(struct.pack("<II", *entry) for entry in entries)
        (output / "font.bin").write_bytes(header + metrics + atlas.tobytes())
    logo = Image.open(logoPath).convert("RGBA")
    (output / "logo.bin").write_bytes(struct.pack("<II", *logo.size) + logo.tobytes())
