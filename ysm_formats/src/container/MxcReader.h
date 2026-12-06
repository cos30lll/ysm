#pragma once

#include "io/FormatTypes.h"
#include <map>
#include <string>

namespace ysm::formats::mxc {

// 保留经完整性校验的模型相关块；预览项还携带编码和打包的宽高。
struct Asset {
    std::string identity;
    std::map<std::string, Bytes> files;
    std::map<std::string, std::pair<std::string, uint32_t>> previews;
};

Asset read(View bytes);

} // namespace ysm::formats::mxc
