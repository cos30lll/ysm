#pragma once
#include <cstdint>

// 游戏资源名采用 FNV-1；先乘后异或，顺序也影响已发布模型的名称匹配。
constexpr uint64_t nameHash(const char* text) {
    uint64_t value = 14695981039346656037ull;
    for (; *text; ++text)
        value = value * 1099511628211ull ^ static_cast<unsigned char>(*text);
    return value;
}
static_assert(nameHash("main_hand") == 0xef6ff81e3179cd3eull);
