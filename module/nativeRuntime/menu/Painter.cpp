#include "Painter.h"
#include <algorithm>
#include <android/log.h>
#include <cmath>
#include <cstdio>
#include <unordered_map>
#define STB_IMAGE_IMPLEMENTATION
#define STBI_ONLY_PNG
#define STBI_ONLY_JPEG
#define STBI_MAX_DIMENSIONS 8192
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wunused-function"
#include "ui_vendor/stb_image.h"
#pragma clang diagnostic pop

namespace ysmui {
namespace {
thread_local std::unordered_map<std::string, Texture> cache;
struct Tile {
    GLuint gl{};
    int w{}, h{};
    CameraFrame frame{};
    uint64_t used{};
};
thread_local std::unordered_map<std::string, Tile> tiles;
thread_local uint64_t access = 0;
thread_local size_t texturePixels = 0, tilePixels = 0;
template <class Container> void evict(Container& items, size_t& pixels, size_t limit, size_t count) {
    while (!items.empty() && (items.size() >= count || pixels > limit)) {
        auto oldest = std::min_element(items.begin(), items.end(), [](const auto& a, const auto& b) {
            return a.second.used < b.second.used;
        });
        auto& t = oldest->second;
        if (t.gl)
            glDeleteTextures(1, &t.gl);
        pixels -= size_t(t.w) * t.h;
        items.erase(oldest);
    }
}
struct Saved {
    GLint program, vao, buffer, draw, read, renderbuffer, unit, tex, sampler, unpack;
    GLint viewport[4], scissor[4], blend[6], pack[4], depthFunc;
    GLfloat clear[4], depthClear, depthRange[2];
    GLboolean mask[4], depthMask;
    const GLenum caps[9] = {GL_BLEND,
                            GL_DEPTH_TEST,
                            GL_STENCIL_TEST,
                            GL_SCISSOR_TEST,
                            GL_CULL_FACE,
                            GL_POLYGON_OFFSET_FILL,
                            GL_SAMPLE_ALPHA_TO_COVERAGE,
                            GL_SAMPLE_COVERAGE,
                            GL_RASTERIZER_DISCARD};
    GLboolean enables[9];
    const GLenum pixel[4] = {GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH, GL_UNPACK_SKIP_ROWS,
                             GL_UNPACK_SKIP_PIXELS};
    void take() {
        glGetIntegerv(GL_CURRENT_PROGRAM, &program);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &vao);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &buffer);
        glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &unpack);
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &draw);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read);
        glGetIntegerv(GL_RENDERBUFFER_BINDING, &renderbuffer);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &unit);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex);
        glGetIntegerv(GL_SAMPLER_BINDING, &sampler);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_SCISSOR_BOX, scissor);
        glGetBooleanv(GL_COLOR_WRITEMASK, mask);
        glGetFloatv(GL_COLOR_CLEAR_VALUE, clear);
        glGetFloatv(GL_DEPTH_CLEAR_VALUE, &depthClear);
        glGetFloatv(GL_DEPTH_RANGE, depthRange);
        glGetIntegerv(GL_DEPTH_FUNC, &depthFunc);
        glGetBooleanv(GL_DEPTH_WRITEMASK, &depthMask);
        const GLenum names[6] = {GL_BLEND_SRC_RGB,   GL_BLEND_DST_RGB,      GL_BLEND_SRC_ALPHA,
                                 GL_BLEND_DST_ALPHA, GL_BLEND_EQUATION_RGB, GL_BLEND_EQUATION_ALPHA};
        for (int i = 0; i < 6; i++)
            glGetIntegerv(names[i], &blend[i]);
        for (int i = 0; i < 4; i++) {
            glGetIntegerv(pixel[i], &pack[i]);
            glPixelStorei(pixel[i], i ? 0 : 1);
        }
        for (int i = 0; i < 9; i++) {
            enables[i] = glIsEnabled(caps[i]);
            glDisable(caps[i]);
        }
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glBindSampler(0, 0);
        glDepthRangef(0, 1);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
        glEnable(GL_BLEND);
        glBlendEquation(GL_FUNC_ADD);
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }
    void restore() {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, read);
        glBindRenderbuffer(GL_RENDERBUFFER, renderbuffer);
        glUseProgram(program);
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, buffer);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
        for (int i = 0; i < 4; i++)
            glPixelStorei(pixel[i], pack[i]);
        glBindTexture(GL_TEXTURE_2D, tex);
        glBindSampler(0, sampler);
        glActiveTexture(unit);
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
        glColorMask(mask[0], mask[1], mask[2], mask[3]);
        glClearColor(clear[0], clear[1], clear[2], clear[3]);
        glClearDepthf(depthClear);
        glDepthRangef(depthRange[0], depthRange[1]);
        glDepthMask(depthMask);
        glDepthFunc(depthFunc);
        glBlendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
        glBlendEquationSeparate(blend[4], blend[5]);
        for (int i = 0; i < 9; i++)
            if (enables[i])
                glEnable(caps[i]);
            else
                glDisable(caps[i]);
    }
};
thread_local Saved saved;
GLuint shader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char m[512] = {};
        glGetShaderInfoLog(s, sizeof(m), nullptr, m);
        __android_log_print(ANDROID_LOG_ERROR, "YsmUiGL", "%s", m);
        glDeleteShader(s);
        return 0;
    }
    return s;
}
GLuint imageId(int w, int h, const void* bytes) {
    GLuint id;
    glGenTextures(1, &id);
    glBindTexture(GL_TEXTURE_2D, id);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, bytes);
    return id;
}
uint32_t nextChar(const std::string& s, size_t& i) {
    uint32_t c = static_cast<uint8_t>(s[i++]);
    if (c < 128)
        return c;
    int n = c < 224 ? 1 : c < 240 ? 2 : 3;
    c &= 127 >> (n + 1);
    while (n-- && i < s.size()) {
        auto t = static_cast<uint8_t>(s[i]);
        if ((t & 192) != 128)
            return 0xfffd;
        c = (c << 6) | (t & 63);
        ++i;
    }
    return c;
}
std::string fontPage(uint32_t code) {
    if (code < 128)
        return "font/default8.png";
    char name[40];
    std::snprintf(name, sizeof(name), "font/glyph_%02X.png",
                  static_cast<unsigned>((code <= 65535 ? code : 0xfffd) >> 8));
    return name;
}
Vertex vtx(float x, float y, float u, float v, uint32_t c) {
    return {x,
            y,
            0,
            u,
            v,
            float(c >> 16 & 255) / 255,
            float(c >> 8 & 255) / 255,
            float(c & 255) / 255,
            float(c >> 24) / 255};
}
} // namespace
void Painter::assets(std::string root) { base = std::move(root); }
bool Painter::begin(int w, int h) {
    if (w <= 0 || h <= 0 || base.empty())
        return false;
    saved.take();
    if (!program) {
        const char* vs = "#version 300 es\nlayout(location=0) in vec3 p;layout(location=1) in vec2 "
                         "uv;layout(location=2) in vec4 c;out vec2 t;out vec4 col;uniform vec2 dims;void "
                         "main(){gl_Position=vec4(p.x/dims.x*2.-1.,1.-p.y/dims.y*2.,p.z,1.);t=uv;col=c;}";
        const char* fs = "#version 300 es\nprecision highp float;in vec2 t;in vec4 col;uniform sampler2D "
                         "tex;uniform float threshold;uniform vec2 glintPhase;out vec4 color;"
                         "vec3 glint(vec2 uv){ivec2 sz=textureSize(tex,0);ivec2 pt=ivec2(fract(uv)*128.);"
                         "return texelFetch(tex,sz-ivec2(128)+pt,0).rgb;}"
                         "void "
                         "main(){vec4 base=texture(tex,t);if(col.a<0.){if(base.a<=threshold)discard;"
                         "vec2 uv=col.gb-vec2(.5);vec2 a=vec2(.866*uv.x-.5*uv.y,.5*uv.x+.866*uv.y);"
                         "vec2 b=vec2(.5*uv.x+.866*uv.y,-.866*uv.x+.5*uv.y);"
                         "vec3 sum=(glint(a+.5+vec2(glintPhase.x,0.))+glint(b+.5-vec2(glintPhase.y,0.)))"
                         "*vec3(.4,.2,.7)*col.r;color=vec4(min(vec3(1.),base.rgb*col.r+sum*sum),base.a);}"
                         "else {color=base*col;if(color.a<=threshold)discard;}}";
        GLuint a = shader(GL_VERTEX_SHADER, vs), b = shader(GL_FRAGMENT_SHADER, fs);
        if (!a || !b) {
            if (a)
                glDeleteShader(a);
            if (b)
                glDeleteShader(b);
            saved.restore();
            return false;
        }
        program = glCreateProgram();
        glAttachShader(program, a);
        glAttachShader(program, b);
        glLinkProgram(program);
        glDeleteShader(a);
        glDeleteShader(b);
        GLint linked = 0;
        glGetProgramiv(program, GL_LINK_STATUS, &linked);
        if (!linked) {
            glDeleteProgram(program);
            program = 0;
            saved.restore();
            return false;
        }
        dimensions = glGetUniformLocation(program, "dims");
        sampler = glGetUniformLocation(program, "tex");
        cutout = glGetUniformLocation(program, "threshold");
        glintPhase = glGetUniformLocation(program, "glintPhase");
        glGenBuffers(1, &vbo);
        glGenVertexArrays(1, &vao);
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, sizeof(Vertex), nullptr);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, sizeof(Vertex),
                              reinterpret_cast<void*>(3 * sizeof(float)));
        glVertexAttribPointer(2, 4, GL_FLOAT, GL_FALSE, sizeof(Vertex),
                              reinterpret_cast<void*>(5 * sizeof(float)));
        for (int i = 0; i < 3; i++)
            glEnableVertexAttribArray(i);
        uint32_t solid = 0xffffffff;
        white = imageId(1, 1, &solid);
        glGenFramebuffers(1, &framebuffer);
        glGenRenderbuffers(1, &depthAttachment);
    }
    originW = w;
    originH = h;
    scale = std::max(.1f, std::min(std::min(w / 440.f, h / 278.f),
                                   std::max(1.f, std::floor(std::min(w / 440.f, h / 278.f)))));
    width = w / scale;
    height = h / scale;
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glViewport(0, 0, w, h);
    glUseProgram(program);
    glBindVertexArray(vao);
    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glUniform2f(dimensions, width, height);
    glUniform1i(sampler, 0);
    glUniform1f(cutout, 0);
    active = 0;
    return true;
}
void Painter::end() {
    flush();
    saved.restore();
}
void Painter::lost() {
    program = vao = vbo = white = framebuffer = depthAttachment = 0;
    targetW = targetH = 0;
    active = 0;
    cache.clear();
    tiles.clear();
    texturePixels = tilePixels = 0;
    vertices.clear();
}
Texture& Painter::texture(const std::string& path) {
    std::string key = path.empty() ? "" : (path.front() == '/' ? path : base + "/" + path);
    auto found = cache.find(key);
    if (found != cache.end()) {
        found->second.used = ++access;
        return found->second;
    }
    if (cache.size() >= 300 || texturePixels > 16000000) {
        flush();
        evict(cache, texturePixels, 16000000, 300);
    }
    Texture t;
    t.used = ++access;
    int components = 0;
    stbi_uc* pixels = stbi_load(key.c_str(), &t.w, &t.h, &components, 4);
    if (pixels) {
        t.gl = imageId(t.w, t.h, pixels);
        if (path == "font/default8.png") {
            int cw = t.w / 16, ch = t.h / 16;
            for (int i = 0; i < 256; i++) {
                int last = -1;
                for (int x = 0; x < cw; x++)
                    for (int y = 0; y < ch; y++)
                        if (pixels[((ch * (i / 16) + y) * t.w + (i % 16) * cw + x) * 4 + 3] > 16)
                            last = x;
                t.widths[i] =
                    i == 32 ? 4
                            : static_cast<unsigned char>(last < 0 ? 6 : std::min(9, (last + 1) * 8 / cw + 1));
            }
        }
        stbi_image_free(pixels);
    }
    texturePixels += size_t(t.w) * t.h;
    return cache.emplace(key, t).first->second;
}
GLuint Painter::source(const std::string& path) { return texture(path).gl; }
void Painter::flush() {
    if (vertices.empty())
        return;
    glBindTexture(GL_TEXTURE_2D, active);
    glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(vertices.size() * sizeof(Vertex)), vertices.data(),
                 GL_STREAM_DRAW);
    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices.size()));
    vertices.clear();
}
void Painter::batch(GLuint tex) {
    if (tex != active) {
        flush();
        active = tex;
    }
}
void Painter::quad(Rect r, Rect uv, uint32_t color, GLuint tex) {
    if (!tex || r.w <= 0 || r.h <= 0)
        return;
    batch(tex);
    const Vertex a = vtx(r.x, r.y, uv.x, uv.y, color), b = vtx(r.x + r.w, r.y, uv.x + uv.w, uv.y, color);
    const Vertex c = vtx(r.x + r.w, r.y + r.h, uv.x + uv.w, uv.y + uv.h, color),
                 d = vtx(r.x, r.y + r.h, uv.x, uv.y + uv.h, color);
    vertices.insert(vertices.end(), {a, b, c, a, c, d});
}
void Painter::fill(Rect r, uint32_t c) { quad(r, {0, 0, 1, 1}, c, white); }
void Painter::border(Rect r, uint32_t c) {
    fill({r.x, r.y, r.w, 1}, c);
    fill({r.x, r.y + r.h - 1, r.w, 1}, c);
    fill({r.x, r.y + 1, 1, r.h - 2}, c);
    fill({r.x + r.w - 1, r.y + 1, 1, r.h - 2}, c);
}
void Painter::image(const std::string& name, Rect r, Rect uv) { quad(r, uv, 0xffffffff, source(name)); }
void Painter::imageQuad(const std::string& name, const std::array<std::array<float, 2>, 4>& c,
                        uint32_t color) {
    GLuint tex = source(name);
    if (!tex)
        return;
    batch(tex);
    for (int i : {0, 1, 2, 0, 2, 3})
        vertices.push_back(vtx(c[i][0], c[i][1], i == 1 || i == 2, i >= 2, color));
}
void Painter::clip(Rect r) {
    flush();
    glEnable(GL_SCISSOR_TEST);
    glScissor(int(r.x * scale), originH - int((r.y + r.h) * scale), int(r.w * scale), int(r.h * scale));
}
void Painter::unclip() {
    flush();
    glDisable(GL_SCISSOR_TEST);
}
float Painter::measure(const std::string& s) {
    float size = 0;
    for (size_t i = 0; i < s.size();) {
        uint32_t c = nextChar(s, i);
        if (c == 0xa7 && i < s.size()) {
            nextChar(s, i);
            continue;
        }
        size += c < 128 ? texture("font/default8.png").widths[c] : 9;
    }
    return size;
}
std::vector<std::string> Painter::lines(const std::string& s, float max, int count) {
    std::vector<std::string> result;
    size_t start = 0;
    float w = 0;
    for (size_t i = 0; i < s.size();) {
        size_t pos = i;
        uint32_t c = nextChar(s, i);
        if (c == 0xa7 && i < s.size()) {
            nextChar(s, i);
            continue;
        }
        float cw = c < 128 ? texture("font/default8.png").widths[c] : 9;
        if (c == '\n' || (pos != start && w + cw > max)) {
            result.push_back(s.substr(start, pos - start));
            if (static_cast<int>(result.size()) == count)
                return result;
            start = c == '\n' ? i : pos;
            w = 0;
        }
        if (c != '\n')
            w += cw;
    }
    if (start < s.size())
        result.push_back(s.substr(start));
    return result;
}
void Painter::label(float x, float y, const std::string& s, uint32_t color, float limit, bool center,
                    bool shadow) {
    if (center)
        x -= std::min(limit, measure(s)) / 2;
    if (shadow)
        label(x + 1, y + 1, s, (color & 0xff000000) | ((color >> 2) & 0x003f3f3f), limit, false, false);
    float used = 0;
    for (size_t i = 0; i < s.size();) {
        uint32_t c = nextChar(s, i);
        if (c == 0xa7 && i < s.size()) {
            nextChar(s, i);
            continue;
        }
        Texture& tex = texture(fontPage(c));
        if (!tex.gl && c > 127) {
            c = '?';
        }
        auto& real = c < 128 ? texture("font/default8.png") : tex;
        float advance = c < 128 ? real.widths[c] : 9;
        if (used + advance > limit + .01f || c == '\n')
            break;
        if (c != ' ')
            quad({x + used, y, 8, 8}, {(c % 16) / 16.f, ((c % 256) / 16) / 16.f, 1.f / 16, 1.f / 16}, color,
                 real.gl);
        used += advance;
    }
}
void Painter::fan(float x, float y, float a, float b, float inside, float outside, uint32_t color) {
    // 每个扇区使用一个四顶点梯形，保持与桌面版轮盘相同的外形。
    batch(white);
    const Vertex v0 = vtx(x + outside * std::cos(a), y + outside * std::sin(a), 0, 0, color);
    const Vertex v1 = vtx(x + inside * std::cos(a), y + inside * std::sin(a), 0, 0, color);
    const Vertex v2 = vtx(x + inside * std::cos(b), y + inside * std::sin(b), 0, 0, color);
    const Vertex v3 = vtx(x + outside * std::cos(b), y + outside * std::sin(b), 0, 0, color);
    vertices.insert(vertices.end(), {v0, v1, v2, v0, v2, v3});
}
bool Painter::cachedModel(const std::string& key, const CameraFrame& frame, Rect dest) {
    auto it = tiles.find(key);
    if (it == tiles.end() || it->second.frame != frame || it->second.w != int(std::ceil(scale * dest.w)) ||
        it->second.h != int(std::ceil(scale * dest.h)))
        return false;
    it->second.used = ++access;
    flush();
    glBlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    quad(dest, {0, 1, 1, -1}, 0xffffffff, it->second.gl);
    flush();
    glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    return true;
}
bool Painter::model(const std::string& key, const CameraFrame& frame, const std::string& skin, Rect dest,
                    const std::vector<Vertex>& mesh, size_t subjectEnd, const std::string& reference) {
    if (mesh.empty())
        return false;
    GLuint tex = source(skin);
    if (!tex)
        return false;
    flush();
    int w = std::max(1, int(std::ceil(scale * dest.w))), h = std::max(1, int(std::ceil(scale * dest.h)));
    if (tiles.find(key) == tiles.end())
        evict(tiles, tilePixels, 8000000, 40);
    auto& tile = tiles[key];
    if (tile.w != w || tile.h != h) {
        if (tile.gl)
            glDeleteTextures(1, &tile.gl);
        tilePixels -= size_t(tile.w) * tile.h;
        tile.w = w;
        tile.h = h;
        tile.gl = imageId(w, h, nullptr);
        tilePixels += size_t(w) * h;
    }
    tile.frame = frame;
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
    GLboolean clipped = glIsEnabled(GL_SCISSOR_TEST);
    glDisable(GL_SCISSOR_TEST);
    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tile.gl, 0);
    if (targetW != w || targetH != h) {
        targetW = w;
        targetH = h;
        glBindRenderbuffer(GL_RENDERBUFFER, depthAttachment);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, targetW, targetH);
        glFramebufferRenderbuffer(GL_DRAW_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depthAttachment);
    }
    glViewport(0, 0, w, h);
    glClearColor(0, 0, 0, 0);
    glClearDepthf(1);
    glDepthMask(GL_TRUE);
    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    glUniform2f(dimensions, dest.w, dest.h);
    glUniform2f(glintPhase, std::fmod(frame[0], 90.f) / 90.f, std::fmod(frame[0], 146.19f) / 146.19f);
    glUniform1f(cutout, .005f);
    glBindTexture(GL_TEXTURE_2D, tex);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(mesh.size() * sizeof(Vertex)), mesh.data(),
                 GL_STREAM_DRAW);
    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(subjectEnd));
    if (subjectEnd < mesh.size()) {
        GLuint material = source(reference);
        if (material) {
            glBindTexture(GL_TEXTURE_2D, material);
            glDrawArrays(GL_TRIANGLES, static_cast<GLint>(subjectEnd),
                         static_cast<GLsizei>(mesh.size() - subjectEnd));
        }
    }
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glViewport(0, 0, originW, originH);
    glDisable(GL_DEPTH_TEST);
    if (clipped)
        glEnable(GL_SCISSOR_TEST);
    glUniform2f(dimensions, width, height);
    glUniform1f(cutout, 0);
    return cachedModel(key, frame, dest);
}
} // namespace ysmui
