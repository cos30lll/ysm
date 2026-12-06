#pragma once
#include "io/FormatTypes.h"
#include <filesystem>
#include <json.hpp>
#include <string>

namespace ysm::formats {

using Json = nlohmann::ordered_json;

// 每次导入独占一个临时目录。所有格式都走同一个写入入口，以统一检查路径、重名和体积。
class AssetStaging {
public:
    explicit AssetStaging(std::filesystem::path directory);
    void writeFile(const std::string& name, View bytes);
    void writeJson(const std::string& name, const Json& value);

private:
    std::filesystem::path directory;
    size_t totalBytes = 0;
};

} // namespace ysm::formats
