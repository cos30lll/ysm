"""构建 ARM64 局内模型模块，或为一体启动器生成 DEX、资源与原生库。"""

import argparse
import sys
import tempfile
import zipfile
from pathlib import Path

moduleDirectory = Path(__file__).resolve().parent
sharedDirectory = moduleDirectory.parent
projectDirectory = sharedDirectory.parent
sys.path.insert(0, str(sharedDirectory))

# 命令行入口确定源码搜索根，构建器与独立资源转换命令共用 modelPack。
sys.path.insert(0, str(projectDirectory / "ysm_assets"))
from buildTools.android import AndroidToolchain, compileModuleDex, publishFile, run
from buildTools.controllerDefaults import writeControllerDefaults
from buildTools.moduleApk import buildDocuments, signApk
from buildTools.particles.authorEmitters import particleEmitters
from buildTools.particles.weddingParticles import shieldParticleAssets
from buildTools.paths import sharedJavaRoots
from buildTools.versionConfig import selectGameConfig, writeVersionConfigs
from packagingTools.gameResources import writeGameScreens, writePlayerArmor
from packagingTools.menuAssets import writeMenuAssets
from packagingTools.modelCatalog import writeCatalog


def writeRuntimeLibraries(archive):
    libraries = (
        (projectDirectory / "ysm_formats", "libysm_formats.so"),
        (sharedDirectory / "nativeRuntime", "libysm_runtime.so"),
        (projectDirectory / "creator/android", "libysm_author.so"),
    )
    for directory, name in libraries:
        path = directory / "prebuilt/arm64-v8a" / name
        with path.open("rb") as stream:
            header = stream.read(20)
        if header[:6] != b"\x7fELF\x02\x01" or int.from_bytes(header[18:20], "little") != 183:
            raise ValueError(f"需要 AArch64 ELF：{path}")
        archive.write(path, "lib/arm64-v8a/" + name, compress_type=zipfile.ZIP_STORED)
    archive.write(sharedDirectory / "nativeRuntime/Dobby-LICENSE.txt", "assets/licenses/Dobby.txt")


def writeModuleAssets(archive, gameApk, work):
    writeVersionConfigs(archive)
    writeCatalog(archive, gameApk, work, projectDirectory)
    writeGameScreens(archive, gameApk)
    writePlayerArmor(archive, gameApk)
    writeMenuAssets(archive, gameApk)
    with zipfile.ZipFile(gameApk) as game:
        for generate in (particleEmitters, shieldParticleAssets):
            for path, data in generate(game):
                archive.writestr("assets/runtime/" + path, data)
    for language in ("zh_cn", "en_us"):
        archive.write(
            sharedDirectory / "upstream/gui" / (language + ".json"), "assets/lang/" + language + ".json"
        )
    writeControllerDefaults(archive)
    archive.write(projectDirectory / "creator/android/prebuilt/author.jar", "assets/creator/author.jar")
    archive.write(projectDirectory / "ysm_assets/rider_entity_tags.json", "assets/rider_entity_tags.json")
    licenses = (
        ("formats", projectDirectory / "ysm_formats/licenses"),
        ("upstream", sharedDirectory / "upstream"),
        ("creator", projectDirectory / "creator/android/prebuilt/licenses"),
    )
    for namespace, base in licenses:
        for path in sorted(base.rglob("*")):
            if path.is_file() and (
                base.name == "licenses" or "NOTICE" in path.name or path.name.startswith("LICENSE")
            ):
                archive.write(path, f"assets/licenses/{namespace}/" + path.relative_to(base).as_posix())


def main():
    defaultApk = moduleDirectory / "YsmModule-arm64.apk"
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=defaultApk)
    parser.add_argument("--ui-test-only", dest="uiTestOnly", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument(
        "--payload-only", dest="payloadOnly", action="store_true", help="生成一体启动器所需的组件 ZIP"
    )
    args = parser.parse_args()
    try:
        config = selectGameConfig(args.apk)
    except ValueError as error:
        parser.error(str(error))
    if args.uiTestOnly and args.out.resolve() == defaultApk.resolve():
        parser.error("界面测试包需要单独的 --out")
    if args.payloadOnly and args.out.suffix.lower() != ".zip":
        parser.error("组件输出需要 .zip 扩展名")
    print(f"游戏配置 {config.name}", flush=True)

    toolchain = AndroidToolchain()
    buildTools = toolchain.buildTools
    androidJar = toolchain.androidJar
    with tempfile.TemporaryDirectory(prefix="ysm-arm64-") as directory:
        work = Path(directory)
        classes = compileModuleDex(work, (moduleDirectory / "src", *sharedJavaRoots), toolchain)
        unsigned = work / "base.apk"
        if not args.payloadOnly:
            run(
                buildTools / "aapt2.exe",
                "link",
                "-I",
                androidJar,
                "--manifest",
                moduleDirectory / "AndroidManifest.xml",
                "-o",
                unsigned,
            )
        with zipfile.ZipFile(unsigned, "a", compression=zipfile.ZIP_DEFLATED) as archive:
            archive.write(work / "classes.dex", "classes.dex")
            if not args.payloadOnly:
                archive.writestr("assets/xposed_init", "org.ysm.bedrock.GameModuleEntry\n")
            writeModuleAssets(archive, args.apk, work)
            if not args.uiTestOnly:
                writeRuntimeLibraries(archive)
        if args.payloadOnly:
            publishFile(unsigned, args.out)
        else:
            keystore = toolchain.keystore
            signApk(unsigned, args.out, work, buildTools, keystore)
            buildDocuments(
                classes, args.out.with_name("YsmDocuments.apk"), work, buildTools, androidJar, keystore
            )


if __name__ == "__main__":
    main()
