#pragma once
#include <GLES3/gl3.h>
#include <array>
#include <cstdint>
#include <string>
#include <vector>
namespace ysmui {
struct Rect {
    float x{}, y{}, w{}, h{};
    bool contains(float px, float py) const { return px >= x && py >= y && px < x + w && py < y + h; }
};
struct Vertex {
    float x, y, z, u, v, r, g, b, a;
};
struct Texture {
    GLuint gl{};
    int w{}, h{};
    uint64_t used{};
    std::array<unsigned char, 256> widths{};
};
using CameraFrame = std::array<float, 4>;
class Painter {
  public:
    void assets(std::string root);
    bool begin(int w, int h);
    void end();
    void lost();
    float scale = 1, width = 0, height = 0;
    void fill(Rect, uint32_t);
    void border(Rect, uint32_t);
    void image(const std::string& name, Rect rect, Rect uv = {0, 0, 1, 1});
    void imageQuad(const std::string& name, const std::array<std::array<float, 2>, 4>& corners,
                   uint32_t color);
    void clip(Rect rect);
    void unclip();
    void label(float x, float y, const std::string& str, uint32_t color = 0xfff3efe0, float limit = 1000,
               bool center = false, bool shadow = true);
    float measure(const std::string& str);
    std::vector<std::string> lines(const std::string& str, float width, int maxLines);
    void fan(float x, float y, float a, float b, float inner, float outer, uint32_t color);
    bool cachedModel(const std::string& key, const CameraFrame& frame, Rect destination);
    bool model(const std::string& key, const CameraFrame& frame, const std::string& texture, Rect destination,
               const std::vector<Vertex>& vertices, size_t subjectEnd, const std::string& reference);
    void flush();
    std::string base;

  private:
    GLuint program = 0, vao = 0, vbo = 0, white = 0, framebuffer = 0, depthAttachment = 0;
    int targetW = 0, targetH = 0, originW = 0, originH = 0;
    GLint dimensions = -1, sampler = -1, cutout = -1, glintPhase = -1;
    std::vector<Vertex> vertices;
    GLuint active = 0;
    GLuint source(const std::string& path);
    Texture& texture(const std::string& path);
    void quad(Rect r, Rect uv, uint32_t color, GLuint texture);
    void batch(GLuint texture);
};
} // namespace ysmui
