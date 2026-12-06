#include "GameVersion.h"
#include <charconv>
#include <utility>
#include <map>

namespace {
std::string_view trim(std::string_view value) {
    const size_t first = value.find_first_not_of(" \t\r");
    return first == value.npos ? std::string_view{}
                               : value.substr(first, value.find_last_not_of(" \t\r") - first + 1);
}

bool hexNumber(std::string_view text, uintptr_t& result) {
    if (text.empty())
        return false;
    auto end = text.data() + text.size();
    auto parsed = std::from_chars(text.data(), end, result, 16);
    return parsed.ec == std::errc{} && parsed.ptr == end;
}

template <size_t N> bool hexBytes(std::string_view value, std::array<unsigned char, N>& bytes) {
    if (value.size() != N * 2)
        return false;
    for (size_t i = 0; i < N; i++) {
        uintptr_t next;
        if (!hexNumber(value.substr(i * 2, 2), next))
            return false;
        bytes[i] = static_cast<unsigned char>(next);
    }
    return true;
}

using Entries = std::map<std::string_view, std::string_view>;
bool readEntries(std::string_view text, Entries& entries, std::string& error) {
    unsigned lineNumber = 0;
    while (!text.empty()) {
        ++lineNumber;
        const auto end = text.find('\n');
        const auto line = trim(text.substr(0, end));
        text = end == text.npos ? std::string_view{} : text.substr(end + 1);
        if (line.empty() || line.front() == '#')
            continue;
        const size_t equals = line.find('=');
        if (equals == line.npos || trim(line.substr(0, equals)).empty()) {
            error = "missing key or '=' at line " + std::to_string(lineNumber);
            return false;
        }
        auto key = trim(line.substr(0, equals));
        if (!entries.emplace(key, trim(line.substr(equals + 1))).second) {
            error = "duplicate key: " + std::string(key);
            return false;
        }
    }
    return true;
}

bool validOffset(BindingKind kind, uintptr_t value) {
    switch (kind) {
    case BindingKind::Code:
        return value != 0 && value % 4 == 0;
    case BindingKind::Data:
        return value != 0 && value % sizeof(void*) == 0;
    case BindingKind::Slot:
        return value % sizeof(void*) == 0;
    case BindingKind::Field:
        return true;
    }
    return false;
}
} // namespace

bool parseGameVersion(std::string_view expectedVersion, std::string_view text, GameVersion& result,
                      std::string& error) {
    Entries entries;
    if (!readEntries(text, entries, error))
        return false;
    auto take = [&](std::string_view key) {
        auto item = entries.extract(key);
        return item.empty() ? std::string_view{} : item.mapped();
    };

    GameVersion candidate;
    candidate.version = take("version");
    if (candidate.version.empty() || candidate.version != expectedVersion) {
        error = "version does not match game package";
        return false;
    }
    if (!hexBytes(take("buildId"), candidate.buildId) ||
        !hexBytes(take("gameApkSha256"), candidate.gameApkSha256) ||
        !hexBytes(take("preConfigureBytes"), candidate.preConfigureBytes) ||
        !hexBytes(take("swapBuffersBytes"), candidate.swapBuffersBytes)) {
        error = "missing or malformed image identity or instruction signature";
        return false;
    }
    for (const auto& field : bindingFields) {
        auto value = take(field.name);
        auto& target = candidate.*field.member;
        if (value.size() < 3 || value.substr(0, 2) != "0x" || !hexNumber(value.substr(2), target) ||
            !validOffset(field.kind, target)) {
            error = "invalid or missing " + std::string(field.name);
            return false;
        }
    }
    if (!entries.empty()) {
        error = "unknown key: " + std::string(entries.begin()->first);
        return false;
    }
    // 热路径按步长遍历两类数组，字段引用必须完整落在相应记录内。
    if (candidate.boneBytes < sizeof(float) * 16 ||
        candidate.bonePose > candidate.boneBytes - sizeof(float) * 16 ||
        candidate.boneName > candidate.boneBytes - sizeof(uint64_t) ||
        candidate.seatBytes < sizeof(int64_t) ||
        candidate.seatActorId > candidate.seatBytes - sizeof(int64_t)) {
        error = "bone or seat layout exceeds its record size";
        return false;
    }
    result = std::move(candidate);
    return true;
}
