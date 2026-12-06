#include "projection/ModelProjection.h"
#include "projection/PortableMolang.h"
#include <algorithm>
#include <type_traits>

namespace ysm::formats {

std::string programText(const proto::common::Program& program) {
    if (program.format == 0 && std::holds_alternative<std::string>(program.payload))
        return std::get<std::string>(program.payload);
    if (program.format == 1 && std::holds_alternative<std::string_view>(program.payload))
        return portableMolang::Reader(std::get<std::string_view>(program.payload)).expression();
    throw std::runtime_error("Unknown model expression format");
}
namespace {
Json scalar(const data::ExpressionValue& item) {
    if (const auto* number = std::get_if<float>(&item.value))
        return *number;
    return programText(std::get<proto::common::Program>(item.value));
}
Json values(const std::vector<data::ExpressionValue>& source) {
    Json result = Json::array();
    for (const auto& item : source)
        result.push_back(scalar(item));
    return result;
}
void channel(Json& target, const char* key, const std::vector<data::BoneKeyFrame>& frames) {
    if (frames.empty())
        return;
    Json result = Json::object();
    for (const auto& k : frames) {
        Json frame = {{"pre", values(k.pre)}, {"post", values(k.post.empty() ? k.pre : k.post)}};
        if (k.easing_type == data::EasingType::kCatmullrom)
            frame["lerp_mode"] = "catmullrom";
        result[std::to_string(k.start_tick / 20.0f)] = std::move(frame);
    }
    target[key] = std::move(result);
}
} // namespace

// 作者时间轴使用每秒 20 tick。相同时间的脚本、音效必须按清单顺序追加。
Json projectAnimations(const wire::Animations& file) {
    Json clips = Json::object();
    for (const auto& src : file.animations) {
        Json bones = Json::object();
        for (const auto& b : src.boneAnimations) {
            Json out = Json::object();
            channel(out, "rotation", b.rotation);
            channel(out, "position", b.position);
            channel(out, "scale", b.scale);
            bones[b.bone_name] = std::move(out);
        }
        Json clip = {{"animation_length", std::max(0.0f, src.length / 20.0f)}, {"bones", std::move(bones)}};
        if (src.loop == data::LoopType::kLoop)
            clip["loop"] = true;
        if (src.loop == data::LoopType::kHoldOnLastFrame)
            clip["loop"] = "hold_on_last_frame";
        if (src.blendWeight)
            clip["blend_weight"] = scalar(*src.blendWeight);
        for (const auto& event : src.instructionKeyframes)
            for (const auto& program : event.programs)
                clip["timeline"][std::to_string(event.startTick / 20.0f)].push_back(programText(program));
        for (const auto& event : src.soundKeyframes) {
            auto& at = clip["sound_effects"][std::to_string(event.start_tick / 20.0f)];
            Json sound = {{"effect", event.data}};
            if (at.is_null())
                at = std::move(sound);
            else {
                if (!at.is_array())
                    at = Json::array({at});
                at.push_back(std::move(sound));
            }
        }
        clips[src.name] = std::move(clip);
    }
    return {{"format_version", "1.8.0"}, {"animations", std::move(clips)}};
}

template <class ControllerFile> Json controllers(const ControllerFile& file) {
    Json result = Json::object();
    for (const auto& controller : file.controllers) {
        Json states = Json::object();
        for (const auto& state : controller.states) {
            Json value = Json::object();
            for (const auto& ref : state.animations)
                value["animations"].push_back({{ref.name, programText(ref.condition)}});
            for (const auto& transition : state.transitions)
                value["transitions"].push_back({{transition.dst, programText(transition.condition)}});
            if constexpr (std::is_same_v<ControllerFile, wire::Controllers>) {
                for (const auto& p : state.on_entry)
                    value["on_entry"].push_back(programText(p));
                for (const auto& p : state.on_exit)
                    value["on_exit"].push_back(programText(p));
                if (state.shortest)
                    value["blend_via_shortest_path"] = true;
            } else {
                if (state.on_entry)
                    value["on_entry"] = Json::array({programText(*state.on_entry)});
                if (state.on_exit)
                    value["on_exit"] = Json::array({programText(*state.on_exit)});
            }
            for (const auto& effect : state.sound_effects)
                value["sound_effects"].push_back({{"effect", effect}});
            if (state.blend_transition) {
                const auto& blend = *state.blend_transition;
                if (blend.linear_length)
                    value["blend_transition"] = *blend.linear_length;
                else
                    for (const auto& point : blend.points)
                        value["blend_transition"][std::to_string(point.key)] = point.value;
            }
            states[state.name] = std::move(value);
        }
        result[controller.name] = {{"initial_state", controller.default_state.value_or("default")},
                                   {"states", std::move(states)}};
    }
    return {{"format_version", "1.10.0"}, {"animation_controllers", std::move(result)}};
}
Json projectControllers(std::string_view bytes, bool legacyProjection) {
    auto view = View(reinterpret_cast<const uint8_t*>(bytes.data()), bytes.size());
    return legacyProjection ? controllers(decode<data::AnimationControllerFile>(view))
                            : controllers(decode<wire::Controllers>(view));
}

} // namespace ysm::formats
