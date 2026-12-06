"""编译启动器 DEX 和原生窗口。compileOnly 签名只用于编译，不随启动器交付。"""

import os
from pathlib import Path

from buildTools.android import run

launcherRoot = Path(__file__).resolve().parents[1]


def compileLauncherDex(work, android, tools):
    classes = work / "classes"
    signatures = work / "compileOnly"
    classes.mkdir()
    signatures.mkdir()
    javaArgs = (
        "javac",
        "-encoding",
        "UTF-8",
        "-source",
        "8",
        "-target",
        "8",
        "-bootclasspath",
        os.pathsep.join(map(str, (android, tools / "core-lambda-stubs.jar"))),
    )
    signatureSources = sorted((launcherRoot / "compileOnly").rglob("*.java"))
    signatureSources.extend(sorted((launcherRoot / "phone/compileOnly").rglob("*.java")))
    javaSources = sorted((launcherRoot / "java").rglob("*.java"))
    javaSources.extend(sorted((launcherRoot / "phone/java").rglob("*.java")))
    # 客体 MainActivity 与模块入口只作为编译签名，运行时由各自的加载器提供。
    run(*javaArgs, "-d", signatures, *signatureSources)
    run(*javaArgs, "-classpath", signatures, "-d", classes, *javaSources)
    apiJar = work / "api.jar"
    launcherJar = work / "launcher.jar"
    run("jar", "cf", apiJar, "-C", signatures, ".")
    run("jar", "cf", launcherJar, "-C", classes, ".")
    run(
        tools / "d8.bat",
        "--min-api",
        "26",
        "--lib",
        android,
        "--classpath",
        apiJar,
        "--output",
        work,
        launcherJar,
    )


def compileLauncherScreen(work, sdk):
    ndk = Path(os.environ.get("ANDROID_NDK_HOME") or sdk / "ndk/26.3.11579264")
    compiler = ndk / "toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe"
    library = work / "libysm_launcher.so"
    run(
        compiler,
        "--target=aarch64-linux-android26",
        "-std=c++17",
        "-O2",
        "-fvisibility=hidden",
        "-fPIC",
        "-shared",
        "-static-libstdc++",
        "-ffile-prefix-map=" + str(launcherRoot) + "=ysm",
        "-Wl,-z,max-page-size=16384",
        "-Wl,--build-id=sha1",
        "-Wl,-s",
        launcherRoot / "native/HomeBridge.cpp",
        launcherRoot / "native/home/HomeGraphics.cpp",
        launcherRoot / "native/home/HomeScreen.cpp",
        "-o",
        library,
        "-landroid",
        "-llog",
        "-lEGL",
        "-lGLESv2",
    )
