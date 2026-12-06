"""读取基岩版 1.19.70.02 APK 的玩家、矿车和坐骑模板。"""

import zipfile
from dataclasses import dataclass

from . import bedrock119


@dataclass
class HostTemplates:
    player: dict
    cart: bytes
    actors: dict
    persona: dict


def loadHostTemplates(apk, nativeBoat):
    with zipfile.ZipFile(apk) as stock:
        return HostTemplates(*bedrock119.stockResources(stock, nativeBoat))
