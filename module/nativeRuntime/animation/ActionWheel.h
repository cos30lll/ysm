#pragma once
#include <cstdint>

bool hasWheelRequest();
void updateWheelWorld(const void* player);
// 未识别的 MoLang 查询返回 -1，以便继续走其他角色状态或游戏原始回调。
int wheelValue(uint64_t key, const void* actor);
