#include "runtime/GameMemory.h"
#include "version/GameVersion.h"
#include "FireworkWorld.h"
#include <android/log.h>
#include <dobby.h>
#include <atomic>
#include <cstring>

namespace {
using namespace firework;
using Add = void* (*)(void*, void*, void*);
using Get = const void* (*)(const void*);
using Test = bool (*)(const void*);
std::atomic<Add> ground{}, crossbow{};
std::atomic<bool> enabled{};
std::mutex installLock;
Launches launches;
uintptr_t base{};

template <class F> F game(uintptr_t address) { return reinterpret_cast<F>(base + address); }
Id assignedId(const void* actor) {
    // 获取 UID 可能触发分配，仅在已有 UID 时读取，避免预览改变实体状态。
    if (!actor || !game<Test>(gameVersion.hasAssignedId)(actor))
        return -1;
    return *game<const Id* (*)(const void*)>(gameVersion.getAssignedId)(actor);
}

template <bool Fired> __attribute__((noinline)) void* added(void* level, void* region, void* strong) {
    auto& installed = Fired ? crossbow : ground;
    auto next = installed.load(std::memory_order_acquire);
    if (!next) {
        std::lock_guard<std::mutex> guard(installLock);
        next = installed.load();
    }
    const auto caller = reinterpret_cast<uintptr_t>(__builtin_return_address(0));
    if (!enabled.load(std::memory_order_acquire) ||
        caller != base + (Fired ? gameVersion.crossbowFireworkReturn : gameVersion.groundFireworkReturn))
        return next(level, region, strong);

    // 工厂、物品和世界注册在服务端线程同步执行。世界接管句柄前，记录工厂传入的生成来源。
    alignas(8) unsigned char weak[24]{};
    game<void (*)(void*, const void*)>(gameVersion.makeWeakActor)(weak, strong);
    const void* rocket = game<const void* (*)(const void*, bool)>(gameVersion.getWeakActor)(weak, false);
    uint64_t ticket = 0;
    const void* sourceDimension = nullptr;
    if (rocket && readField<uintptr_t>(rocket) == base + gameVersion.rocketVtable &&
        readField<const void*>(rocket, gameVersion.rocketSelf) == rocket &&
        readField<uint64_t>(rocket, gameVersion.rocketContextId) ==
            readField<uint64_t>(rocket, gameVersion.rocketSourceId)) {
        const void* source = readField<const void*>(rocket, gameVersion.rocketSource);
        if (source && readField<uintptr_t>(source) == base + gameVersion.serverPlayerVtable &&
            readField<const void*>(source, gameVersion.actorLevel) == level) {
            sourceDimension = readField<const void*>(source, gameVersion.actorDimension);
            ticket = launches.capture(level, assignedId(source));
        }
    }
    void* registered = next(level, region, strong);
    if (ticket && registered && registered == rocket && sourceDimension &&
        readField<const void*>(registered, gameVersion.actorDimension) == sourceDimension) {
        Id id = assignedId(registered);
        launches.registered(ticket, id, Clock::now());
        static std::atomic<bool> seen{};
        if (id != -1 && !seen.exchange(true))
            __android_log_print(ANDROID_LOG_INFO, "YsmRocket", "Registered first local %s firework",
                                Fired ? "crossbow" : "ground");
    }
    return registered;
}
bool hook(std::atomic<Add>& original, uintptr_t address, Add replacement) {
    if (original.load(std::memory_order_acquire))
        return true;
    dobby_dummy_func_t stub{};
    if (DobbyHook(game<void*>(address), reinterpret_cast<dobby_dummy_func_t>(replacement), &stub) || !stub)
        return false;
    original.store(reinterpret_cast<Add>(stub), std::memory_order_release);
    return true;
}
} // namespace

bool setRocket(uintptr_t address, bool on) {
    std::lock_guard<std::mutex> guard(installLock);
    enabled.store(false, std::memory_order_release);
    launches.reset();
    if (!on)
        return true;
    if (!address || (base && base != address))
        return false;
    if (!base)
        base = address;
    if (!hook(ground, gameVersion.addGlobalActor, added<false>) ||
        !hook(crossbow, gameVersion.addAutonomousActor, added<true>))
        return false;
    enabled.store(true, std::memory_order_release);
    return true;
}

void sampleRocket(const void* minecraft, bool rebinding) {
    if (!enabled.load(std::memory_order_acquire))
        return;
    World state;
    if (!rebinding) {
        // 沿用内置服务器的持有关系获取当前服务端世界，随后与客户端玩家世界配对。
        const void* instance = readField<const void*>(minecraft, gameVersion.serverInstance);
        const void* runtime =
            instance ? readField<const void*>(instance, gameVersion.serverRuntime) : nullptr;
        state.server = runtime ? game<Get>(gameVersion.getServerLevel)(runtime) : nullptr;
        if (state.server && game<Test>(gameVersion.hasPrimaryClient)(minecraft)) {
            const void* player = game<Get>(gameVersion.getLocalPlayer)(minecraft);
            if (player && readField<uintptr_t>(player) == base + gameVersion.localPlayerVtable) {
                state.client = readField<const void*>(player, gameVersion.actorLevel);
                state.dimension = readField<const void*>(player, gameVersion.actorDimension);
                state.player = assignedId(player);
            }
        }
    }
    launches.observe(state, Clock::now());
}

bool isLocalRocket(const void* actor) {
    if (!enabled.load(std::memory_order_acquire) || !actor ||
        readField<uintptr_t>(actor) != base + gameVersion.rocketVtable)
        return false;
    bool local = launches.local(readField<const void*>(actor, gameVersion.actorLevel),
                                readField<const void*>(actor, gameVersion.actorDimension), assignedId(actor),
                                Clock::now());
    static std::atomic<bool> seen{};
    if (local && !seen.load(std::memory_order_relaxed) && !seen.exchange(true))
        __android_log_print(ANDROID_LOG_INFO, "YsmRocket",
                            "Rendered registered local firework on the client");
    return local;
}
