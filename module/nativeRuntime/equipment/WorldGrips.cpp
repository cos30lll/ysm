#include "runtime/GameMemory.h"
#include "version/GameVersion.h"
#include "GripDrawing.h"
#include <android/log.h>
#include <dobby.h>
#include <atomic>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace {
using namespace worldGrip;
using Addon = void (*)(void*, const void*, const int*, void*, void*);
using SubmitAddon = void (*)(void*, const void*, const int*, void*, uintptr_t, void*);
using AddonGeometry = void (*)(void*, void*);
using Humanoid = void (*)(void*, void*, void*, void*);
using DrawItem = void (*)(void*, void*, void*, const void*, int, int, int, int);
std::atomic<Addon> addon{};
std::atomic<SubmitAddon> submitAddon{};
std::atomic<AddonGeometry> addonGeometry{};
std::atomic<Humanoid> humanoid{};
std::atomic<DrawItem> item{};
bool capturedHand[2]{};
std::mutex installation;
uintptr_t base{};
constexpr uint64_t sockets[] = {nameHash("rightitem"), nameHash("leftitem")};
constexpr uint64_t world = nameHash("variable.ysm_world_grips");
struct Tag {
    int hand, rank;
};
using Names = std::unordered_map<uint64_t, Tag>;
std::shared_ptr<const Names> selected;
std::atomic<uint64_t> selectionVersion{1};
std::atomic<bool> enabled{};
std::atomic<const void*> livePlayer{};

template <class Fn> Fn game(uintptr_t offset) { return reinterpret_cast<Fn>(base + offset); }
struct Range {
    uintptr_t begin, end;
};
size_t count(Range bounds, size_t stride) {
    if (bounds.begin == 0 || bounds.end < bounds.begin || (bounds.end - bounds.begin) % stride != 0)
        return 0;
    return (bounds.end - bounds.begin) / stride;
}
Range modelBones(void* context, int model) {
    auto vector = game<const void* (*)(void*, int, bool)>(gameVersion.getModelBones)(context, model, true);
    return vector ? readField<Range>(vector) : Range{};
}

struct Bone {
    size_t index;
    uint64_t name;
    Tag tag;
};
struct Layout {
    uintptr_t start;
    size_t length;
    std::vector<Bone> relevant;
};
struct Layouts {
    uint64_t version{};
    std::shared_ptr<const Names> selection;
    std::unordered_map<int, Layout> models;
    const Names* names() {
        const auto published = selectionVersion.load(std::memory_order_acquire);
        if (version != published) {
            selection = std::atomic_load(&selected);
            models.clear();
            version = published;
        }
        return selection.get();
    }
    const Layout& get(int model, Range values, size_t n, const Names& names) {
        auto it = models.find(model);
        if (it != models.end() && it->second.start == values.begin && it->second.length == n)
            return it->second;
        Layout layout{values.begin, n, {}};
        for (size_t i = 0; i < n; i++) {
            auto bone = reinterpret_cast<void*>(values.begin + gameVersion.boneBytes * i);
            uint64_t name = readField<uint64_t>(bone, gameVersion.boneName);
            if (name == sockets[0] || name == sockets[1])
                layout.relevant.push_back({i, name, {int(name == sockets[1]), -1}});
            else {
                auto found = names.find(name);
                if (found != names.end())
                    layout.relevant.push_back({i, name, found->second});
            }
        }
        return models.insert_or_assign(model, std::move(layout)).first->second;
    }
};
thread_local Layouts layouts;

struct Saved {
    int model, hand;
    size_t index;
    Matrix before;
};
class ScopedPoses {
    void* context{};
    bool ui{};
    HandPoses hands[2];
    DrawList<Saved, 12> socketsToRestore;
    static int view(void* params) {
        auto vars = readField<void*>(params, gameVersion.renderVariables);
        if (!vars)
            return false;
        bool found = false;
        auto value = game<const void* (*)(void*, const uint64_t*, bool*)>(gameVersion.findMolangVariable)(
            vars, &world, &found);
        if (!found || readField<uint32_t>(value) != 0)
            return 0;
        float kind = readField<float>(value, gameVersion.molangScalar);
        return kind == 2.f ? 2 : kind == 1.f ? 1 : 0;
    }
    float* current(const Saved& target) {
        Range values = modelBones(context, target.model);
        if (target.index >= count(values, gameVersion.boneBytes))
            return nullptr;
        auto record = reinterpret_cast<unsigned char*>(values.begin + target.index * gameVersion.boneBytes);
        return readField<uint64_t>(record, gameVersion.boneName) == sockets[target.hand]
                   ? reinterpret_cast<float*>(record + gameVersion.bonePose)
                   : nullptr;
    }

  public:
    bool portrait() const { return ui; }
    const HandPoses& hand(int side) const { return hands[side]; }
    bool replaceForAttachable(int hand, const Matrix& from, const Matrix& to) {
        bool applied = false;
        for (size_t i = 0; i < socketsToRestore.size(); i++) {
            const Saved& socket = socketsToRestore[i];
            if (socket.hand != hand)
                continue;
            float* out = current(socket);
            if (out && !std::memcmp(out, from.data(), sizeof(Matrix))) {
                std::memcpy(out, to.data(), sizeof(Matrix));
                applied = true;
            }
        }
        return applied;
    }
    void apply(void* params, void* player, int mask, bool isAddon) {
        if (!params || !player || readField<uintptr_t>(player) != base + gameVersion.localPlayerVtable)
            return;
        int kind = view(params);
        if (!kind)
            return;
        ui = kind == 2;
        if (ui && player != livePlayer.load(std::memory_order_acquire))
            return;
        auto names = layouts.names();
        if (!names)
            return;
        context = readField<void*>(params, gameVersion.renderContext);
        if (!context)
            return;
        Range ids = readField<Range>(context, gameVersion.activeModels);
        size_t length = count(ids, sizeof(int));
        for (size_t i = 0; i < length; i++) {
            int id = readField<int>(reinterpret_cast<void*>(ids.begin + i * sizeof(int)));
            Range values = modelBones(context, id);
            size_t n = count(values, gameVersion.boneBytes);
            if (!n)
                continue;
            const Layout& layout = layouts.get(id, values, n, *names);
            for (const Bone& b : layout.relevant) {
                int hand = b.tag.hand;
                if (!(mask & (1 << hand)))
                    continue;
                auto record =
                    reinterpret_cast<unsigned char*>(values.begin + b.index * gameVersion.boneBytes);
                if (readField<uint64_t>(record, gameVersion.boneName) != b.name)
                    continue;
                Matrix pose = readField<Matrix>(record, gameVersion.bonePose);
                if (b.tag.rank < 0)
                    socketsToRestore.append({id, hand, b.index, pose});
                else
                    hands[hand].offer(b.tag.rank, pose);
            }
        }
        // 身体姿势求值后才替换已有的手持物骨骼，主握点仍由游戏正常提交一次。
        for (size_t i = 0; i < socketsToRestore.size(); i++) {
            const Saved& target = socketsToRestore[i];
            const Choice& choice = hands[target.hand];
            if (choice.rank < 0)
                continue;
            if (float* out = current(target)) {
                if (choice.pose != target.before)
                    std::memcpy(out, choice.pose.data(), sizeof(Matrix));
                if (visible(choice.pose)) {
                    static std::atomic<bool> seen[2][2][2]{};
                    auto& milestone = seen[ui][isAddon][choice.rank > 0];
                    if (!milestone.load() && !milestone.exchange(true))
                        __android_log_print(ANDROID_LOG_INFO, "YsmGrip", "Selected %s grip for %s in %s",
                                            choice.rank > 0 ? "alternate" : "primary",
                                            isAddon ? "hand attachment pass" : "humanoid equipment pass",
                                            ui ? "local player portrait" : "world");
                }
            }
        }
    }
    ~ScopedPoses() {
        for (size_t i = 0; i < socketsToRestore.size(); i++) {
            const Saved& target = socketsToRestore[i];
            const Choice& choice = hands[target.hand];
            if (choice.rank < 0 || target.before == choice.pose)
                continue;
            // 绘制期间游戏可能复用了姿势缓冲区。恢复前重新定位骨骼，并确认当前值仍是本次写入的值。
            float* out = current(target);
            if (out && !std::memcmp(out, choice.pose.data(), sizeof(Matrix)))
                std::memcpy(out, target.before.data(), sizeof(Matrix));
        }
    }
};

// 左右手各在第三人称矩阵相乘之前采样。附加握点在稍后的单物品提交阶段绘制，保留物品特有的旋转、缩放与使用姿势。
struct SocketFrame {
    void* top{};
    Matrix actor{}, primary{};
    float pixels{};
};
struct HandDraw {
    const ScopedPoses& poses;
    SocketFrame frames[2]{};
};
thread_local HandDraw* currentHands{};
struct ActiveHands {
    HandDraw* previous;
    explicit ActiveHands(HandDraw* current) : previous(currentHands) { currentHands = current; }
    ~ActiveHands() { currentHands = previous; }
};
struct AlternateSocket {
    ScopedPoses& poses;
    int side;
    const Matrix& primary;
    const Matrix& extra;
    bool applied;
    AlternateSocket(ScopedPoses& poses, int side, const Matrix& primary, const Matrix& extra)
        : poses(poses), side(side), primary(primary), extra(extra),
          applied(poses.replaceForAttachable(side, primary, extra)) {}
    ~AlternateSocket() {
        if (applied)
            poses.replaceForAttachable(side, extra, primary);
    }
};
// 同步绘制期间由游戏保持该矩阵栈顶，调用写访问器会标记矩阵需要刷新。
struct Top {
    void* owner;
    void* value;
};
struct ItemMatrix {
    Top top;
    Matrix saved;
    void set(const Matrix& value) {
        std::memcpy(game<void* (*)(Top*)>(gameVersion.getMutableMatrixTop)(&top), value.data(),
                    sizeof(Matrix));
    }
    ~ItemMatrix() { set(saved); }
};
void captureSocket(void* address, DobbyRegisterContext* registers) {
    if (!currentHands)
        return;
    int side = reinterpret_cast<uintptr_t>(address) == base + gameVersion.leftSocketMultiply;
    const auto& poses = currentHands->poses.hand(side);
    if (poses.additional.empty())
        return;
    auto& frame = currentHands->frames[side];
    frame = {};
    const auto& r = registers->general.regs;
    float pixels = side ? 1.f / 16 : readField<float>(reinterpret_cast<void*>(registers->sp)) / 16.f;
    const Matrix expected = itemSocket(poses.pose, pixels);
    const Matrix stock = readField<Matrix>(reinterpret_cast<void*>(r.x1));
    if (stock != expected)
        return;
    frame.top = reinterpret_cast<void*>(r.x0);
    frame.actor = readField<Matrix>(frame.top);
    frame.primary = multiply(frame.actor, stock);
    frame.pixels = pixels;
}

template <class Fn> Fn installed(std::atomic<Fn>& entry) {
    Fn next = entry.load(std::memory_order_acquire);
    if (!next) {
        std::lock_guard<std::mutex> lock(installation);
        next = entry.load();
    }
    return next;
}
struct PreparedSlot {
    void* model;
    const void* stack;
    void* params;
    void* player;
};
thread_local PreparedSlot prepared[2]{};
thread_local bool* submitted{};
struct ObserveAddon {
    bool* previous;
    bool drawn{};
    ObserveAddon() : previous(submitted) { submitted = &drawn; }
    ~ObserveAddon() { submitted = previous; }
};
void drawAddon(void* model, const void* stack, const int* slot, void* params, void* player) {
    auto next = installed(addon);
    ScopedPoses poses;
    if (enabled.load(std::memory_order_acquire) && slot && (*slot == 4 || *slot == 5) && stack && player &&
        readField<uintptr_t>(player) == base + gameVersion.localPlayerVtable &&
        game<bool (*)(const void*)>(gameVersion.isValidStack)(stack))
        poses.apply(params, player, 1 << (*slot - 4), true);
    if (slot && (*slot == 4 || *slot == 5)) {
        int side = *slot - 4;
        prepared[side] =
            poses.hand(side).additional.empty() ? PreparedSlot{} : PreparedSlot{model, stack, params, player};
    }
    next(model, stack, slot, params, player);
}
void submitAddonGeometry(void* geometry, void* params) {
    if (submitted &&
        reinterpret_cast<uintptr_t>(__builtin_return_address(0)) == base + gameVersion.addonSubmitReturn)
        *submitted = true;
    installed(addonGeometry)(geometry, params);
}
void drawPreparedAddon(void* model, const void* stack, const int* slot, void* params, uintptr_t reserved,
                       void* player) {
    auto next = installed(submitAddon);
    int side = slot ? *slot - 4 : -1;
    if (side < 0 || side > 1 || prepared[side].model != model || prepared[side].stack != stack ||
        prepared[side].params != params || prepared[side].player != player) {
        next(model, stack, slot, params, reserved, player);
        return;
    }
    prepared[side] = {};
    ObserveAddon check;
    next(model, stack, slot, params, reserved, player);
    if (!check.drawn)
        return; // 普通物品已由 drawItem 提交。
    ScopedPoses poses;
    poses.apply(params, player, 1 << side, true);
    const auto& chosen = poses.hand(side);
    if (chosen.additional.empty())
        return;
    auto prepare = installed(addon);
    // 准备阶段只更新附件内部的姿势。每次更换握点后先提交，再准备下一个握点。
    for (size_t i = 0; i < chosen.additional.size(); i++) {
        const auto& other = chosen.additional[i];
        AlternateSocket placement(poses, side, chosen.pose, other.pose);
        if (!placement.applied)
            continue;
        prepare(model, stack, slot, params, player);
        next(model, stack, slot, params, reserved, player);
    }
    prepare(model, stack, slot, params, player);
    static std::atomic<bool> seen[2]{};
    bool ui = poses.portrait();
    if (!seen[ui].load() && !seen[ui].exchange(true))
        __android_log_print(ANDROID_LOG_INFO, "YsmGrip",
                            "Submitted an additional visible stock attachable in %s",
                            ui ? "local player portrait" : "world");
}
void drawHumanoid(void* component, void* render, void* entity, void* params) {
    auto next = installed(humanoid);
    ScopedPoses poses;
    if (enabled.load(std::memory_order_acquire) && entity)
        poses.apply(params, game<void* (*)(const void*)>(gameVersion.getRenderActor)(entity), 3, false);
    if (poses.hand(0).additional.empty() && poses.hand(1).additional.empty()) {
        ActiveHands active(nullptr);
        next(component, render, entity, params);
    } else {
        HandDraw draw{poses};
        ActiveHands active(&draw);
        next(component, render, entity, params);
    }
}

void drawItem(void* renderer, void* render, void* player, const void* stack, int ench, int mode, int effects,
              int mainHand) {
    auto next = installed(item);
    auto caller = reinterpret_cast<uintptr_t>(__builtin_return_address(0));
    int side = mainHand ? 0 : 1;
    if (!currentHands ||
        caller != base + (side ? gameVersion.offhandDrawReturn : gameVersion.mainHandDrawReturn) ||
        !currentHands->frames[side].top) {
        next(renderer, render, player, stack, ench, mode, effects, mainHand);
        return;
    }
    const auto& frame = currentHands->frames[side];
    Matrix primary = readField<Matrix>(frame.top), display{};
    next(renderer, render, player, stack, ench, mode, effects, mainHand);
    if (!presentation(frame.primary, primary, display))
        return;
    ItemMatrix matrix{{game<void* (*)(void*)>(gameVersion.getMatrixStack)(render), frame.top},
                      readField<Matrix>(frame.top)};
    const auto& additional = currentHands->poses.hand(side).additional;
    for (size_t i = 0; i < additional.size(); i++) {
        const auto& other = additional[i];
        Matrix pose = multiply(multiply(frame.actor, itemSocket(other.pose, frame.pixels)), display);
        matrix.set(pose);
        next(renderer, render, player, stack, ench, mode, effects, mainHand);
    }
    bool ui = currentHands->poses.portrait();
    static std::atomic<bool> seen[2]{};
    if (!seen[ui].load() && !seen[ui].exchange(true))
        __android_log_print(ANDROID_LOG_INFO, "YsmGrip",
                            "Submitted an additional visible stock item in %s",
                            ui ? "local player portrait" : "world");
}
template <class Fn> bool install(std::atomic<Fn>& entry, uintptr_t address, Fn replacement) {
    if (entry.load())
        return true;
    dobby_dummy_func_t original{};
    if (DobbyHook(game<void*>(address), reinterpret_cast<dobby_dummy_func_t>(replacement), &original) ||
        !original)
        return false;
    entry.store(reinterpret_cast<Fn>(original), std::memory_order_release);
    return true;
}
} // namespace

void invalidateWorldGripLayouts() { selectionVersion.fetch_add(1, std::memory_order_release); }

void sampleWorldGripPlayer(const void* minecraft, bool rebinding) {
    if (!enabled.load(std::memory_order_acquire))
        return;
    const void* player = nullptr;
    if (!rebinding && game<bool (*)(const void*)>(gameVersion.hasPrimaryClient)(minecraft))
        player = game<const void* (*)(const void*)>(gameVersion.getLocalPlayer)(minecraft);
    // 渲染线程只比对玩家身份；背包或皮肤页显示其他实体时沿用其自己的装备。
    livePlayer.store(player, std::memory_order_release);
}

bool setWorldGrips(uintptr_t image, int right, int left) {
    std::lock_guard<std::mutex> guard(installation);
    enabled.store(false, std::memory_order_release);
    livePlayer.store(nullptr, std::memory_order_release);
    std::atomic_store(&selected, std::shared_ptr<const Names>{});
    invalidateWorldGripLayouts();
    if (!right && !left)
        return true;
    if (!image || right < 0 || left < 0 || (base && base != image))
        return false;
    if (!base)
        base = image;
    auto names = std::make_shared<Names>();
    for (int hand = 0; hand < 2; hand++)
        for (int i = 0; i < (hand ? left : right); i++) {
            std::string name = (hand ? "ysmgripl" : "ysmgripr") + std::to_string(i);
            names->emplace(nameHash(name.c_str()), Tag{hand, i});
        }
    if (!install(addon, gameVersion.prepareAddon, drawAddon) ||
        !install(humanoid, gameVersion.drawHumanoidEquipment, drawHumanoid))
        return false;
    if (right > 1 || left > 1) {
        if (!install(item, gameVersion.drawHeldItem, drawItem) ||
            !install(addonGeometry, gameVersion.submitAddonGeometry, submitAddonGeometry) ||
            !install(submitAddon, gameVersion.submitPreparedAddon, drawPreparedAddon))
            return false;
        const uintptr_t poseMultiply[] = {gameVersion.rightSocketMultiply, gameVersion.leftSocketMultiply};
        for (int side = 0; side < 2; side++)
            if (!capturedHand[side]) {
                if (DobbyInstrument(game<void*>(poseMultiply[side]), captureSocket))
                    return false;
                capturedHand[side] = true;
            }
    }
    std::atomic_store(&selected, std::shared_ptr<const Names>(names));
    invalidateWorldGripLayouts();
    enabled.store(true, std::memory_order_release);
    return true;
}
