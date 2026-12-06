#include "container/ModelInput.h"
#include "projection/PlayerAssets.h"
#include <android/log.h>
#include <jni.h>
#include <codec/blake3.h>
#include <codec/image.h>
#include <cryptopp/sha.h>
#include <legacy/bundle.h>
#include <array>
#include <filesystem>
#include <fstream>

using namespace ysm;
using namespace ysm::formats;
namespace fs = std::filesystem;

// JNI 导出名由 BinaryModels 的包名和方法名确定。C++ 读取失败时转换为 Java 的 IOException。
extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_BinaryModels_load(JNIEnv* env, jclass,
                                                                         jbyteArray input,
                                                                         jstring directory) {
    try {
        jsize length = env->GetArrayLength(input);
        require(length > 0 && length <= 128u * 1024 * 1024, "Unsupported model size");
        Bytes content(length);
        env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte*>(content.data()));
        if (env->ExceptionCheck())
            return;
        const char* path = env->GetStringUTFChars(directory, nullptr);
        if (!path)
            return;
        std::string base(path);
        env->ReleaseStringUTFChars(directory, path);
        AssetStaging out(base);
        unpackModel(content, out);
    } catch (const std::exception& e) {
        __android_log_print(ANDROID_LOG_WARN, "YsmBedrock", "Model input: %s", e.what());
        env->ThrowNew(env->FindClass("java/io/IOException"), e.what());
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_org_ysm_bedrock_BinaryModels_texturePng(JNIEnv* env, jclass,
                                                                                     jbyteArray input) {
    try {
        jsize length = env->GetArrayLength(input);
        require(length > 0 && length <= 32 * 1024 * 1024, "Unsupported texture size");
        Bytes source(length);
        env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte*>(source.data()));
        if (env->ExceptionCheck())
            return nullptr;
        auto info = ysm::codec::ImageProbe(source);
        check(info.status());
        Bytes encoded = encodePng(source, {0, "", info->width, info->height, info->frame_count});
        jbyteArray output = env->NewByteArray(static_cast<jsize>(encoded.size()));
        if (output)
            env->SetByteArrayRegion(output, 0, static_cast<jsize>(encoded.size()),
                                    reinterpret_cast<const jbyte*>(encoded.data()));
        return output;
    } catch (const std::exception& error) {
        env->ThrowNew(env->FindClass("java/io/IOException"), error.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT jstring JNICALL Java_org_ysm_bedrock_BinaryModels_blake3File(JNIEnv* env, jclass,
                                                                                  jbyteArray utf8Path) {
    try {
        std::string path(env->GetArrayLength(utf8Path), '\0');
        env->GetByteArrayRegion(utf8Path, 0, path.size(), reinterpret_cast<jbyte*>(path.data()));
        if (env->ExceptionCheck())
            return nullptr;
        require(path.find('\0') == std::string::npos, "Invalid identity input path");
        std::ifstream input(path, std::ios::binary);
        require(input.is_open(), "Could not open identity input");
        ysm::codec::Blake3Hasher hasher;
        std::array<uint8_t, 8192> buffer;
        while (input) {
            input.read(reinterpret_cast<char*>(buffer.data()), buffer.size());
            hasher.Update(View(buffer.data(), static_cast<size_t>(input.gcount())));
        }
        require(input.eof() && !input.bad(), "Could not read identity input");
        std::array<uint8_t, 32> digest;
        hasher.Finalize(digest);
        constexpr char digits[] = "0123456789abcdef";
        std::string result;
        for (uint8_t b : digest) {
            result.push_back(digits[b >> 4]);
            result.push_back(digits[b & 15]);
        }
        return env->NewStringUTF(result.c_str());
    } catch (const std::exception& error) {
        env->ThrowNew(env->FindClass("java/io/IOException"), error.what());
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL Java_org_ysm_bedrock_BinaryModels_verifyAuthorExport(JNIEnv* env, jclass,
                                                                                       jbyteArray utf8Path,
                                                                                       jbyteArray expected) {
    try {
        require(env->GetArrayLength(expected) == CryptoPP::SHA256::DIGESTSIZE, "Invalid source digest");
        std::string path(env->GetArrayLength(utf8Path), '\0');
        env->GetByteArrayRegion(utf8Path, 0, path.size(), reinterpret_cast<jbyte*>(path.data()));
        require(path.find('\0') == std::string::npos, "Invalid export path");
        legacy::bundle::LegacyBundle archive{fs::path(path)};
        check(archive.Ok());
        CryptoPP::SHA256 digest;
        BufferManaged raw;
        auto length = [&](uint64_t size, unsigned bytes) {
            uint8_t bigEndian[8]{};
            for (unsigned index = 0; index < bytes; ++index) {
                bigEndian[bytes - index - 1] = static_cast<uint8_t>(size >> (8 * index));
            }
            digest.Update(bigEndian, bytes);
        };
        check(archive.Visit([&](legacy::bundle::LegacyBundle::Entry&& entry) {
            const auto name = entry.FullName();
            check(archive.Extract(entry, raw));
            length(name.size(), 4);
            digest.Update(reinterpret_cast<const uint8_t*>(name.data()), name.size());
            length(raw.size(), 8);
            digest.Update(raw.data(), raw.size());
        }));
        uint8_t original[CryptoPP::SHA256::DIGESTSIZE]{};
        env->GetByteArrayRegion(expected, 0, sizeof(original), reinterpret_cast<jbyte*>(original));
        require(digest.Verify(original), "Official YSM source export read-back differs");
    } catch (const std::exception& e) {
        env->ThrowNew(env->FindClass("java/io/IOException"), e.what());
    }
}
