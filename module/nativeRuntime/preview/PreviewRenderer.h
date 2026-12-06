#pragma once
#include "PoseFrames.h"
#include "menu/Painter.h"
#include "equipment/HandItems.h"

namespace ysmui::previewScene {
struct ViewBounds {
    float yaw = 0, pitch = 0;
    std::array<float, 3> low{}, high{};
    bool valid = false;
    HandItems hands{};
};

// 同一视角累积取景范围，避免动作各帧的包围盒变化导致画面缩放抖动。
bool drawPose(Painter &p, const PreviewModel &model, const PoseFrames &frames, int frame, float blend,
              float yaw, float pitch, float zoom, Rect dest, const std::string &key, const CameraFrame &camera,
              const std::string &dir, ViewBounds &envelope, const std::string &scene,
              const HandItems &hands = {});
} // namespace ysmui::previewScene
