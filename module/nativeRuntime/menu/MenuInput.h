#pragma once

#include <cstdint>

using MenuTouch = bool (*)(int action, float x, float y);
using MenuKey = bool (*)(int action, int code, int meta, int device, int repeat);

bool installMenuInput(uintptr_t base, MenuTouch touch, MenuKey key);
