"""Check the two firework registration routes in the supported ARM64 host APK."""
import argparse
import hashlib
import io
from pathlib import Path
from struct import unpack_from
import zipfile

from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM
from elftools.elf.elffile import ELFFile


def check(apk):
    with zipfile.ZipFile(apk) as game:
        image = game.read("lib/arm64-v8a/libminecraftpe.so")
    assert hashlib.sha256(image).hexdigest() == "57f7cca8f5c33d75d97093f2022e1ecd54913d9946721168e18dd9561f73912c"
    elf = ELFFile(io.BytesIO(image))
    text = elf.get_section_by_name(".text")
    delta = text["sh_offset"] - text["sh_addr"]
    decoder = Cs(CS_ARCH_ARM64, CS_MODE_ARM)
    expected = {
        # FireworksItem::useOn and CrossbowItem::shootFirework use the player as creation source.
        0x996B850: "mov w1, #0x48", 0x996B888: "mov x2, x19", 0x996B88C: "bl #0x9089700",
        0x993EB28: "mov w1, #0x48", 0x993EB64: "mov x2, x19", 0x993EB68: "bl #0x9089700",
        0x9089720: "mov x21, x2", 0x90897F0: "stp x8, x22, [x22, #0x38]",
        0x9089804: "stp x8, x21, [x22, #0x48]",
        # The same initializer accepts different routes. Attached actor UID is metadata 18.
        0x996B924: "mov x5, #-1", 0x996B928: "mov w6, wzr", 0x996B92C: "bl #0x8d08aa4",
        0x993EBF0: "mov x5, #-1", 0x993EBF4: "mov w6, #1", 0x993EBF8: "bl #0x8d08aa4",
        0x996BC00: "bl #0x9040d30", 0x996BC04: "ldr x5, [x0]", 0x996BC20: "bl #0x8d08aa4",
        0x8D08AC8: "str x5, [sp, #0x10]", 0x8D08C24: "mov w1, #0x12",
        0x8D08C50: "ldr x9, [sp, #0x10]", 0x8D08C54: "str x9, [x0, #0x10]",
        0x9043018: "mov w1, #5",
        # The created handle is passed to separate virtual add calls. Both return a registered pointer.
        0x996B958: "ldr x8, [x8, #0x128]", 0x996B968: "blr x8",
        0x993EC24: "ldr x8, [x8, #0x130]", 0x993EC34: "blr x8",
        0x965D0F8: "mov x19, x0", 0x965D104: "cbz x19, #0x965d11c", 0x965D12C: "mov x0, x19",
        0x965D1B8: "bl #0x9698c0c", 0x965D1BC: "mov x19, x0", 0x965D1D8: "mov x0, x19",
        # Integrated server, primary client, and pre-existing actor unique ID.
        0x5EED378: "str x22, [x19, #0xef0]", 0x5EFA530: "ldr x8, [x20, #0xef0]",
        0x5EFA534: "ldr x0, [x8, #0x80]", 0x5EFA538: "bl #0x9033f30",
        0x5F04670: "cset w0, ne", 0x5F04BC8: "ldr x8, [x8, #0xd0]",
        0x5E80668: "bl #0x5cd7b90", 0x9040A94: "cmn x8, #1",
        0x9040A98: "cset w0, ne", 0x9040DD4: "cmn x8, #1",
    }
    for address, instruction in expected.items():
        ins = next(decoder.disasm(image[address + delta:address + delta + 4], address))
        assert f"{ins.mnemonic} {ins.op_str}" == instruction, (hex(address), ins.mnemonic, ins.op_str)

    # RTTI identifies actual actor classes and the registered ServerLevel methods.
    rel = elf.get_section_by_name(".rela.dyn")
    data = rel.data()
    addends = dict((offset, value) for offset, _, value in
                   (unpack_from("<QQq", data, i) for i in range(0, len(data), rel["sh_entsize"])))
    for table, name in ((0xC8FE628, b"20FireworksRocketActor"), (0xC862FA0, b"12ServerPlayer"),
                        (0xC64BEC8, b"11LocalPlayer"), (0xC8622E8, b"11ServerLevel")):
        name_offset = addends[addends[table - 8] + 8]
        assert image[name_offset:name_offset + len(name) + 1] == name + b"\0"
    assert addends[0xC8622E8 + 0x128] == 0x965D09C
    assert addends[0xC8622E8 + 0x130] == 0x965D15C
    print(f"{len(expected)} AArch64 instructions, four RTTI types and both registration vtable slots passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    check(parser.parse_args().apk)
