#include "version/GameVersion.h"
#include "MenuInput.h"
#include <android/input.h>
#include <android/keycodes.h>
#include <android/log.h>
#include <android_native_app_glue.h>
#include <atomic>
#include <cstddef>
#include <cstring>
#include <unordered_set>

namespace {
using GameInput = int32_t (*)(android_app*, AInputEvent*);
static_assert(offsetof(android_app, onInputEvent) == 0x10);
std::atomic<GameInput> gameInput{nullptr};
std::atomic<MenuTouch> menuTouch{nullptr};
std::atomic<MenuKey> menuKey{nullptr};

// NativeActivity 在首个按下时决定是否接管整个手势。由同一条输入路径处理后续多指事件，直到最后一个手指抬起。
thread_local bool capturedGesture = false;
thread_local int32_t pointerId = -1;
thread_local std::unordered_set<uint64_t> capturedKeys;

bool handleTouch(AInputEvent* event) {
    if (!(AInputEvent_getSource(event) & AINPUT_SOURCE_CLASS_POINTER))
        return false;
    auto touch = menuTouch.load(std::memory_order_acquire);
    int action = AMotionEvent_getAction(event);
    int kind = action & AMOTION_EVENT_ACTION_MASK;
    size_t count = AMotionEvent_getPointerCount(event);
    if (kind == AMOTION_EVENT_ACTION_DOWN) {
        capturedGesture = count && touch(kind, AMotionEvent_getX(event, 0), AMotionEvent_getY(event, 0));
        pointerId = capturedGesture ? AMotionEvent_getPointerId(event, 0) : -1;
        return capturedGesture;
    }
    if (!capturedGesture)
        return false;
    if (kind == AMOTION_EVENT_ACTION_CANCEL) {
        if (pointerId >= 0)
            touch(kind, 0, 0);
        capturedGesture = false;
        pointerId = -1;
        return true;
    }
    size_t changed =
        (action & AMOTION_EVENT_ACTION_POINTER_INDEX_MASK) >> AMOTION_EVENT_ACTION_POINTER_INDEX_SHIFT;
    for (size_t i = 0; pointerId >= 0 && i < count; ++i) {
        if (AMotionEvent_getPointerId(event, i) != pointerId)
            continue;
        if (kind == AMOTION_EVENT_ACTION_MOVE) {
            touch(kind, AMotionEvent_getX(event, i), AMotionEvent_getY(event, i));
        } else if (kind == AMOTION_EVENT_ACTION_UP ||
                   (kind == AMOTION_EVENT_ACTION_POINTER_UP && changed == i)) {
            touch(AMOTION_EVENT_ACTION_UP, AMotionEvent_getX(event, i), AMotionEvent_getY(event, i));
            pointerId = -1;
        }
        break;
    }
    if (kind == AMOTION_EVENT_ACTION_UP) {
        capturedGesture = false;
        pointerId = -1;
    }
    return true;
}

bool handleKey(AInputEvent* event) {
    int code = AKeyEvent_getKeyCode(event);
    if (code == AKEYCODE_VOLUME_UP || code == AKEYCODE_VOLUME_DOWN || code == AKEYCODE_VOLUME_MUTE ||
        code == AKEYCODE_HOME || code == AKEYCODE_APP_SWITCH || code == AKEYCODE_POWER)
        return false;
    int action = AKeyEvent_getAction(event);
    int device = AInputEvent_getDeviceId(event);
    int repeat = AKeyEvent_getRepeatCount(event);
    uint64_t id = (uint64_t(uint32_t(device)) << 32) | uint32_t(code);
    bool owned = capturedKeys.count(id) > 0;
    if (action == AKEY_EVENT_ACTION_UP) {
        if (!owned)
            return false;
        capturedKeys.erase(id);
    } else if (action == AKEY_EVENT_ACTION_DOWN && repeat == 0) {
        capturedKeys.erase(id);
        owned = false;
    } else if (!owned)
        return false;
    bool handled =
        menuKey.load(std::memory_order_acquire)(action, code, AKeyEvent_getMetaState(event), device, repeat);
    if (action == AKEY_EVENT_ACTION_DOWN && handled)
        capturedKeys.insert(id);
    return handled || owned;
}

int32_t input(android_app* app, AInputEvent* event) {
    int type = AInputEvent_getType(event);
    if (type == AINPUT_EVENT_TYPE_MOTION && handleTouch(event))
        return 1;
    if (type == AINPUT_EVENT_TYPE_KEY && handleKey(event))
        return 1;
    return gameInput.load(std::memory_order_acquire)(app, event);
}
} // namespace

bool installMenuInput(uintptr_t base, MenuTouch touch, MenuKey key) {
    if (!base || !touch || !key)
        return false;
    // preConfigure 会保存两个原生消息循环共用的 android_app。替换输入前先核对指令及现有回调，避免覆盖不同宿主的处理函数。
    if (std::memcmp(reinterpret_cast<void*>(base + gameVersion.preConfigureApp),
                    gameVersion.preConfigureBytes.data(), gameVersion.preConfigureBytes.size()) != 0)
        return false;
    auto slot = reinterpret_cast<android_app**>(base + gameVersion.nativeAppSlot);
    android_app* app = __atomic_load_n(slot, __ATOMIC_ACQUIRE);
    if (!app)
        return false;
    auto expected = reinterpret_cast<GameInput>(base + gameVersion.gameInputHandler);
    auto current = __atomic_load_n(&app->onInputEvent, __ATOMIC_ACQUIRE);
    if (current == input)
        return true;
    if (current != expected)
        return false;
    gameInput.store(expected, std::memory_order_release);
    menuTouch.store(touch, std::memory_order_release);
    menuKey.store(key, std::memory_order_release);
    if (!__atomic_compare_exchange_n(&app->onInputEvent, &expected, input, false, __ATOMIC_RELEASE,
                                     __ATOMIC_RELAXED))
        return expected == input;
    __android_log_print(ANDROID_LOG_INFO, "YsmNativeUI", "Game NativeActivity menu input ready");
    return true;
}
