#include "MenuScreens.h"
#include "preview/ModelPreview.h"
#include "equipment/HandItems.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <sstream>
#include <set>
#include <utility>
namespace ysmui {
// 设置、动作轮盘及工具页把用户操作交给 Java 控制器，下一次快照再刷新控件。
void MenuScreens::controls(Rect r, const J& row, const std::string& op) {
    const auto label = str(row, "label"), id = str(row, "id"), type = str(row, "type");
    if (type == "toggle") {
        bool val = row["value"].bool_value();
        toggle(r, val, label, [this, op, id, val] { event(op, id, val ? "false" : "true"); });
        return;
    }
    if (type == "option") {
        std::string value = str(row, "choice");
        toggle(r, row["checked"].bool_value(), label, [this, id, op, value] { event(op, id, value); });
        return;
    }
    if (type == "range") {
        float lo = row["min"].number_value(), hi = row["max"].number_value(),
              val = row["value"].number_value();
        float step = row["step"].is_number() ? row["step"].number_value() : 1;
        if (step <= 0 || hi <= lo)
            return;
        auto proposed = [r, lo, hi, step](float x) {
            return std::clamp(
                lo + std::round((hi - lo) * std::clamp((x - r.x) / r.w, 0.f, 1.f) / step) * step, lo, hi);
        };
        if (captured && pressed.role == "slider/" + id)
            val = proposed(px);
        painter.fill(r, 0xff282828);
        painter.border(r, 0xff818181);
        float f = (val - lo) / (hi - lo);
        painter.fill({r.x + 1 + (r.w - 7) * f, r.y + 1, 6, r.h - 2}, 0xff9e9e9e);
        std::ostringstream num;
        num.precision(4);
        num << val;
        painter.label(r.x + r.w / 2, r.y + (r.h - 8) / 2, label + "  " + num.str(), ink, r.w - 9, true);
        hit(r, {}, str(row, "description"), "slider/" + id);
        hits.back().slide = [this, op, id, proposed](float x) {
            std::ostringstream n;
            n.precision(8);
            n << proposed(x);
            event(op, id, n.str());
        };
    } else
        button(r, label, [this, op, id] { event(op, id, "1"); });
}
const J& MenuScreens::setting(const std::string& id) {
    for (const auto& row : data["settings"].array_items())
        if (str(row, "id") == id)
            return row;
    static const J empty;
    return empty;
}
void MenuScreens::drawSettings() {
    bool hud = page == "hudSettings";
    button(box(5, -10, 80, 18), tr("model.return", "Back"), [this, hud] {
        if (hud)
            go("settings");
        else
            home();
    });
    if (hud) {
        int y = 20;
        for (const auto& row : data["settings"].array_items()) {
            if (str(row, "id").compare(0, 4, "hud_") == 0) {
                controls(box(5, y, 320, 18), row, "setting");
                y += 25;
            }
        }
        return;
    }
    if (setting("volume").is_object()) {
        auto volume = setting("volume").object_items();
        volume["label"] = tr("config.sound_volume", "Volume");
        controls(box(5, 12, 320, 18), J(volume), "setting");
    }
    const std::pair<const char*, const char*> flags[] = {
        {"body", "disable_self_model"},
        {"print_animation_roulette_msg", "print_animation_roulette_msg"},
        {"arms", "disable_self_hands"},
        {"hud", "disable_player_render"},
        {"projectiles", "disable_projectile_model"},
        {"vehicles", "disable_vehicle_model"}};
    int y = 35;
    for (auto& flag : flags) {
        const char *id = flag.first, *key = flag.second;
        const auto& row = setting(id);
        if (!row.is_object())
            continue;
        bool value = row["value"].bool_value(), positive = std::string(id) == "print_animation_roulette_msg";
        toggle(box(5, y, 410, 18), positive ? value : !value,
               tr(std::string("config.") + key, str(row, "label")),
               [this, id, value] { event("setting", id, value ? "false" : "true"); });
        y += 22;
    }
    int position = setting("loading_state_position")["value"].int_value();
    toggle(box(5, y, 410, 18), position == 6,
           tr("config.disable_loading_state_screen", "Hide loading status"),
           [this, position] { event("setting", "loading_state_position", position == 6 ? "1" : "6"); });
    y += 23;
    if (position != 6) {
        static const char* names[] = {"TOP_LEFT",     "TOP_CENTER",    "TOP_RIGHT",
                                      "BOTTOM_RIGHT", "BOTTOM_CENTER", "BOTTOM_LEFT"};
        position = std::clamp(position, 0, 5);
        button(box(5, y, 100, 20), names[position], [this, position] {
            event("setting", "loading_state_position", std::to_string((position + 1) % 6));
        });
        painter.label(ox + 110, oy + y + 6, tr("config.loading_state_position", "Loading status position"),
                      ink, 300);
        y += 25;
    }
    button(box(5, y, 150, 20), local("小人位置和大小", "HUD position and size"),
           [this] { go("hudSettings"); });
}
void MenuScreens::drawWheel() {
    float cx = painter.width / 2 - 70, cy = painter.height / 2 - 8;
    auto& wheel = data["wheel"].array_items();
    int pages = std::max(1, int(wheel.size() + 7) / 8);
    wheelPage = std::clamp(wheelPage, 0, pages - 1);
    int count = std::min(8, int(wheel.size()) - wheelPage * 8);
    float dx = px - cx, dy = py - cy, angle = std::atan2(dy, dx);
    if (angle < 0)
        angle += 2 * pi;
    float rr = std::hypot(dx, dy);
    if (!count)
        painter.label(cx, cy - 27, local("当前模型没有动作", "No authored actions"), ink, 118, true);
    for (int i = 0; i < count; i++) {
        const J& row = wheel[wheelPage * 8 + i];
        const float a = i * pi / 4 + pi / 90, b = (i + 1) * pi / 4 - pi / 90;
        bool inner = str(row, "kind") == "form" || row["config"].bool_value();
        bool hover = angle >= i * pi / 4 && angle < (i + 1) * pi / 4 &&
                     ((rr > 50 && rr < 100) || (inner && rr > 20 && rr < 50));
        painter.fan(cx, cy, a, b, 25, hover ? 115 : 105, hover ? 0xf0ffb100 : 0x90000000);
        if (inner)
            painter.fan(cx, cy, a, b, hover && rr < 50 ? 15 : 25, 50,
                        hover && rr < 50 ? 0xf000ceff : 0x7000ceff);
        float theta = (a + b) / 2, x = cx + 65 * std::cos(theta), y = cy + 65 * std::sin(theta);
        if (inner)
            painter.label(cx + 35 * std::cos(theta), cy + 35 * std::sin(theta) - 4, "⚙", 0xffffaa00, 16,
                          true);
        auto txt = painter.lines(str(row, "label"), 49, 3);
        y -= txt.size() * 4;
        for (const auto& l : txt) {
            painter.label(x, y, l, str(row, "kind") == "group" ? 0xffff5555 : ink, 50, true);
            y += 9;
        }
    }
    // 抬起手指时按圆形扇区判断选项，与桌面版鼠标选择使用相同边界。
    hit({cx - 115, cy - 115, 230, 230}, [] {}, {}, "wheel-sector");
    button({cx - 16, cy - 9, 32, 18},
           tr(data["locked"].bool_value() ? "roulette.lock_on" : "roulette.lock_off", "Lock"),
           [this] { event("wheel", "lock"); });
    button({cx + 125, cy - 102, 30, 30}, "<",
           [this] { wheelPages[str(data, "wheelPath")] = wheelPage = std::max(0, wheelPage - 1); });
    button({cx + 240, cy - 102, 30, 30}, ">", [this, pages] {
        wheelPages[str(data, "wheelPath")] = wheelPage = std::min(pages - 1, wheelPage + 1);
    });
    painter.fill({cx + 157, cy - 87, 81, 15}, 0xcf000000);
    painter.label(cx + 197, cy - 83, std::to_string(wheelPage + 1) + "/" + std::to_string(pages), 0xff55ffff,
                  78, true);
    painter.label(cx + 197, cy - 100,
                  str(data, "wheelPath").empty() ? local("路径：根目录", "Path: Root")
                                                 : str(data, "wheelPath"),
                  ink, 84, true);
    button({cx + 125, cy - 70, 145, 22}, tr("model.return", "Back"), [this] {
        if (page == "forms")
            go("wheel");
        else
            event("wheelBack");
    });
    if (page == "forms") {
        std::vector<J> rows;
        for (const auto& form : data["forms"].array_items()) {
            if (str(form, "type") != "radio") {
                rows.push_back(form);
                continue;
            }
            auto& options = form["items"].array_items();
            for (size_t i = 0; i < options.size(); i++)
                rows.emplace_back(J::object{{"id", str(form, "id")},
                                            {"type", "option"},
                                            {"label", str(form, "label") + " · " + options[i].string_value()},
                                            {"checked", int(i) == form["value"].int_value()},
                                            {"choice", std::to_string(i)}});
        }
        int pagesForm = std::max(1, int(rows.size() + 6) / 7);
        optionPage = std::clamp(optionPage, 0, pagesForm - 1);
        for (int i = 0; i < 7 && optionPage * 7 + i < int(rows.size()); i++)
            controls({cx + 125, cy - 46 + i * 22, 114, 19}, rows[optionPage * 7 + i], "form");
        button({cx + 242, cy - 46, 28, 60}, "↑", [this] { optionPage = std::max(0, optionPage - 1); });
        button({cx + 242, cy + 50, 28, 60}, "↓",
               [this, pagesForm] { optionPage = std::min(pagesForm - 1, optionPage + 1); });
    } else
        button({cx + 125, cy + 90, 145, 20}, local("停止动作", "Stop action"),
               [this] { event("wheel", "stop"); });
}
void MenuScreens::toolsPage() {
    button(box(8, 2, 80, 18), tr("model.return", "Back"), [this] { home(); });
    auto& rows = data["tools"].array_items();
    int pages = std::max(1, int(rows.size() + 9) / 10);
    for (int i = 0; i < 10 && toolPage * 10 + i < int(rows.size()); i++) {
        auto row = rows[toolPage * 10 + i];
        button(box(65 + (i % 2) * 147, 38 + (i / 2) * 31, 140, 24), str(row, "label"),
               [this, row] { event("tool", str(row, "id"), str(showModel(), "id")); });
    }
    if (pages > 1)
        stepper(
            box(155, 207, 110, 18), std::to_string(toolPage + 1) + "/" + std::to_string(pages),
            [this] { toolPage = std::max(0, toolPage - 1); },
            [this, pages] { toolPage = std::min(pages - 1, toolPage + 1); });
}
void MenuScreens::otherPage() {
    painter.fill(box(0, 0, 420, 235), panel);
    if (page == "tools") {
        toolsPage();
        return;
    }
    if (page == "debug") {
        button(box(7, 5, 64, 18), tr("model.return", "Back"), [this] { home(); });
        paragraph(box(10, 31, 399, 164), str(data, "debug"));
        button(box(8, 204, 330, 22), command.empty() ? "/ysmclient molang execute q.life_time" : command,
               [this] {
                   searchFocus = true;
                   event("keyboard", "command", command);
               });
        button(box(343, 204, 69, 22), local("执行", "Execute"), [this] {
            if (!command.empty())
                event("command", "", command);
        });
        return;
    }
    if (page == "folder") {
        paragraph(box(10, 38, 400, 150), tr("open_model_folder.tips", ""));
        painter.label(ox + 10, oy + 161, "Download/YSM", ink, 400);
        button(box(55, 180, 150, 20), tr("open_model_folder.open", "Open model folder"),
               [this] { event("tool", "storage"); });
        button(box(215, 180, 150, 20), tr("model.return", "Back"), [this] { home(); });
        return;
    }
    if (page == "import") {
        button(box(10, 7, 80, 18), tr("model.return", "Back"), [this] { home(); });
        button(box(95, 62, 230, 23), local("导入模型文件", "Import model file"),
               [this] { event("importFile"); });
        button(box(95, 91, 230, 23), local("导入作者目录", "Import author directory"),
               [this] { event("importDirectory"); });
        button(box(95, 120, 230, 23), local("浏览游戏存储", "Open model directory"),
               [this] { event("tool", "storage"); });
        button(box(95, 151, 230, 23), local("使用声明", "Disclaimer"), [this] { go("disclaimer"); });
        return;
    }
    if (page == "author") {
        painter.label(ox + 18, oy + 12, str(authorDetail, "name"));
        paragraph(box(18, 33, 380, 95), str(authorDetail, "comment"));
        int index = 0;
        for (const auto& entry : authorDetail["contact"].object_items()) {
            auto url = entry.second.string_value();
            if (index >= 6)
                break;
            button(box(18 + (index % 3) * 128, 137 + (index / 3) * 28, 120, 22), entry.first, [this, url] {
                linkUrl = url;
                linkSource = "author";
                go("link");
            });
            index++;
        }
        button(box(165, 206, 90, 21), tr("model.return", "Back"), [this] { go("info"); });
        return;
    }
    if (page == "link") {
        paragraph(box(18, 32, 380, 100), linkUrl);
        button(box(80, 163, 115, 22), local("打开链接", "Open link"), [this] {
            auto url = linkUrl;
            go(linkSource);
            event("link", url);
        });
        button(box(222, 163, 115, 22), tr("model.return", "Back"), [this] { go(linkSource); });
        return;
    }
    std::string message = page == "author"       ? localMessage
                          : page == "download"   ? "Coming Soooooooooooooooooooooooooon™"
                          : page == "disclaimer" ? tr("disclaimer.text", "")
                                                 : str(data, "message");
    paragraph(box(17, 29, 386, 160), message);
    button(box(165, 206, 90, 21), tr("model.return", "Back"), [this] {
        if (page == "author")
            go("info");
        else
            home();
    });
}
void MenuScreens::chooseWheel() {
    float x = px - (painter.width / 2 - 70), y = py - (painter.height / 2 - 8), r = std::hypot(x, y);
    float a = std::atan2(y, x);
    if (a < 0)
        a += 2 * pi;
    int segment = int(a / (pi / 4));
    if (r <= 20 || r >= 100)
        return;
    int index = wheelPage * 8 + segment;
    const J& row = data["wheel"][index];
    if (!row.is_object())
        return;
    auto kind = str(row, "kind");
    if (r < 50 && kind != "form" && !row["config"].bool_value())
        return;
    bool form = kind == "form" || r < 50;
    if (!form && kind == "action" && data["ready"].bool_value() &&
        setting("print_animation_roulette_msg")["value"].bool_value()) {
        std::string message = str(language, "message.yes_steve_model.model.animation_roulette.play");
        auto at = message.find("%s");
        if (at != std::string::npos)
            message.replace(at, 2, str(row, "label"));
        toast(message);
    }
    event("wheel", str(row, "id"), form ? "form" : "");
}
void MenuScreens::loadingNotice() {
    if (data["busy"].bool_value()) {
        int position = setting("loading_state_position")["value"].is_number()
                           ? setting("loading_state_position")["value"].int_value()
                           : 1;
        if (position >= 0 && position < 6) {
            std::string label = tr("sync_hint.title", "YSM ") + tr(data["models"].array_items().empty()
                                                                       ? "catalog_progress.discovering"
                                                                       : "catalog_progress.finalizing",
                                                                   "Loading");
            float width = std::min(220.f, painter.measure(label) + 12);
            float x = position == 0 || position == 5   ? 8
                      : position == 2 || position == 3 ? painter.width - width - 8
                                                       : (painter.width - width) / 2;
            float y = position < 3 ? 8 : painter.height - 26;
            painter.fill({x, y, width, 15}, 0xd0242424);
            painter.label(x + 6, y + 4, label, 0xffffaa00, width - 10);
        }
    }
    if (clockTime() >= toastUntil || notice.empty())
        return;
    auto lines = painter.lines(notice, std::min(360.f, painter.width - 30), 2);
    float max = 1;
    for (auto& line : lines)
        max = std::max(max, painter.measure(line));
    float x = (painter.width - max) / 2, y = painter.height - 14 - 9 * lines.size();
    painter.fill({x - 5, y - 3, max + 10, 6 + 9.f * lines.size()}, 0xd0000000);
    for (size_t i = 0; i < lines.size(); i++)
        painter.label(x, y + 9 * i, lines[i]);
}
} // namespace ysmui
