#pragma once
#include <string>

namespace ysmui {
// op、id 和 value 使用模型菜单与 Java 控制器共同约定的事件格式。
using Dispatch = void (*)(const std::string& op, const std::string& id, const std::string& value);
} // namespace ysmui
