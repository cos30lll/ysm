#include "PoseFrames.h"
#include <cstdint>
#include <cstring>
#include <fstream>

namespace ysmui::previewScene {
PoseFrames loadFrames(const std::string &file, size_t expectedBones) {
    std::ifstream f(file, std::ios::binary | std::ios::ate);
    if (!f || f.tellg() < 12 || f.tellg() > 128 * 1024 * 1024)
        return {};
    std::vector<unsigned char> bytes(size_t(f.tellg()));
    f.seekg(0);
    if (!f.read(reinterpret_cast<char *>(bytes.data()), bytes.size()))
        return {};
    size_t i = 0;
    auto word = [&]() {
        uint32_t x = 0;
        for (int j = 0; j < 4; j++)
            x = (x << 8) | bytes[i++];
        return x;
    };
    // 大端 YSP1 头之后，每个骨骼先存变化位掩码，再按位写入 IEEE 754 分量。
    if (word() != 0x59535031 || word() != expectedBones)
        return {};
    PoseFrames out;
    out.count = word();
    if (!expectedBones || out.count != 31 || expectedBones > 16384)
        return {};
    out.bones = expectedBones;
    out.data.resize(expectedBones * out.count, identityPose);
    for (auto &p : out.data) {
        if (i + 2 > bytes.size())
            return {};
        int mask = bytes[i] * 256 + bytes[i + 1];
        i += 2;
        for (int j = 0; j < 9; j++)
            if (mask & (1 << j)) {
                if (i + 4 > bytes.size())
                    return {};
                uint32_t val = word();
                std::memcpy(&p[j], &val, 4);
            }
    }
    return out;
}
} // namespace ysmui::previewScene
