#include "MenuScreens.h"
#include "preview/ModelPreview.h"
#include "equipment/HandItems.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <set>
#include <utility>
namespace ysmui {
// 游戏主界面的入口。所有输入、快照更新和逐帧绘制由 GameSurface 在菜单锁内调度。
MenuScreens menuScreens;

void MenuScreens::configure(const std::string& dir, Dispatch cb) {
    painter.assets(dir);
    send = cb;
    lastLanguage.clear();
}
void MenuScreens::setEnabled(bool on) {
    enabled = on;
    localHands.watch(enabled && page == "browser");
    if (!on) {
        captured = false;
        pressed = {};
    }
}
void MenuScreens::setText(const std::string& text) {
    if (page == "debug") {
        command = text;
        return;
    }
    query = text;
    catalogPage = 0;
}
void MenuScreens::snapshot(const std::string& json) {
    std::string err;
    J state = J::parse(json, err);
    if (!state.is_object())
        return;
    const auto old = str(data, "active"), oldPath = str(data, "wheelPath");
    data = std::move(state);
    auto active = str(data, "active");
    ids = data["show_model_id_first"].bool_value();
    if (active != old)
        wheelPages.clear();
    if (oldPath != str(data, "wheelPath"))
        wheelPage = wheelPages[str(data, "wheelPath")];
    if (current.empty() || active != old)
        current = active;
    auto lang = zh() ? "zh_cn" : "en_us";
    if (lastLanguage != lang) {
        std::ifstream f(painter.base + "/" + lang + ".json");
        std::string buf((std::istreambuf_iterator<char>(f)), {});
        language = J::parse(buf, err);
        lastLanguage = lang;
    }
    auto msg = str(data, "message");
    if (msg != lastNotice) {
        lastNotice = msg;
        if (!msg.empty())
            toast(msg);
    }
}
void MenuScreens::show(const std::string& s) {
    if (s == "browser" && page == "closed") {
        folder.clear();
        category = "all";
        catalogPage = 0;
        query.clear();
    }
    go(s);
}
bool MenuScreens::visible() { return enabled && page != "closed"; }
bool MenuScreens::back() {
    if (!visible())
        return false;
    if (page == "browser") {
        if (searchFocus) {
            searchFocus = false;
        } else if (!query.empty()) {
            query.clear();
            catalogPage = 0;
        } else if (!folder.empty())
            folderBack();
        else
            closeMenu();
    } else if (page == "forms")
        go("wheel");
    else if (page == "wheel")
        event("wheelBack");
    else if (page == "hudSettings")
        go("settings");
    else if (page == "link")
        go(linkSource);
    else if (page == "author")
        go("info");
    else
        home();
    return true;
}
void MenuScreens::contextLost() { painter.lost(); }
void MenuScreens::draw(int w, int h) {
    if (!enabled || !painter.begin(w, h))
        return;
    ox = std::floor((painter.width - 420) / 2);
    oy = std::floor((painter.height - 235) / 2);
    hits.clear();
    previewBox = {};
    if (page == "closed") {
        auto r = Rect{painter.width - 31, 3, 28, 15};
        button(r, "YSM", [this] { home(); });
    } else {
        if (page != "wheel" && page != "forms")
            painter.fill({0, 0, painter.width, painter.height}, 0xa2101018);
        if (page == "browser")
            drawBrowser();
        else if (page == "textures")
            drawTextures();
        else if (page == "info")
            drawInfo();
        else if (page == "settings" || page == "hudSettings")
            drawSettings();
        else if (page == "wheel" || page == "forms")
            drawWheel();
        else
            otherPage();
        if (captured && !pressed.tooltip.empty() && clockTime() - pressedAt > .45 && dragMode.empty()) {
            float width = std::min(185.f, painter.measure(pressed.tooltip) + 8);
            float x = std::clamp(px + 7, 2.f, painter.width - width - 2), y = std::max(1.f, py - 23);
            painter.fill({x, y, width, 14}, 0xf0100010);
            painter.label(x + 4, y + 3, pressed.tooltip, ink, width - 8);
        }
    }
    loadingNotice();
    painter.end();
}
bool MenuScreens::touch(int action, float x, float y, int w, int h) {
    if (!enabled || w <= 0 || h <= 0 || painter.scale <= 0)
        return false;
    px = x / painter.scale;
    py = y / painter.scale;
    if (action == 0) {
        auto it = std::find_if(hits.rbegin(), hits.rend(),
                               [this](const Hit& i) { return i.rect.contains(px, py); });
        if (searchFocus && (it == hits.rend() || it->role != "editor")) {
            searchFocus = false;
            event("finishEditing");
        }
        captured = page != "closed" || it != hits.rend();
        if (!captured)
            return false;
        pressed = it != hits.rend() ? *it : Hit{};
        pressedAt = clockTime();
        downX = lastX = px;
        downY = lastY = py;
        dragMode.clear();
        if (pressed.role.empty() && !pressed.action && previewBox.contains(px, py))
            dragMode = "preview";
        return true;
    }
    if (!captured)
        return false;
    if (action == 2) {
        if (dragMode == "preview") {
            if (page == "textures" && pan) {
                panX += px - lastX;
                panY += py - lastY;
            } else {
                yaw += (px - lastX) * .028f;
                pitch = std::clamp(pitch + (py - lastY) * .022f, -1.45f, 1.45f);
            }
        }
        lastX = px;
        lastY = py;
        return true;
    }
    if (action == 1) {
        Hit target = pressed;
        captured = false;
        bool moved = std::hypot(px - downX, py - downY) > 8;
        if (target.slide)
            target.slide(px);
        else if (dragMode != "preview") {
            if (target.role == "wheel-sector")
                chooseWheel();
            else if (page == "browser" && moved && box(138, 25, 282, 188).contains(downX, downY))
                catalogPage = std::max(
                    0,
                    catalogPage + ((std::abs(px - downX) > std::abs(py - downY) ? px - downX : py - downY) < 0
                                       ? 1
                                       : -1));
            else if (!moved && target.rect.contains(px, py) && target.action)
                target.action();
        }
        pressed = {};
        dragMode.clear();
        px = py = -1000;
        return true;
    }
    if (action == 3) {
        captured = false;
        pressed = {};
        dragMode.clear();
        return true;
    }
    return true;
}
} // namespace ysmui
