"""打包和 APK 审核共用的版本清单。配置文件名保留游戏发布时的完整版本号。"""

import re
import zipfile

from .android import sha256
from .paths import projectRoot

configDirectory = projectRoot / "config"


def readVersionMetadata(path):
    """检查配置身份。函数表的字段和取值规则由原生版本解析器定义。"""
    values = {}
    for lineNumber, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        key, separator, value = line.partition("=")
        key, value = key.strip(), value.strip()
        if not separator or not key or not value or key in values:
            raise ValueError(f"{path.name} 第 {lineNumber} 行的配置项无效或重复")
        values[key] = value

    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+)+", path.stem) or values.get("version") != path.stem:
        raise ValueError(f"{path.name} 的 version 必须等于文件名中的完整游戏版本")
    if not re.fullmatch(r"[0-9a-f]{64}", values.get("gameApkSha256", "")):
        raise ValueError(f"{path.name} 缺少有效的游戏 APK SHA-256")
    if not re.fullmatch(r"[0-9a-f]{40}", values.get("buildId", "")):
        raise ValueError(f"{path.name} 缺少有效的游戏库 Build ID")
    return values


def versionConfigs():
    configs = sorted(configDirectory.glob("*.cfg"))
    if not configs:
        raise ValueError(f"{configDirectory} 中没有游戏版本配置")
    return configs


def selectGameConfig(gameApk):
    """构建输入采用完整 APK 摘要匹配，避免用重命名的文件混入另一发行版资源。"""
    digest = sha256(gameApk)
    configs = [path for path in versionConfigs() if readVersionMetadata(path)["gameApkSha256"] == digest]
    if len(configs) != 1:
        raise ValueError(f"游戏 APK 应恰好匹配一个版本配置，实际匹配 {len(configs)} 个：{digest}")
    return configs[0]


def writeVersionConfigs(archive):
    for path in versionConfigs():
        readVersionMetadata(path)
        archive.writestr(
            zipfile.ZipInfo("assets/config/" + path.name), path.read_bytes(), compress_type=zipfile.ZIP_DEFLATED
        )
