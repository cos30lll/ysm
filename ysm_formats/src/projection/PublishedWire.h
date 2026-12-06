#pragma once
#include "io/FormatTypes.h"
#include <proto/asset/model/ModelData.proto.h>
#include <string_view>

namespace ysm::formats {

namespace model = proto::asset::model;
namespace data = model::data;

// protobuf 以字段序号编码。YLT_REFL 的先后次序必须与发布格式一致。
// 旧版一个时间点只写一段脚本，发布版允许多段。控制器公共字段沿用上游的成员名。
namespace wire {
struct Event {
    std::vector<proto::common::Program> programs;
    float startTick{};
};
YLT_REFL(Event, programs, startTick);
struct Clip {
    std::string name;
    float length{};
    std::optional<data::LoopType> loop;
    std::optional<data::ExpressionValue> blendWeight;
    std::vector<data::BoneAnimation> boneAnimations;
    std::vector<Event> instructionKeyframes;
    std::vector<data::EventKeyFrame> soundKeyframes;
};
YLT_REFL(Clip, name, length, loop, blendWeight, boneAnimations, instructionKeyframes, soundKeyframes);
struct Animations {
    std::vector<Clip> animations;
};
YLT_REFL(Animations, animations);
struct AnimationEntry {
    std::string key;
    Animations value;
};
YLT_REFL(AnimationEntry, key, value);
struct State {
    std::string name;
    std::vector<data::AnimationReference> animations;
    std::vector<data::Transition> transitions;
    std::vector<proto::common::Program> on_entry, on_exit;
    std::optional<data::BlendTransition> blend_transition;
    bool shortest{};
    std::vector<std::string> sound_effects;
};
YLT_REFL(State, name, animations, transitions, on_entry, on_exit, blend_transition, shortest, sound_effects);
struct Controller {
    std::string name;
    std::optional<std::string> default_state;
    std::vector<State> states;
};
YLT_REFL(Controller, name, default_state, states);
struct Controllers : iguana::base_impl<Controllers> {
    std::vector<Controller> controllers;
};
YLT_REFL(Controllers, controllers);
struct ControllerEntry {
    std::string key;
    std::string_view bytes;
};
YLT_REFL(ControllerEntry, key, bytes);
struct Model : iguana::base_impl<Model> {
    std::vector<model::GeoModelsEntry> geoModels;
    std::vector<AnimationEntry> animationFiles;
    std::vector<ControllerEntry> animationControllers;
};
YLT_REFL(Model, geoModels, animationFiles, animationControllers);
} // namespace wire

template <class T> T decode(View bytes) {
    T value{};
    value.from_pb(std::string_view(reinterpret_cast<const char*>(bytes.data()), bytes.size()));
    return value;
}

} // namespace ysm::formats
