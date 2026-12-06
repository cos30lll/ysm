#pragma once
#include <cstdint>
#include <span>
#include <stdexcept>
#include <vector>
#include <absl/status/status.h>

namespace ysm::formats {

// View 借用输入缓冲区。容器完成校验后，投影层在该缓冲区释放前同步消费每个块。
using Bytes = std::vector<uint8_t>;
using View = std::span<const uint8_t>;

inline void require(bool condition, const char* message) {
    if (!condition)
        throw std::runtime_error(message);
}

inline void check(const absl::Status& status) {
    if (!status.ok())
        throw std::runtime_error(status.ToString());
}

} // namespace ysm::formats
