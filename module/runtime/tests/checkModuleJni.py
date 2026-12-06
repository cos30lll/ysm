"""检查模块 DEX 的 JNI 声明是否在随包 ARM64 库中拥有唯一实现。"""

import argparse
import os
import re
import subprocess
import tempfile
from collections import Counter
from pathlib import Path
from zipfile import ZipFile


def jniName(value):
    result = []
    for c in value:
        if c.isascii() and c.isalnum():
            result.append(c)
        elif c in "/_;[":
            result.append({"/": "_", "_": "_1", ";": "_2", "[": "_3"}[c])
        else:
            raw = c.encode("utf-16-be")
            result.extend("_0" + raw[i : i + 2].hex() for i in range(0, len(raw), 2))
    return "".join(result)


def check(apk, sdk):
    dexdump = sdk / "build-tools/35.0.0/dexdump.exe"
    nm = sdk / "ndk/26.3.11579264/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-nm.exe"
    with ZipFile(apk) as archive, tempfile.TemporaryDirectory() as scratch:
        # 一体包用索引指向模块 DEX，独立模块把同一组入口放进主 DEX。
        index = "assets/runtime/module-dex.txt"
        moduleDex = (
            archive.read(index).decode("ascii").strip() if index in archive.NameToInfo else "classes.dex"
        )
        dex = archive.extract(moduleDex, scratch)
        dump = subprocess.check_output([dexdump, dex]).decode("utf-8", errors="replace")
        declarations = re.findall(
            r"\(in L(org/ysm/bedrock/[^;]+);\)\s+name\s+: '([^']+)'\s+"
            r"type\s+: '\(([^)]*)\)[^']+'\s+access\s+: 0x[0-9a-fA-F]+ \([^)]*\bNATIVE\b[^)]*\)",
            dump,
        )
        if not declarations:
            raise ValueError("No module native methods found in module DEX")
        exports = {}
        for entry in archive.namelist():
            if entry.startswith("lib/arm64-v8a/") and entry.endswith(".so"):
                library = archive.extract(entry, scratch)
                symbols = subprocess.check_output(
                    [nm, "-D", "--defined-only", "--just-symbol-name", library], text=True
                )
                for symbol in symbols.splitlines():
                    exports.setdefault(symbol, []).append(Path(entry).name)
    counts = Counter((owner, method) for owner, method, args in declarations)
    resolved = {}
    for owner, method, args in declarations:
        short = "Java_" + jniName(owner) + "_" + jniName(method)
        long = short + "__" + jniName(args)
        symbol = short if counts[owner, method] == 1 and short in exports else long
        if len(exports.get(symbol, [])) != 1:
            raise ValueError(f"{owner}.{method}({args}) requires a unique exported symbol {symbol}")
        resolved[symbol] = exports[symbol][0]
    return resolved


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--sdk", type=Path)
    args = parser.parse_args()
    sdk = args.sdk or Path(
        os.environ.get("ANDROID_HOME")
        or os.environ.get("ANDROID_SDK_ROOT")
        or Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"
    )
    for method, library in sorted(check(args.apk, sdk).items()):
        print(library, method)
