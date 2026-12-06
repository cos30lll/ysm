#include "HomeScreen.h"
#include <android/log.h>

namespace launcher {
namespace {
struct Asset {
    AAsset *file;
    Asset(AAssetManager *manager, const char *path)
        : file(AAssetManager_open(manager, path, AASSET_MODE_BUFFER)) {}
    ~Asset() {
        if (file)
            AAsset_close(file);
    }
    const uint32_t *words() const {
        return file ? static_cast<const uint32_t *>(AAsset_getBuffer(file)) : nullptr;
    }
};
GLuint compile(GLenum kind, const char *source) {
    GLuint shader = glCreateShader(kind);
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}
GLuint texture(int width, int height, const void *bytes) {
    GLuint result;
    glGenTextures(1, &result);
    glBindTexture(GL_TEXTURE_2D, result);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, bytes);
    return result;
}
} // namespace

HomeScreen::~HomeScreen() {
    if (display != EGL_NO_DISPLAY) {
        if (context != EGL_NO_CONTEXT && surface != EGL_NO_SURFACE &&
            eglMakeCurrent(display, surface, surface, context)) {
            GLuint textures[] = {logo, font, white};
            glDeleteTextures(3, textures);
            if (program)
                glDeleteProgram(program);
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        }
        if (surface != EGL_NO_SURFACE)
            eglDestroySurface(display, surface);
        if (context != EGL_NO_CONTEXT)
            eglDestroyContext(display, context);
        eglTerminate(display);
    }
    if (window)
        ANativeWindow_release(window);
}
bool HomeScreen::open(AAssetManager *assets) {
    if (!window)
        return false;
    display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(display, nullptr, nullptr))
        return false;
    const EGLint cfg[] = {EGL_RENDERABLE_TYPE,
                          EGL_OPENGL_ES2_BIT,
                          EGL_SURFACE_TYPE,
                          EGL_WINDOW_BIT,
                          EGL_RED_SIZE,
                          8,
                          EGL_GREEN_SIZE,
                          8,
                          EGL_BLUE_SIZE,
                          8,
                          EGL_NONE};
    EGLConfig config{};
    EGLint count = 0;
    if (!eglChooseConfig(display, cfg, &config, 1, &count) || count != 1)
        return false;
    EGLint pixelFormat = 0;
    eglGetConfigAttrib(display, config, EGL_NATIVE_VISUAL_ID, &pixelFormat);
    ANativeWindow_setBuffersGeometry(window, 0, 0, pixelFormat);
    const EGLint ctx[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    context = eglCreateContext(display, config, EGL_NO_CONTEXT, ctx);
    surface = eglCreateWindowSurface(display, config, window, nullptr);
    if (!eglMakeCurrent(display, surface, surface, context))
        return false;
    GLuint vertexShader =
        compile(GL_VERTEX_SHADER,
                "attribute vec4 a; varying vec2 uv; void main(){gl_Position=vec4(a.xy,0.,1.);uv=a.zw;}");
    GLuint fragmentShader =
        compile(GL_FRAGMENT_SHADER,
                "precision mediump float; uniform sampler2D img; uniform vec4 tint; varying vec2 uv;"
                "void main(){gl_FragColor=texture2D(img,uv)*tint;}");
    if (!vertexShader || !fragmentShader)
        return false;
    program = glCreateProgram();
    glAttachShader(program, vertexShader);
    glAttachShader(program, fragmentShader);
    glBindAttribLocation(program, 0, "a");
    glLinkProgram(program);
    glDeleteShader(vertexShader);
    glDeleteShader(fragmentShader);
    GLint ok = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    if (!ok)
        return false;
    glUseProgram(program);
    tint = glGetUniformLocation(program, "tint");
    glUniform1i(glGetUniformLocation(program, "img"), 0);
    glEnableVertexAttribArray(0);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    const uint32_t opaque = 0xffffffff;
    white = texture(1, 1, &opaque);
    // 字形文件依次保存图集尺寸、码点/宽度对和 RGBA 像素，与打包工具 artwork 的写入顺序一致。
    Asset picture(assets, "ysm/logo.bin"), alphabet(assets, "ysm/font.bin");
    auto l = picture.words(), f = alphabet.words();
    if (!l || !f)
        return false;
    logo = texture(l[0], l[1], l + 2);
    atlasHeight = f[1];
    for (unsigned i = 0; i < f[2]; i++)
        glyphs.emplace(f[3 + 2 * i], Glyph{int(i), int(f[4 + 2 * i])});
    font = texture(f[0], f[1], f + 3 + 2 * f[2]);
    __android_log_print(ANDROID_LOG_INFO, "YsmLauncher", "Native GLES home ready, %s",
                        glGetString(GL_RENDERER));
    return glGetError() == GL_NO_ERROR;
}

void HomeScreen::quad(GLuint tex, Rect r, uint32_t rgb, float u, float v, float uw, float vh) {
    float x = r.x * 2 / virtualWidth - 1, y = 1 - r.y * 2 / virtualHeight;
    float right = (r.x + r.w) * 2 / virtualWidth - 1, bottom = 1 - (r.y + r.h) * 2 / virtualHeight;
    const GLfloat verts[] = {x,     y, u,      v, x,     bottom, u,      v + vh,
                             right, y, u + uw, v, right, bottom, u + uw, v + vh};
    glBindTexture(GL_TEXTURE_2D, tex);
    glUniform4f(tint, ((rgb >> 16) & 255) / 255.f, ((rgb >> 8) & 255) / 255.f, (rgb & 255) / 255.f, 1);
    glVertexAttribPointer(0, 4, GL_FLOAT, GL_FALSE, 0, verts);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}
void HomeScreen::fill(Rect r, uint32_t color) { quad(white, r, color); }
float HomeScreen::textWidth(const char32_t *text, float h) const {
    float w = 0;
    while (*text) {
        auto it = glyphs.find(*text++);
        if (it != glyphs.end())
            w += it->second.width * h / 16.f;
    }
    return w;
}
void HomeScreen::text(float x, float y, const char32_t *s, float h, uint32_t color) {
    for (; *s; s++) {
        auto it = glyphs.find(*s);
        if (it == glyphs.end())
            continue;
        const Glyph &g = it->second;
        float w = h * g.width / 16.f;
        quad(font, {x, y, w, h}, color, (g.index % 16) * 16.f / 256, (g.index / 16) * 16.f / atlasHeight,
             g.width / 256.f, 16.f / atlasHeight);
        x += w;
    }
}
} // namespace launcher
