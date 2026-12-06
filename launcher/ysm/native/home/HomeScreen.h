#pragma once
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/asset_manager.h>
#include <android/native_window.h>
#include <cstdint>
#include <string>
#include <unordered_map>

namespace launcher {
struct Rect {
    float x, y, w, h;
    bool contains(float px, float py) const { return px >= x && px < x + w && py >= y && py < y + h; }
};
struct Glyph {
    int index, width;
};

// Activity 在 Surface 创建和销毁时持有、释放本对象。绘图与命中测试共用上一帧计算的布局。
class HomeScreen {
  public:
    HomeScreen(ANativeWindow *window, std::u32string version);
    ~HomeScreen();
    HomeScreen(const HomeScreen &) = delete;
    HomeScreen &operator=(const HomeScreen &) = delete;

    bool open(AAssetManager *assets);
    void drawFrame(bool enabled, int status, int pressed, int focus);
    int hitControl(float pixelX, float pixelY) const;

  private:
    ANativeWindow *window;
    std::u32string gameLabel;
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLSurface surface = EGL_NO_SURFACE;
    EGLContext context = EGL_NO_CONTEXT;
    GLuint program = 0, logo = 0, font = 0, white = 0;
    GLint tint = -1;
    float scale = 1, virtualWidth = 1, virtualHeight = 1;
    int atlasHeight = 0;
    Rect card{}, button{};
    std::unordered_map<char32_t, Glyph> glyphs;

    void quad(GLuint texture, Rect rect, uint32_t rgb, float u = 0, float v = 0, float uw = 1, float vh = 1);
    void fill(Rect rect, uint32_t color);
    float textWidth(const char32_t *text, float height) const;
    void text(float x, float y, const char32_t *value, float height, uint32_t color);
    void bevel(Rect rect, uint32_t face, uint32_t light, uint32_t dark);
};
} // namespace launcher
