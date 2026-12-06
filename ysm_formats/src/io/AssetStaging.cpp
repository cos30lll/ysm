#include "io/AssetStaging.h"
#include <fstream>
#include <utility>

namespace ysm::formats {

namespace fs = std::filesystem;
AssetStaging::AssetStaging(fs::path directory) : directory(std::move(directory)) {}

void AssetStaging::writeFile(const std::string& name, View bytes) {
    fs::path relative(name);
    require(!relative.empty() && !relative.is_absolute() && name.find('\\') == std::string::npos &&
                name.find('\0') == std::string::npos,
            "Invalid asset path");
    for (const auto& part : relative)
        require(part != ".." && part != ".", "Invalid asset component");
    totalBytes += bytes.size();
    require(bytes.size() <= 32u * 1024 * 1024 && totalBytes <= 128u * 1024 * 1024,
            "Excessive player asset size");
    auto target = directory / relative;
    fs::create_directories(target.parent_path());
    require(!fs::exists(target), "Duplicate model asset");
    std::ofstream out(target, std::ios::binary);
    out.write(reinterpret_cast<const char*>(bytes.data()), bytes.size());
    if (!out)
        throw std::runtime_error("Could not stage a player asset");
}

void AssetStaging::writeJson(const std::string& name, const Json& value) {
    const auto bytes = value.dump();
    writeFile(name, {reinterpret_cast<const uint8_t*>(bytes.data()), bytes.size()});
}

} // namespace ysm::formats
