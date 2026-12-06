#include "container/ModelInput.h"
#include "container/MxcReader.h"
#include "projection/PlayerAssets.h"
#include <codec/7z.h>
#include <legacy/bundle.h>
#include <legacy/v3.h>
#include <algorithm>
#include <cctype>
#include <cstring>

namespace ysm::formats {

namespace {
void loadMxc(View bytes, AssetStaging& out) {
    auto asset = mxc::read(bytes);
    Blobs blobs;
    ExtraAssets extra;
    for (const auto& [name, data] : asset.files)
        if (name.starts_with("blob-")) {
            std::string id = name.substr(5);
            size_t consumed = 0;
            auto resolved = std::stoul(id, &consumed);
            require(consumed == id.size() && resolved && std::to_string(resolved) == id &&
                        resolved <= UINT32_MAX,
                    "Invalid model blob index");
            blobs.emplace(static_cast<uint32_t>(resolved), data);
        }
    for (const auto& [name, descriptor] : asset.previews) {
        auto encoding = descriptor.first;
        std::transform(encoding.begin(), encoding.end(), encoding.begin(),
                       [](unsigned char c) { return std::toupper(c); });
        auto packed = descriptor.second;
        extra.previews.emplace(
            name, std::pair{View(asset.files.at(name)), Image{0, encoding, packed >> 16, packed & 65535, 1}});
    }
    writePlayerAssets(out, asset.files.at("manifest"), blobs, extra, asset.identity);
}
void loadV3(View bytes, AssetStaging& out) {
    auto imported = legacy::v3::Import(bytes);
    check(imported.status());
    Blobs blobs;
    ExtraAssets extra;
    View manifest;
    for (const auto& payload : imported->payloads) {
        View data(payload.bytes.data(), payload.bytes.size());
        using K = legacy::v3::PayloadKind;
        if (payload.kind == K::kManifest)
            manifest = data;
        if (payload.kind == K::kModelData || payload.kind == K::kBlobImage || payload.kind == K::kStringData)
            require(blobs.emplace(payload.logical_id, data).second, "Duplicate native blob index");
        if (payload.kind == K::kSoundStream)
            require(extra.sounds.emplace(payload.name, data).second, "Duplicate named sound");
        if (payload.kind == K::kNamedImage &&
            (payload.name == "thumb-button" || payload.name == "thumb-icon")) {
            require(payload.image.has_value(), "Missing preview dimensions");
            auto& image = *payload.image;
            auto format = payload.encoding == legacy::v3::PayloadEncoding::kRgba ? "RGBA" : "encoded";
            extra.previews.emplace(payload.name, std::pair{data, Image{0, format, image.width, image.height,
                                                                       image.frame_count}});
        }
    }
    writePlayerAssets(out, manifest, blobs, extra);
}
template <class Archive> void stageArchive(View bytes, AssetStaging& out) {
    Archive archive(bytes);
    check(archive.Ok());
    size_t entries = 0;
    uint64_t total = 0;
    check(archive.Visit([&](typename Archive::Entry&& entry) {
        ++entries;
        total += entry.Size();
        require(entries <= 4096 && entry.Size() <= 32u * 1024 * 1024 && total <= 128u * 1024 * 1024,
                "Archive exceeds player model bounds");
    }));
    BufferManaged buffer;
    check(archive.Visit([&](typename Archive::Entry&& e) {
        auto name = std::string(e.FullName());
        check(archive.Extract(e, buffer));
        out.writeFile(name, {buffer.data(), buffer.size()});
    }));
}
} // namespace

void unpackModel(View content, AssetStaging& out) {
    if (content.size() >= 8 && !memcmp(content.data(), "YSGP", 4))
        stageArchive<legacy::bundle::LegacyBundle>(content, out);
    else if (content.size() >= 6 && !memcmp(content.data(), "7z\xbc\xaf\x27\x1c", 6))
        stageArchive<codec::SevenZip>(content, out);
    else if (content.size() >= 10 && !memcmp(content.data(), "\xef\xbb\xbfYSGP2\n\n", 10))
        loadMxc(content, out);
    else if (content.size() >= 9 && !memcmp(content.data(), "\xef\xbb\xbfYSGP\r\n", 9))
        loadV3(content, out);
    else
        throw std::runtime_error("Unrecognized YSM model header");
}

} // namespace ysm::formats
