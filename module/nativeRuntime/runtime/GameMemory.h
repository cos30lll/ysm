#pragma once
#include <cstddef>
#include <cstdint>
#include <cstring>

// 以字节为单位读取游戏布局，memcpy 同时适用于非对齐字段及宿主拥有的存储。
template <class T> inline T readField(const void* object, size_t offset = 0) {
    T value;
    std::memcpy(&value, static_cast<const char*>(object) + offset, sizeof(value));
    return value;
}
template <class Function> inline Function virtualMethod(const void* object, size_t offset) {
    return readField<Function>(readField<const void*>(object), offset);
}
