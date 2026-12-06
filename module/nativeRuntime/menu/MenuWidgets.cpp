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
// 绘制公共控件时同步登记触摸区域，弹页或关闭菜单会撤销上一页的区域和焦点。
double MenuScreens::clockTime() {
    return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();
}
std::string MenuScreens::str(const J& j, const char* key) { return j[key].string_value(); }
void MenuScreens::event(const std::string& op, const std::string& id, const std::string& value) {
    if (send)
        send(op, id, value);
}
void MenuScreens::go(const std::string& s) {
    page = s;
    localHands.watch(enabled && s == "browser");
    if (searchFocus)
        event("finishEditing");
    searchFocus = false;
    optionPage = 0;
    toolPage = 0;
    authorPage = 0;
    pressed = {};
    hits.clear();
    previewBox = {};
    if (s == "textures") {
        skinPage = animationPage = 0;
        clip = "idle";
        zoom = 1;
        yaw = -.26f;
        pitch = -.087f;
        panX = panY = 0;
        pan = false;
    }
    if (s == "closed")
        clearPreviewFrames();
    if (s == "wheel")
        wheelPage = wheelPages[str(data, "wheelPath")];
    started = clockTime();
}
std::string MenuScreens::tr(const std::string& key, const std::string& fallback) {
    const auto& s = language["gui.yes_steve_model." + key].string_value();
    return s.empty() ? fallback : s;
}
bool MenuScreens::zh() { return str(data, "lang").compare(0, 2, "zh") == 0; }
std::string MenuScreens::local(const char* cn, const char* en) { return zh() ? cn : en; }
void MenuScreens::hit(Rect r, Action fn, const std::string& tip, const std::string& role) {
    hits.push_back({r, std::move(fn), tip, role, {}});
}
Rect MenuScreens::box(float x, float y, float w, float h) { return {ox + x, oy + y, w, h}; }
void MenuScreens::button(Rect r, const std::string& label, Action fn, const std::string& tip, bool active) {
    painter.fill(r, active ? selected : flat);
    if (r.contains(px, py))
        painter.border(r, ink);
    painter.label(r.x + r.w / 2, r.y + (r.h - 8) / 2, label, ink, r.w - 3, true);
    hit(r, std::move(fn), tip);
}
void MenuScreens::icon(Rect r, int u, int v, Action fn, const std::string& tip, bool active) {
    button(r, "", std::move(fn), tip, active);
    painter.image("icon.png", {r.x + (r.w - 16) / 2, r.y + (r.h - 16) / 2, 16, 16},
                  {u / 256.f, v / 256.f, 16 / 256.f, 16 / 256.f});
}
void MenuScreens::toggle(Rect r, bool checked, const std::string& label, Action fn) {
    Rect square = {r.x, r.y, 18, 18};
    painter.fill(square, 0xff191919);
    painter.border(square, r.contains(px, py) ? ink : 0xffaaaaaa);
    if (checked)
        painter.label(r.x + 9, r.y + 5, "✓", ink, 17, true);
    painter.label(r.x + 23, r.y + 5, label, ink, r.w - 24);
    hit(r, std::move(fn));
}
void MenuScreens::stepper(Rect r, const std::string& label, std::function<void()> left,
                          std::function<void()> right) {
    button({r.x, r.y, 18, r.h}, "<", std::move(left));
    painter.label(r.x + r.w / 2, r.y + (r.h - 8) / 2, label, ink, r.w - 40, true);
    button({r.x + r.w - 18, r.y, 18, r.h}, ">", std::move(right));
}
void MenuScreens::paragraph(Rect r, const std::string& s, uint32_t color) {
    auto lines = painter.lines(s, r.w, int(r.h / 10));
    for (size_t i = 0; i < lines.size(); i++)
        painter.label(r.x, r.y + 10 * i, lines[i], color, r.w);
}
std::string MenuScreens::lower(std::string s) {
    for (char& c : s)
        if (static_cast<unsigned char>(c) < 128)
            c = char(std::tolower(static_cast<unsigned char>(c)));
    return s;
}
const J& MenuScreens::model(const std::string& id) {
    for (auto& m : data["models"].array_items())
        if (str(m, "id") == id)
            return m;
    static const J empty;
    return empty;
}
const J& MenuScreens::showModel() {
    const J& m = model(current);
    if (m.is_object())
        return m;
    const J& active = model(str(data, "active"));
    if (active.is_object())
        return active;
    return data["models"][0];
}
void MenuScreens::selectModel(const std::string& id) {
    current = id;
    started = clockTime();
    event("select", id);
}
void MenuScreens::home() {
    go("browser");
    event("open");
}
void MenuScreens::closeMenu() {
    go("closed");
    event("close");
}
void MenuScreens::toast(const std::string& s) {
    notice = s;
    toastUntil = clockTime() + 3.5;
}
void MenuScreens::pageHint(Rect panelArea, const std::string& text) {
    painter.label(panelArea.x + panelArea.w / 2, panelArea.y + panelArea.h / 2 - 4, text, 0xffaaaaaa,
                  panelArea.w - 4, true);
}
} // namespace ysmui
