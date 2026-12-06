#pragma once
#include "version/GameVersion.h"
#include <cstdint>
#include <cstring>

namespace movement {
inline bool readLocalPredicate(uintptr_t base, const void* actor, uintptr_t function) {
    if (!base || !actor)
        return false;
    uintptr_t vtable;
    std::memcpy(&vtable, actor, sizeof(vtable));
    if (vtable != base + gameVersion.localPlayerVtable)
        return false;
    return reinterpret_cast<bool (*)(const void*)>(base + function)(actor);
}

inline bool fishing(uintptr_t base, const void* actor) {
    // 鱼竿和第一人称渲染器通过同一个玩家查询判断浮标是否存在。
    return readLocalPredicate(base, actor, gameVersion.isFishing);
}

inline bool onClimbable(uintptr_t base, const void* actor) {
    // 沿用游戏 on_ladder 筛选器对玩家脚下方块的判定。
    return readLocalPredicate(base, actor, gameVersion.isClimbable);
}
} // namespace movement
