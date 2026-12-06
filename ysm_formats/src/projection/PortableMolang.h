#pragma once

#include <bit>
#include <charconv>
#include <cmath>
#include <cstdint>
#include <span>
#include <stdexcept>
#include <string>
#include <string_view>

// 按上游 v1 节点编码顺序消费字节；大小、深度和节点数分别限制不同的输入开销。
namespace ysm::formats::portableMolang {
class Reader {
public:
    explicit Reader(std::string_view bytes) : remainingBytes(bytes) {}

    std::string expression() {
        if (remainingBytes.size() > 64 * 1024)
            fail("Portable Program exceeds size bound");
        uint32_t roots = integer();
        if (!roots || roots > 4096)
            fail("Invalid Portable Program root count");
        std::string value;
        for (uint32_t i = 0; i < roots; i++) {
            auto term = node(0);
            if (roots == 1) {
                // 表单和单值通道直接消费表达式，去掉单个根节点的 return 前缀。
                if (term.starts_with("return "))
                    term.erase(0, 7);
                value = std::move(term);
            } else {
                if (i + 1 == roots && !term.starts_with("return ") && !term.starts_with("{"))
                    value += "return ";
                value += term + ";";
            }
        }
        if (!remainingBytes.empty())
            fail("Trailing Portable Program data");
        return value;
    }

private:
    std::string_view remainingBytes;
    unsigned nodeCount = 0;

    [[noreturn]] static void fail(const char* message) { throw std::runtime_error(message); }

    uint8_t byte() {
        if (remainingBytes.empty())
            fail("Truncated Portable Program");
        auto result = static_cast<uint8_t>(remainingBytes.front());
        remainingBytes.remove_prefix(1);
        return result;
    }

    uint32_t integer() {
        uint32_t value = 0;
        for (unsigned shift = 0; shift <= 28; shift += 7) {
            uint8_t b = byte();
            if ((shift == 28 && b > 15) || (shift && !b))
                fail("Invalid Portable Program integer");
            value |= uint32_t(b & 127) << shift;
            if (!(b & 128))
                return value;
        }
        fail("Invalid Portable Program integer");
    }

    std::string string() {
        auto length = integer();
        if (length > remainingBytes.size())
            fail("Truncated Portable Program string");
        std::string value(remainingBytes.substr(0, length));
        remainingBytes.remove_prefix(length);
        return value;
    }

    static bool name(std::string_view value) {
        if (value.empty() || value.front() >= '0' && value.front() <= '9')
            return false;
        for (char c : value) {
            if (!(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z') && !(c >= '0' && c <= '9') && c != '_')
                return false;
        }
        return true;
    }

    std::string number() {
        uint32_t bits = 0;
        for (unsigned shift = 0; shift < 32; shift += 8)
            bits |= uint32_t(byte()) << shift;
        float value = std::bit_cast<float>(bits);
        if (!std::isfinite(value))
            fail("Non-finite Portable Program number");
        char chars[64];
        auto [end, error] = std::to_chars(chars, chars + sizeof(chars), value);
        if (error != std::errc{})
            fail("Invalid Portable Program number");
        return std::string(chars, end);
    }

    std::string arguments(unsigned depth, int expected = -1) {
        uint32_t count = integer();
        if (count > 64 || (expected >= 0 && count != static_cast<uint32_t>(expected)))
            fail("Invalid Portable Program arity");
        std::string result = "(";
        for (uint32_t i = 0; i < count; i++) {
            if (i)
                result += ",";
            result += node(depth + 1);
        }
        return result + ")";
    }

    std::string symbol(unsigned depth) {
        auto domain = byte();
        std::string key = string(), result;
        auto form = byte();
        if (domain == 1 && name(key)) {
            static constexpr std::string_view roaming = "__ysm_roaming_";
            result = key.starts_with(roaming) ? "variable.roaming." + key.substr(roaming.size())
                                              : "variable." + key;
        } else if (domain == 2 && name(key) && key != "args") {
            result = key == "_this" ? "this" : "temp." + key;
        } else if (domain == 3) {
            auto colon = key.find(':');
            if (colon == std::string::npos || !name(key.substr(colon + 1)))
                fail("Invalid Portable Program symbol");
            std::string ns = key.substr(0, colon), member = key.substr(colon + 1);
            if (ns == "query" || ns == "math" || ns == "ysm" || ns == "ctrl")
                result = ns + "." + member;
            else
                fail("Unsupported Portable Program host namespace");
        } else
            fail("Unsupported Portable Program symbol domain");
        if (form == 0)
            return result;
        if (form == 1 && domain == 3)
            return result + arguments(depth);
        fail("Unsupported Portable Program symbol invocation");
    }

    std::string intrinsic(unsigned depth) {
        static constexpr const char* tokens[] = {"",      "abs",  "clamp", "cos",       "exp",
                                                 "floor", "lerp", "max",   "min_angle", "min",
                                                 "mod",   "pow",  "round", "sin",       "sqrt"};
        static constexpr int arities[] = {0, 1, 3, 1, 1, 1, 3, 2, 1, 2, 2, 2, 1, 1, 1};
        auto op = byte();
        if (!op || op >= std::size(tokens))
            fail("Unsupported Portable Program math intrinsic");
        return std::string("math.") + tokens[op] + arguments(depth, arities[op]);
    }

    std::string node(unsigned depth) {
        if (depth > 96 || ++nodeCount > 4096)
            fail("Portable Program expression exceeds preview bounds");
        switch (byte()) {
        case 1:
            return number();
        case 2: {
            auto value = byte();
            if (value > 1)
                fail("Invalid Portable Program boolean");
            return value ? "1.0" : "0.0";
        }
        case 3: {
            std::string value = string();
            for (unsigned char c : value)
                if (c < 32 || c == 127 || c == '\'' || c == '\\')
                    fail("Unsupported Molang string literal");
            return "'" + value + "'";
        }
        case 5:
            return symbol(depth);
        case 6: {
            auto target = node(depth + 1), member = string();
            if (!name(member))
                fail("Invalid Portable Program member");
            return target + "." + member;
        }
        case 8: {
            static constexpr const char* ops[] = {"", "!", "-", "+"};
            auto op = byte();
            if (!op || op >= std::size(ops))
                fail("Unsupported Portable Program unary operation");
            auto value = node(depth + 1);
            if (op == 3)
                return "(" + value + ")";
            return "(" + std::string(ops[op]) + value + ")";
        }
        case 9: {
            static constexpr const char* ops[] = {
                "", "&&", "||", "<", "<=", ">", ">=", "==", "!=", "+", "-", "*", "/"};
            auto op = byte();
            if (!op || op >= std::size(ops))
                fail("Unsupported Portable Program binary operation");
            auto a = node(depth + 1), b = node(depth + 1);
            return "(" + a + " " + ops[op] + " " + b + ")";
        }
        case 10: {
            auto value = node(depth + 1), fallback = node(depth + 1);
            return "(" + value + " ?? " + fallback + ")";
        }
        case 11: {
            auto condition = node(depth + 1), yes = node(depth + 1);
            // 上游以 Unset 节点编码缺失的假分支；消费该节点后生成二元条件表达式。
            if (!remainingBytes.empty() && static_cast<uint8_t>(remainingBytes.front()) == 4) {
                if (depth >= 96 || ++nodeCount > 4096)
                    fail("Portable Program expression exceeds preview bounds");
                byte();
                return "(" + condition + " ? " + yes + ")";
            }
            auto no = node(depth + 1);
            return "(" + condition + " ? " + yes + " : " + no + ")";
        }
        case 12: {
            auto target = node(depth + 1);
            if (!(target.starts_with("temp.") || target.starts_with("variable.")) ||
                target.find_first_not_of(
                    "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.") != std::string::npos)
                fail("Unsupported Portable Program assignment target");
            return target + " = " + node(depth + 1);
        }
        case 13: {
            uint32_t count = integer();
            if (count > 4096)
                fail("Invalid Portable Program block length");
            std::string block = "{";
            for (uint32_t i = 0; i < count; i++)
                block += node(depth + 1) + ";";
            return block + "}";
        }
        case 14: {
            auto op = byte();
            if (op == 1) {
                auto hasValue = byte();
                if (hasValue == 1)
                    return "return " + node(depth + 1);
                if (!hasValue)
                    return "return 0";
            }
            if (op == 2)
                return "break";
            if (op == 3)
                return "continue";
            fail("Unsupported Portable Program control");
        }
        case 15: {
            auto count = node(depth + 1), body = node(depth + 1);
            if (!body.starts_with("{"))
                body = "{" + body + ";}";
            return "loop(" + count + "," + body + ")";
        }
        case 18:
            return intrinsic(depth);
        default:
            fail("Unsupported Portable Program animation node");
        }
    }
};
} // namespace ysm::formats::portableMolang
