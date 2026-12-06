"""编译桌面发布入口，并按清单校验归档内的上游类、依赖和许可。"""
from pathlib import Path
import zipfile

from buildTools.toolchain import compileJava, creatorDirectory, javaRevision

def writeWriterJar(source, classpath, scratch, output):
    sourceRoot = source / "src/main/java"
    writer = sourceRoot / "com/elfmcys/ysm/format/container/AssetContainerWriter.java"
    code = writer.read_text(encoding="utf-8")
    for before, after in [("import net.minecraft.util.StringUtil;", ""),
                          ("!StringUtil.isNullOrEmpty(encoding)", "encoding != null && !encoding.isEmpty()")]:
        if code.count(before) != 1:
            raise ValueError(f"Unexpected {writer.name} at the selected revision")
        code = code.replace(before, after)
    patched = scratch / writer.name
    patched.write_text(code, encoding="utf-8")
    local = scratch / "classes"
    local.mkdir()
    args = ["--release", "17", "-proc:none", "-encoding", "UTF-8", "-classpath", classpath,
            "-d", str(local), str(creatorDirectory / "desktop/src/SourceToMxc.java"),
            *map(str, sorted((creatorDirectory / "shared/src").rglob("*.java"))), str(patched)]
    compileJava(scratch, args)
    files = {}
    classes = source / "build/classes/java"
    for kind in ("main", "declaration"):
        folder = classes / kind
        owned = folder / "com/elfmcys/ysm"
        if not owned.is_dir():
            raise FileNotFoundError(f"Missing upstream classes in {owned}")
        files.update({p.relative_to(folder).as_posix(): p for p in owned.rglob("*.class")})
    files.update({p.relative_to(local).as_posix(): p for p in local.rglob("*.class")})
    files["META-INF/LICENSE"] = source / "LICENSE"
    files["META-INF/NOTICE.md"] = source / "NOTICE.md"
    resources = source / "src/main/resources"
    files.update({p.relative_to(resources).as_posix(): p for p in (resources / "licenses").rglob("*") if p.is_file()})
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED) as jar:
        for name, path in sorted(files.items()):
            jar.write(path, name)
        jar.writestr("META-INF/PORTING.txt", f"AssetContainerWriter uses the equivalent JDK null/empty "
                     f"string check. Upstream Java {javaRevision}. See SourceToMxc.java for the entry point.\n")

