#pragma once
#include "version/GameVersion.h"
#include "runtime/GameMemory.h"

// 两个虚表查询共同区分本地玩家和同场景中的其他实体。
inline bool localPlayer(const void* rider) {
    return rider && virtualMethod<bool (*)(const void*)>(rider, gameVersion.isPlayerSlot)(rider) &&
           virtualMethod<bool (*)(const void*)>(rider, gameVersion.isLocalPlayerSlot)(rider);
}
