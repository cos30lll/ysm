#include "actors/LocalPlayer.h"
#include "runtime/NameHash.h"
#include "animation/ActionWheel.h"
#include "version/GameVersion.h"
#include <android/log.h>
#include <dobby.h>
#include <atomic>
#include <cstdint>
#include <cmath>
#include <cstring>
#include <mutex>
#include <string_view>
#include "MovementInputs.h"

bool markObservation();
bool markMotor();
bool isLocalRocket(const void*);
int bodyFormKey(uint64_t);
bool bodyFormValue(uint64_t, int, const void*, const void*);

namespace {
constexpr unsigned kBoatMask = 2, kTridentMask = 4, kChestBoatMask = 16;
std::mutex installLock;
std::atomic<unsigned> active{};
uintptr_t baseAddress{};

template <class F> F game(uintptr_t rva) { return reinterpret_cast<F>(baseAddress + rva); }

// 渲染器查找按 AArch64 的 x8 间接返回宿主 shared_ptr。引用必须通过游戏自己的析构函数释放。
struct Renderer {
    void* object;
    void* control;
    Renderer(const Renderer&) = delete;
    Renderer& operator=(const Renderer&) = delete;
    Renderer(Renderer&& other) noexcept : object(other.object), control(other.control) {
        other.control = nullptr;
    }
    ~Renderer() {
        if (control)
            game<void (*)(void*)>(gameVersion.releaseRenderer)(this);
    }
};
static_assert(sizeof(Renderer) == 2 * sizeof(void*));
using Find = Renderer (*)(const void*, const void*);
std::atomic<Find> original{};
std::atomic<Find> originalDefinition{};
alignas(8) unsigned char vanillaBoatKey[40]{};
alignas(8) unsigned char vanillaChestBoatKey[40]{};
using Family = bool (*)(const void*, const void*);
std::atomic<Family> originalFamily{};
using Test = bool (*)(const void*);

const void* resolvePassenger(const void* actor, int64_t id) {
    if (id == -1)
        return nullptr;
    auto level = readField<const void*>(actor, gameVersion.actorLevel);
    if (!level)
        return nullptr;
    using Resolve = const void* (*)(const void*, int64_t, bool);
    return virtualMethod<Resolve>(level, gameVersion.resolveActorSlot)(level, id, false);
}

bool ownedByPlayer(const void* actor) {
    // 使用与 query.has_owner 相同的属主 ID，在实体所在世界解析。
    return localPlayer(
        resolvePassenger(actor, game<int64_t (*)(const void*)>(gameVersion.getOwnerId)(actor)));
}

bool ownerCarriesCrossbow(const void* actor) {
    const auto owner = resolvePassenger(actor, game<int64_t (*)(const void*)>(gameVersion.getOwnerId)(actor));
    if (!localPlayer(owner))
        return false;
    // 沿用原版主手物品名称查询路径判断发射者是否持弩。
    using Get = const void* (*)(const void*);
    const auto stack = virtualMethod<Get>(owner, gameVersion.mainHandSlot)(owner);
    if (!stack)
        return false;
    const auto name = game<Get>(gameVersion.getStackName)(stack);
    if (!name)
        return false;
    const auto id = game<uint64_t (*)(const void*)>(gameVersion.getNameHash)(name);
    return id == nameHash("crossbow") || id == nameHash("minecraft:crossbow");
}

bool environmentInput(const void* actor, uint64_t key) {
    if (!localPlayer(actor) || !readField<const void*>(actor, gameVersion.actorLevel))
        return false;
    const void* dim = readField<const void*>(actor, gameVersion.actorDimension);
    if (!dim)
        return false;
    using Get = const void* (*)(const void*);
    if (key != nameHash("ysm:open_air")) {
        // 原版天气筛选器分别检查降雨与雷暴。
        const void* sky = game<Get>(gameVersion.getWeather)(dim);
        return sky && game<Test>(key == nameHash("ysm:thunder") ? gameVersion.isThundering
                                                                   : gameVersion.isRaining)(sky);
    }
    const void* region = game<Get>(gameVersion.getBlockSource)(dim);
    if (!region || !readField<const void*>(actor, gameVersion.actorPosition))
        return false;
    // 站立及骑乘时都使用游戏记录的脚部坐标，保证露天判定一致。
    struct Point {
        float x, y, z;
    };
    const auto feet = game<Point (*)(const void*)>(gameVersion.getFeetPosition)(actor);
    constexpr float bound = 2147483648.f;
    if (!(std::abs(feet.x) < bound && std::abs(feet.y) < bound && std::abs(feet.z) < bound))
        return false;
    int x = static_cast<int>(std::floor(feet.x)), y = static_cast<int>(std::floor(feet.y)),
        z = static_cast<int>(std::floor(feet.z));
    using Sky = bool (*)(const void*, int, int, int);
    using Height = int16_t (*)(const void*, int, int);
    return game<Sky>(gameVersion.canSeeSky)(region, x, y, z) &&
           game<Height>(gameVersion.getSkyHeight)(region, x, z) <= y;
}

unsigned foodLevel(const void* actor) {
    if (!localPlayer(actor))
        return 20;
    // 通过与原版 query.health 相同的属性表查找玩家饥饿属性。
    using Attribute = const void* (*)(const void*, const void*);
    auto attr = virtualMethod<Attribute>(actor, gameVersion.getAttributeSlot)(
        actor, game<const void*>(gameVersion.playerHungerAttribute));
    if (!attr)
        return 20;
    float value = game<float (*)(const void*)>(gameVersion.readAttributeValue)(attr);
    return std::isfinite(value) && value >= 0 && value <= 20 ? static_cast<unsigned>(value) : 20;
}

bool carriesLocalPlayer(const void* boat) {
    // 按座位列表在船所在的世界解析乘客 UID。这些实体指针只在当前渲染调用内有效。
    const auto* context = static_cast<const char*>(boat) + gameVersion.actorContext;
    const void* seats = game<const void* (*)(const void*)>(gameVersion.getRiderList)(context);
    if (!seats)
        return false;
    auto begin = readField<uintptr_t>(seats), end = readField<uintptr_t>(seats, 8);
    if (begin == end)
        return false;
    for (auto seat = begin; seat < end; seat += gameVersion.seatBytes) {
        auto id = readField<int64_t>(reinterpret_cast<const void*>(seat), gameVersion.seatActorId);
        if (localPlayer(resolvePassenger(boat, id)))
            return true;
    }
    return false;
}

uint64_t rideKind(const void* actor) {
    using Get = const void* (*)(const void*);
    if (!game<Test>(gameVersion.isRiding)(actor))
        return 0;
    const void* ride = game<Get>(gameVersion.getVehicle)(actor);
    if (!ride)
        return 0;
    const void* definition = game<Get>(gameVersion.getDefinitionId)(ride);
    const void* canonical = game<Get>(gameVersion.getCanonicalName)(definition);
    return game<uint64_t (*)(const void*)>(gameVersion.getNameHash)(canonical);
}

std::string_view familyName(const void* key) {
    // HashedString 的哈希值后紧接宿主 libc++ 字符串，其短串和长串使用不同存储。
    const auto* s = static_cast<const char*>(key) + 8;
    const auto tag = static_cast<unsigned char>(s[0]);
    if (tag & 1)
        return {readField<const char*>(s, 16), readField<size_t>(s, 8)};
    return {s + 1, static_cast<size_t>(tag >> 1)};
}

unsigned shoulderColor(const void* player, unsigned side) {
    if (!localPlayer(player) || !game<Test>(gameVersion.hasRiders)(player))
        return 0;
    // 玩家存档按左肩、右肩的顺序记录乘客，和肩上鹦鹉在模型中的侧别对应。
    const void* list = game<const void* (*)(const void*)>(gameVersion.getRiderList)(
        static_cast<const char*>(player) + gameVersion.actorContext);
    if (!list)
        return 0;
    const auto begin = readField<uintptr_t>(list), end = readField<uintptr_t>(list, 8);
    if (!begin || end < begin || end - begin < (side + 1) * gameVersion.seatBytes)
        return 0;
    const void* bird =
        resolvePassenger(player, readField<int64_t>(reinterpret_cast<const void*>(begin),
                                                    gameVersion.seatBytes * side + gameVersion.seatActorId));
    using Get = const void* (*)(const void*);
    if (!bird || game<Get>(gameVersion.getVehicle)(bird) != player)
        return 0;
    const void* id = game<Get>(gameVersion.getCanonicalName)(game<Get>(gameVersion.getDefinitionId)(bird));
    if (game<uint64_t (*)(const void*)>(gameVersion.getNameHash)(id) != nameHash("minecraft:parrot"))
        return 0;
    // 使用原版 query.variant 对普通实体调用的变种查询。
    int variant = game<int (*)(const void*)>(gameVersion.getVariant)(bird);
    return variant >= 0 && variant < 5 ? static_cast<unsigned>(variant + 1) : 0;
}

bool hasFamily(const void* actor, const void* name) {
    if (active.load(std::memory_order_acquire) && actor && name) {
        auto key = readField<uint64_t>(name);
        if (key == nameHash("ysm:has_actor"))
            return true;
        if (key == nameHash("ysm:local_player"))
            return localPlayer(actor);
        if (key == nameHash("ysm:observe"))
            return localPlayer(actor) && markObservation();
        if (key == nameHash("ysm:motor"))
            return carriesLocalPlayer(actor) && markMotor();
        if (key == nameHash("ysm:local_rider"))
            return carriesLocalPlayer(actor);
        if (key == nameHash("ysm:local_owner")) {
            if (readField<uintptr_t>(actor) == baseAddress + gameVersion.rocketVtable)
                return isLocalRocket(actor);
            return ownedByPlayer(actor);
        }
        if (key == nameHash("ysm:owner_crossbow"))
            return ownerCarriesCrossbow(actor);
        if (key == nameHash("ysm:rain") || key == nameHash("ysm:thunder") ||
            key == nameHash("ysm:open_air"))
            return environmentInput(actor, key);
        int wheel = wheelValue(key, actor);
        if (wheel >= 0)
            return wheel != 0;
        int form = bodyFormKey(key);
        if (form >= 0) {
            const void* player =
                form == 6
                    ? resolvePassenger(actor, game<int64_t (*)(const void*)>(gameVersion.getOwnerId)(actor))
                    : actor;
            return localPlayer(player) &&
                   bodyFormValue(key, form, player, readField<const void*>(player, gameVersion.actorLevel));
        }
        constexpr uint64_t food[] = {nameHash("ysm:food0"), nameHash("ysm:food1"),
                                     nameHash("ysm:food2"), nameHash("ysm:food3"),
                                     nameHash("ysm:food4")};
        for (unsigned i = 0; i < 5; i++)
            if (key == food[i])
                return (foodLevel(actor) & (1u << i)) != 0;
        if (key == nameHash("ysm:fishing"))
            return movement::fishing(baseAddress, actor);
        if (key == nameHash("ysm:climbable"))
            return movement::onClimbable(baseAddress, actor);
        if (key == nameHash("ysm:flying"))
            return localPlayer(actor) && game<Test>(gameVersion.isFlying)(actor);
        if (key == nameHash("ysm:riptide"))
            return localPlayer(actor) && virtualMethod<bool (*)(const void*, int)>(actor, gameVersion.getActorFlagSlot)(actor, 0x38);
        if (key == nameHash("ysm:riding_pig"))
            return rideKind(actor) == nameHash("minecraft:pig");
        if (key == nameHash("ysm:riding_boat")) {
            const auto id = rideKind(actor);
            return id == nameHash("minecraft:boat") || id == nameHash("minecraft:chest_boat");
        }
        if (key == nameHash("ysm:riding_mount")) {
            const auto id = rideKind(actor);
            return id == nameHash("minecraft:horse") || id == nameHash("minecraft:donkey") ||
                   id == nameHash("minecraft:mule") || id == nameHash("minecraft:skeleton_horse") ||
                   id == nameHash("minecraft:zombie_horse") || id == nameHash("minecraft:strider");
        }
        constexpr std::string_view ridePrefix = "ysm:ride/";
        const auto family = familyName(name);
        constexpr std::string_view shoulder = "ysm:shoulder/";
        if (family.size() == shoulder.size() + 2 && family.substr(0, shoulder.size()) == shoulder) {
            const char side = family[shoulder.size()], bit = family.back();
            if ((side == 'l' || side == 'r') && bit >= '0' && bit <= '2')
                return (shoulderColor(actor, side == 'r') & (1u << (bit - '0'))) != 0;
        }
        if (family.size() > ridePrefix.size() && family.substr(0, ridePrefix.size()) == ridePrefix)
            return rideKind(actor) == nameHash(family.data() + ridePrefix.size());
    }
    auto stock = originalFamily.load(std::memory_order_acquire);
    if (!stock) {
        std::lock_guard<std::mutex> lock(installLock);
        stock = originalFamily.load(std::memory_order_acquire);
    }
    return stock(actor, name);
}

const void* rendererKey(const void* actor) {
    using Key = const void* (*)(const void*);
    auto primary = virtualMethod<Key>(actor, gameVersion.primaryRendererKeySlot)(actor);
    using Compare = bool (*)(const void*, const void*);
    return game<Compare>(gameVersion.compareHash)(primary, game<const void*>(gameVersion.defaultRendererHash))
               ? primary
               : virtualMethod<Key>(actor, gameVersion.alternateRendererKeySlot)(actor);
}

void recordOnce(std::atomic<bool>& recorded, const char* result) {
    if (!recorded.load(std::memory_order_relaxed) && !recorded.exchange(true))
        __android_log_print(ANDROID_LOG_INFO, "YsmBoat", "%s", result);
}

Renderer boatDefinition(const void* group, const void* key) {
    auto stock = originalDefinition.load(std::memory_order_acquire);
    if (!stock) {
        std::lock_guard<std::mutex> lock(installLock);
        stock = originalDefinition.load(std::memory_order_acquire);
    }
    // 普通船和运输船各自查找对应船体。切换资源时若替代定义缺失，就沿用当前原版定义。
    uintptr_t caller = reinterpret_cast<uintptr_t>(__builtin_return_address(0));
    unsigned mask = active.load(std::memory_order_acquire);
    const void* alternate = nullptr;
    if (caller == baseAddress + gameVersion.boatFactoryReturn && (mask & kBoatMask))
        alternate = vanillaBoatKey;
    if (caller == baseAddress + gameVersion.chestBoatFactoryReturn && (mask & kChestBoatMask))
        alternate = vanillaChestBoatKey;
    if (alternate) {
        using Lookup = const void* (*)(const void*, const void*);
        if (game<Lookup>(gameVersion.lookupRendererKey)(
                static_cast<const char*>(group) + gameVersion.rendererKeyMap, alternate)) {
            static std::atomic<bool> seen{}, chestSeen{};
            if (alternate == vanillaChestBoatKey)
                recordOnce(chestSeen, "Initialized native chest boat from independent vanilla hull");
            else
                recordOnce(seen, "Initialized native boat from independent vanilla hull");
            return stock(group, alternate);
        }
    }
    return stock(group, key);
}

Renderer selectRenderer(const void* dispatcher, const void* actor) {
    auto stock = original.load(std::memory_order_acquire);
    if (!stock) {
        std::lock_guard<std::mutex> lock(installLock);
        stock = original.load(std::memory_order_acquire);
    }
    auto standard = stock(dispatcher, actor);
    unsigned mask = active.load(std::memory_order_acquire);
    if (!(mask & (kBoatMask | kChestBoatMask | kTridentMask)) || !standard.object)
        return standard;
    auto type = readField<uintptr_t>(standard.object) - baseAddress;
    bool chestBoat = type == gameVersion.chestBoatRendererVtable && (mask & kChestBoatMask);
    bool boat = (type == gameVersion.boatRendererVtable && (mask & kBoatMask)) || chestBoat;
    bool trident = type == gameVersion.tridentRendererVtable && (mask & kTridentMask);
    if (!boat && !trident)
        return standard;
    static std::atomic<bool> empty{}, mounted{}, chestEmpty{}, chestMounted{}, missing{};
    if (boat && !carriesLocalPlayer(actor)) {
        if (chestBoat)
            recordOnce(chestEmpty, "Chest boat without local passenger uses stock renderer");
        else
            recordOnce(empty, "Ordinary boat without local passenger uses stock renderer");
        return standard;
    }
    // 带忠诚绳索或附魔闪光的三叉戟由游戏自己的渲染器绘制。
    if (trident &&
        (!ownedByPlayer(actor) || virtualMethod<bool (*)(const void*, int)>(actor, gameVersion.getActorFlagSlot)(actor, 0x34)))
        return standard;
    auto authored = game<Find>(gameVersion.findDataRenderer)(dispatcher, rendererKey(actor));
    if (authored.object &&
        readField<uintptr_t>(authored.object) == baseAddress + gameVersion.dataRendererVtable) {
        static std::atomic<bool> thrown{};
        if (chestBoat)
            recordOnce(chestMounted, "Local passenger's chest boat uses pack renderer");
        else if (boat)
            recordOnce(mounted, "Local passenger's ordinary boat uses pack renderer");
        else
            recordOnce(thrown, "Local player's thrown trident uses pack renderer");
        return authored;
    }
    recordOnce(missing, "Actor pack renderer unavailable");
    return standard;
}
} // namespace

bool selectActors(uintptr_t base, unsigned mask) {
    std::lock_guard<std::mutex> lock(installLock);
    if (!mask) {
        active.store(0, std::memory_order_release);
        return true;
    }
    if (!base)
        return false;
    if (!originalFamily.load(std::memory_order_acquire)) {
        baseAddress = base;
        dobby_dummy_func_t stub{};
        if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.actorHasFamily),
                      reinterpret_cast<dobby_dummy_func_t>(hasFamily), &stub) ||
            !stub)
            return false;
        originalFamily.store(reinterpret_cast<Family>(stub), std::memory_order_release);
    }
    if ((mask & (kBoatMask | kChestBoatMask | kTridentMask)) && !original.load(std::memory_order_acquire)) {
        dobby_dummy_func_t stub{};
        if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.findActorRenderer),
                      reinterpret_cast<dobby_dummy_func_t>(selectRenderer), &stub) ||
            !stub)
            return false;
        original.store(reinterpret_cast<Find>(stub), std::memory_order_release);
    }
    if ((mask & (kBoatMask | kChestBoatMask)) && !originalDefinition.load(std::memory_order_acquire)) {
        game<void (*)(void*, const char*)>(gameVersion.makeHashedString)(vanillaBoatKey, "ysm:stock_boat");
        game<void (*)(void*, const char*)>(gameVersion.makeHashedString)(vanillaChestBoatKey,
                                                                         "ysm:stock_chest_boat");
        dobby_dummy_func_t stub{};
        if (DobbyHook(reinterpret_cast<void*>(base + gameVersion.findRendererDefinition),
                      reinterpret_cast<dobby_dummy_func_t>(boatDefinition), &stub) ||
            !stub)
            return false;
        originalDefinition.store(reinterpret_cast<Find>(stub), std::memory_order_release);
    }
    active.store(mask, std::memory_order_release);
    return true;
}
