"""编译 Android 源码覆盖层，使用 R8/L8 将程序及 JDK 兼容库输出为同一归档。"""
import hashlib
import os
from pathlib import Path
import shutil
import urllib.request
import zipfile

from buildTools.toolchain import compileJava, creatorDirectory, run

androidDirectory = creatorDirectory / "android"
desugarDigests = {
    "desugar_jdk_libs": "d8044befae095781b9a80bf1faa92edc30382d75d437476784c1bf991598a976",
    "desugar_jdk_libs_configuration": "7bc9051b3a1ec19806311dcb6aa9b9ba7ef9c22caa6f4810da55bde285fb7770",
}


def downloadDesugar(work, artifact):
    filename = f"{artifact}-2.1.5.jar"
    path = work / filename
    if not path.is_file():
        url = f"https://dl.google.com/dl/android/maven2/com/android/tools/{artifact}/2.1.5/{filename}"
        urllib.request.urlretrieve(url, path)
    if hashlib.sha256(path.read_bytes()).hexdigest() != desugarDigests[artifact]:
        raise ValueError(f"Unexpected {filename} checksum")
    return path


def compileOverlays(java, scratch, classpath, android):
    patch = androidDirectory / "java-android.patch"
    modified = [line[6:] for line in patch.read_text(encoding="utf-8").splitlines() if line.startswith("+++ b/")]
    tree = scratch / "source"
    for name in modified:
        dest = tree / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(java / "src/main/java" / name, dest)
    run("git", "apply", "--no-index", "--ignore-space-change", patch, cwd=tree)
    # 替换清理器改变了返回值类型。SharedBuffer 的调用点也要重编，以生成一致的方法描述符。
    cleanableCaller = Path("com/elfmcys/ysm/buffer/SharedBuffer.java")
    shutil.copyfile(java / "src/main/java" / cleanableCaller, tree / cleanableCaller)
    sourceRoots = (tree, androidDirectory / "src", androidDirectory / "scripts", androidDirectory.parent / "shared/src")
    sources = [path for root in sourceRoots for path in sorted(root.rglob("*.java"))]
    classes = scratch / "classes"
    classes.mkdir()
    args = ["-proc:none", "-encoding", "UTF-8", "-cp", classpath + os.pathsep + str(android),
            "-d", str(classes), *map(str, sources)]
    compileJava(scratch, args)
    patched = {p.relative_to(classes).as_posix(): p for p in classes.rglob("*.class")}
    jar = scratch / "program.jar"
    with zipfile.ZipFile(androidDirectory.parent / "runtime/writer.jar") as original, zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as out:
        for name in original.namelist():
            if name.endswith(".class") and name not in patched and name != "SourceToMxc.class":
                out.writestr(name, original.read(name))
        for name, path in patched.items():
            out.write(path, name)
    return jar


def writeDex(work, java, classpath, android, r8, scratch, output):
    config = downloadDesugar(work, "desugar_jdk_libs_configuration")
    desugar = downloadDesugar(work, "desugar_jdk_libs")
    settings = scratch / "desugar.json"
    with zipfile.ZipFile(config) as archive:
        settings.write_bytes(archive.read("META-INF/desugar/d8/desugar.json"))
    libs = list((androidDirectory.parent / "runtime/lib").glob("*.jar"))
    for filename, tool in (("quickbuf-runtime-1.4.1-ysm.jar", androidDirectory / "build/AdaptQuickBuffers.java"),
                           ("semaweave-engine-0.1.0-SNAPSHOT.jar", androidDirectory / "tools/AndroidInterpreterJar.java")):
        source = androidDirectory.parent / "runtime/lib" / filename
        adapted = scratch / filename
        run("java", "--add-exports", "java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED", tool, source, adapted)
        libs[libs.index(source)] = adapted
    program = compileOverlays(java, scratch, classpath, android)
    # D8 仍会留下这些 Java 9/17 调用，同时适配写入器和它装载的表达式引擎。
    sema = scratch / "semaweave-engine-0.1.0-SNAPSHOT.jar"
    androidProgram = scratch / "android-program.jar"
    androidSema = scratch / "android-sema.jar"
    asm = os.pathsep.join(path for path in classpath.split(os.pathsep)
                          if Path(path).name.startswith("asm-") and path.endswith(".jar"))
    run("java", "-cp", asm, androidDirectory / "tools/AndroidJdkCalls.java",
        program, androidProgram, sema, androidSema)
    libs[libs.index(sema)] = androidSema
    dex, support = scratch / "dex", scratch / "l8"
    dex.mkdir()
    support.mkdir()
    flags = ["--release", "--min-api", "26", "--lib", android, "--desugared-lib", settings]
    cmd = ["java", "-Xmx3g", "-cp", r8]
    supportRules = scratch / "desugared-keep.pro"
    run(*cmd, "com.android.tools.r8.R8", *flags, "--pg-conf", androidDirectory / "author-r8.pro",
        "--desugared-lib-pg-conf-output", supportRules, "--output", dex, androidProgram, *libs)
    run(*cmd, "com.android.tools.r8.L8", *flags, "--pg-conf", supportRules, "--output", support, desugar, config)
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as result:
        number = 0
        for folder in (dex, support):
            for data in sorted(folder.glob("classes*.dex")):
                number += 1
                result.write(data, "classes.dex" if number == 1 else f"classes{number}.dex")
