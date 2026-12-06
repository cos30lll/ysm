#include "PreviewGeometry.h"
#include <algorithm>
#include <cmath>
#include <fstream>
#include <unordered_map>

namespace ysmui::previewScene {
Matrix boneTransform(Vec3 pivot, Vec3 rotation, const Pose &p) {
    constexpr float rad = .01745329252f;
    float x = -(rotation.x + p[0]) * rad, y = (rotation.y + p[1]) * rad, z = -(rotation.z + p[2]) * rad;
    float ca = std::cos(x), sa = std::sin(x), cb = std::cos(y), sb = std::sin(y), cc = std::cos(z),
          sc = std::sin(z);
    Matrix m{{cc * cb * p[6], sc * cb * p[6], -sb * p[6]},
             {(cc * sb * sa - sc * ca) * p[7], (sc * sb * sa + cc * ca) * p[7], cb * sa * p[7]},
             {(cc * sb * ca + sc * sa) * p[8], (sc * sb * ca - cc * sa) * p[8], cb * ca * p[8]},
             {}};
    Vec3 r = m.rotate(pivot);
    m.t = {pivot.x - r.x + p[3], pivot.y - r.y + p[4], pivot.z - r.z + p[5]};
    return m;
}

J readJson(const std::string &file) {
    std::ifstream in(file, std::ios::binary | std::ios::ate);
    if (!in || in.tellg() < 0 || in.tellg() > (96 << 20))
        return {};
    std::string s(size_t(in.tellg()), '\0');
    in.seekg(0);
    if (!s.empty())
        in.read(&s[0], s.size());
    std::string err;
    return J::parse(s, err);
}

namespace {
Vec3 readVec3(const J &a) {
    return {float(a[0].number_value()), float(a[1].number_value()), float(a[2].number_value())};
}

void appendCube(PreviewBone &out, const J &box, const J &bone, float tw, float th) {
    static const char *names[] = {"north", "south", "west", "east", "up", "down"};
    static const int corners[][4] = {{2, 3, 1, 0}, {7, 6, 4, 5}, {3, 7, 5, 1},
                                     {6, 2, 0, 4}, {6, 7, 3, 2}, {0, 1, 5, 4}};
    static const float light[] = {1, .84f, .88f, .86f, 1, .71f};
    auto o = readVec3(box["origin"]), s = readVec3(box["size"]);
    float grow = float((box["inflate"].is_number() ? box["inflate"] : bone["inflate"]).number_value());
    Matrix bind = boneTransform(readVec3(box["pivot"]), readVec3(box["rotation"]), identityPose);
    Vec3 v[8];
    for (int i = 0; i < 8; i++)
        v[i] = bind.apply({o.x + (i & 1 ? s.x + grow : -grow), o.y + (i & 2 ? s.y + grow : -grow),
                           o.z + (i & 4 ? s.z + grow : -grow)});
    const auto &uv = box["uv"];
    float w = std::floor(s.x), h = std::floor(s.y), d = std::floor(s.z);
    float atlas[][4] = {{d, d, w, h}, {2 * d + w, d, w, h}, {d + w, d, d, h},
                        {0, d, d, h}, {d, 0, w, d},         {d + w, d, w, -d}};
    bool mirror = box["mirror"].bool_value(), layout = mirror || bone["mirror"].bool_value();
    for (int face = 0; face < 6; face++) {
        float *a = atlas[face];
        float u = a[0], v0 = a[1], du = a[2], dv = a[3];
        if (uv.is_array()) {
            u += uv[0].number_value();
            v0 += uv[1].number_value();
        } else {
            auto &side = uv[names[face]];
            if (side.is_null())
                continue;
            u = side["uv"][0].number_value();
            v0 = side["uv"][1].number_value();
            if (side["uv_size"].is_array()) {
                du = side["uv_size"][0].number_value();
                dv = side["uv_size"][1].number_value();
            }
        }
        if (du == 0 || dv == 0)
            continue;
        if (mirror) {
            u += du;
            du = -du;
        }
        auto *cs =
            corners[layout && (face == 2 || face == 3 || (!uv.is_array() && face >= 4)) ? (face ^ 1) : face];
        for (int j : {0, 1, 2, 0, 2, 3})
            out.vertices.push_back(
                {v[cs[j]], (u + (j == 1 || j == 2 ? du : 0)) / tw, (v0 + (j >= 2 ? dv : 0)) / th, light[face]});
    }
}
void appendPolygon(PreviewBone &out, const J &mesh, float tw, float th) {
    auto &positions = mesh["positions"].array_items(), &uv = mesh["uvs"].array_items();
    if (mesh["normalized_uvs"].bool_value())
        tw = th = 1;
    auto corner = [&](int p, int t) -> MeshVertex {
        return {readVec3(positions[p]), float(uv[t][0].number_value() / tw),
                1 - float(uv[t][1].number_value() / th), 1};
    };
    const auto &polys = mesh["polys"];
    if (polys.is_string()) {
        size_t n = polys.string_value() == "tri_list" ? 3 : 4;
        for (size_t i = 0; i + n <= std::min(positions.size(), uv.size()); i += n)
            for (size_t j = 1; j + 1 < n; j++)
                for (size_t k : {size_t(0), j, j + 1})
                    out.vertices.push_back(corner(i + k, i + k));
    } else
        for (const auto &poly : polys.array_items()) {
            std::vector<MeshVertex> vs;
            for (const auto &ref : poly.array_items()) {
                int p = ref[0].int_value(), t = ref[2].int_value();
                if (p < 0 || size_t(p) >= positions.size() || t < 0 || size_t(t) >= uv.size()) {
                    vs.clear();
                    break;
                }
                vs.push_back(corner(p, t));
            }
            for (size_t i = 1; i + 1 < vs.size(); i++)
                out.vertices.insert(out.vertices.end(), {vs[0], vs[i], vs[i + 1]});
        }
}
} // namespace

PreviewModel readMesh(const J &geo) {
    PreviewModel m;
    const J &desc = geo["description"];
    auto &bones = geo["bones"].array_items();
    if (bones.size() > 16384)
        return m;
    float tw = std::max(1, desc["texture_width"].int_value()),
          th = std::max(1, desc["texture_height"].int_value());
    auto getScale = [&](const char *key) {
        return float(desc[key].is_number() ? desc[key].number_value() : 1);
    };
    m.widthScale = getScale("ysm_width_scale");
    m.heightScale = getScale("ysm_height_scale");
    std::unordered_map<std::string, int> names;
    for (size_t i = 0; i < bones.size(); i++)
        names[bones[i]["name"].string_value()] = int(i);
    for (int side = 0; side < 2; ++side) {
        const std::string prefix = side ? "LeftHandLocator" : "RightHandLocator";
        // 有些作者提供多个编号挂点；仅在没有任何作者挂点时使用标准物品骨骼。
        auto &sockets = m.handBones[side];
        for (const auto &[name, index] : names) {
            if (name.compare(0, prefix.size(), prefix) == 0 &&
                name.find_first_not_of("0123456789", prefix.size()) == std::string::npos)
                sockets.push_back(index);
        }
        if (sockets.empty()) {
            auto fallback = names.find(side ? "leftItem" : "rightItem");
            if (fallback != names.end())
                m.handBones[side].push_back(fallback->second);
        }
    }
    m.bones.resize(bones.size());
    size_t total = 0;
    for (size_t i = 0; i < bones.size(); i++) {
        const J &j = bones[i];
        PreviewBone &b = m.bones[i];
        b.pivot = readVec3(j["pivot"]);
        b.rotation = readVec3(j["rotation"]);
        auto it = names.find(j["parent"].string_value());
        if (it != names.end())
            b.parent = it->second;
        for (const auto &box : j["cubes"].array_items())
            appendCube(b, box, j, tw, th);
        if (j["poly_mesh"].is_object())
            appendPolygon(b, j["poly_mesh"], tw, th);
        total += b.vertices.size();
        if (total > 3000000)
            return {};
    }
    std::vector<std::vector<int>> children(bones.size());
    for (size_t i = 0; i < bones.size(); i++) {
        int par = m.bones[i].parent;
        if (par >= 0)
            children[par].push_back(i);
        else
            m.traversal.push_back(i);
    }
    for (size_t i = 0; i < m.traversal.size(); i++) {
        auto &c = children[m.traversal[i]];
        m.traversal.insert(m.traversal.end(), c.begin(), c.end());
    }
    if (m.traversal.size() != bones.size())
        return {};
    return m;
}
} // namespace ysmui::previewScene
