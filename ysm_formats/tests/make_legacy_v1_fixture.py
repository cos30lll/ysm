"""把本地 CC0 作者目录打包成可复现的 v1 测试样本。"""
import argparse
import hashlib
import struct
import zlib
from pathlib import Path

from cryptography.hazmat.primitives import padding
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes


def writeFixture(directory: Path, output: Path) -> None:
    entries = bytearray()
    # 密钥和 IV 由路径确定，以便相同输入生成逐字节相同的回归样本。
    for file in sorted(directory.rglob("*")):
        if file.is_dir() or file.suffix not in {".json", ".png"}:
            continue
        name = file.relative_to(directory).as_posix().encode()
        key, iv = hashlib.sha256(name).digest()[:16], hashlib.sha256(name + b"iv").digest()[:16]
        pad = padding.PKCS7(128).padder()
        data = pad.update(zlib.compress(file.read_bytes())) + pad.finalize()
        encrypt = Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor()
        encoded = encrypt.update(data) + encrypt.finalize()
        entries += struct.pack(">I", len(name)) + name + struct.pack(">I", len(encoded)) + key + iv + encoded
    output.write_bytes(b"YSGP" + struct.pack(">I", 1) + hashlib.md5(entries).digest() + entries)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("directory", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    writeFixture(args.directory, args.output)

