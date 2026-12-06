#pragma once
#include <array>
#include <cstdint>
#include <string>
#include <string_view>

// 结构只保存 RVA 和字节偏移。进程实际加载地址由 GameImage 核对 ELF 后提供。
struct GameVersion {
    std::string version;
    std::array<unsigned char, 20> buildId{};
    std::array<unsigned char, 32> gameApkSha256{};
    std::array<unsigned char, 12> preConfigureBytes{};
    std::array<unsigned char, 16> swapBuffersBytes{};

#define GameBinding(kind, name) uintptr_t name{};
#include "GameBindingFields.inc"
#undef GameBinding
};

enum class BindingKind { Code, Data, Slot, Field };
struct BindingField {
    const char* name;
    BindingKind kind;
    uintptr_t GameVersion::* member;
};
inline constexpr BindingField bindingFields[] = {
#define GameBinding(kind, name) {#name, BindingKind::kind, &GameVersion::name},
#include "GameBindingFields.inc"
#undef GameBinding
};

// 全部字段通过验证后才发布。已有回调可能跨线程读取，因此同一进程只接受一个配置。
bool parseGameVersion(std::string_view expectedVersion, std::string_view text, GameVersion& result,
                      std::string& error);
extern const GameVersion& gameVersion;
uintptr_t gameImageBase();
