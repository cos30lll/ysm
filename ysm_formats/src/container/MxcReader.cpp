#include "container/MxcReader.h"
#include <codec/blake3.h>
#include <codec/zstd.h>
#include <algorithm>
#include <array>
#include <cstring>
#include <set>

namespace ysm::formats::mxc {
namespace {

// 每次读取都从剩余字节前端消费，可变长表和子块使用各自的游标，避免跨区读取。
struct Cursor {
    View remaining;
    View take(size_t length) {
        require(length <= remaining.size(), "Truncated MXC");
        auto bytes = remaining.first(length);
        remaining = remaining.subspan(length);
        return bytes;
    }
    uint32_t readInteger(size_t length) {
        uint32_t value = 0;
        auto bytes = take(length);
        for (size_t i = 0; i < length; i++)
            value |= uint32_t(bytes[i]) << (i * 8);
        return value;
    }
    std::string readAscii(size_t length, bool padded = false) {
        auto bytes = take(length);
        size_t textLength = bytes.size();
        if (padded) {
            while (textLength && !bytes[textLength - 1])
                --textLength;
        }
        for (size_t i = 0; i < textLength; i++)
            require(bytes[i] && bytes[i] <= 127, "Invalid MXC ASCII");
        return {reinterpret_cast<const char*>(bytes.data()), textLength};
    }
    std::string readShortString() { return readAscii(readInteger(1)); }
};
struct Descriptor {
    std::string name, encoding;
    uint32_t size, decodedSize, alignmentShift;
    View digest;
};
void verifyDigest(View bytes, View expected) {
    std::array<uint8_t, 32> digest{};
    ysm::codec::Blake3Hash(bytes, digest);
    require(std::equal(digest.begin(), digest.end(), expected.begin(), expected.end()),
            "MXC BLAKE3 integrity check failed");
}
struct Header {
    uint32_t propertyCount;
    uint32_t chunkCount;
    uint32_t propertyBytes;
    uint32_t tableBytes;
};

Header readHeader(Cursor& input) {
    require(!memcmp(input.take(10).data(), "\xef\xbb\xbfYSGP2\n\n", 10), "Wrong MXC signature");
    auto stop = std::find(input.remaining.begin(), input.remaining.end(), 0);
    auto summaryLength = static_cast<size_t>(stop - input.remaining.begin());
    require(stop != input.remaining.end() && summaryLength <= 16384, "Invalid MXC summary");
    input.take(summaryLength + 1);
    auto headerSize = input.readInteger(2);
    require(headerSize >= 64, "Invalid MXC header length");
    require(input.readInteger(1) == 0 && input.readInteger(2) == 1 && input.readInteger(2) == 1 &&
                input.readAscii(13, true) == "unstable",
            "Unsupported MXC wire version");
    require(input.readAscii(32, true) == "mixel/character", "Unsupported MXC schema");
    uint32_t propertyCount = input.readInteger(2), chunkCount = input.readInteger(2),
             propertyBytes = input.readInteger(4), tableBytes = input.readInteger(4);
    require(propertyCount <= 32767 && chunkCount > 0 && chunkCount <= 32767, "Invalid MXC table count");
    input.take(headerSize - 64);
    return {propertyCount, chunkCount, propertyBytes, tableBytes};
}

std::string readIdentity(Cursor propertiesInput, uint32_t propertyCount) {
    std::map<int, std::string> properties;
    for (uint32_t i = 0; i < propertyCount; i++) {
        auto key = propertiesInput.readInteger(2);
        auto value = propertiesInput.readShortString();
        require(key <= 32767 && properties.emplace(key, std::move(value)).second,
                "Duplicate or invalid MXC schema property");
    }
    require(propertiesInput.remaining.empty() && properties[0] == "0.1.1-unstable" &&
                !properties[1].empty() && !properties[2].empty() && !properties[3].empty(),
            "Incomplete or unsupported MXC model identity");
    return properties.at(2);
}

std::vector<Descriptor> readChunkTable(Cursor table, uint32_t chunkCount) {
    std::vector<Descriptor> entries;
    std::set<std::string> names;
    for (uint32_t i = 0; i < chunkCount; i++) {
        Descriptor entry;
        entry.name = table.readShortString();
        entry.encoding = table.readShortString();
        entry.size = table.readInteger(4);
        entry.decodedSize = table.readInteger(4);
        require(table.readInteger(4) == 0, "Unsupported MXC flags");
        entry.alignmentShift = table.readInteger(1);
        entry.digest = table.take(32);
        require(entry.alignmentShift <= 8 && names.insert(entry.name).second,
                "Invalid or duplicate MXC descriptor");
        entries.push_back(entry);
    }
    require(table.remaining.empty(), "Trailing MXC chunk table data");
    return entries;
}

// 第一个 verification 块的摘要覆盖从文件头到块表末尾的原始字节，不包含自身。
void verifyHeaderAndTable(View bytes, Cursor& input, const Descriptor& entry) {
    require(entry.name == "verification" && entry.encoding == "BLAKE3" && entry.alignmentShift == 0 &&
                !entry.decodedSize && entry.size >= 34 &&
                std::all_of(entry.digest.begin(), entry.digest.end(), [](auto x) { return !x; }),
            "Unsupported MXC verification descriptor");
    auto verified = bytes.first(bytes.size() - input.remaining.size());
    Cursor verification{input.take(entry.size)};
    verifyDigest(verified, verification.take(32));
    auto signatureLength = verification.readInteger(2);
    require(verification.remaining.size() == signatureLength, "Malformed MXC verification signature");
}

void readChunk(size_t fileSize, Cursor& input, const Descriptor& entry, Asset& asset, uint64_t& totalBytes) {
    size_t offset = fileSize - input.remaining.size(), alignment = 1u << entry.alignmentShift;
    auto padding = input.take((alignment - offset % alignment) % alignment);
    require(std::all_of(padding.begin(), padding.end(), [](auto x) { return !x; }), "Nonzero MXC padding");
    auto stored = input.take(entry.size);
    Bytes owned;
    View logical = stored;
    if (entry.encoding == "zstd") {
        // 官方编译器也为零字节 protobuf 写入 zstd 帧，因此允许解压长度为零。
        require(entry.decodedSize <= 128u * 1024 * 1024, "Invalid logical MXC chunk length");
        owned.resize(entry.decodedSize);
        auto result = ysm::codec::ZstdDecompress(stored, owned);
        require(result.ok() && *result == owned.size(), "MXC zstd data does not match the descriptor");
        logical = owned;
    } else {
        static const std::set<std::string> direct = {"",     "PNG",  "JPEG", "RGBA", "WEBP", "AVIF",
                                                     "ZTX",  "OPUS", "OGG",  "ogg",  "png",  "jpeg",
                                                     "webp", "avif", "ztx",  "rgba"};
        require(direct.count(entry.encoding), "Unsupported MXC encoding");
    }
    totalBytes += logical.size();
    require(totalBytes <= 256u * 1024 * 1024, "MXC model exceeds decoded memory limit");
    verifyDigest(logical, entry.digest);
    bool preview = entry.name == "thumb-button" || entry.name == "thumb-icon";
    if (preview)
        asset.previews.emplace(entry.name, std::pair{entry.encoding, entry.decodedSize});
    if (entry.name == "manifest" || entry.name.starts_with("blob-") || preview) {
        if (entry.encoding != "zstd")
            owned.assign(logical.begin(), logical.end());
        asset.files.emplace(entry.name, std::move(owned));
    }
}

} // namespace

Asset read(View bytes) {
    Cursor input{bytes};
    const auto header = readHeader(input);
    Asset asset{readIdentity({input.take(header.propertyBytes)}, header.propertyCount), {}, {}};
    const auto entries = readChunkTable({input.take(header.tableBytes)}, header.chunkCount);
    verifyHeaderAndTable(bytes, input, entries.front());

    uint64_t totalBytes = 0;
    for (size_t index = 1; index < entries.size(); ++index) {
        readChunk(bytes.size(), input, entries[index], asset, totalBytes);
    }
    require(input.remaining.empty() && asset.files.contains("manifest"),
            "Incomplete MXC model or trailing bytes");
    return asset;
}

} // namespace ysm::formats::mxc
