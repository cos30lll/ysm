#include "GameVersion.h"
#include <android/log.h>
#include <jni.h>
#include <link.h>
#include <atomic>
#include <cstring>
#include <mutex>

namespace {
GameVersion activeVersion;
std::mutex configurationLock;
std::atomic<bool> configured{};
std::atomic<uintptr_t> verifiedBase{};

bool matchesBuildId(const dl_phdr_info& image, const GameVersion& config) {
    for (unsigned i = 0; i < image.dlpi_phnum; ++i) {
        const auto& header = image.dlpi_phdr[i];
        if (header.p_type != PT_NOTE)
            continue;
        auto* cursor = reinterpret_cast<const unsigned char*>(image.dlpi_addr + header.p_vaddr);
        const auto* end = cursor + header.p_filesz;
        while (size_t(end - cursor) >= sizeof(Elf64_Nhdr)) {
            Elf64_Nhdr note;
            std::memcpy(&note, cursor, sizeof(note));
            cursor += sizeof(note);
            const size_t nameBytes = (size_t(note.n_namesz) + 3) & ~size_t(3);
            const size_t dataBytes = (size_t(note.n_descsz) + 3) & ~size_t(3);
            if (nameBytes > size_t(end - cursor) || dataBytes > size_t(end - cursor) - nameBytes)
                break;
            if (note.n_type == NT_GNU_BUILD_ID && note.n_namesz == 4 && !std::memcmp(cursor, "GNU", 4) &&
                note.n_descsz == config.buildId.size() &&
                !std::memcmp(cursor + nameBytes, config.buildId.data(), config.buildId.size()))
                return true;
            cursor += nameBytes + dataBytes;
        }
    }
    return false;
}

bool mapped(const dl_phdr_info& image, uintptr_t offset, size_t size, unsigned flags) {
    for (unsigned i = 0; i < image.dlpi_phnum; ++i) {
        const auto& segment = image.dlpi_phdr[i];
        if (segment.p_type != PT_LOAD || (segment.p_flags & flags) != flags || offset < segment.p_vaddr ||
            size > segment.p_memsz)
            continue;
        if (offset - segment.p_vaddr <= segment.p_memsz - size)
            return true;
    }
    return false;
}

struct ImageLookup {
    const GameVersion& config;
    bool found{};
    uintptr_t base{};
};

int findImage(dl_phdr_info* image, size_t, void* context) {
    const char* path = image->dlpi_name;
    if (!path)
        return 0;
    const char* slash = std::strrchr(path, '/');
    if (std::strcmp(slash ? slash + 1 : path, "libminecraftpe.so"))
        return 0;
    auto& lookup = *static_cast<ImageLookup*>(context);
    lookup.found = true;
    if (!matchesBuildId(*image, lookup.config))
        return 0;
    for (const auto& field : bindingFields) {
        const auto offset = lookup.config.*field.member;
        if (field.kind == BindingKind::Code && !mapped(*image, offset, 4, PF_X))
            return 0;
        if (field.kind == BindingKind::Data && !mapped(*image, offset, sizeof(void*), PF_R))
            return 0;
    }
    // 两个菜单入口还会读取指令签名，完整范围须落在同一可读可执行段里。
    if (!mapped(*image, lookup.config.swapBuffersImport, lookup.config.swapBuffersBytes.size(),
                PF_R | PF_X) ||
        !mapped(*image, lookup.config.preConfigureApp, lookup.config.preConfigureBytes.size(), PF_R | PF_X))
        return 0;
    lookup.base = image->dlpi_addr;
    return 1;
}

std::string readString(JNIEnv* env, jstring source) {
    if (!source)
        return {};
    const char* value = env->GetStringUTFChars(source, nullptr);
    if (!value)
        return {};
    std::string result(value);
    env->ReleaseStringUTFChars(source, value);
    return result;
}

bool sameBindings(const GameVersion& a, const GameVersion& b) {
    if (a.version != b.version || a.buildId != b.buildId || a.gameApkSha256 != b.gameApkSha256 ||
        a.preConfigureBytes != b.preConfigureBytes || a.swapBuffersBytes != b.swapBuffersBytes)
        return false;
    for (const auto& field : bindingFields)
        if (a.*field.member != b.*field.member)
            return false;
    return true;
}
} // namespace

const GameVersion& gameVersion = activeVersion;

uintptr_t gameImageBase() {
    if (!configured.load(std::memory_order_acquire))
        return 0;
    const auto cached = verifiedBase.load(std::memory_order_acquire);
    if (cached)
        return cached;
    // Java 初始化有时早于游戏 SO 加载，仅缓存成功结果，后续绑定会重试。
    ImageLookup lookup{gameVersion};
    dl_iterate_phdr(findImage, &lookup);
    uintptr_t expected = 0;
    if (lookup.base && verifiedBase.compare_exchange_strong(expected, lookup.base, std::memory_order_release)) {
        __android_log_print(ANDROID_LOG_INFO, "YsmVersion", "Verified delayed game image for %s", gameVersion.version.c_str());
    }
    return lookup.base;
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_ysm_bedrock_ResourceReload_configureVersion(JNIEnv* env, jclass,
                                                                                      jstring version,
                                                                                      jstring text) {
    auto requested = readString(env, version);
    if (env->ExceptionCheck())
        return false;
    auto source = readString(env, text);
    if (env->ExceptionCheck())
        return false;
    GameVersion candidate;
    std::string error;
    if (!parseGameVersion(requested, source, candidate, error)) {
        __android_log_print(ANDROID_LOG_ERROR, "YsmVersion", "%s: %s", requested.c_str(), error.c_str());
        return false;
    }

    std::lock_guard<std::mutex> guard(configurationLock);
    if (configured.load(std::memory_order_relaxed))
        return sameBindings(activeVersion, candidate);
    ImageLookup lookup{candidate};
    dl_iterate_phdr(findImage, &lookup);
    if (lookup.found && !lookup.base) {
        __android_log_print(ANDROID_LOG_ERROR, "YsmVersion", "Incompatible game image for %s",
                            requested.c_str());
        return false;
    }
    activeVersion = std::move(candidate);
    verifiedBase.store(lookup.base, std::memory_order_release);
    configured.store(true, std::memory_order_release);
    __android_log_print(ANDROID_LOG_INFO, "YsmVersion", "Configured %s (game image %s)", requested.c_str(),
                        lookup.base ? "verified" : "pending");
    return true;
}
