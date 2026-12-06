"""Verify the pose and equipment entry points used by the 1.19.70.02 adapter."""
import argparse
import hashlib
import io
import zipfile

from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM
from elftools.elf.elffile import ELFFile


def check(apk):
    with zipfile.ZipFile(apk) as game:
        image = game.read("lib/arm64-v8a/libminecraftpe.so")
    assert hashlib.sha256(image).hexdigest() == "57f7cca8f5c33d75d97093f2022e1ecd54913d9946721168e18dd9561f73912c"
    text = ELFFile(io.BytesIO(image)).get_section_by_name(".text")
    delta = text["sh_offset"] - text["sh_addr"]
    decoder = Cs(CS_ARCH_ARM64, CS_MODE_ARM)
    points = {
        # Active geometry and its engine-owned, evaluated array of bone states.
        0x8D24E24: "add x0, x0, #0x378", 0x5BE32BC: "ldr w1, [x22]",
        0x5BE32C8: "bl #0x8d250d0", 0x5BE32D0: "ldp x24, x23, [x0]",
        0x5BE32D8: "add x24, x24, #0x220", 0x8E1B6CC: "add x0, x0, #8",
        0xBE45C7C: "ldr x0, [x0]", 0x8E24040: "add x0, x0, #0x98",
        0x8D251A8: "tbnz w2, #0, #0x8d251d0", 0x8D251D0: "mov x0, xzr",
        0x7CD2CCC: "strb w10, [x19]", 0x7CD2CD8: "strb wzr, [x19]",
        # Main-hand and off-hand attachable draws and both forms of parent binding.
        0x5BE1CAC: "bl #0x5be2948", 0x5BE1CD4: "bl #0x5be2948",
        0x5BE2980: "mov x19, x3", 0x5BE2984: "ldr x8, [x3, #0x10]",
        0x5BE298C: "ldr w8, [x2]", 0x5BE299C: "ldr x8, [x4]",
        0x5BE29D0: "ldr x0, [x19, #8]", 0x5BE33C8: "bl #0x8e24040",
        0x5BE33D4: "bl #0x8e23fbc", 0x5BE36D8: "bl #0x8e24040",
        0x5BE36E4: "bl #0x8e23fbc",
        # The additional render component enters with the render data and the
        # same actor render parameters. Head/hat and other armor remain stock.
        0x5BCCC20: "mov x23, x3", 0x5BCCC24: "mov x24, x2",
        0x5BCCC68: "mov x0, x24", 0x5BCCC6C: "bl #0x4f5e220",
        0x5BCCE6C: "cmp x0, x23", 0x5BCCE88: "bl #0x8d283a8",
        0x5BCDBC0: "tbz w0, #0, #0x5bcddc0",
        0x5BCDC08: "bl #0x5bb02cc", 0x5BB0350: "bl #0x8e24040",
        0x5BCE070: "bl #0x5bb0100", 0x5BCE074: "bl #0x8e24040",
        0x5BCDDB4: "bl #0x5c5edc4", 0x5BCF020: "bl #0x5c5edc4",
        # Stock matrix composition for an individual held item's render frame.
        0x5BB02E4: "str d0, [sp]", 0x5BB0364: "fmul s0, s3, s0",
        0x5BB0390: "bl #0xba9d164", 0x5BB0398: "add x1, sp, #0x10",
        0x5BB03A0: "bl #0x4f42ce8", 0x5BCE0AC: "add x0, sp, #0x40",
        0x5BCE0B0: "bl #0xba9d164", 0x5BCE0B4: "sub x1, x29, #0x80",
        0x5BCE0B8: "bl #0x5bb0518", 0x5BB053C: "bl #0x4f42ce8",
        0xBA9D164: "ldp x10, x8, [x0]", 0xBA9D16C: "strb w9, [x10, #0x30]",
        0xBA9D170: "mov x0, x8", 0x5BCDBD0: "bl #0x5374880",
        0x5BCDFB4: "bl #0x5374880", 0x5BCDDB0: "mov w7, #1",
        0x5BCF01C: "mov w7, wzr", 0x5C5EE08: "mov w28, w7",
        # The per-slot attachable preparation precedes a separate six-slot
        # submission sequence. Only its two weapon slots can request a replay.
        0x5BE1A40: "str x21, [sp, #0x60]", 0x5BE1B64: "ldr x23, [sp, #0x60]",
        0x5BE1CA0: "mov x3, x23", 0x5BE1CC8: "mov x3, x23",
        0x5BE2550: "mov w9, #4", 0x5BE2578: "ldr x3, [sp, #0x60]",
        0x5BE257C: "mov x5, x24", 0x5BE2580: "bl #0x5be3ae0",
        0x5BE25F4: "mov w9, #5", 0x5BE2628: "bl #0x5be3ae0",
        0x5BE3BC8: "bl #0x5be4fb0", 0x5BE3BF4: "bl #0x5be3db4",
        0x5BE3CC0: "cbz x0, #0x5be3cf0", 0x5BE3CEC: "bl #0x5be4b08",
        0x5BE4B64: "ldr x0, [x8, #0x10]", 0x5BE4B68: "bl #0x8d24e1c",
    }
    for address, expected in points.items():
        ins = next(decoder.disasm(image[address+delta:address+delta+4], address))
        actual = f"{ins.mnemonic} {ins.op_str}"
        assert actual == expected, (hex(address), actual, expected)
    print(f"{len(points)} instructions passed for the pinned 1.19.70 ARM64 image.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    check(parser.parse_args().apk)
