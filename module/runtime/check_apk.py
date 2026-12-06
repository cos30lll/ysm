"""核验独立 ARM64 模块或一体 APK，输出机器可读的构建、模型与资源摘要。"""

import argparse
import hashlib
import json
import sys
import zipfile
from pathlib import Path

moduleRoot = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(moduleRoot))
sys.path.insert(0, str(moduleRoot.parent / "ysm_assets"))
from audit.androidPackage import checkEntrypoints, checkLibraries
from audit.archive import validateArchive
from audit.menuResources import checkMenuResources
from audit.modelCatalog import checkCatalog
from buildTools.versionConfig import readVersionMetadata, versionConfigs


def checkVersionConfigs(archive):
    expected = {"assets/config/" + path.name: path for path in versionConfigs()}
    packaged = {name for name in archive.namelist() if name.startswith("assets/config/")}
    if packaged != expected.keys():
        raise ValueError("APK 中的版本配置清单与源码不一致")
    for name, path in expected.items():
        readVersionMetadata(path)
        if archive.read(name) != path.read_bytes():
            raise ValueError("APK 中的版本配置内容与源码不一致：" + name)
    return sorted(path.stem for path in expected.values())


def check(apk):
    with zipfile.ZipFile(apk) as archive:
        validateArchive(archive)
        versions = checkVersionConfigs(archive)
        unified = "assets/runtime/module-dex.txt" in archive.NameToInfo
        checkEntrypoints(archive, unified)
        checkMenuResources(archive)
        libraries, alignments = checkLibraries(archive, unified)
        catalog = checkCatalog(archive)
        with apk.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        return dict(
            apkSha256=digest,
            entries=len(archive.infolist()),
            unifiedApplication=unified,
            gameVersions=versions,
            nativeLibraries=libraries,
            minLoadAlignmentByLibrary=alignments,
            **catalog,
        )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    print(json.dumps(check(parser.parse_args().apk), indent=2, ensure_ascii=False))
