"""把固定上游版本的作者源归档为模型目录；内层模型单独压缩，以支持按项读取。"""

import argparse
import io
import json
import subprocess
import tarfile
import zipfile
from pathlib import Path, PurePosixPath

sourceRevision = "3ec7068136f9a6a07d0eb227d69b20b8bcc00d85"
builtinRoot = "src/main/resources/assets/ysm/builtin"
modelLibrary = Path(__file__).resolve().parent / "official-models.zip"
starterModels = {"default", "misc/3_default_boy"}


def put(archive, name, data, compressed):
    entry = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
    entry.compress_type = zipfile.ZIP_DEFLATED if compressed else zipfile.ZIP_STORED
    archive.writestr(entry, data)


def package(repository, output):
    raw = subprocess.check_output(["git", "-C", repository, "archive", sourceRevision, builtinRoot])
    index = []
    with tarfile.open(fileobj=io.BytesIO(raw)) as tree, zipfile.ZipFile(output, "w") as library:
        files = [member for member in tree.getmembers() if member.isfile()]
        for manifest in sorted((f for f in files if f.name.endswith("/ysm.json")), key=lambda f: f.name):
            parent = PurePosixPath(manifest.name).parent
            key = str(parent.relative_to(builtinRoot))
            if key in starterModels:
                continue
            metadata = json.loads(tree.extractfile(manifest).read().decode("utf-8-sig"))["metadata"]
            source = io.BytesIO()
            with zipfile.ZipFile(source, "w") as bundle:
                for member in sorted(files, key=lambda f: f.name):
                    path = PurePosixPath(member.name)
                    if path.is_relative_to(parent):
                        put(bundle, str(path.relative_to(parent)), tree.extractfile(member).read(), True)
            entry = "models/" + key + ".zip"
            put(library, entry, source.getvalue(), False)
            index.append(
                {"key": key, "name": metadata["name"], "license": metadata["license"]["type"], "entry": entry}
            )
        if len(index) != 25:
            raise ValueError("Expected 25 additional models at the pinned revision")
        info = {"revision": sourceRevision, "models": index}
        put(library, "index.json", json.dumps(info, ensure_ascii=False, indent=2).encode(), True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path)
    parser.add_argument("--out", type=Path, default=modelLibrary)
    args = parser.parse_args()
    package(args.repository, args.out)
