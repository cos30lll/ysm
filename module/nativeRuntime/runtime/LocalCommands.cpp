#include "version/GameVersion.h"
#include <dobby.h>
#include <jni.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>

namespace {
using Execute = int (*)(void*, const void*);
std::atomic<Execute> original{};
std::mutex lock;
JavaVM* machine{};
jclass bridge{};
jmethodID received{};

int execute(void* model, const void* command) {
    auto next = original.load(std::memory_order_acquire);
    if (!next) {
        std::lock_guard<std::mutex> guard(lock);
        next = original.load();
    }
    const char* data = static_cast<const char*>(command);
    if (!data)
        return next(model, command);
    // 聊天控制器传来宿主 libc++ 字符串，短串直接存在对象内，长串使用外部缓冲区。
    auto tag = static_cast<uint8_t>(data[0]);
    size_t length = tag >> 1;
    const char* chars = data + 1;
    if (tag & 1) {
        std::memcpy(&length, data + 8, sizeof(length));
        std::memcpy(&chars, data + 16, sizeof(chars));
    }
    constexpr char prefix[] = "/ysmclient";
    constexpr size_t n = sizeof(prefix) - 1;
    if (!chars || length < n || length > 32767 || std::memcmp(chars, prefix, n) ||
        (length > n && chars[n] != ' '))
        return next(model, command);
    JNIEnv* env{};
    bool attach = machine->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED;
    if (attach && machine->AttachCurrentThread(&env, nullptr) != JNI_OK)
        return next(model, command);
    bool handled = false;
    if (env) {
        auto bytes = env->NewByteArray(static_cast<jsize>(length));
        if (bytes) {
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(length),
                                    reinterpret_cast<const jbyte*>(chars));
            if (!env->ExceptionCheck())
                handled = env->CallStaticBooleanMethod(bridge, received, bytes);
            env->DeleteLocalRef(bytes);
        }
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            handled = false;
        }
    }
    if (attach)
        machine->DetachCurrentThread();
    return handled ? 0 : next(model, command);
}
} // namespace

bool installChat(uintptr_t base, JNIEnv* env, jclass cls) {
    std::lock_guard<std::mutex> guard(lock);
    if (original.load())
        return true;
    if (!base || env->GetJavaVM(&machine) != JNI_OK)
        return false;
    received = env->GetStaticMethodID(cls, "localCommand", "([B)Z");
    if (!received)
        return false;
    bridge = static_cast<jclass>(env->NewGlobalRef(cls));
    if (!bridge)
        return false;
    // 聊天发送流程会把斜杠命令交给屏幕模型。YSM 只消费自己处理过的命令，后续清理由宿主完成。
    dobby_dummy_func_t stub{};
    if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.executeLocalCommand),
                  reinterpret_cast<dobby_dummy_func_t>(execute), &stub) ||
        !stub) {
        env->DeleteGlobalRef(bridge);
        bridge = nullptr;
        return false;
    }
    original.store(reinterpret_cast<Execute>(stub), std::memory_order_release);
    return true;
}
