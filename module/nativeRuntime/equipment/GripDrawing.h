#pragma once
#include "GripPose.h"
#include <algorithm>
#include <vector>

namespace worldGrip {
// 常见模型的握点和渲染层放在内联数组中，超出容量的作者模型追加到动态数组。
template <class T, size_t Inline> class DrawList {
    std::array<T, Inline> first;
    std::vector<T> overflow;
    size_t length{};

  public:
    size_t size() const { return length; }
    bool empty() const { return !length; }
    const T& operator[](size_t i) const { return i < Inline ? first[i] : overflow[i - Inline]; }
    void append(const T& value) {
        if (length < Inline)
            first[length] = value;
        else
            overflow.push_back(value);
        ++length;
    }
};
struct VisibleGrip {
    int rank;
    Matrix pose;
};
struct HandPoses : Choice {
    DrawList<VisibleGrip, 2> additional;
    void offer(int index, const Matrix& candidate) {
        if (!finite(candidate))
            return;
        if (rank == index)
            return;
        for (size_t i = 0; i < additional.size(); i++)
            if (additional[i].rank == index)
                return;
        if (rank < 0 || !visible(candidate) || !visible(pose)) {
            Choice::offer(index, candidate);
            return;
        }
        int previous = rank;
        if (index < previous) {
            additional.append({previous, pose});
            rank = index;
            pose = candidate;
        } else
            additional.append({index, candidate});
    }
};

// 原版手持物矩阵按列存储。骨骼平移使用模型像素，物品呈现矩阵使用世界单位。
inline Matrix itemSocket(Matrix pose, float pixels) {
    for (int i = 12; i < 15; i++)
        pose[i] *= pixels;
    return pose;
}
inline Matrix multiply(const Matrix& a, const Matrix& b) {
    Matrix out{};
    for (int c = 0; c < 4; c++)
        for (int r = 0; r < 4; r++)
            for (int k = 0; k < 4; k++)
                out[4 * c + r] += a[4 * k + r] * b[4 * c + k];
    return out;
}
// 求解 reference × presentation = actual，分离主握点之后的物品变换。镜像及非均匀缩放也参与求解，遇到奇异矩阵则跳过额外绘制。
inline bool presentation(const Matrix& reference, const Matrix& actual, Matrix& out) {
    double rows[4][8]{};
    for (int r = 0; r < 4; r++)
        for (int c = 0; c < 4; c++) {
            rows[r][c] = reference[4 * c + r];
            rows[r][4 + c] = actual[4 * c + r];
        }
    for (int c = 0; c < 4; c++) {
        int pivot = c;
        for (int r = c + 1; r < 4; r++)
            if (std::fabs(rows[r][c]) > std::fabs(rows[pivot][c]))
                pivot = r;
        if (!std::isfinite(rows[pivot][c]) || std::fabs(rows[pivot][c]) < 1e-10)
            return false;
        if (pivot != c)
            std::swap(rows[c], rows[pivot]);
        double scale = rows[c][c];
        for (double& x : rows[c])
            x /= scale;
        for (int r = 0; r < 4; r++)
            if (r != c) {
                double factor = rows[r][c];
                for (int j = 0; j < 8; j++)
                    rows[r][j] -= factor * rows[c][j];
            }
    }
    for (int r = 0; r < 4; r++)
        for (int c = 0; c < 4; c++) {
            out[4 * c + r] = static_cast<float>(rows[r][4 + c]);
            if (!std::isfinite(out[4 * c + r]))
                return false;
        }
    return true;
}
} // namespace worldGrip
