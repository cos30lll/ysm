#include "projection/ModelProjection.h"
#include <numbers>

namespace ysm::formats {

// YSM 顶点以方块为单位，基岩版以像素为单位；翻转 X 轴后，同时反转四边形绕序。
Json projectGeometry(const data::GeoModel& model) {
    Json bones = Json::array();
    size_t cubeIndex = 0;
    for (const auto& boneData : model.bones) {
        require(boneData.pivot.size() == 3 && boneData.rotate.size() == 3, "Invalid skeleton transform");
        constexpr float degrees = 180.0f / std::numbers::pi_v<float>;
        Json bone = {
            {"name", boneData.name},
            {"pivot", {-boneData.pivot[0], boneData.pivot[1], boneData.pivot[2]}},
            {"rotation",
             {-boneData.rotate[0] * degrees, -boneData.rotate[1] * degrees, boneData.rotate[2] * degrees}}};
        if (boneData.parent && !boneData.parent->empty())
            bone["parent"] = *boneData.parent;
        Json positions = Json::array(), uvs = Json::array(), normals = Json::array(), faces = Json::array();
        for (uint32_t cube = 0; cube < boneData.cubeCount.value_or(0); cube++) {
            const auto& mesh = model.cubes.cubes_legacy.at(cubeIndex++);
            require(mesh.pos.size() % 3 == 0 && mesh.uv.size() % 2 == 0 &&
                        mesh.normal.size() == size_t(mesh.faceCount) * 3 &&
                        mesh.pos_indices.size() == size_t(mesh.faceCount) * 4 &&
                        mesh.pos_indices.size() == mesh.uv_indices.size(),
                    "Invalid legacy mesh");
            const size_t positionOffset = positions.size(), normalOffset = normals.size(),
                         uvOffset = uvs.size();
            for (size_t i = 0; i < mesh.pos.size(); i += 3)
                positions.push_back({-16 * mesh.pos[i], 16 * mesh.pos[i + 1], 16 * mesh.pos[i + 2]});
            for (size_t i = 0; i < mesh.uv.size(); i += 2)
                uvs.push_back({mesh.uv[i], 1.0f - mesh.uv[i + 1]});
            for (size_t i = 0; i < mesh.normal.size(); i += 3)
                normals.push_back({-mesh.normal[i], mesh.normal[i + 1], mesh.normal[i + 2]});
            for (uint32_t i = 0; i < mesh.faceCount; i++) {
                Json polygon = Json::array();
                for (int j = 3; j >= 0; j--) {
                    const auto positionIndex = mesh.pos_indices[4 * i + j],
                               uvIndex = mesh.uv_indices[4 * i + j];
                    require(positionIndex < mesh.pos.size() / 3 && uvIndex < mesh.uv.size() / 2,
                            "Invalid polygon index");
                    polygon.push_back({positionOffset + positionIndex, normalOffset + i, uvOffset + uvIndex});
                }
                faces.push_back(std::move(polygon));
            }
        }
        if (!faces.empty())
            bone["poly_mesh"] = {{"normalized_uvs", true},
                                 {"positions", std::move(positions)},
                                 {"normals", std::move(normals)},
                                 {"uvs", std::move(uvs)},
                                 {"polys", std::move(faces)}};
        bones.push_back(std::move(bone));
    }
    require(cubeIndex == model.cubes.cubes_legacy.size() && !bones.empty(),
            "Invalid skeleton cube partition");
    Json description = {{"identifier", "geometry.ysm.player"},
                        {"texture_width", model.properties.texture_width},
                        {"texture_height", model.properties.texture_height},
                        {"visible_bounds_width", 4},
                        {"visible_bounds_height", 4},
                        {"visible_bounds_offset", {0, 1, 0}}};
    Json result = {{"description", description}, {"bones", std::move(bones)}};
    return {{"format_version", "1.12.0"}, {"minecraft:geometry", Json::array({std::move(result)})}};
}

} // namespace ysm::formats
