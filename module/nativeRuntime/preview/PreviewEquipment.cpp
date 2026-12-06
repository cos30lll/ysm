#include "PreviewEquipment.h"
#include "equipment/GripPose.h"
#include <cmath>
#include <memory>
#include <unordered_map>

namespace ysmui::previewScene {
namespace {
struct ItemDisplay {
    float rx, ry, rz, tx, ty, tz, scale;
};
ItemDisplay itemDisplay(const std::string &name, int kind, bool left) {
    auto ends = [&](const std::string &s) {
        return name.size() >= s.size() && name.compare(name.size() - s.size(), s.size(), s) == 0;
    };
    if (kind == 1)
        return {75, left && ends("_stairs") ? -135.f : 45.f, 0, 0, 2.5f, 0, .375f};
    if (kind == 2)
        return {0, 90, 0, 10, 6, left ? 12.f : -4.f, 1};
    if (kind == 3)
        return {0, 60, 0, left ? 3.f : 11.f, 17, left ? 12.f : -2.f, 1};
    if (name == "bow")
        return {-80, left ? -280.f : 260.f, left ? 40.f : -40.f, -1, -2, 2.5f, .9f};
    if (name == "crossbow")
        return {-90, 0, left ? 30.f : -60.f, 2, .1f, -3, .9f};
    if (name == "fishing_rod" || ends("_on_a_stick"))
        return {0, left ? -90.f : 90.f, left ? -55.f : 55.f, 0, 4, 2.5f, .85f};
    if (ends("_sword") || ends("_axe") || ends("_pickaxe") || ends("_hoe") || ends("_shovel") ||
        name == "stick" || name == "debug_stick" || name == "blaze_rod" || name == "bamboo" || name == "bone")
        return {0, left ? 90.f : -90.f, left ? -55.f : 55.f, 0, 4, .5f, .85f};
    return {0, 0, 0, 0, 3, 1, .55f};
}
using ItemMesh = std::vector<MeshVertex>;
void addQuad(ItemMesh &out, const std::array<MeshVertex, 4> &q) {
    for (int i : {0, 1, 2, 0, 2, 3})
        out.push_back(q[i]);
}
void itemSprite(ItemMesh &out, int tile) {
    float size = float(tile);
    for (float z : {-.5f, .5f})
        addQuad(out, {{{{-8, 8, z}, 0, 0, 1},
                       {{8, 8, z}, size, 0, 1},
                       {{8, -8, z}, size, size, 1},
                       {{-8, -8, z}, 0, size, 1}}});
    for (int row = 0; row < tile; ++row)
        for (int strip = 1; strip <= 4; ++strip) {
            bool horizontal = strip <= 2;
            float border = float(row + (strip % 2 == 0));
            float texel = row + .5f;
            float x0 = horizontal ? -8 : 16 * border / size - 8, x1 = horizontal ? 8 : x0;
            float y0 = horizontal ? 8 - 16 * border / size : 8, y1 = horizontal ? y0 : -8;
            float u0 = size * strip + (horizontal ? 0 : texel), u1 = horizontal ? u0 + size : u0;
            float v0 = horizontal ? texel : 0, v1 = horizontal ? v0 : size;
            addQuad(out, {{{{x0, y0, -.5f}, u0, v0, .88f},
                           {{x1, y1, -.5f}, u1, v1, .88f},
                           {{x1, y1, .5f}, u1, v1, .88f},
                           {{x0, y0, .5f}, u0, v0, .88f}}});
        }
}
void blockElement(ItemMesh &out, int tile, float minX, float minY, float maxX, float maxY, bool bottom) {
    constexpr int corners[][4] = {{3, 2, 0, 1}, {6, 7, 5, 4}, {2, 6, 4, 0},
                                  {7, 3, 1, 5}, {2, 3, 7, 6}, {4, 5, 1, 0}};
    constexpr float shade[] = {.86f, .91f, .83f, .88f, 1, .72f};
    for (int face = 0; face < (bottom ? 6 : 5); ++face) {
        std::array<MeshVertex, 4> q;
        for (int j = 0; j < 4; ++j) {
            int c = corners[face][j];
            float x = c & 1 ? maxX : minX, y = c & 2 ? maxY : minY, z = c & 4 ? 16 : 0;
            float u = face == 0 ? 16 - x : face == 2 ? z : face == 3 ? 16 - z : x;
            float v = face == 4 ? z : face == 5 ? 16 - z : 16 - y;
            q[j] = {{x - 8, y - 8, z - 8}, tile * (face + u / 16), tile * v / 16, shade[face]};
        }
        addQuad(out, q);
    }
}
struct ItemCatalog {
    J data;
    std::unordered_map<uint64_t, std::pair<std::string, J>> names;
    explicit ItemCatalog(const std::string &assets) : data(readJson(assets + "/equipment/catalog.json")) {
        for (const auto &entry : data["items"].object_items()) {
            if (entry.second.array_items().empty() || entry.second[0].int_value() < 0)
                continue;
            std::string name = entry.first.substr(entry.first.find(':') + 1);
            auto spec = std::make_pair(name, entry.second);
            names.emplace(worldGrip::nameHash(entry.first.c_str()), spec);
            names.emplace(worldGrip::nameHash(name.c_str()), spec);
        }
    }
    ItemMesh mesh(HandItem id, bool left) const {
        ItemMesh out;
        auto it = names.find(id.name);
        if (it == names.end())
            return out;
        const auto &[name, variants] = it->second;
        const int index = variants[id.aux < variants.array_items().size() ? id.aux : 0].int_value();
        if (index < 0)
            return out;
        const auto &row = data["rows"][index];
        int kind = row[0].int_value(), tile = row[1].int_value();
        if (kind == 0) {
            itemSprite(out, tile);
        } else if (kind == 1) {
            bool stairs = name.size() >= 7 && name.compare(name.size() - 7, 7, "_stairs") == 0;
            blockElement(out, tile, 0, 0, 16, stairs ? 8 : 16, true);
            if (stairs)
                blockElement(out, tile, 8, 8, 16, 16, false);
        } else {
            bool shield = kind == 2;
            PreviewModel entity = readMesh(data[shield ? "shield" : "trident"]);
            for (const auto &bone : entity.bones)
                for (auto vertex : bone.vertices) {
                    Vec3 v = vertex.pos;
                    vertex.pos = {(shield ? 1 : 0) - v.x - 8, v.y - (shield ? 28 : 24) - 8,
                                  (shield ? 1 : 0) - v.z - 8};
                    vertex.u *= tile;
                    vertex.v *= row[4].int_value();
                    out.push_back(vertex);
                }
        }
        const auto d = itemDisplay(name, kind, left);
        const float rad = .01745329252f, side = left ? -1.f : 1.f;
        const float cx = std::cos(d.rx * rad), sx = std::sin(d.rx * rad), cy = std::cos(d.ry * rad),
                    sy = std::sin(d.ry * rad), cz = std::cos(d.rz * rad), sz = std::sin(d.rz * rad);
        const int px = row[2].int_value(), py = row[3].int_value(), aw = data["width"].int_value(),
                  ah = data["height"].int_value();
        for (auto &vertex : out) {
            Vec3 v = vertex.pos;
            float x = d.scale * v.x, y = d.scale * v.y, z = d.scale * v.z;
            float xz = cz * x - side * sz * y, yz = side * sz * x + cz * y, xy = cy * xz + side * sy * z,
                  zy = cy * z - side * sy * xz;
            vertex.pos = {-xy - side * d.tx, -1 + sx * yz + cx * zy + d.tz, -1.6f - cx * yz + sx * zy - d.ty};
            vertex.effectU = vertex.u / tile;
            vertex.effectV = vertex.v / (kind >= 2 ? row[4].int_value() : tile);
            vertex.u = (px + vertex.u) / aw;
            vertex.v = (py + vertex.v) / ah;
        }
        return out;
    }
};
} // namespace

const ItemMesh &heldMesh(const std::string &assets, HandItem id, int side) {
    static std::string source;
    static std::unique_ptr<ItemCatalog> catalog;
    static HandItems current{};
    static std::array<ItemMesh, 2> hands;
    if (!catalog || source != assets) {
        source = assets;
        catalog = std::make_unique<ItemCatalog>(assets);
        current = {};
        hands = {};
    }
    if (id != current[side]) {
        hands[side] = catalog->mesh(id, side != 0);
        current[side] = id;
    }
    return hands[side];
}
} // namespace ysmui::previewScene
