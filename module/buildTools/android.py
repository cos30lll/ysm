"""Windows 构建共用的 Android 工具链、编译依赖与产物发布。"""

import hashlib
import os
import shutil
import subprocess
import tempfile
import urllib.request
from pathlib import Path

apiUrl = "https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar"
apiSha256 = "f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25"


class AndroidToolchain:
    """定位启动器与模型模块共用的 SDK 35、打包工具和签名文件。"""

    def __init__(self):
        self.sdk = Path(
            os.environ.get("ANDROID_HOME")
            or os.environ.get("ANDROID_SDK_ROOT")
            or Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"
        )
        self.buildTools = self.sdk / "build-tools/35.0.0"
        self.androidJar = self.sdk / "platforms/android-35/android.jar"
        self.keystore = Path.home() / ".android/debug.keystore"


def run(*arguments):
    subprocess.run([str(argument) for argument in arguments], check=True)


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def publishFile(source, output):
    """先在目标卷写完临时文件，再原子替换正式产物。复制失败时旧包仍然可用。"""
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=output.parent, delete=False) as destination:
        pending = Path(destination.name)
    try:
        shutil.copyfile(source, pending)
        pending.replace(output)
    finally:
        pending.unlink(missing_ok=True)


def compileApiJar():
    """编译期接口按内容摘要缓存，下载完成并通过校验后再发布到缓存。"""
    cache = Path(tempfile.gettempdir()) / "ysm-xposed-api82.jar"
    if cache.is_file() and sha256(cache) == apiSha256:
        return cache
    with tempfile.TemporaryDirectory(dir=cache.parent) as folder:
        download = Path(folder) / "api.jar"
        urllib.request.urlretrieve(apiUrl, download)
        if sha256(download) != apiSha256:
            raise ValueError("编译期 API 82 摘要不匹配")
        download.replace(cache)
    return cache


def compileModuleDex(work, sourceRoots, toolchain):
    """编译共用业务和版本源码。编译期宿主接口只参与符号解析，D8 按 Android 8 生成单 DEX。"""
    apiJar = compileApiJar()
    classes = work / "classes"
    classes.mkdir()
    bootClasspath = os.pathsep.join(
        map(str, (toolchain.androidJar, toolchain.buildTools / "core-lambda-stubs.jar"))
    )
    sources = sorted(path for root in sourceRoots for path in root.rglob("*.java"))
    run(
        "javac",
        "-encoding",
        "UTF-8",
        "-source",
        "8",
        "-target",
        "8",
        "-bootclasspath",
        bootClasspath,
        "-classpath",
        apiJar,
        "-d",
        classes,
        *sources,
    )
    classesJar = work / "classes.jar"
    run("jar", "cf", classesJar, "-C", classes, ".")
    run(
        toolchain.buildTools / "d8.bat",
        "--min-api",
        "26",
        "--lib",
        toolchain.androidJar,
        "--classpath",
        apiJar,
        "--output",
        work,
        classesJar,
    )
    return classes
