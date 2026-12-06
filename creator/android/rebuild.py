"""重建设备端作者发布器的 DEX 与ARM64 JNI 库。"""
import argparse
import os
from pathlib import Path
import shutil
import sys
import tempfile

# 可从任意工作目录独立执行；父目录同时提供桌面和 Android 共用的构建代码。
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from buildTools.toolchain import applyPatch, creatorDirectory, javaRevision, nativeRevision, run, verifyRevision
from android.buildTools.authorDex import writeDex

androidDirectory = creatorDirectory / "android"

def buildNativeLibrary(work):
    native = work / "official"
    verifyRevision(native, nativeRevision)
    patch = androidDirectory / "androidJni.patch"
    applyPatch(native, patch)
    bridge = work / "bridge-arm64"
    run("cmake", "--build", bridge, "--target", "ysm-lib-jni", "-j", "6")
    return bridge / "official/modules/lib-jni/libysm.so"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=["arm64-v8a"], default="arm64-v8a")
    parser.add_argument("--native-only", dest="nativeOnly", action="store_true", help="reuse the existing architecture-independent author.jar")
    parser.add_argument("--work", type=Path, help="desugar dependency cache")
    parser.add_argument("--java-source", dest="javaSource", type=Path, help="fixed upstream Java checkout")
    parser.add_argument("--classpath", type=Path, help="upstream-classpath.txt from desktop rebuild")
    library = parser.add_mutually_exclusive_group(required=True)
    library.add_argument("--native-work", dest="nativeWork", type=Path, help="build workspace prepared by ysm_formats/build.ps1 for arm64-v8a")
    library.add_argument("--native-library", dest="nativeLibrary", type=Path, help="already built Android JNI library with androidJni.patch")
    parser.add_argument("--sdk", type=Path, default=Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk")
    parser.add_argument("--output", type=Path, required=True, help="new directory for prebuilt artifacts")
    args = parser.parse_args()
    if not args.nativeOnly:
        if not (args.work and args.javaSource and args.classpath):
            parser.error("A DEX rebuild requires --work, --java-source and --classpath")
        verifyRevision(args.javaSource, javaRevision)
        work = args.work.resolve()
        work.mkdir(exist_ok=True, parents=True)
    output = args.output.resolve()
    if output.exists():
        parser.error("Select a new output directory")
    output.parent.mkdir(parents=True, exist_ok=True)
    native = args.nativeLibrary or buildNativeLibrary(args.nativeWork)
    with native.open("rb") as library:
        elf = library.read(20)
    # ELF 头同时校验字长、字节序和 e_machine，防止同为 64 位的宿主库被当成 ARM64 库发布。
    if elf[:6] != b"\x7fELF\x02\x01" or int.from_bytes(elf[18:20], "little") != 183:
        parser.error(f"Expected an Android {args.abi} shared library: {native}")
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        scratch = Path(tmp)
        stage = scratch / "package"
        (stage / args.abi).mkdir(parents=True)
        if not args.nativeOnly:
            writeDex(work, args.javaSource, args.classpath.read_text(encoding="utf-8-sig").strip(),
                      args.sdk / "platforms/android-35/android.jar", args.sdk / "build-tools/35.0.0/lib/d8.jar",
                      scratch, stage / "author.jar")
            shutil.copytree(androidDirectory / "licenses", stage / "licenses")
        strip = args.sdk / "ndk/29.0.14206865/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe"
        run(strip, "--strip-unneeded", "-o", stage / args.abi / "libysm_author.so", native)
        stage.rename(output)
    print(output)


if __name__ == "__main__":
    main()
