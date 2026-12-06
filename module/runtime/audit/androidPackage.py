"""核对启动器、模块和作者工具的 DEX 入口，以及 ARM64 库的加载段对齐。"""

import io
import re
import struct
import zipfile

from .archive import checkNoNestedApk, validateArchive


def definedClasses(dex):
    if dex[:4] != b"dex\n":
        raise ValueError("Invalid DEX")
    strings = struct.unpack_from("<I", dex, 0x3C)[0]
    types = struct.unpack_from("<I", dex, 0x44)[0]
    count, classes = struct.unpack_from("<II", dex, 0x60)
    for i in range(count):
        index = struct.unpack_from("<I", dex, classes + 32 * i)[0]
        stringId = struct.unpack_from("<I", dex, types + 4 * index)[0]
        start = struct.unpack_from("<I", dex, strings + 4 * stringId)[0]
        # 字符串前缀用无符号 LEB128 记录 UTF-16 单元数；类描述符本身是 ASCII。
        while dex[start] & 0x80:
            start += 1
        start += 1
        yield dex[start : dex.index(b"\0", start)]


def requireDexClasses(archive, descriptors, single=False):
    entries = [name for name in archive.namelist() if re.fullmatch(r"classes\d*\.dex", name)]
    if single and entries != ["classes.dex"]:
        raise ValueError("Expected one module DEX")
    missing = {name.encode("ascii") for name in descriptors}
    for entry in entries:
        dex = archive.read(entry)
        if dex[:8] not in (b"dex\n035\x00", b"dex\n037\x00", b"dex\n038\x00"):
            raise ValueError(f"{entry} has a DEX version unsupported by Android 8")
        missing.difference_update(definedClasses(dex))
    if missing:
        raise ValueError("Missing DEX class definitions: " + ", ".join(sorted(s.decode() for s in missing)))


def checkNativeLibrary(name, archive):
    with archive.open(name) as library:
        header = library.read(64)
        if header[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", header, 18)[0] != 183:
            raise ValueError(f"Expected AArch64 in {name}")
        offset = struct.unpack_from("<Q", header, 32)[0]
        entrySize, count = struct.unpack_from("<HH", header, 54)
        library.seek(offset)
        loadAlignments = []
        for _ in range(count):
            kind, _, fileOffset, address, _, _, _, align = struct.unpack_from("<II6Q", library.read(entrySize))
            if kind == 1:  # PT_LOAD
                if align < 16384 or (address - fileOffset) % 16384:
                    raise ValueError(f"{name} contains a load segment incompatible with 16 KiB pages")
                loadAlignments.append(align)
        if not loadAlignments:
            raise ValueError(f"{name} has no loadable segments")
        return min(loadAlignments)


def checkEntrypoints(archive, unified):
    if unified:
        checkNoNestedApk(archive)
        modelDex = archive.read("assets/runtime/module-dex.txt").decode().strip()
        if modelDex != "classes4.dex" or b"Lorg/ysm/bedrock/GameModuleEntry;" not in set(
            definedClasses(archive.read(modelDex))
        ):
            raise ValueError("Model DEX index does not identify the guest entry")
        requireDexClasses(
            archive,
            [
                "Lorg/ysm/launcher/YsmApplication;",
                "Lorg/ysm/launcher/LauncherActivity;",
                "Lorg/ysm/bedrock/SystemDocumentActivity;",
            ],
        )
    requireDexClasses(
        archive,
        [
            "Lorg/ysm/bedrock/GameModuleEntry;",
            "Lorg/ysm/bedrock/LooseModelImporter;",
            "Lorg/ysm/bedrock/GameMenu;",
            "Lorg/ysm/bedrock/MenuPreviewPoses;",
            "Lcom/elfmcys/ysm/format/vfs/Directory;",
            "Lorg/ysm/bedrock/HandAttachmentPoints;",
        ],
        single=not unified,
    )
    with zipfile.ZipFile(io.BytesIO(archive.read("assets/creator/author.jar"))) as author:
        validateArchive(author)
        requireDexClasses(
            author,
            [
                "Lorg/ysm/creator/AndroidMxcWriter;",
                "Lorg/ysm/creator/PlayerPrograms;",
                "Lorg/ysm/creator/BedrockBoneExpression;",
            ],
        )
    for name in (
        "AndroidManifest.xml",
        "classes.dex",
        "assets/creator/author.jar",
        "assets/lang/zh_cn.json",
        "assets/lang/en_us.json",
        "assets/controller_defaults/index.json",
    ):
        archive.getinfo(name)
    if not unified and archive.read("assets/xposed_init").strip() != b"org.ysm.bedrock.GameModuleEntry":
        raise ValueError("Unexpected module entry")


def checkLibraries(archive, unified):
    native = sorted(name for name in archive.namelist() if name.startswith("lib/"))
    expected = {"libysm_runtime.so", "libysm_formats.so", "libysm_author.so"}
    if unified:
        expected.update({"libblackbox.so", "libpine.so", "libysm_launcher.so"})
    if set(native) != {"lib/arm64-v8a/" + name for name in expected}:
        raise ValueError("Unexpected native library set")
    alignments = {name: checkNativeLibrary(name, archive) for name in native}
    return native, alignments
