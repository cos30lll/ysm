#include "projection/PlayerAssets.h"
#include <codec/image.h>
#include <spng.h>
#include <memory>

namespace ysm::formats {

// 已验证的单帧 PNG 可直接复制；其他编码先统一解码到 RGBA，再交给 spng 编码。
Bytes encodePng(View original, const ysm::proto::common::Image& image) {
    require(image.width && image.height && image.width <= 8192 && image.height <= 8192 &&
                uint64_t(image.width) * image.height <= 8u * 1024 * 1024 && image.frame_count == 1,
            "Unsupported player image");
    Bytes pixels;
    View rgba = original;
    if (image.format != "RGBA") {
        const auto info = codec::ImageProbe(original);
        check(info.status());
        require(info->width == image.width && info->height == image.height && info->frame_count == 1,
                "Player image dimensions or frame count differ");
        if (info->format == codec::ImageFormat::kPng)
            return Bytes(original.begin(), original.end());
        pixels.resize(size_t(image.width) * image.height * 4);
        check(codec::ImageDecode(original, *info, pixels));
        rgba = pixels;
    }
    require(rgba.size() == size_t(image.width) * image.height * 4, "Invalid RGBA player texture");
    std::unique_ptr<spng_ctx, decltype(&spng_ctx_free)> ctx(spng_ctx_new(SPNG_CTX_ENCODER), &spng_ctx_free);
    require(bool(ctx) && !spng_set_option(ctx.get(), SPNG_ENCODE_TO_BUFFER, 1), "PNG encoder init failed");
    spng_ihdr header{};
    header.width = image.width;
    header.height = image.height;
    header.bit_depth = 8;
    header.color_type = SPNG_COLOR_TYPE_TRUECOLOR_ALPHA;
    require(!spng_set_ihdr(ctx.get(), &header) &&
                !spng_encode_image(ctx.get(), rgba.data(), rgba.size(), SPNG_FMT_PNG, SPNG_ENCODE_FINALIZE),
            "PNG encoding failed");
    int err = 0;
    size_t length = 0;
    std::unique_ptr<void, decltype(&free)> out(spng_get_png_buffer(ctx.get(), &length, &err), &free);
    require(bool(out) && !err, "PNG buffer missing");
    auto first = static_cast<const uint8_t*>(out.get());
    return Bytes(first, first + length);
}

} // namespace ysm::formats
