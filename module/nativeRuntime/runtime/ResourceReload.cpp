#include "runtime/GameMemory.h"
#include "version/GameVersion.h"
#include <android/log.h>
#include <dobby.h>
#include <jni.h>
#include "animation/ActionWheel.h"
#include "equipment/HandItems.h"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <limits>
#include <mutex>

bool selectActors(uintptr_t gameBase, unsigned mask);
bool installObservations(uintptr_t gameBase);
bool installChat(uintptr_t gameBase, JNIEnv* env, jclass cls);
void resetObservations();
void setMotorEnabled(bool enabled);
bool setRocket(uintptr_t base, bool enabled);
bool setWorldGrips(uintptr_t base, int right, int left);
void invalidateWorldGripLayouts();
void sampleWorldGripPlayer(const void* minecraft, bool rebinding);
void sampleRocket(const void* game, bool rebinding);

namespace {
using Update = void (*)(void*);
using Listener = void (*)(void*, void*);
using Manager = void* (*)(void*);
using Compose = void (*)(void*);
using Stage = bool (*)(void*);
using DrawActor = void (*)(void*, void*, void*, int);
constexpr char kLog[] = "YsmReload";
std::mutex hookLock;
std::atomic<Update> originalUpdate{};
uintptr_t updateBase{};
std::atomic<Listener> originalListener{};
std::atomic<DrawActor> originalDraw{};
std::atomic<bool> replacingActorResources{};
Manager resourceManager{};
Compose forceCompose{};
constexpr const char* kStageNames[] = {"queue-textures", "wait-textures",   "queue-particles",
                                       "wait-particles", "queue-animation", "wait-animation",
                                       "queue-actors",   "wait-actors"};
constexpr unsigned kStages = sizeof(kStageNames) / sizeof(kStageNames[0]);
Stage resumeStages[kStages]{};

enum class Status : int { Unavailable = -1, Unknown = 0, Queued = 1, Submitted = 2 };
struct Request {
    int ticket = 0;
    Status state = Status::Unknown;
    std::chrono::steady_clock::time_point deadline;
};
std::mutex requestLock;
Request latest;

struct Submission {
    void* game;
    void* manager;
    bool handled = false;
};
thread_local Submission* current{};

void notify(void* game, void* manager) {
    Listener next = originalListener.load(std::memory_order_acquire);
    if (!next) {
        std::lock_guard<std::mutex> lock(hookLock);
        next = originalListener.load(std::memory_order_acquire);
    }
    next(game, manager);
    if (current && current->game == game && current->manager == manager)
        current->handled = true;
}

std::atomic<int> pending{};

// 重载状态由游戏更新线程推进。一次重载的所有阶段完成后，才能开始处理下一次选模请求。
struct Rebind {
    void* game{};
    int ticket{};
    unsigned stage{};
    std::chrono::steady_clock::time_point deadline{};
};
Rebind rebind;

bool resourceQueuesBusy(void* game) {
    return readField<void*>(game, gameVersion.resourceQueueOne) ||
           readField<void*>(game, gameVersion.resourceQueueTwo) ||
           readField<void*>(game, gameVersion.resourceQueueThree);
}

void drawActor(void* dispatcher, void* context, void* actor, int flags) {
    // 游戏恢复画面通常会挡住资源切换时的世界绘制，局内选模则会继续绘制附近坐骑。替换实体资源期间跳过提交，避免旧网格引用已释放的材质。
    if (replacingActorResources.load(std::memory_order_acquire))
        return;
    DrawActor next = originalDraw.load(std::memory_order_acquire);
    if (!next) {
        std::lock_guard<std::mutex> guard(hookLock);
        next = originalDraw.load();
    }
    next(dispatcher, context, actor, flags);
}

void finish(int ticket, Status state) {
    std::lock_guard<std::mutex> lock(requestLock);
    if (latest.ticket == ticket)
        latest.state = state;
}

void advanceRebind(void* game) {
    if (rebind.game != game || std::chrono::steady_clock::now() >= rebind.deadline) {
        __android_log_print(ANDROID_LOG_WARN, kLog, "Resource rebind expired ticket=%d stage=%s",
                            rebind.ticket, kStageNames[rebind.stage]);
        invalidateWorldGripLayouts();
        finish(rebind.ticket, Status::Unavailable);
        replacingActorResources.store(false, std::memory_order_release);
        rebind = {};
        return;
    }
    if (!rebind.stage) {
        // 游戏已有的加载队列需要先排空，再按纹理、粒子、动画和实体的顺序推进。
        void* loads = readField<void*>(game, gameVersion.gameLoads);
        if (resourceQueuesBusy(game) || !loads || readField<void*>(loads, gameVersion.activeLoad) ||
            !readField<void*>(game, gameVersion.gameGraphics) ||
            !readField<void*>(game, gameVersion.gameActors))
            return;
    }
    if (!resumeStages[rebind.stage](game))
        return;
    __android_log_print(ANDROID_LOG_INFO, kLog, "Resource rebind ticket=%d finished=%s", rebind.ticket,
                        kStageNames[rebind.stage]);
    if (++rebind.stage == kStages) {
        // 引擎可以复用模型编号和姿势数组地址。资源代次更新后要重新建立手部骨骼索引。
        invalidateWorldGripLayouts();
        replacingActorResources.store(false, std::memory_order_release);
        finish(rebind.ticket, Status::Submitted);
        rebind = {};
    }
}

void sampleMenuEquipment(const void* game, bool rebinding) {
    bool handsVisible = ysmui::localHands.watching.load(std::memory_order_relaxed);
    bool wheelActive = hasWheelRequest();
    if (!handsVisible && !wheelActive)
        return;
    using Get = const void* (*)(const void*);
    using Test = bool (*)(const void*);
    const void* player = nullptr;
    if (!rebinding && reinterpret_cast<Test>(updateBase + gameVersion.hasPrimaryClient)(game))
        player = reinterpret_cast<Get>(updateBase + gameVersion.getLocalPlayer)(game);
    if (wheelActive)
        updateWheelWorld(player);
    if (!handsVisible)
        return;
    ysmui::HandItems hands{};
    if (player && readField<uintptr_t>(player, 0) == updateBase + gameVersion.localPlayerVtable &&
        readField<const void*>(player, gameVersion.playerInventory)) {
        // 这里读取与 HumanoidMobRenderer 相同的主手和副手槽，保证目录预览与世界装备一致。
        auto mainHand = readField<Get>(readField<const void*>(player, 0), gameVersion.mainHandSlot);
        const void* slots[] = {mainHand(player),
                               reinterpret_cast<Get>(updateBase + gameVersion.getOffhandStack)(player)};
        for (int i = 0; i < 2; ++i) {
            if (!slots[i] || !reinterpret_cast<Test>(updateBase + gameVersion.isValidStack)(slots[i]))
                continue;
            const void* key = reinterpret_cast<Get>(updateBase + gameVersion.getStackName)(slots[i]);
            if (key) {
                hands[i].name =
                    reinterpret_cast<uint64_t (*)(const void*)>(updateBase + gameVersion.getNameHash)(key);
                // 原版 ItemStack 的 NBT 读写使用 16 位 Damage 字段。
                hands[i].aux = readField<uint16_t>(slots[i], gameVersion.itemDamage);
                // 用游戏的只读列表查询检查 ench 标签，避免为了预览而修改物品。
                const void* tag = readField<const void*>(slots[i], gameVersion.itemTag);
                using GetList = const void* (*)(const void*, const char*, size_t);
                const auto list =
                    tag ? reinterpret_cast<GetList>(updateBase + gameVersion.findListTag)(tag, "ench", 4)
                        : nullptr;
                hands[i].glint = list && reinterpret_cast<size_t (*)(const void*)>(
                                             updateBase + gameVersion.getTagCount)(list) > 0;
            }
        }
    }
    static ysmui::HandItems previous{};
    if (previous != hands) {
        previous = hands;
        __android_log_print(ANDROID_LOG_DEBUG, "YsmMenuHands", "main=%llx/%u/%d off=%llx/%u/%d",
                            static_cast<unsigned long long>(hands[0].name), unsigned(hands[0].aux),
                            int(hands[0].glint), static_cast<unsigned long long>(hands[1].name),
                            unsigned(hands[1].aux), int(hands[1].glint));
    }
    ysmui::localHands.record(hands);
}

void update(void* game) {
    Update next = originalUpdate.load(std::memory_order_acquire);
    if (!next) {
        std::lock_guard<std::mutex> lock(hookLock);
        next = originalUpdate.load(std::memory_order_acquire);
    }
    next(game);
    bool rebinding = rebind.ticket || pending.load(std::memory_order_acquire);
    sampleMenuEquipment(game, rebinding);
    sampleRocket(game, rebinding);
    sampleWorldGripPlayer(game, rebinding);
    if (rebind.ticket) {
        advanceRebind(game);
        return;
    }
    const int ticket = pending.load(std::memory_order_acquire);
    if (!ticket || current)
        return;
    {
        std::lock_guard<std::mutex> lock(requestLock);
        if (latest.ticket != ticket || latest.state != Status::Queued)
            return;
        if (std::chrono::steady_clock::now() >= latest.deadline) {
            latest.state = Status::Unavailable;
            pending.store(0, std::memory_order_release);
            return;
        }
    }
    // 三个资源进度队列与游戏加载判定一致。普通加载或场景恢复期间推迟重新组合。
    if (resourceQueuesBusy(game))
        return;
    void* manager = resourceManager(game);
    // 游戏组合函数需要已经初始化的资源包栈及其实例列表。
    if (!manager || !readField<void*>(manager, gameVersion.managerFullStack) ||
        !readField<void*>(manager, gameVersion.managerPackInstances))
        return;
    // 调用宿主之前先认领请求。轮询可能让尚未开始的请求过期，新的点击也可能排入下一次重载。
    int expected = ticket;
    if (!pending.compare_exchange_strong(expected, 0, std::memory_order_acq_rel))
        return;
    Submission submission{game, manager};
    replacingActorResources.store(true, std::memory_order_release);
    current = &submission;
    forceCompose(manager);
    current = nullptr;
    if (submission.handled)
        rebind = {game, ticket, 0, std::chrono::steady_clock::now() + std::chrono::seconds(45)};
    else {
        replacingActorResources.store(false, std::memory_order_release);
        finish(ticket, Status::Unavailable);
    }
    __android_log_print(ANDROID_LOG_INFO, kLog, "Pack stack recomposed, ticket=%d gameListener=%d", ticket,
                        int(submission.handled));
}

bool install() {
    std::lock_guard<std::mutex> lock(hookLock);
    if (originalUpdate.load(std::memory_order_acquire))
        return true;
    uintptr_t base = gameImageBase();
    if (!base)
        return false;
    updateBase = base;
    resourceManager = reinterpret_cast<Manager>(base + gameVersion.getResourceManager);
    forceCompose = reinterpret_cast<Compose>(base + gameVersion.composePackStack);
    const uintptr_t stageEntries[] = {gameVersion.queueTextures,   gameVersion.waitTextures,
                                      gameVersion.queueParticles,  gameVersion.waitParticles,
                                      gameVersion.queueAnimations, gameVersion.waitAnimations,
                                      gameVersion.queueActors,     gameVersion.waitActors};
    for (unsigned i = 0; i < kStages; ++i)
        resumeStages[i] = reinterpret_cast<Stage>(base + stageEntries[i]);
    if (!originalDraw.load(std::memory_order_acquire)) {
        dobby_dummy_func_t stub{};
        if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.drawActor),
                      reinterpret_cast<dobby_dummy_func_t>(drawActor), &stub) ||
            !stub)
            return false;
        originalDraw.store(reinterpret_cast<DrawActor>(stub), std::memory_order_release);
    }
    if (!originalListener.load(std::memory_order_acquire)) {
        dobby_dummy_func_t stub{};
        if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.notifyResourceListener),
                      reinterpret_cast<dobby_dummy_func_t>(notify), &stub) ||
            !stub)
            return false;
        originalListener.store(reinterpret_cast<Listener>(stub), std::memory_order_release);
    }
    dobby_dummy_func_t stub{};
    if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.updateGame),
                  reinterpret_cast<dobby_dummy_func_t>(update), &stub) ||
        !stub)
        return false;
    originalUpdate.store(reinterpret_cast<Update>(stub), std::memory_order_release);
    return true;
}
} // namespace

extern "C" JNIEXPORT jint JNICALL Java_org_ysm_bedrock_ResourceReload_request(JNIEnv*, jclass) {
    if (!install())
        return 0;
    std::lock_guard<std::mutex> lock(requestLock);
    latest.ticket = latest.ticket == std::numeric_limits<int>::max() ? 1 : latest.ticket + 1;
    latest.state = Status::Queued;
    latest.deadline = std::chrono::steady_clock::now() + std::chrono::seconds(15);
    pending.store(latest.ticket, std::memory_order_release);
    return latest.ticket;
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_ResourceReload_bindActors(JNIEnv*, jclass, jint mask) {
    uintptr_t base = mask ? gameImageBase() : 0;
    bool ready = selectActors(base, static_cast<unsigned>(mask));
    bool wanted = ready && (mask & 8);
    bool tracking = wanted && install();
    if (!setRocket(base, tracking) || (wanted && !tracking))
        __android_log_print(ANDROID_LOG_WARN, kLog, "Firework source tracking unavailable");
    return ready;
}

extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_ResourceReload_clearObservations(JNIEnv*, jclass) {
    uintptr_t base = gameImageBase();
    installObservations(base);
    resetObservations();
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_ResourceReload_bindGrips(JNIEnv*, jclass, jint right,
                                                                               jint left) {
    // 使用原版角色时，模型目录仍需要采样当前双手装备。
    if (!install())
        return false;
    uintptr_t base = right || left ? gameImageBase() : 0;
    return setWorldGrips(base, right, left);
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_ResourceReload_motorEnabled(JNIEnv*, jclass,
                                                                                  jboolean enabled) {
    uintptr_t base = enabled ? gameImageBase() : 0;
    bool ready = enabled && installObservations(base);
    setMotorEnabled(ready);
    return ready;
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_ResourceReload_attachChat(JNIEnv* env, jclass cls) {
    uintptr_t base = gameImageBase();
    return installChat(base, env, cls);
}

extern "C" JNIEXPORT jint JNICALL Java_org_ysm_bedrock_ResourceReload_status(JNIEnv*, jclass, jint ticket) {
    std::lock_guard<std::mutex> lock(requestLock);
    if (ticket <= 0 || ticket != latest.ticket)
        return static_cast<int>(Status::Unknown);
    if (latest.state == Status::Queued && std::chrono::steady_clock::now() >= latest.deadline &&
        pending.load(std::memory_order_acquire) == ticket) {
        latest.state = Status::Unavailable;
        pending.store(0, std::memory_order_release);
    }
    return static_cast<int>(latest.state);
}
