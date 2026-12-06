#include "ModelPreview.h"
#include "PreviewGeometry.h"
#include "PreviewRenderer.h"
#include "equipment/GripPose.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <sstream>
#include <unordered_map>

namespace ysmui {
using namespace previewScene;
namespace {
struct ClipTimeline {
    int block = -1;
    PoseFrames frames;
    std::map<std::string, ViewBounds> views;
    double pollAfter = 0, requestAfter = 0;
    int pending = -1, prefetched = -1;
    uint64_t used = 0;
};
std::unordered_map<std::string, ClipTimeline> timelines;
std::string clipFileKey(const std::string &s) {
    uint64_t h = 0xcbf29ce484222325ULL;
    for (unsigned char c : s)
        h = (h ^ c) * 0x100000001b3ULL;
    std::ostringstream ss;
    ss << std::hex << h;
    return ss.str();
}
void requestPoseBlock(ClipTimeline &t, const std::string &clip, int block, const J &item, size_t bones,
                      Dispatch callback) {
    using Clock = std::chrono::steady_clock;
    double now = std::chrono::duration<double>(Clock::now().time_since_epoch()).count();
    if (t.block == block || (t.pending == block && now < t.pollAfter))
        return;
    const auto &forms = item["poseForms"].string_value();
    std::string path = item["dir"].string_value() + "/.native-ui-v2/" +
                       clipFileKey(item["family"].string_value() + '\n' + clip) + "-" +
                       std::to_string(block) + "-" + forms + ".pose";
    auto f = loadFrames(path, bones);
    if (!f.data.empty()) {
        t.block = block;
        t.frames = std::move(f);
        t.pending = -1;
        return;
    }
    // 写姿态文件由 Java 线程异步完成。轮询间隔短于请求重发间隔，避免同一块重复烘焙。
    if (t.pending != block || now >= t.requestAfter) {
        callback("pose", item["id"].string_value(),
                 J(J::object{{"clip", clip}, {"block", block}, {"poseForms", forms}}).dump());
        t.requestAfter = now + 2;
    }
    t.pollAfter = now + .15;
    t.pending = block;
}

// 仅在渲染线程读写。姿态块以字节和条目数双重限额淘汰，使用序号只在此缓存内比较。
uint64_t timelineAccess = 0;
ClipTimeline &timelineFor(const std::string &key) {
    auto entry = timelines.find(key);
    if (entry == timelines.end()) {
        size_t bytes = 0;
        for (const auto &cached : timelines)
            bytes += cached.second.frames.data.size() * sizeof(Pose);
        while (!timelines.empty() && (timelines.size() >= 20 || bytes > 32000000)) {
            auto oldest =
                std::min_element(timelines.begin(), timelines.end(),
                                 [](const auto &a, const auto &b) { return a.second.used < b.second.used; });
            bytes -= oldest->second.frames.data.size() * sizeof(Pose);
            timelines.erase(oldest);
        }
        entry = timelines.emplace(key, ClipTimeline{}).first;
    }
    ClipTimeline &t = entry->second;
    t.used = ++timelineAccess;
    return t;
}
} // namespace

std::vector<std::string> previewClips(const J &item) {
    auto *m = findLoadedModel(item["dir"].string_value());
    return m ? m->clips : std::vector<std::string>();
}
double previewDuration(const J &item, const std::string &clip) {
    auto *m = findLoadedModel(item["dir"].string_value());
    if (!m)
        return 0;
    auto found = m->lengths.find(clip);
    return found == m->lengths.end() ? 0 : found->second;
}
void clearPreviewFrames() { timelines.clear(); }
bool preview(Painter &p, const J &item, Rect dest, const std::string &clip, double seconds, float yaw,
             float pitch, float zoom, Dispatch callback) {
    const auto &dir = item["dir"].string_value();
    bool equipped = clip == "@equipped";
    const std::string animation = equipped ? "idle" : clip;
    auto hands = equipped ? localHands.read() : HandItems{};
    for (auto &hand : hands) {
        // 创造模式的附魔书也有闪光，即使物品本身没有附魔标签。
        if (hand.name == worldGrip::nameHash("enchanted_book") ||
            hand.name == worldGrip::nameHash("minecraft:enchanted_book"))
            hand.glint = true;
    }
    const auto &forms = item["poseForms"].string_value();
    std::string key = dir + '\n' + forms + '\n' + animation;
    const std::string view = clip + '\n' + std::to_string(int(dest.w)) + "x" + std::to_string(int(dest.h));
    std::string tileKey = dir + '\n' + forms + '\n' + view;
    if (equipped && (hands[0].glint || hands[1].glint))
        tileKey += hands[0].glint ? (hands[1].glint ? "/both" : "/main") : "/off";
    if (equipped)
        tileKey += '\n' + std::to_string(hands[0].name) + "/" + std::to_string(hands[0].aux) + ',' +
                   std::to_string(hands[1].name) + "/" + std::to_string(hands[1].aux);
    int tick = int(std::floor(seconds * 30));
    CameraFrame camera = {float(tick), yaw, pitch, zoom};
    if (p.cachedModel(tileKey, camera, dest))
        return true;
    PreviewModel *model = findLoadedModel(dir);
    if (!model || model->bones.empty() || !callback)
        return false;
    ClipTimeline &t = timelineFor(key);
    int wanted = int(seconds / 2);
    if (t.frames.data.empty())
        requestPoseBlock(t, animation, 0, item, model->bones.size(), callback);
    if (!t.frames.data.empty())
        requestPoseBlock(t, animation, wanted, item, model->bones.size(), callback);
    if (t.frames.data.empty())
        return false;
    if (seconds > 0 && t.block == wanted && seconds - 2 * wanted >= 1 && t.prefetched != wanted + 1) {
        callback("pose", item["id"].string_value(),
                 J(J::object{{"clip", animation}, {"block", wanted + 1}, {"poseForms", forms}}).dump());
        t.prefetched = wanted + 1;
    }
    const int frame = std::clamp(int((seconds - 2 * t.block) * 15), 0, 30);
    const float blend = std::clamp(float((seconds - 2 * t.block) * 15 - frame), 0.f, 1.f);
    if (clip == "@default" && model->fixed)
        yaw = pitch = 0;
    return drawPose(p, *model, t.frames, frame, blend, yaw, pitch, zoom, dest, tileKey, camera, dir,
                    t.views[view], clip, hands);
}
bool exportPreview(Painter &p, const std::string &dir, const std::string &pose, Rect dest) {
    PreviewModel model = loadModel(dir);
    PoseFrames frames = loadFrames(pose, model.bones.size());
    if (frames.data.empty())
        return false;
    CameraFrame camera = {0, -.17f, .03f, 1};
    ViewBounds envelope;
    return drawPose(p, model, frames, 0, 0, model.fixed ? 0 : camera[1], model.fixed ? 0 : camera[2], camera[3],
                    dest, "export", camera, dir, envelope, "");
}
} // namespace ysmui
