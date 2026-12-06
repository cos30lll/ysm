#include "HomeScreen.h"
#include <algorithm>
#include <cmath>

namespace launcher {
HomeScreen::HomeScreen(ANativeWindow *w, std::u32string version) : window(w), gameLabel(U"Minecraft") {
    if (!version.empty())
        gameLabel += U" " + version;
    gameLabel += U"  /  ARM64";
}

void HomeScreen::bevel(Rect r, uint32_t face, uint32_t light, uint32_t dark) {
    fill(r, 0x0d0e11);
    fill({r.x + 1, r.y + 1, r.w - 2, r.h - 2}, dark);
    fill({r.x + 1, r.y + 1, r.w - 3, r.h - 3}, light);
    fill({r.x + 2, r.y + 2, r.w - 4, r.h - 4}, face);
}

void HomeScreen::drawFrame(bool enabled, int status, int pressed, int focus) {
    EGLint w = 0, h = 0;
    if (!eglMakeCurrent(display, surface, surface, context))
        return;
    eglQuerySurface(display, surface, EGL_WIDTH, &w);
    eglQuerySurface(display, surface, EGL_HEIGHT, &h);
    if (w < 1 || h < 1)
        return;
    scale = std::min(w / 370.f, h / 258.f);
    virtualWidth = w / scale;
    virtualHeight = h / scale;
    glViewport(0, 0, w, h);
    glClearColor(.078f, .082f, .09f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);
    const float panelWidth = std::min(450.f, virtualWidth - 30.f);
    const float left = std::round((virtualWidth - panelWidth) / 2), top = std::round((virtualHeight - 216) / 2);
    text(left, top, U"ysm启动器", 23, 0xf2f2f2);
    text(left, top + 30, gameLabel.c_str(), 11, 0xa3a7ad);
    card = {left, top + 57, panelWidth, 92};
    if (focus == 1)
        fill({card.x - 2, card.y - 2, card.w + 4, card.h + 4}, 0xe4e4e4);
    bevel(card, pressed == 1 ? 0x282d30 : 0x232528, 0x53575b, 0x17181a);
    const Rect picture = {left + 11, card.y + 12, 66, 66};
    fill({picture.x - 1, picture.y - 1, 68, 68}, 0x101113);
    quad(logo, picture, 0xffffff);
    float copyX = picture.x + picture.w + 13;
    text(copyX, card.y + 19, U"Yes Steve Model", 17, 0xffffff);
    text(copyX, card.y + 44, U"更换玩家模型、动作和材质。", 11, 0xc0c2c4);
    text(copyX, card.y + 63, U"YSM", 10, 0x8d9297);
    Rect toggle = {left + panelWidth - 59, card.y + std::floor((card.h - 22) / 2), 46, 22};
    bevel(toggle, enabled ? 0x43803e : 0x4a4c4e, enabled ? 0x629b58 : 0x6c6e70, enabled ? 0x30552c : 0x343638);
    float thumbX = enabled ? toggle.x + toggle.w - 19 : toggle.x + 3;
    bevel({thumbX, toggle.y + 3, 16, 16}, 0xe9e9e7, 0xffffff, 0xa2a6a4);
    button = {left, top + 160, panelWidth, 35};
    if (focus == 2)
        fill({button.x - 2, button.y - 2, button.w + 4, button.h + 4}, 0xffffff);
    bool down = pressed == 2 || status == 1;
    bevel(button, down ? 0x3e743a : 0x467f3f, 0x74aa67, 0x2b4d26);
    const char32_t *label = status == 1 ? U"处理中…" : U"启动游戏";
    float tx = button.x + (button.w - textWidth(label, 16)) / 2, ty = button.y + 9 + (down ? 1 : 0);
    text(tx + 1, ty + 1, label, 16, 0x203322);
    text(tx, ty, label, 16, 0xffffff);
    const char32_t *tip = U"";
    switch (status) {
    case 2:
        tip = U"请先安装 Minecraft。";
        break;
    case 3:
        tip = U"请先安装 YSM 模组。";
        break;
    case 4:
        tip = U"当前 Minecraft 安装包与适配配置不匹配。";
        break;
    case 5:
        tip = U"启动器未能应用设置，请重试。";
        break;
    case 6:
        tip = enabled ? U"已启用，下次启动时生效。" : U"已关闭，下次启动时生效。";
        break;
    }
    text(left, top + 203, tip, 11, status == 6 ? 0xa3b899 : 0xf3a900);
    eglSwapBuffers(display, surface);
}

int HomeScreen::hitControl(float pixelX, float pixelY) const {
    // Android 输入使用物理像素。缩放一次后按绘图时的同一矩形判定，右下边界不重复命中。
    const float x = pixelX / scale;
    const float y = pixelY / scale;
    if (card.contains(x, y))
        return 1;
    if (button.contains(x, y))
        return 2;
    return 0;
}
} // namespace launcher
