#pragma once
#include <chrono>
#include <cstdint>
#include <map>
#include <mutex>

namespace firework {
using Id = int64_t;
using Clock = std::chrono::steady_clock;
struct World {
    const void* server{};
    const void* client{};
    const void* dimension{};
    Id player{-1};
    bool operator==(const World& o) const {
        return server == o.server && client == o.client && dimension == o.dimension && player == o.player;
    }
};

class Launches {
    std::mutex lock;
    World world;
    uint64_t generation{1};
    std::map<Id, Clock::time_point> rockets;
    static constexpr auto grace = std::chrono::seconds(5);

  public:
    void reset() {
        std::lock_guard<std::mutex> guard(lock);
        world = {};
        ++generation;
        rockets.clear();
    }
    void observe(const World& next, Clock::time_point now) {
        std::lock_guard<std::mutex> guard(lock);
        if (!(next == world)) {
            world = next;
            ++generation;
            rockets.clear();
            return;
        }
        for (auto i = rockets.begin(); i != rockets.end();) {
            if (i->second <= now)
                i = rockets.erase(i);
            else
                ++i;
        }
    }
    uint64_t capture(const void* server, Id source) {
        std::lock_guard<std::mutex> guard(lock);
        return server && world.server == server && world.client && world.dimension && source != -1 &&
                       source == world.player
                   ? generation
                   : 0;
    }
    void registered(uint64_t ticket, Id rocket, Clock::time_point now) {
        std::lock_guard<std::mutex> guard(lock);
        if (ticket && ticket == generation && rocket != -1)
            rockets[rocket] = now + grace;
    }
    bool local(const void* client, const void* dimension, Id rocket, Clock::time_point now) {
        std::lock_guard<std::mutex> guard(lock);
        if (!client || !dimension || world.client != client || world.dimension != dimension)
            return false;
        auto found = rockets.find(rocket);
        if (found == rockets.end() || found->second <= now)
            return false;
        found->second = now + grace;
        return true;
    }
};
} // namespace firework
