"""用本机已适配的 Minecraft 原包和固定的 BlackBox 构建 ARM64 启动器。"""

import argparse
import sys
import tempfile
import zipfile
from pathlib import Path

from packagingTools.artwork import artwork

launcherRoot = Path(__file__).resolve().parent
projectRoot = launcherRoot.parents[1]
moduleRoot = projectRoot / "module/runtime"
sys.path.insert(0, str(moduleRoot.parent))
from buildTools.android import AndroidToolchain, publishFile, run, sha256
from buildTools.versionConfig import selectGameConfig, writeVersionConfigs
from packagingTools.archive import copyHostContents, copyModelPayload, writeEntry
from packagingTools.compileLauncher import compileLauncherDex, compileLauncherScreen

baseDigest = "9c33aaeabb41417971a3c4364ae1e24f4a67b89df63498bb30e3c34e8f0f5cd6"


def build(game, out, unified=True):
    base = launcherRoot.parent / "app-BlackBox64-2.1.0.apk"
    if sha256(base) != baseDigest:
        raise ValueError("BlackBox64 2.1.0 底包摘要不匹配")
    gameVersion = selectGameConfig(game).stem
    toolchain = AndroidToolchain()
    tools = toolchain.buildTools
    with tempfile.TemporaryDirectory(prefix="ysm-launcher-build-") as directory:
        work = Path(directory)
        if unified:
            run(
                sys.executable,
                moduleRoot / "build.py",
                "--apk",
                game,
                "--payload-only",
                "--out",
                work / "models.zip",
            )
        compileLauncherDex(work, toolchain.androidJar, tools)
        compileLauncherScreen(work, toolchain.sdk)
        assets = work / "assets"
        assets.mkdir()
        artwork(game, assets, launcherRoot / "native", launcherRoot / "assets/ysm.png")
        with zipfile.ZipFile(work / "unsigned.apk", "w") as archive:
            copyHostContents(archive, base, gameVersion, unified, launcherRoot / "assets/ysm.png")
            writeEntry(archive, "classes3.dex", (work / "classes.dex").read_bytes())
            library = "libysm_launcher.so"
            writeEntry(archive, "lib/arm64-v8a/" + library, (work / library).read_bytes(), zipfile.ZIP_STORED)
            for path in sorted(assets.iterdir()):
                writeEntry(archive, "assets/ysm/" + path.name, path.read_bytes())
            if unified:
                copyModelPayload(archive, work / "models.zip")
            else:
                writeVersionConfigs(archive)
        run(tools / "zipalign.exe", "-f", "-P", "16", "4", work / "unsigned.apk", work / "aligned.apk")
        run(
            tools / "apksigner.bat",
            "sign",
            "--ks",
            toolchain.keystore,
            "--ks-key-alias",
            "androiddebugkey",
            "--ks-pass",
            "pass:android",
            "--key-pass",
            "pass:android",
            "--v4-signing-enabled",
            "false",
            "--out",
            work / "signed.apk",
            work / "aligned.apk",
        )
        run(tools / "apksigner.bat", "verify", work / "signed.apk")
        publishFile(work / "signed.apk", out)
        print(out, sha256(out))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--game", required=True, type=Path)
    parser.add_argument(
        "--launcher-only", dest="launcherOnly", action="store_true", help="构建配合独立模组安装的启动器"
    )
    parser.add_argument("--out", type=Path)
    options = parser.parse_args()
    defaultOutput = (
        launcherRoot.parent / "YsmLauncher-arm64.apk" if options.launcherOnly else projectRoot / "YSM.apk"
    )
    build(options.game, options.out or defaultOutput, unified=not options.launcherOnly)
