#include "PreviewGeometry.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <future>
#include <memory>
#include <unordered_map>

namespace ysmui::previewScene {
namespace {
struct CachedModel {
    std::future<PreviewModel> loading;
    std::unique_ptr<PreviewModel> model;
    uint64_t use = 0;
};
std::unordered_map<std::string, CachedModel> skeletons;
uint64_t accessSerial = 0;

double previewLength(const J &clip) {
    double duration = clip["animation_length"].number_value();
    if (std::isfinite(duration) && duration > 0)
        return duration;
    duration = 0;
    auto readKeys = [&](const J &track) {
        for (const auto &frame : track.object_items()) {
            char *end{};
            const char *start = frame.first.c_str();
            double time = std::strtod(start, &end);
            if (end != start && !*end && std::isfinite(time))
                duration = std::max(duration, time);
        }
    };
    for (auto name : {"timeline", "sound_effects", "particle_effects"})
        readKeys(clip[name]);
    for (const auto &bone : clip["bones"].object_items())
        for (auto name : {"position", "rotation", "scale"})
            readKeys(bone.second[name]);
    return duration > 0 ? duration : 1;
}

} // namespace

PreviewModel loadModel(const std::string &dir) {
    PreviewModel m = readMesh(readJson(dir + "/models/entity/ysm_player.geo.json")["minecraft:geometry"][0]);
    J presentation = readJson(dir + "/presentation/animations.json");
    m.fixed = presentation["fixed_rotation"].bool_value();
    if (presentation["gui_no_lighting"].bool_value())
        for (auto &bone : m.bones)
            for (auto &vertex : bone.vertices)
                vertex.shade = 1.f;
    if (!presentation["animations"].is_object())
        presentation = readJson(dir + "/animations/ysm_player.animation.json");
    for (auto &entry : presentation["animations"].object_items()) {
        auto k = entry.first;
        const std::string prefix = "animation.ysm.player.";
        if (k.compare(0, prefix.size(), prefix) == 0)
            k = k.substr(prefix.size());
        else if (k.compare(0, 10, "animation.") == 0)
            continue;
        if (k.compare(0, 6, "——") != 0) {
            m.clips.push_back(k);
            m.lengths[k] = previewLength(entry.second);
        }
    }
    return m;
}

PreviewModel *findLoadedModel(const std::string &dir) {
    if (dir.empty())
        return nullptr;
    auto &s = skeletons[dir];
    s.use = ++accessSerial;
    if (s.model)
        return s.model.get();
    if (s.loading.valid()) {
        if (s.loading.wait_for(std::chrono::seconds(0)) == std::future_status::ready)
            s.model = std::make_unique<PreviewModel>(s.loading.get());
        return s.model.get();
    }
    int busy = 0;
    for (auto &p : skeletons)
        busy += p.second.loading.valid();
    if (busy < 2)
        s.loading = std::async(std::launch::async, [dir]() { return loadModel(dir); });
    if (skeletons.size() > 26) {
        auto oldest = skeletons.end();
        for (auto it = skeletons.begin(); it != skeletons.end(); ++it)
            if (it->second.model && it->first != dir &&
                (oldest == skeletons.end() || it->second.use < oldest->second.use))
                oldest = it;
        if (oldest != skeletons.end())
            skeletons.erase(oldest);
    }
    return nullptr;
}
} // namespace ysmui::previewScene
