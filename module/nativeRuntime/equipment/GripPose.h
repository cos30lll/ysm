#pragma once
#include "../runtime/NameHash.h"
#include <array>
#include <cmath>
#include <cstdint>

namespace worldGrip {
using ::nameHash;
using Matrix = std::array<float, 16>;
inline bool finite(const Matrix& matrix) {
    for (float value : matrix)
        if (!std::isfinite(value))
            return false;
    return std::fabs(matrix[15] - 1.f) < .001f;
}
inline bool visible(const Matrix& matrix) {
    // 祖先骨骼或握点缩放为零时，三个基向量都会退化，用它们判断该握点是否可见。
    for (int col = 0; col < 3; col++)
        for (int row = 0; row < 3; row++)
            if (std::fabs(matrix[col * 4 + row]) > 1e-5f)
                return true;
    return false;
}
struct Choice {
    int rank = -1;
    Matrix pose{};
    void offer(int index, const Matrix& candidate) {
        if (!finite(candidate))
            return;
        bool current = rank >= 0 && visible(pose), incoming = visible(candidate);
        if (rank < 0 || (incoming && !current) || (incoming == current && index < rank)) {
            rank = index;
            pose = candidate;
        }
    }
};
} // namespace worldGrip
