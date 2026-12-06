#include "ActionWheel.h"
#include "actors/LocalPlayer.h"
#include "runtime/NameHash.h"
#include <android/log.h>
#include <jni.h>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <mutex>

namespace {
// 菜单在 Android UI 线程提交请求。每次 MoLang 求值只读取一个请求快照，旧动作结束时不能清除后来点选的动作。
std::atomic<uint64_t> wheelCommand{}, wheelChoice{}, wheelObserved{};
std::mutex wheelLock;
uint32_t wheelSequence{};
uint64_t wheelAccepted{}, wheelStarted{};
using WheelClock = std::chrono::steady_clock;
WheelClock::time_point wheelRequestTime{}, wheelExpiry{}, wheelLastAdvance{};
std::chrono::duration<double> wheelDuration{};
enum class WheelView { Unknown, World, Hud };
WheelView wheelView = WheelView::Unknown;
const void* wheelWorldPlayer{};
const void* wheelActor{};
const void* wheelLevel{};
thread_local uint64_t wheelSample{};
constexpr uint64_t wheelIdMask = 0xffffff;
constexpr uint64_t wheelLocked = uint64_t{1} << 24;

void requestWheel(int id, bool locked, double length) {
    std::lock_guard<std::mutex> guard(wheelLock);
    const auto previous = wheelCommand.load();
    if (previous)
        __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "%s id=%u", id ? "replaced" : "stopped",
                            unsigned(previous & wheelIdMask));
    if (id > 0 && uint64_t(id) <= wheelIdMask) {
        auto command = (uint64_t(++wheelSequence) << 32) | uint64_t(id) | (locked ? wheelLocked : 0);
        wheelDuration = std::chrono::duration<double>((std::isfinite(length) && length > 0) ? length : 1.);
        wheelRequestTime = WheelClock::now();
        wheelExpiry = wheelRequestTime + std::chrono::duration_cast<WheelClock::duration>(wheelDuration);
        wheelLastAdvance = wheelRequestTime;
        wheelWorldPlayer = nullptr;
        wheelView = WheelView::Unknown;
        char choice[40];
        std::snprintf(choice, sizeof(choice), "ysm:wheel_%d", id);
        wheelChoice.store(nameHash(choice), std::memory_order_release);
        wheelCommand.store(command, std::memory_order_release);
        __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "requested id=%d locked=%d", id, locked);
    } else
        wheelCommand.store(0, std::memory_order_release);
}

} // namespace

int wheelValue(uint64_t key, const void* actor) {
    if (key == nameHash("ysm:wheel_sample")) {
        wheelSample = wheelCommand.load(std::memory_order_acquire);
        if (wheelSample && wheelObserved.load(std::memory_order_relaxed) != wheelSample &&
            wheelObserved.exchange(wheelSample) != wheelSample)
            __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "sampled id=%u",
                                unsigned(wheelSample & wheelIdMask));
        return wheelSample && localPlayer(actor);
    }
    if (!wheelSample)
        return -1;
    const auto id = unsigned(wheelSample & wheelIdMask);
    if (key == wheelChoice.load(std::memory_order_acquire))
        return true;
    if (key == nameHash("ysm:wheel_locked"))
        return (wheelSample & wheelLocked) != 0;
    if (key != nameHash("ysm:wheel_world") && key != nameHash("ysm:wheel_hud") &&
        key != nameHash("ysm:wheel_new") && key != nameHash("ysm:wheel_visible") &&
        key != nameHash("ysm:wheel_started") && key != nameHash("ysm:wheel_completed") &&
        key != nameHash("ysm:wheel_interrupted"))
        return -1;
    std::lock_guard<std::mutex> guard(wheelLock);
    if (wheelSample != wheelCommand.load(std::memory_order_relaxed))
        return false;
    if (key == nameHash("ysm:wheel_world") || key == nameHash("ysm:wheel_hud")) {
        auto view = key == nameHash("ysm:wheel_world") ? WheelView::World : WheelView::Hud;
        const auto now = WheelClock::now();
        // 优先由世界角色推进时间；第一人称只有 HUD 小人可见时允许由其接手。一个片段始终使用同一来源。
        if (wheelView == WheelView::Unknown &&
            (view == WheelView::World || now - wheelRequestTime >= std::chrono::milliseconds(80)))
            wheelView = view;
        if (wheelView != view)
            return false;
        wheelLastAdvance = now;
        return true;
    }
    if (key == nameHash("ysm:wheel_new")) {
        const void* level = readField<const void*>(actor, gameVersion.actorLevel);
        if (wheelAccepted == wheelSample) {
            if (wheelActor != actor || wheelLevel != level) {
                wheelCommand.store(0, std::memory_order_release);
                __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "left world id=%u", id);
            }
            return false;
        }
        wheelActor = actor;
        wheelLevel = level;
        wheelAccepted = wheelSample;
        __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "accepted id=%u", id);
        return true;
    }
    if (key == nameHash("ysm:wheel_visible"))
        return wheelStarted == wheelSample;
    if (key == nameHash("ysm:wheel_started")) {
        if (wheelStarted != wheelSample) {
            __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "started id=%u view=%s", id,
                                wheelView == WheelView::Hud ? "hud" : "world");
            wheelExpiry = WheelClock::now() + std::chrono::duration_cast<WheelClock::duration>(wheelDuration);
        }
        wheelStarted = wheelSample;
        return true;
    }
    if (key == nameHash("ysm:wheel_completed") || key == nameHash("ysm:wheel_interrupted")) {
        wheelCommand.store(0, std::memory_order_release);
        __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "%s id=%u",
                            key == nameHash("ysm:wheel_completed") ? "completed" : "interrupted", id);
        return true;
    }
    return false;
}

bool hasWheelRequest() { return wheelCommand.load(std::memory_order_acquire) != 0; }

void updateWheelWorld(const void* player) {
    std::lock_guard<std::mutex> guard(wheelLock);
    auto command = wheelCommand.load(std::memory_order_relaxed);
    if (!command)
        return;
    const auto now = WheelClock::now();
    const bool left = !player || (wheelWorldPlayer && wheelWorldPlayer != player);
    wheelWorldPlayer = player;
    // 切换场景或模型离开画面后可能不再执行玩家动画，因此还要从更新线程回收超时请求。
    bool expired = now >= wheelExpiry &&
                   (wheelStarted != command || now - wheelLastAdvance >= std::chrono::milliseconds(250));
    if (left || expired) {
        wheelCommand.store(0, std::memory_order_release);
        __android_log_print(ANDROID_LOG_INFO, "YsmWheel", "%s id=%u",
                            left ? "left world" : "expired without active view",
                            unsigned(command & wheelIdMask));
    }
}

extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_ModelActions_request(JNIEnv*, jclass, jint id,
                                                                          jboolean locked, jfloat length) {
    requestWheel(id, locked, length);
}
