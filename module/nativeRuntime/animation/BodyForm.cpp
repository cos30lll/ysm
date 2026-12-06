#include <jni.h>
#include <array>
#include <atomic>
#include <cstdint>
#include <mutex>

namespace {
std::mutex formLock;
std::atomic<uint64_t> possible{};
std::array<uint64_t, 7> keys{};
const void* lastPlayer{};
const void* lastLevel{};
int selected{}, event{}, shape{};
JavaVM* machine{};
jclass listener{};
jmethodID saveEvent{};

uint64_t bit(uint64_t hash) { return uint64_t{1} << (hash & 63); }
} // namespace

extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_ActorFormState_bind(JNIEnv* env, jclass type,
                                                                        jlongArray routes, jint generation,
                                                                        jint saved) {
    std::lock_guard<std::mutex> guard(formLock);
    if (!listener) {
        env->GetJavaVM(&machine);
        saveEvent = env->GetStaticMethodID(type, "save", "(III)V");
        if (!saveEvent)
            return;
        listener = static_cast<jclass>(env->NewGlobalRef(type));
        if (!listener)
            return;
    }
    keys.fill(0);
    uint64_t mask = 0;
    if (env->GetArrayLength(routes) == static_cast<jsize>(keys.size())) {
        std::array<jlong, 7> input{};
        env->GetLongArrayRegion(routes, 0, input.size(), input.data());
        for (size_t i = 0; i < input.size(); i++) {
            keys[i] = static_cast<uint64_t>(input[i]);
            mask |= bit(keys[i]);
        }
    }
    selected = generation;
    shape = saved & 3;
    event = 0;
    lastPlayer = nullptr;
    lastLevel = nullptr;
    possible.store(mask, std::memory_order_release);
}

int bodyFormKey(uint64_t hash) {
    if (!(possible.load(std::memory_order_acquire) & bit(hash)))
        return -1;
    std::lock_guard<std::mutex> guard(formLock);
    for (size_t i = 0; i < keys.size(); i++)
        if (keys[i] == hash)
            return static_cast<int>(i);
    return -1;
}

bool bodyFormValue(uint64_t hash, int operation, const void* player, const void* level) {
    if (!player || !level)
        return false;
    int scope, tick, value;
    {
        std::lock_guard<std::mutex> guard(formLock);
        // 查找发射者期间可能已经换包，提交形态前核对事件属于哪个资源代次。
        if (hash != keys[operation])
            return false;
        if (operation == 6)
            return lastPlayer == player && lastLevel == level && (shape & 1);
        lastPlayer = player;
        lastLevel = level;
        if (operation < 2)
            return shape & (1 << operation);
        int flag = operation < 4 ? 1 : 2;
        int next = (operation & 1) ? shape | flag : shape & ~flag;
        if (next == shape)
            return true;
        shape = next;
        value = shape;
        scope = selected;
        tick = ++event;
    }
    JNIEnv* env = nullptr;
    bool attached = false;
    if (machine->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED) {
        if (machine->AttachCurrentThread(&env, nullptr) != JNI_OK)
            return true;
        attached = true;
    }
    if (env) {
        env->CallStaticVoidMethod(listener, saveEvent, scope, tick, value);
        if (env->ExceptionCheck())
            env->ExceptionClear();
    }
    if (attached)
        machine->DetachCurrentThread();
    return true;
}
