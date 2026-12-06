#pragma once
#include "io/AssetStaging.h"
#include <proto/common/image.proto.h>
#include <map>

namespace ysm::formats {

using Blobs = std::map<uint32_t, View>;
using Image = proto::common::Image;
struct ExtraAssets {
    std::map<std::string, std::pair<View, Image>> previews;
    std::map<std::string, View> sounds;
};

Bytes encodePng(View original, const Image& image);
void writePlayerAssets(AssetStaging& out, View metadata, const Blobs& blobs, const ExtraAssets& extra,
                       std::string_view identity = {});

} // namespace ysm::formats
