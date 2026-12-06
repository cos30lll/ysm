"""使用固定上游版本重建 Windows 作者发布工具。"""
import argparse
import os
from pathlib import Path
import shutil
import tempfile

from buildTools.toolchain import applyPatch, creatorDirectory, javaRevision, nativeRevision, run, verifyRevision
from desktop.buildTools.dependencies import copyDependencies
from desktop.buildTools.writerArchive import writeWriterJar

def checkout(path, name, revision):
    if not path.exists():
        run("git", "init", path)
        run("git", "remote", "add", "origin", f"https://github.com/YesSteveModel/{name}.git", cwd=path)
        run("git", "fetch", "--depth=1", "origin", revision, cwd=path)
        run("git", "checkout", "--detach", revision, cwd=path)
    verifyRevision(path, revision)
    return path


def buildNativeLibrary(source, work):
    patch = creatorDirectory / "windows-native.patch"
    applyPatch(source, patch)
    env = dict(os.environ, YSM_MINGW_BUILD="1", CONAN_HOME=str(source / "conan/cache"))
    run(source / "bootstrap.cmd", "setup", cwd=source, env=env)
    profile = creatorDirectory / "windows-x64.profile"
    run("conan", "install", ".", "--build=missing", "--no-remote",
        "-pr:h", profile, "-pr:h", "conan/profile-override", "-pr:b", profile,
        "-c:h", "tools.build:skip_test=True", "-c:h", "user.ysm:build_only=True", cwd=source, env=env)
    toolchain = source / "build/windows-x64-author-release/generators/conan_toolchain.cmake"
    build = work / "win-jni"
    run("cmake", "-S", source, "-B", build, "-G", "Ninja", f"-DCMAKE_TOOLCHAIN_FILE={toolchain}",
        "-DYSM_DEPENDENCY_PROVIDER=conan", "-DCMAKE_BUILD_TYPE=Release", "-DBUILD_TESTING=OFF",
        "-DCMAKE_CXX_SCAN_FOR_MODULES=OFF", "-DCMAKE_CXX_FLAGS=-march=x86-64-v3", env=env)
    run("cmake", "--build", build, "--target", "ysm-lib-jni", "-j", "6", env=env)
    return build / "modules/lib-jni/libysm.dll"


def buildUpstreamClasses(source, work, java21):
    classpathFile = work / "upstream-classpath.txt"
    env = dict(os.environ, YSM_AUTHOR_CP_FILE=str(classpathFile))
    command = [source / "gradlew.bat", "-I", creatorDirectory / "classpath.gradle"]
    if java21:
        command.append(f"-Porg.gradle.java.installations.paths={java21.resolve()}")
    run(*command, "compileJava", "ysmAuthorCompileClasspath", cwd=source, env=env)
    return classpathFile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--work", required=True, type=Path, help="persistent source and build cache")
    parser.add_argument("--output", type=Path, help="new output directory (default WORK/exporter)")
    parser.add_argument("--java-source", dest="javaSource", type=Path, help="existing fixed-revision Java checkout")
    parser.add_argument("--native-source", dest="nativeSource", type=Path, help="existing fixed-revision native build checkout")
    parser.add_argument("--java21", type=Path, help="JDK 21 home for the upstream Forge build")
    parser.add_argument("--prepared-classpath", dest="preparedClasspath", type=Path, help="reuse already compiled upstream classes and classpath file")
    parser.add_argument("--native-library", dest="nativeLibrary", type=Path, help="reuse a built Windows x64 JNI library")
    args = parser.parse_args()
    work = args.work.resolve()
    work.mkdir(parents=True, exist_ok=True)
    output = (args.output or work / "exporter").resolve()
    if output.exists():
        parser.error(f"Select a new output directory: {output}")
    output.parent.mkdir(parents=True, exist_ok=True)
    java = checkout((args.javaSource or work / "java").resolve(), "YesSteveModel", javaRevision)
    native = checkout((args.nativeSource or work / "native").resolve(), "YesSteveModel-Native", nativeRevision)
    dll = args.nativeLibrary or buildNativeLibrary(native, work)
    classpathFile = args.preparedClasspath or buildUpstreamClasses(java, work, args.java21)
    classpath = classpathFile.read_text(encoding="utf-8-sig").strip()
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        scratch = Path(temp)
        package = scratch / "exporter"
        runtime = package / "runtime"
        lib = runtime / "lib"
        lib.mkdir(parents=True)
        writeWriterJar(java, classpath, scratch, runtime / "writer.jar")
        copyDependencies(classpath, lib)
        run("strip", "--strip-unneeded", "-o", runtime / "ysm.dll", dll)
        licenses = runtime / "licenses"
        shutil.copytree(creatorDirectory / "runtime/licenses", licenses)
        for notice in ("LICENSE", "THIRD_PARTY_LICENSES.md"):
            shutil.copyfile(native / notice, licenses / ("native-" + notice))
        shutil.copyfile(creatorDirectory / "export-mxc.ps1", package / "export-mxc.ps1")
        package.rename(output)
    print(output)


if __name__ == "__main__":
    main()
