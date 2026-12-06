#pragma once
#include "PreviewGeometry.h"
#include "equipment/HandItems.h"

namespace ysmui::previewScene {
// 左、右手各缓存一份网格，同一资源目录和物品身份可跨预览帧复用。
const std::vector<MeshVertex> &heldMesh(const std::string &assets, HandItem item, int side);
} // namespace ysmui::previewScene
