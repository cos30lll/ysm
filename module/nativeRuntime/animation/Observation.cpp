#include "version/GameVersion.h"
#include <dobby.h>
#include <jni.h>
#include <android/log.h>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <mutex>

// query.debug_output 会返回首个 MoLang 参数的带类型结果。仅当本地玩家脚本先写入标记时，才将后续数值记到观察窗口；原始结果继续交还游戏。
namespace {
using Query = const void* (*)(void*, void*, const void*);
using Clock = std::chrono::steady_clock;
std::atomic<Query> normal{};
std::mutex installLock, samplesLock;
std::atomic<unsigned> generation{};
struct Pair {
    unsigned generation{};
    int slot{-1};
    bool armed{};
};
thread_local Pair pending;
thread_local bool motorPending{};
std::atomic<bool> motorEnabled{};
struct Motor {
    uint32_t pulse{};
    float pitch{};
    Clock::time_point seen{};
} motor;
struct Sample {
    float value{};
    Clock::time_point time{};
};
std::array<Sample, 256> samples{};

const void* observe(void* query, void* context, const void* arguments) {
    auto original = normal.load(std::memory_order_acquire);
    if (!original) {
        std::lock_guard<std::mutex> guard(installLock);
        original = normal.load(std::memory_order_acquire);
    }
    const void* result = original(query, context, arguments);
    if (!pending.armed && !motorPending)
        return result;
    float value{};
    uint32_t type{};
    if (result) {
        std::memcpy(&type, result, sizeof(type));
        std::memcpy(&value, static_cast<const char*>(result) + gameVersion.molangScalar, sizeof(value));
    }
    if (motorPending) {
        motorPending = false;
        if (result && !type && std::isfinite(value) && motorEnabled.load()) {
            std::lock_guard<std::mutex> guard(samplesLock);
            motor.seen = Clock::now();
            if (value > 0) {
                ++motor.pulse;
                motor.pitch = value;
            }
        }
        return result;
    }
    if (!result || type || !std::isfinite(value) || generation.load() != pending.generation) {
        pending.armed = false;
    } else if (pending.slot < 0) {
        if (value >= 0 && value < samples.size() && value == std::floor(value))
            pending.slot = static_cast<int>(value);
        else
            pending.armed = false;
    } else {
        std::lock_guard<std::mutex> guard(samplesLock);
        if (generation.load() == pending.generation) {
            if (samples[pending.slot].time == Clock::time_point{})
                __android_log_print(ANDROID_LOG_INFO, "YsmObservation", "Received world scalar slot=%d",
                                    pending.slot);
            samples[pending.slot] = {value == -3.4028e38f ? std::numeric_limits<float>::quiet_NaN() : value,
                                     Clock::now()};
        }
        pending.armed = false;
    }
    return result;
}
} // namespace

bool markObservation() {
    if (!normal.load(std::memory_order_acquire))
        return false;
    static std::atomic<bool> seen{};
    if (!seen.load(std::memory_order_relaxed) && !seen.exchange(true))
        __android_log_write(ANDROID_LOG_INFO, "YsmObservation", "Local player entered observation script");
    pending = {generation.load(), -1, true};
    return true;
}

bool markMotor() {
    motorPending = motorEnabled.load(std::memory_order_relaxed) && normal.load(std::memory_order_acquire);
    return motorPending;
}

void setMotorEnabled(bool enabled) {
    std::lock_guard<std::mutex> guard(samplesLock);
    motor = {};
    motorEnabled.store(enabled);
}

extern "C" JNIEXPORT jlong JNICALL Java_org_ysm_bedrock_ResourceReload_motorStatus(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> guard(samplesLock);
    uint32_t pitch = 0;
    if (Clock::now() - motor.seen < std::chrono::milliseconds(400))
        std::memcpy(&pitch, &motor.pitch, sizeof(pitch));
    return static_cast<jlong>(uint64_t(motor.pulse) << 32 | pitch);
}

bool installObservations(uintptr_t base) {
    std::lock_guard<std::mutex> lock(installLock);
    if (normal.load(std::memory_order_acquire))
        return true;
    if (!base)
        return false;
    dobby_dummy_func_t stub{};
    if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.queryDebugOutput),
                  reinterpret_cast<dobby_dummy_func_t>(observe), &stub) ||
        !stub)
        return false;
    normal.store(reinterpret_cast<Query>(stub), std::memory_order_release);
    return true;
}

void resetObservations() {
    std::lock_guard<std::mutex> guard(samplesLock);
    generation.fetch_add(1);
    samples.fill({});
}

extern "C" JNIEXPORT jfloatArray JNICALL Java_org_ysm_bedrock_ResourceReload_readObservations(JNIEnv* env,
                                                                                         jclass) {
    std::array<float, 256> output;
    {
        std::lock_guard<std::mutex> guard(samplesLock);
        auto cutoff = Clock::now() - std::chrono::seconds(2);
        for (size_t i = 0; i < output.size(); i++)
            output[i] = samples[i].time > cutoff ? samples[i].value : std::numeric_limits<float>::quiet_NaN();
    }
    auto result = env->NewFloatArray(static_cast<jsize>(output.size()));
    if (result)
        env->SetFloatArrayRegion(result, 0, static_cast<jsize>(output.size()), output.data());
    return result;
}
