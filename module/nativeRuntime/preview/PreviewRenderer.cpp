#include "PreviewRenderer.h"
#include "PreviewEquipment.h"
#include <algorithm>
#include <cmath>

namespace ysmui::previewScene {
namespace {
struct SceneObject {
    std::string texture;
    std::vector<MeshVertex> vertices;
};
const SceneObject *reference(const std::string &assets, const std::string &clip) {
    if (clip != "ride" && clip != "ride_pig" && clip != "boat" && clip != "sleep")
        return nullptr;
    static std::map<std::string, SceneObject> scenes;
    std::string file = assets + "/reference/" + clip;
    auto existing = scenes.find(file);
    if (existing != scenes.end())
        return &existing->second;
    auto mesh = readMesh(readJson(file + ".json"));
    auto &object = scenes[file];
    object.texture = "reference/" + clip + ".png";
    std::vector<Matrix> world(mesh.bones.size());
    for (int i : mesh.traversal) {
        auto &bone = mesh.bones[i];
        auto mat = boneTransform(bone.pivot, bone.rotation, identityPose);
        world[i] = bone.parent >= 0 ? world[bone.parent].times(mat) : mat;
        for (auto vertex : bone.vertices) {
            auto v = world[i].apply(vertex.pos);
            if (clip == "sleep")
                v = {v.x - 8, 9 - v.z, v.y - 16};
            if (clip == "boat")
                v = {v.z, v.y + 6, -v.x};
            vertex.pos = v;
            object.vertices.push_back(vertex);
        }
    }
    return &object;
}
} // namespace

bool drawPose(Painter &p, const PreviewModel &model, const PoseFrames &frames, int frame, float blend,
              float yaw, float pitch, float zoom, Rect dest, const std::string &key, const CameraFrame &camera,
              const std::string &dir, ViewBounds &envelope, const std::string &scene, const HandItems &hands) {
    std::vector<Matrix> world(model.bones.size());
    std::vector<unsigned char> hidden(model.bones.size());
    std::vector<Vertex> points;
    float xmin = 1e30f, ymin = xmin, zmin = xmin, xmax = -xmin, ymax = -xmin, zmax = -xmin;
    const float cy = std::cos(yaw), sy = std::sin(yaw), cp = std::cos(pitch), sp = std::sin(pitch);
    const SceneObject *object = reference(p.base, scene);
    auto append = [&](Vec3 v, const MeshVertex &vert, bool enchanted = false) {
        float x = (v.x * cy + v.z * sy), z = (v.z * cy - v.x * sy);
        float y = -v.y * cp + z * sp;
        z = z * cp + v.y * sp;
        if (!std::isfinite(x) || !std::isfinite(y) || !std::isfinite(z))
            return;
        xmin = std::min(xmin, x);
        xmax = std::max(xmax, x);
        ymin = std::min(ymin, y);
        ymax = std::max(ymax, y);
        zmin = std::min(zmin, z);
        zmax = std::max(zmax, z);
        // 物品三角形的 G/B 通道存放局部 UV，负 alpha 是附魔闪光的材质标记。
        points.push_back({x, y, z, vert.u, vert.v, vert.shade, enchanted ? vert.effectU : vert.shade,
                          enchanted ? vert.effectV : vert.shade, enchanted ? -1.f : 1.f});
    };
    for (int i : model.traversal) {
        auto &b = model.bones[i];
        auto *track = frames.data.data();
        const Pose &a = track[frame * frames.bones + i],
                   &next = track[std::min(frame + 1, 30) * frames.bones + i];
        Pose pose;
        for (int k = 0; k < 9; k++)
            pose[k] = a[k] + blend * (next[k] - a[k]);
        hidden[i] = (b.parent >= 0 && hidden[b.parent]) || (!pose[6] && !pose[7] && !pose[8]);
        if (hidden[i])
            continue;
        Matrix mat = boneTransform(b.pivot, b.rotation, pose);
        world[i] = b.parent >= 0 ? world[b.parent].times(mat) : mat;
        for (const auto &vert : b.vertices) {
            Vec3 v = world[i].apply(vert.pos);
            v = {v.x * model.widthScale, v.y * model.heightScale, v.z * model.widthScale};
            if (scene == "ride")
                v.y += 17;
            if (scene == "ride_pig")
                v.y += 10;
            if (scene == "boat")
                v.y += 1;
            if (scene == "sleep")
                v = {-v.x, 10 + v.z, v.y - 12};
            append(v, vert);
        }
    }
    const size_t subjectEnd = points.size();
    for (int side = 0; side < 2; ++side) {
        if (!hands[side].name || model.handBones[side].empty())
            continue;
        const auto &mesh = heldMesh(p.base, hands[side], side);
        for (int socket : model.handBones[side]) {
            if (hidden[socket])
                continue;
            Vec3 pivot = model.bones[socket].pivot;
            for (const auto &vertex : mesh) {
                Vec3 v = vertex.pos;
                v = world[socket].apply({pivot.x + v.x, pivot.y + v.y, pivot.z + v.z});
                append({v.x * model.widthScale, v.y * model.heightScale, v.z * model.widthScale}, vertex,
                       hands[side].glint);
            }
        }
    }
    if (object)
        for (const auto &vertex : object->vertices)
            append(vertex.pos, vertex);
    if (points.empty())
        return false;
    std::array<float, 3> low = {xmin, ymin, zmin}, high = {xmax, ymax, zmax};
    if (envelope.valid && hands == envelope.hands && yaw == envelope.yaw && pitch == envelope.pitch) {
        for (int i = 0; i < 3; i++) {
            low[i] = std::min(low[i], envelope.low[i]);
            high[i] = std::max(high[i], envelope.high[i]);
        }
    }
    envelope = {yaw, pitch, low, high, true, hands};
    xmin = low[0];
    ymin = low[1];
    zmin = low[2];
    xmax = high[0];
    ymax = high[1];
    zmax = high[2];
    float ratio = zoom * std::min({.88f * dest.w / std::max(.000001f, xmax - xmin),
                                   .88f * dest.h / std::max(.000001f, ymax - ymin),
                                   1600.f / std::max(.000001f, zmax - zmin), std::max(dest.w, dest.h)});
    float ox = dest.w / 2 - ratio * (xmin + xmax) / 2, oy = dest.h / 2 - ratio * (ymin + ymax) / 2;
    for (auto &v : points) {
        v.x = ox + v.x * ratio;
        v.y = oy + v.y * ratio;
        v.z = (v.z - (zmin + zmax) / 2) * (1.8f / std::max(.001f, zmax - zmin));
    }
    return p.model(key, camera, dir + "/textures/entity/ysm/player.png", dest, points, subjectEnd,
                   object                 ? object->texture
                   : scene == "@equipped" ? "equipment/atlas.png"
                                          : "");
}
} // namespace ysmui::previewScene
