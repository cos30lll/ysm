#pragma once
#include "io/AssetStaging.h"

namespace ysm::formats {

// 按文件头识别四种模型容器。扩展名可能由 Android 文件选择器或作者重命名。
void unpackModel(View content, AssetStaging& out);

} // namespace ysm::formats
