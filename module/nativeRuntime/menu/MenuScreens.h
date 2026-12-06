#pragma once
#include "MenuEvents.h"
#include "Painter.h"
#include "ui_vendor/json11.hpp"
#include <functional>
#include <map>

namespace ysmui {
using J = json11::Json;
class MenuScreens {
  public:
    void configure(const std::string& assetDirectory, Dispatch dispatch);
    void setEnabled(bool enabled);
    void snapshot(const std::string& json);
    void setText(const std::string& fullText);
    void show(const std::string& page);
    bool visible();
    bool back();
    bool touch(int action, float x, float y, int surfaceWidth, int surfaceHeight);
    void draw(int width, int height);
    void contextLost();

  private:
    using Action = std::function<void()>;
    static constexpr uint32_t panel = 0xff222222, flat = 0xff434242, ink = 0xfff3efe0, selected = 0xff1e90ff;
    static constexpr float pi = 3.14159265f;
    Painter painter;
    Dispatch send = nullptr;
    J data, language;
    std::string page = "closed", folder, query, current, category = "all", clip = "idle", command,
                localMessage, lastLanguage;
    std::string lastNotice, notice;
    J authorDetail;
    std::string linkUrl, linkSource;
    std::map<std::string, int> wheelPages;
    bool enabled = false, ids = false, ground = false, searchFocus = false, captured = false, pan = false;
    int catalogPage = 0, skinPage = 0, animationPage = 0, wheelPage = 0, optionPage = 0, toolPage = 0,
        authorPage = 0;
    float ox = 0, oy = 0, px = -1000, py = -1000, downX = 0, downY = 0, lastX = 0, lastY = 0, yaw = -.25f,
          pitch = -.08f, zoom = 1;
    float panX = 0, panY = 0;
    double started = 0, toastUntil = 0, pressedAt = 0;
    struct Hit {
        Rect rect;
        Action action;
        std::string tooltip;
        std::string role;
        std::function<void(float)> slide;
    };
    std::vector<Hit> hits;
    Hit pressed;
    Rect previewBox;
    std::string dragMode;
    struct Card {
        std::string label, id, group;
        bool directory;
    };
    static double clockTime();
    static std::string str(const J& j, const char* key);
    void event(const std::string& op, const std::string& id = "", const std::string& value = "");
    void go(const std::string& s);
    std::string tr(const std::string& key, const std::string& fallback);
    bool zh();
    std::string local(const char* cn, const char* en);
    void hit(Rect r, Action fn, const std::string& tip = "", const std::string& role = "");
    Rect box(float x, float y, float w, float h);
    void button(Rect r, const std::string& label, Action fn, const std::string& tip = "",
                bool active = false);
    void icon(Rect r, int u, int v, Action fn, const std::string& tip, bool active = false);
    void toggle(Rect r, bool checked, const std::string& label, Action fn);
    void stepper(Rect r, const std::string& label, std::function<void()> left, std::function<void()> right);
    void paragraph(Rect r, const std::string& s, uint32_t color = ink);
    static std::string lower(std::string s);
    const J& model(const std::string& id);
    const J& showModel();
    const J& setting(const std::string& id);
    void selectModel(const std::string& id);
    void home();
    void closeMenu();
    void toast(const std::string& s);
    void pageHint(Rect panelArea, const std::string& text);
    std::vector<Card> catalog();
    void wrapName(Rect r, const std::string& s, uint32_t color, bool shadow = true);
    bool portrait(Rect r, const J& m, const std::string& animation, double time, float rotation, float tilt,
                  float magnification, bool card);
    void folderBack();
    void drawBrowser();
    void drawGround(Rect r);
    void drawTextures();
    void drawInfo();
    void controls(Rect r, const J& row, const std::string& op);
    void drawSettings();
    void drawWheel();
    void toolsPage();
    void otherPage();
    void chooseWheel();
    void loadingNotice();
};
extern MenuScreens menuScreens;
} // namespace ysmui
