#pragma once
#include "ui_vendor/json11.hpp"
#include <array>
#include <map>
#include <string>
#include <vector>

namespace ysmui::previewScene {
using J = json11::Json;
struct Vec3 {
    float x = 0, y = 0, z = 0;
};
struct Matrix {
    Vec3 x{1, 0, 0}, y{0, 1, 0}, z{0, 0, 1}, t{};
    Vec3 rotate(Vec3 p) const {
        return {x.x * p.x + y.x * p.y + z.x * p.z, x.y * p.x + y.y * p.y + z.y * p.z,
                x.z * p.x + y.z * p.y + z.z * p.z};
    }
    Vec3 apply(Vec3 p) const {
        Vec3 v = rotate(p);
        return {v.x + t.x, v.y + t.y, v.z + t.z};
    }
    Matrix times(const Matrix &b) const { return {rotate(b.x), rotate(b.y), rotate(b.z), apply(b.t)}; }
};
using Pose = std::array<float, 9>;
constexpr Pose identityPose = {0, 0, 0, 0, 0, 0, 1, 1, 1};
Matrix boneTransform(Vec3 pivot, Vec3 rotation, const Pose &pose);

struct MeshVertex {
    Vec3 pos;
    float u, v, shade;
    float effectU{}, effectV{};
};
struct PreviewBone {
    Vec3 pivot, rotation;
    int parent = -1;
    std::vector<MeshVertex> vertices;
};
struct PreviewModel {
    std::vector<PreviewBone> bones;
    std::vector<int> traversal;
    std::array<std::vector<int>, 2> handBones;
    float widthScale = 1, heightScale = 1;
    bool fixed = false;
    std::vector<std::string> clips;
    std::map<std::string, double> lengths;
};

// 作者几何同时供人物、装备和参考场景复用。traversal 中的父骨骼始终先于子骨骼。
J readJson(const std::string &path);
PreviewModel readMesh(const J &geometry);
PreviewModel loadModel(const std::string &directory);

// 菜单每帧查询一次；首次访问只排队加载，模型就绪前返回空指针。
PreviewModel *findLoadedModel(const std::string &directory);
} // namespace ysmui::previewScene
