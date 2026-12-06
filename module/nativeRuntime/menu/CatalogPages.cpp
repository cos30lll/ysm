#include "MenuScreens.h"
#include "version/GameVersion.h"
#include "preview/ModelPreview.h"
#include "equipment/HandItems.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <set>
#include <utility>
namespace ysmui {
// 模型目录、外观与作者资料共享当前选中项，浏览翻页仅改变界面状态。
std::vector<MenuScreens::Card> MenuScreens::catalog() {
    std::vector<Card> dirs, models;
    std::set<std::string> seenDirs, seenModels;
    const std::string needle = lower(query);
    for (const auto& m : data["models"].array_items()) {
        std::string family = str(m, "family"), path = str(m, "path");
        if (path.empty())
            path = family;
        std::string title = str(m, "name"), id = str(m, "id");
        if (category == "star" && !m["favorite"].bool_value())
            continue;
        if (!needle.empty()) {
            char prefix = needle.front();
            std::string haystack;
            if (prefix == '#') {
                if (category == "all")
                    for (size_t end = path.find('/'); end != std::string::npos;
                         end = path.find('/', end + 1)) {
                        std::string group = path.substr(0, end);
                        if (lower(group).find(needle.substr(1)) == std::string::npos ||
                            !seenDirs.insert(group).second)
                            continue;
                        size_t parent = group.rfind('/');
                        dirs.push_back(
                            {group.substr(parent == std::string::npos ? 0 : parent + 1), "", group, true});
                    }
                continue;
            }
            if (prefix == '@')
                haystack = str(m, "author");
            else
                haystack = title + " " + family + " " + path + " " + str(m, "author") + " " +
                           str(m, "description") + " " + str(m, "texture");
            const std::string term = (prefix == '@' || prefix == '#') ? needle.substr(1) : needle;
            if (lower(haystack).find(term) == std::string::npos)
                continue;
        } else if (category == "all") {
            std::string prefix = folder.empty() ? "" : folder + "/";
            if (path.compare(0, prefix.size(), prefix) != 0)
                continue;
            auto rest = path.substr(prefix.size());
            auto slash = rest.find('/');
            if (slash != std::string::npos) {
                std::string dir = prefix + rest.substr(0, slash);
                if (seenDirs.insert(dir).second)
                    dirs.push_back({rest.substr(0, slash), "", dir, true});
                continue;
            }
        }
        if (seenModels.insert(family).second) {
            std::string name = ids ? path : title;
            const J& active = model(str(data, "active"));
            if (str(active, "family") == family)
                id = str(active, "id");
            models.push_back({name, id, family, false});
        }
    }
    dirs.insert(dirs.end(), models.begin(), models.end());
    return dirs;
}
void MenuScreens::wrapName(Rect r, const std::string& s, uint32_t color, bool shadow) {
    auto lines = painter.lines(s, 45, 2);
    float y = r.y + r.h - (lines.size() > 1 ? 19 : 15);
    for (const auto& line : lines) {
        painter.label(r.x + r.w / 2, y, line, color, r.w - 3, true, shadow);
        y += 9;
    }
}
bool MenuScreens::portrait(Rect r, const J& m, const std::string& animation, double time, float rotation,
                           float tilt, float magnification, bool card) {
    if (!m.is_object())
        return false;
    std::string dir = str(m, "dir");
    if (card) {
        painter.image(dir + "/presentation/background", r);
    }
    Rect image = r;
    if (card) {
        image.y += 2;
        image.h -= 18;
    }
    bool drawn = preview(painter, m, image, animation, time, rotation, tilt, magnification, send);
    if (!drawn)
        pageHint(image, "…");
    if (card) {
        painter.image(dir + "/presentation/foreground", r);
    }
    return drawn;
}
void MenuScreens::folderBack() {
    auto slash = folder.rfind('/');
    folder = slash == std::string::npos ? "" : folder.substr(0, slash);
    catalogPage = 0;
}
void MenuScreens::drawBrowser() {
    auto& m = showModel();
    painter.fill(box(0, 0, 135, 235), panel);
    painter.fill(box(138, 0, 282, 235), panel);
    painter.fill(box(351, 7, 1, 14), ink);
    toggle(box(5, -22, 136, 20), ids, tr("show_model_id_first", "Show model ID first"), [this] {
        ids = !ids;
        event("setting", "show_model_id_first", ids ? "true" : "false");
    });
    if (!folder.empty()) {
        painter.label(ox + 142, oy - 12, folder, 0xffaaaaaa, 220);
        icon(box(110, 27, 20, 20), 0, 32, [this] { folderBack(); }, tr("model.return", "Back"));
    }
    button(box(400, -21, 20, 17), "×", [this] { closeMenu(); }, tr("close", "Close"));
    icon(box(5, 5, 20, 20), 80, 16, [this] { go("info"); }, tr("model.info", "Details"));
    icon(box(28, 5, 79, 20), 32, 16, [this] { go("textures"); }, tr("model.texture", "Textures"));
    auto id = str(m, "id");
    bool star = m["favorite"].bool_value();
    icon(
        box(110, 5, 20, 20), star ? 16 : 0, 0,
        [this, id, star] { event("favorite", id, star ? "false" : "true"); }, tr("star_models", "Favorites"));
    for (const auto& cat :
         std::vector<std::tuple<float, int, std::string, std::string>>{{328, 32, "all", "all_models"},
                                                                       {308, 48, "auth", "auth_models"},
                                                                       {288, 0, "star", "star_models"}}) {
        const auto key = std::get<2>(cat);
        icon(
            box(std::get<0>(cat), 5, 18, 18), std::get<1>(cat), 0,
            [this, key] {
                category = key;
                folder.clear();
                catalogPage = 0;
            },
            tr(std::get<3>(cat), key), category == key);
    }
    icon(
        box(357, 5, 18, 18), 80, 0, [this] { go("folder"); },
        tr("open_model_folder.open", "Model directory"));
    icon(box(377, 5, 18, 18), 0, 16, [this] { go("download"); }, tr("download", "Downloads"));
    icon(box(397, 5, 18, 18), 16, 16, [this] { go("settings"); }, tr("config", "Settings"));
    Rect search = box(143, 5, 142, 18);
    painter.fill(search, 0xff000000);
    painter.border(search, searchFocus ? ink : 0xffaaaaaa);
    painter.label(search.x + 4, search.y + 5, query.empty() ? tr("search", "Search models…") : query,
                  query.empty() ? 0xff777777 : ink, 135);
    hit(
        search,
        [this] {
            searchFocus = true;
            event("keyboard", "search", query);
        },
        tr("search.tip", "Search"), "editor");
    previewBox = box(4, 30, 127, 187);
    portrait(previewBox, m, "@equipped", clockTime() - started, yaw, pitch, zoom, false);
    painter.label(ox + 2, oy + 226, gameVersion.version, 0xff666666, 60);
    auto cards = catalog();
    int pages = std::max(1, int(cards.size() + 9) / 10);
    catalogPage = std::clamp(catalogPage, 0, pages - 1);
    for (int i = 0; i < 10 && catalogPage * 10 + i < int(cards.size()); i++) {
        Card card = cards[catalogPage * 10 + i];
        Rect r = box(143 + 55 * (i % 5), 28 + 93 * (i / 5), 52, 90);
        painter.fill(r, card.directory ? 0xff9b51e0 : flat);
        if (card.directory) {
            painter.image("default_pack_icon.png", r);
            wrapName(r, card.label, 0xff555555, false);
        } else {
            const J& item = model(card.id);
            portrait(r, item, "@default", r.contains(px, py) ? clockTime() - started : 0, -.17f, .03f, 1,
                     true);
            wrapName(r, card.label, ink);
            if (item["favorite"].bool_value())
                painter.image("icon.png", {r.x + r.w - 14, r.y, 16, 16},
                              {16 / 256.f, 0, 16 / 256.f, 16 / 256.f});
        }
        if (r.contains(px, py))
            painter.border(r, card.directory ? 0xffe1bee7 : ink);
        hit(
            r,
            [this, card] {
                if (card.directory) {
                    folder = card.group;
                    query.clear();
                    catalogPage = 0;
                } else
                    selectModel(card.id);
            },
            card.label, "card");
    }
    if (cards.empty())
        pageHint(box(143, 28, 272, 180), data["busy"].bool_value()
                                             ? local("加载模型…", "Loading…")
                                             : local("没有匹配的模型", "No matching models"));
    button(box(198, 215, 52, 14), tr("pre_page", "Previous"),
           [this] { catalogPage = std::max(0, catalogPage - 1); });
    button(box(308, 215, 52, 14), tr("next_page", "Next"),
           [this, pages] { catalogPage = std::min(pages - 1, catalogPage + 1); });
    painter.label(ox + 279, oy + 219, std::to_string(catalogPage + 1) + "/" + std::to_string(pages), ink, 53,
                  true);
    button(box(138, 239, 66, 16), local("动作", "Actions"), [this] { event("wheel"); });
    button(box(207, 239, 66, 16), local("导入模型", "Import"), [this] { go("import"); });
    button(box(276, 239, 73, 16), local("创作者工具", "Creator tools"), [this] { go("tools"); });
    button(box(352, 239, 68, 16), local("恢复原版", "Reset model"), [this] {
        current.clear();
        event("restore");
    });
}
void MenuScreens::drawGround(Rect r) {
    using Point = std::array<float, 3>;
    struct Face {
        std::array<std::array<float, 2>, 4> screen;
        float depth;
        const char* image;
        uint32_t tint;
    };
    std::vector<Face> faces;
    const float sy = std::sin(yaw), cy = std::cos(yaw), sp = std::sin(pitch - .17f),
                cp = std::cos(pitch - .17f);
    auto face = [&](const std::array<Point, 4>& corners, const char* image, uint32_t color) {
        Face f{{}, 0, image, color};
        float unit = std::min(r.w, r.h) * .245f * zoom;
        for (int i = 0; i < 4; i++) {
            auto [x, y, z] = corners[i];
            float ahead = -x * sy + z * cy;
            f.screen[i] = {r.x + r.w * .5f + unit * (x * cy + z * sy),
                           r.y + r.h * .92f + unit * (-y * cp + ahead * sp)};
            f.depth += ahead * cp + y * sp;
        }
        faces.push_back(f);
    };
    for (int i = 0; i < 3; i++)
        for (int j = 0; j < 3; j++) {
            float x = i - 1.5f, z = j - 1.5f;
            Point a{x, 0, z}, b{x + 1, 0, z}, c{x + 1, 0, z + 1}, d{x, 0, z + 1};
            Point A{x, -1, z}, B{x + 1, -1, z}, C{x + 1, -1, z + 1}, D{x, -1, z + 1};
            face({a, b, c, d}, "grass_carried.png", 0xffffffff);
            if (i == 0)
                face({d, a, A, D}, "grass_side_carried.png", 0xffcccccc);
            if (i == 2)
                face({b, c, C, B}, "grass_side_carried.png", 0xffcccccc);
            if (j == 0)
                face({a, b, B, A}, "grass_side_carried.png", 0xffeeeeee);
            if (j == 2)
                face({c, d, D, C}, "grass_side_carried.png", 0xffeeeeee);
        }
    for (int i = 0; i < 2; i++) {
        const char* name = i ? "flower_tulip_red.png" : "tallgrass.png";
        uint32_t color = i ? 0xffffffff : 0xff84ae55;
        float z = i - .5f;
        face({Point{.5, 1, z}, Point{1.5, 1, z + 1}, Point{1.5, 0, z + 1}, Point{.5, 0, z}}, name, color);
        face({Point{1.5, 1, z}, Point{.5, 1, z + 1}, Point{.5, 0, z + 1}, Point{1.5, 0, z}}, name, color);
    }
    std::stable_sort(faces.begin(), faces.end(),
                     [](const Face& a, const Face& b) { return a.depth > b.depth; });
    for (const auto& f : faces)
        painter.imageQuad(f.image, f.screen, f.tint);
}
void MenuScreens::drawTextures() {
    const J& m = showModel();
    std::vector<J> skins;
    for (const auto& s : data["models"].array_items())
        if (str(s, "family") == str(m, "family"))
            skins.push_back(s);
    painter.fill(box(0, 22, 90, 213), panel);
    painter.fill(box(93, 0, 206, 235), panel);
    painter.fill(box(302, 0, 118, 235), panel);
    button(box(5, 0, 80, 18), tr("model.return", "Back"), [this] { home(); });
    icon(box(245, 2, 16, 16), 64, 0, [this] { ground = !ground; }, tr("model.ground", "Ground"), ground);
    icon(
        box(263, 2, 16, 16), 48, 16,
        [this] {
            zoom = 1;
            yaw = -.26f;
            pitch = -.087f;
            panX = panY = 0;
        },
        tr("model.reset", "Reset"));
    icon(
        box(281, 2, 16, 16), 64, 16,
        [this] {
            clip = "idle";
            started = clockTime();
        },
        local("待机", "Idle"));
    previewBox = box(95, 22, 202, 209);
    painter.clip(previewBox);
    Rect positioned = previewBox;
    positioned.x += panX;
    positioned.y += panY;
    if (ground)
        drawGround(positioned);
    double now = clockTime();
    double elapsed = started > 0 ? now - started : 0;
    if (clip != "idle" && started > 0) {
        double length = previewDuration(m, clip);
        if (length > 0 && elapsed >= length) {
            clip = "idle";
            started = now;
            elapsed = 0;
        }
    }
    if (portrait(positioned, m, clip, elapsed, yaw, pitch, zoom, false) && started == 0)
        started = now;
    painter.unclip();
    auto animations = previewClips(m);
    int ap = std::max(1, int(animations.size() + 10) / 11);
    animationPage = std::clamp(animationPage, 0, ap - 1);
    for (int i = 0; i < 11 && 11 * animationPage + i < int(animations.size()); i++) {
        std::string name = animations[11 * animationPage + i];
        auto key = name;
        std::replace(key.begin(), key.end(), ':', '.');
        button(
            box(5, 27 + 17 * i, 80, 16), tr("texture.button." + key, name),
            [this, name] {
                clip = name;
                started = 0;
            },
            name, clip == name);
    }
    stepper(
        box(11, 214, 68, 16), std::to_string(animationPage + 1) + "/" + std::to_string(ap),
        [this] { animationPage = std::max(0, animationPage - 1); },
        [this, ap] { animationPage = std::min(ap - 1, animationPage + 1); });
    const int count = std::max(1, int(skins.size() + 3) / 4);
    skinPage = std::clamp(skinPage, 0, count - 1);
    for (int i = 0; i < 4 && skinPage * 4 + i < int(skins.size()); i++) {
        auto& item = skins[skinPage * 4 + i];
        Rect r = box(306 + (i % 2) * 56, 5 + (i / 2) * 104, 52, 99);
        painter.fill(r, flat);
        portrait(r, item, "idle", 0, -.17f, .03f, 1, true);
        wrapName(r, str(item, "texture"), ink);
        auto id = str(item, "id");
        if (id == current || r.contains(px, py))
            painter.border(r, ink);
        hit(r, [this, id] { selectModel(id); });
    }
    stepper(
        box(321, 213, 80, 18), std::to_string(skinPage + 1) + "/" + std::to_string(count),
        [this] { skinPage = std::max(0, skinPage - 1); },
        [this, count] { skinPage = std::min(count - 1, skinPage + 1); });
    button(box(94, 239, 22, 15), "−", [this] { zoom = std::max(.25f, zoom / 1.2f); });
    button(box(119, 239, 22, 15), "+", [this] { zoom = std::min(4.f, zoom * 1.2f); });
    button(
        box(144, 239, 53, 15), local("平移", "Pan"), [this] { pan = !pan; }, local("拖动平移", "Drag to pan"),
        pan);
}
void MenuScreens::drawInfo() {
    const J& m = showModel();
    const std::string family = str(m, "family");
    const J& authors = m["authors"];
    button(box(2, 25, 18, 100), "<", [this] { authorPage = std::max(0, authorPage - 1); });
    int pages = std::max(1, int(authors.array_items().size() + 4) / 5);
    button(box(400, 25, 18, 100), ">", [this, pages] { authorPage = std::min(pages - 1, authorPage + 1); });
    for (int i = 0; i < 5; i++) {
        float x = 25 + 75 * i;
        Rect r = box(x, 15, 70, 130);
        painter.fill(r, r.contains(px, py) ? 0x8f306bac : 0x8f434242);
        const J& a = authors[5 * authorPage + i];
        std::string name = str(a, "name");
        if (name.empty() && authors.array_items().empty() && i == 0)
            name = str(m, "author");
        if (name.empty()) {
            pageHint(r, "......");
            continue;
        }
        auto avatar = str(a, "avatar");
        if (avatar.empty())
            avatar = "default_avatar.png";
        painter.image("default_avatar.png", box(x + 3, 18, 64, 64));
        painter.image(avatar, box(x + 3, 18, 64, 64));
        painter.label(ox + x + 35, oy + 88, name, 0xffffaa00, 66, true);
        painter.label(ox + x + 35, oy + 97, str(a, "role"), 0xff55ff55, 66, true);
        paragraph(box(x + 3, 110, 64, 35), str(a, "comment"));
        if (!str(a, "comment").empty() || !a["contact"].object_items().empty())
            hit(
                r,
                [this, a] {
                    authorDetail = a;
                    localMessage = str(a, "comment");
                    go("author");
                },
                str(a, "comment"));
    }
    paragraph(box(7, 147, 294, 68), str(m, "description"), ink);
    painter.label(ox + 7, oy + 221, str(m, "license"), 0xffaaaaaa, 290);
    int y = 150;
    for (const auto& entry : m["link"].object_items()) {
        if (y >= 200)
            break;
        std::string url = entry.second.string_value();
        button(box(310, y, 85, 20), tr("url." + entry.first, entry.first), [this, url] {
            linkUrl = url;
            linkSource = "info";
            go("link");
        });
        y += 25;
    }
    button(box(310, y, 85, 20), tr("model.return", "Back"), [this] { home(); });
}
} // namespace ysmui
