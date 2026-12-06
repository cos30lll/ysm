#pragma once
#include <array>
#include <atomic>
#include <cstdint>
#include <mutex>

namespace ysmui {
struct HandItem {
    uint64_t name{};
    uint16_t aux{};
    bool glint{};
    bool operator==(const HandItem& other) const {
        return name == other.name && aux == other.aux && glint == other.glint;
    }
    bool operator!=(const HandItem& other) const { return !(*this == other); }
};
using HandItems = std::array<HandItem, 2>;
struct EquipmentSample {
    std::atomic<bool> watching{false};
    std::mutex guard;
    HandItems ids{};

    void record(const HandItems& hands) {
        std::lock_guard<std::mutex> lock(guard);
        if (watching.load(std::memory_order_relaxed))
            ids = hands;
    }
    void watch(bool active) {
        std::lock_guard<std::mutex> lock(guard);
        if (watching.exchange(active, std::memory_order_relaxed) != active)
            ids = {};
    }
    HandItems read() {
        std::lock_guard<std::mutex> lock(guard);
        return ids;
    }
};
inline EquipmentSample localHands;
} // namespace ysmui
