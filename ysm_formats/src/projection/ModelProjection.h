#pragma once
#include "io/AssetStaging.h"
#include "projection/PublishedWire.h"

namespace ysm::formats {

Json projectGeometry(const data::GeoModel& model);
Json projectAnimations(const wire::Animations& file);
Json projectControllers(std::string_view bytes, bool legacyProjection);
std::string programText(const proto::common::Program& program);

} // namespace ysm::formats
