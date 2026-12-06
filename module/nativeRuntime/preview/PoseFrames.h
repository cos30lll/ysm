#pragma once
#include "PreviewGeometry.h"

namespace ysmui::previewScene {
struct PoseFrames {
    unsigned bones{}, count{};
    std::vector<Pose> data;
};

// Java 烘焙端每块输出 31 次采样（15 Hz，两秒，含下一块的首帧）。
// bones 按模型索引排列，data 以整帧为单位连续存储。
PoseFrames loadFrames(const std::string &path, size_t expectedBones);
} // namespace ysmui::previewScene
