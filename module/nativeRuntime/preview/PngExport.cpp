#include "ModelPreview.h"
#include <EGL/egl.h>
#include <algorithm>
#include <jni.h>
#include <vector>
#include <zlib.h>

namespace {
constexpr int side = 512;
using Bytes = std::vector<unsigned char>;

void word(Bytes &out, uint32_t value) {
    out.push_back(value >> 24);
    out.push_back(value >> 16);
    out.push_back(value >> 8);
    out.push_back(value);
}
void chunk(Bytes &out, const char *name, const Bytes &data) {
    word(out, data.size());
    size_t start = out.size();
    out.insert(out.end(), name, name + 4);
    out.insert(out.end(), data.begin(), data.end());
    word(out, crc32(0, out.data() + start, static_cast<uInt>(4 + data.size())));
}
Bytes encode(const Bytes &pixels) {
    Bytes scanlines(side * (4 * side + 1));
    for (int y = 0; y < side; ++y) {
        auto *line = scanlines.data() + y * (4 * side + 1) + 1;
        const auto *source = pixels.data() + (side - 1 - y) * 4 * side;
        for (int x = 0; x < side; ++x) {
            unsigned alpha = source[x * 4 + 3];
            for (int j = 0; j < 3; ++j)
                line[x * 4 + j] = alpha ? std::min(255u, (255 * source[x * 4 + j] + alpha / 2) / alpha) : 0;
            line[x * 4 + 3] = alpha;
        }
    }
    uLongf length = compressBound(scanlines.size());
    Bytes deflated(length);
    if (compress2(deflated.data(), &length, scanlines.data(), scanlines.size(), Z_BEST_SPEED) != Z_OK)
        return {};
    deflated.resize(length);
    Bytes png{137, 80, 78, 71, 13, 10, 26, 10}, header;
    word(header, side);
    word(header, side);
    header.insert(header.end(), {8, 6, 0, 0, 0});
    chunk(png, "IHDR", header);
    chunk(png, "IDAT", deflated);
    chunk(png, "IEND", {});
    return png;
}
// 导出线程创建独立 EGL 上下文和离屏表面，销毁它们时要保留游戏仍在使用的 display。
struct Offscreen {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    bool current() {
        if (eglGetCurrentContext() != EGL_NO_CONTEXT)
            return false;
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (!eglInitialize(display, nullptr, nullptr) || !eglBindAPI(EGL_OPENGL_ES_API))
            return false;
        const EGLint format[] = {EGL_SURFACE_TYPE,
                                 EGL_PBUFFER_BIT,
                                 EGL_RENDERABLE_TYPE,
                                 0x40,
                                 EGL_RED_SIZE,
                                 8,
                                 EGL_GREEN_SIZE,
                                 8,
                                 EGL_BLUE_SIZE,
                                 8,
                                 EGL_ALPHA_SIZE,
                                 8,
                                 EGL_NONE};
        EGLConfig config;
        EGLint matches = 0;
        if (!eglChooseConfig(display, format, &config, 1, &matches) || !matches)
            return false;
        const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        const EGLint extent[] = {EGL_WIDTH, side, EGL_HEIGHT, side, EGL_NONE};
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
        surface = eglCreatePbufferSurface(display, config, extent);
        return context != EGL_NO_CONTEXT && surface != EGL_NO_SURFACE &&
               eglMakeCurrent(display, surface, surface, context);
    }
    ~Offscreen() {
        if (context != EGL_NO_CONTEXT && eglGetCurrentContext() == context)
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (surface != EGL_NO_SURFACE)
            eglDestroySurface(display, surface);
        if (context != EGL_NO_CONTEXT)
            eglDestroyContext(display, context);
    }
};
std::string path(JNIEnv *env, jbyteArray bytes) {
    if (!bytes)
        return {};
    std::string result(env->GetArrayLength(bytes), '\0');
    if (!result.empty())
        env->GetByteArrayRegion(bytes, 0, result.size(), reinterpret_cast<jbyte *>(result.data()));
    return result;
}
} // namespace
extern "C" JNIEXPORT jbyteArray JNICALL Java_org_ysm_bedrock_MenuPreviewPoses_renderPng(
    JNIEnv *env, jclass, jbyteArray directory, jbyteArray sampledPose) {
    std::string dir = path(env, directory), pose = path(env, sampledPose);
    Offscreen output;
    if (dir.empty() || pose.empty() || !output.current())
        return nullptr;
    ysmui::Painter painter;
    painter.assets(dir);
    if (!painter.begin(side, side))
        return nullptr;
    glClearColor(0, 0, 0, 0);
    glClear(GL_COLOR_BUFFER_BIT);
    bool drawn = ysmui::exportPreview(painter, dir, pose, {0, 0, painter.width, painter.height});
    painter.end();
    painter.lost();
    if (!drawn)
        return nullptr;
    Bytes pixels(4 * side * side);
    glReadPixels(0, 0, side, side, GL_RGBA, GL_UNSIGNED_BYTE, pixels.data());
    if (glGetError() != GL_NO_ERROR)
        return nullptr;
    Bytes png = encode(pixels);
    if (png.empty())
        return nullptr;
    auto bytes = env->NewByteArray(png.size());
    if (bytes)
        env->SetByteArrayRegion(bytes, 0, png.size(), reinterpret_cast<const jbyte *>(png.data()));
    return bytes;
}
