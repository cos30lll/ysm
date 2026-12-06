"""验证 ZIP 条目完整性。统一包还需递归检查作者包、JAR 和资源包中嵌套的档案。"""

import io
import zipfile
from collections import Counter


def validateArchive(archive):
    repeated = [name for name, count in Counter(archive.namelist()).items() if count > 1]
    if repeated or archive.testzip() is not None:
        raise ValueError(f"Duplicate or corrupt archive entries: {repeated}")


def checkNoNestedApk(archive):
    for entry in archive.infolist():
        if entry.filename.lower().endswith((".apk", ".apks", ".xapk")):
            raise ValueError("Nested Android package: " + entry.filename)
        with archive.open(entry) as stream:
            header = stream.read(4)
            if header != b"PK\x03\x04":
                continue
            with zipfile.ZipFile(io.BytesIO(header + stream.read())) as child:
                if "AndroidManifest.xml" in child.namelist():
                    raise ValueError("Nested Android package in " + entry.filename)
                checkNoNestedApk(child)
