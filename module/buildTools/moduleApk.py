"""模块 APK 签名和独立系统文件选择器的打包。"""

import zipfile

from .android import publishFile, run, sha256
from .paths import moduleRoot


def signApk(proto, output, tmp, tools, keystore):
    # 签名覆盖 ZIP 头。统一条目顺序、时间和权限，使同一份输入可复现。
    canonical = tmp / "canonical.apk"
    with zipfile.ZipFile(proto) as source, zipfile.ZipFile(canonical, "w") as target:
        names = set()
        for entry in sorted(source.infolist(), key=lambda item: item.filename):
            if entry.filename in names:
                raise ValueError(f"Duplicate APK entry: {entry.filename}")
            names.add(entry.filename)
            info = zipfile.ZipInfo(entry.filename)
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            target.writestr(info, source.read(entry), compress_type=entry.compress_type)
    aligned = tmp / "aligned.apk"
    run(tools / "zipalign.exe", "-P", "16", "-f", "4", canonical, aligned)
    run(tools / "zipalign.exe", "-c", "-P", "16", "4", aligned)
    if not keystore.is_file():
        keystore.parent.mkdir(exist_ok=True)
        run(
            "keytool",
            "-genkeypair",
            "-keystore",
            keystore,
            "-storepass",
            "android",
            "-keypass",
            "android",
            "-alias",
            "androiddebugkey",
            "-dname",
            "CN=Android Debug",
            "-keyalg",
            "RSA",
            "-validity",
            "10000",
        )
    signed = tmp / "signed.apk"
    run(
        tools / "apksigner.bat",
        "sign",
        "--ks",
        keystore,
        "--ks-pass",
        "pass:android",
        "--v4-signing-enabled",
        "false",
        "--out",
        signed,
        aligned,
    )
    run(tools / "apksigner.bat", "verify", "--verbose", signed)
    publishFile(signed, output)
    print(f"{output.resolve()} SHA256 {sha256(output)}")


def buildDocuments(classes, output, tmp, tools, android, keystore):
    # 系统文档授权绑定到独立应用身份。这里只打包选择器 Activity 及其文件读写依赖。
    work = tmp / "document-picker"
    work.mkdir()
    package = classes / "org/ysm/bedrock"
    activityClasses = sorted(package.glob("SystemDocumentActivity*.class"))
    ioClasses = sorted(package.glob("DocumentFiles*.class"))
    run(tools / "d8.bat", "--min-api", "26", "--lib", android, "--output", work, *activityClasses, *ioClasses)
    proto = work / "bridge.apk"
    run(
        tools / "aapt2.exe",
        "link",
        "-I",
        android,
        "--manifest",
        moduleRoot / "documents/AndroidManifest.xml",
        "-o",
        proto,
    )
    with zipfile.ZipFile(proto, "a", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.write(work / "classes.dex", "classes.dex")
    signApk(proto, output, work, tools, keystore)
