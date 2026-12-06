"""校验官方依赖，并生成供 Windows x64 作者工具分发的 JAR。"""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import tempfile
import urllib.request
import zipfile

from buildTools.toolchain import creatorDirectory


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def copyUpstream(name, pin, available, destination):
    """从编译类路径、仓库或 Maven 取得原始 JAR；下载与本地复用使用同一上游摘要。"""
    for candidate in (available.get(name), creatorDirectory / "runtime/lib" / name):
        if candidate and candidate.is_file() and sha256(candidate) == pin["sha256"]:
            shutil.copyfile(candidate, destination)
            return
    urllib.request.urlretrieve(pin["source"], destination)
    if sha256(destination) != pin["sha256"]:
        raise ValueError(f"Upstream checksum mismatch for {name}")


def writeWindowsJna(source, destination):
    """保留上游字节码、许可与 Windows x64 DLL。固定顺序、时间戳和存储方式使分发摘要跨平台一致。"""
    manifest = "META-INF/MANIFEST.MF"
    nativeLibrary = "com/sun/jna/win32-x86-64/jnidispatch.dll"
    with zipfile.ZipFile(source) as upstream, zipfile.ZipFile(destination, "w") as output:
        # OSGi 按 Bundle-NativeCode 选择库。清单范围必须与实际携带的 JNI 资源一致。
        nativeClause = (b"Bundle-NativeCode: " + nativeLibrary.encode("ascii") + b";\r\n"
                        b" processor=x86-64;osname=win32;osname=win\r\n")
        original = upstream.read(manifest)
        manifestData, count = re.subn(rb"(?m)^Bundle-NativeCode:[^\r\n]*\r\n(?: [^\r\n]*\r\n)*",
                                      nativeClause, original)
        if count != 1:
            raise ValueError("Missing or duplicate JNA Bundle-NativeCode header")
        names = [name for name in upstream.namelist() if name.endswith(".class")]
        names.extend(["META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/LICENSE", nativeLibrary])
        for name in [manifest, *sorted(names)]:
            entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            output.writestr(entry, manifestData if name == manifest else upstream.read(name))


def copyWindowsJna(name, pin, available, lib):
    release = pin["windowsX64"]
    destination = lib / release["name"]
    bundled = creatorDirectory / "runtime/lib" / release["name"]
    if bundled.is_file() and sha256(bundled) == release["sha256"]:
        shutil.copyfile(bundled, destination)
        return
    # 原包只作为临时构建输入。输出目录同时校验裁剪产物的独立摘要。
    with tempfile.TemporaryDirectory(dir=lib) as temporary:
        source = Path(temporary) / name
        copyUpstream(name, pin, available, source)
        writeWindowsJna(source, destination)
    if sha256(destination) != release["sha256"]:
        raise ValueError(f"Windows x64 distribution checksum mismatch for {name}")


def copyDependencies(classpath, lib):
    available = {path.name: path for path in map(Path, classpath.split(os.pathsep)) if path.is_file()}
    pins = json.loads((creatorDirectory / "dependencies.json").read_text(encoding="utf-8"))
    for name, pin in pins.items():
        if "windowsX64" in pin:
            copyWindowsJna(name, pin, available, lib)
        else:
            copyUpstream(name, pin, available, lib / name)
