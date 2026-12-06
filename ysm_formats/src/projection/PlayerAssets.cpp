#include "projection/PlayerAssets.h"
#include "projection/ModelProjection.h"
#include <proto/manifest/manifest.proto.h>
#include <proto/asset/strings/StringData.proto.h>
#include <algorithm>
#include <cstring>
#include <set>

namespace ysm::formats {

namespace {
Json stringPairs(const std::vector<ysm::proto::common::StringPair>& pairs) {
    Json result = Json::object();
    for (const auto& pair : pairs)
        result[pair.key] = pair.value;
    return result;
}

Json playerSettings(const ysm::proto::manifest::info::Info& info) {
    const auto& settings = info.settings;
    Json props = {{"free", info.properties.free},
                  {"origin_ver", info.properties.origin_ver},
                  {"extra_animation", stringPairs(settings.extra_animation)},
                  {"disable_preview_rotation", settings.disable_preview_rotation}};
    if (settings.preview_animation)
        props["preview_animation"] = *settings.preview_animation;
    if (settings.default_texture)
        props["default_texture"] = *settings.default_texture;
    Json buttons = Json::array();
    for (const auto& button : settings.extra_animation_buttons) {
        Json forms = Json::array();
        for (const auto& form : button.config_forms) {
            auto read = programText(form.read_program);
            Json labels = Json::object();
            for (const auto& label : form.labels) {
                labels[label.name] = programText(label.action_program);
            }
            forms.push_back({{"type", form.type},
                             {"title", form.title},
                             {"description", form.description},
                             {"value", read},
                             {"min", form.min},
                             {"max", form.max},
                             {"step", form.step},
                             {"labels", std::move(labels)}});
        }
        buttons.push_back({{"id", button.id},
                           {"name", button.name},
                           {"sound", button.sound},
                           {"config_forms", std::move(forms)}});
    }
    props["extra_animation_buttons"] = std::move(buttons);
    Json groups = Json::array();
    for (const auto& group : settings.extra_animation_classify) {
        groups.push_back({{"id", group.id}, {"extra_animation", stringPairs(group.extra_animation)}});
    }
    props["extra_animation_classify"] = std::move(groups);
    return props;
}
using Target = proto::manifest::asset::RenderTarget;
bool validComponent(const std::string& name) {
    return !name.empty() && name.size() <= 240 && name != "." && name != ".." &&
           std::none_of(name.begin(), name.end(), [](unsigned char c) {
               return c < 32 || c == 127 || c == '/' || c == '\\' || c == ':';
           });
}
std::string resourcePath(const std::string& dir, const std::string& key, const std::string& suffix) {
    size_t start = 0;
    do {
        auto end = key.find('/', start);
        require(validComponent(key.substr(start, end - start)), "Invalid resource name");
        if (end == std::string::npos)
            break;
        start = end + 1;
    } while (true);
    return dir + "/" + key + suffix;
}
std::string writeImage(AssetStaging& out, const Blobs& blobs, const Image& image, const std::string& path) {
    out.writeFile(path, encodePng(blobs.at(image.blob_id), image));
    return path;
}
Json textureSet(AssetStaging& out, const Blobs& blobs, const proto::manifest::asset::PBRTextureSet& set,
                const std::string& folder, const std::string& label) {
    auto uv = writeImage(out, blobs, set.uv, folder + "/" + label + ".png");
    if (!set.normal && !set.specular)
        return uv;
    Json result = {{"uv", uv}};
    if (set.normal)
        result["normal"] = writeImage(out, blobs, *set.normal, folder + "/pbr/normal.png");
    if (set.specular)
        result["specular"] = writeImage(out, blobs, *set.specular, folder + "/pbr/specular.png");
    return result;
}
Json playerFiles(AssetStaging& out, const Blobs& blobs, const Target& target, Json& props,
                 const std::optional<std::string>& defaultTexture, bool legacyProjection) {
    auto model = decode<wire::Model>(blobs.at(target.blob_id));
    Json meshes = Json::object(), clips = Json::object(), controls = Json::array(), textures = Json::array();
    for (const auto& entry : model.geoModels) {
        std::string path = entry.key == "main" || entry.key == "arm"
                               ? entry.key + ".json"
                               : "models/file-" + std::to_string(meshes.size()) + ".json";
        out.writeJson(path, projectGeometry(entry.value));
        meshes[entry.key] = path;
    }
    for (const auto& entry : model.animationFiles) {
        std::string path = entry.key == "main" || entry.key == "extra"
                               ? entry.key + ".animation.json"
                               : "animations/file-" + std::to_string(clips.size()) + ".json";
        out.writeJson(path, projectAnimations(entry.value));
        clips[entry.key] = path;
    }
    for (const auto& entry : model.animationControllers) {
        auto path = "controllers/file-" + std::to_string(controls.size()) + ".json";
        out.writeJson(path, projectControllers(entry.bytes, legacyProjection));
        controls.push_back(path);
    }
    for (const auto& entry : target.textures) {
        std::string label = entry.key;
        if (label.ends_with(".png"))
            label.resize(label.size() - 4);
        if (!validComponent(label))
            label = "texture-" + std::to_string(entry.value.uv.blob_id);
        auto folder = "textures/" + std::to_string(textures.size());
        textures.push_back(textureSet(out, blobs, entry.value, folder, label));
        if (defaultTexture == entry.key)
            props["default_texture"] = label;
    }
    require(meshes.contains("main") && meshes.contains("arm") && !textures.empty(),
            "Incomplete player geometry or texture");
    return {{"model", std::move(meshes)},
            {"animation", std::move(clips)},
            {"animation_controllers", std::move(controls)},
            {"texture", std::move(textures)}};
}
Json replacement(AssetStaging& out, const Blobs& blobs, const Target& target, const std::string& dir,
                 bool legacyProjection) {
    auto model = decode<wire::Model>(blobs.at(target.blob_id));
    Json item = {{"match", target.match}};
    for (const auto& entry : model.geoModels)
        if (entry.key == "main") {
            out.writeJson(dir + "/model.json", projectGeometry(entry.value));
            item["model"] = dir + "/model.json";
        }
    for (const auto& entry : model.animationFiles)
        if (entry.key == "main") {
            out.writeJson(dir + "/animation.json", projectAnimations(entry.value));
            item["animation"] = dir + "/animation.json";
        }
    for (const auto& entry : model.animationControllers)
        if (entry.key == "main") {
            out.writeJson(dir + "/controller.json", projectControllers(entry.bytes, legacyProjection));
            item["controller"] = dir + "/controller.json";
        }
    if (!target.textures.empty()) {
        auto it = std::find_if(target.textures.begin(), target.textures.end(),
                               [](const auto& e) { return e.key == "default"; });
        const auto& set = it == target.textures.end() ? target.textures.front().value : it->value;
        item["texture"] = textureSet(out, blobs, set, dir, "texture");
    }
    return item;
}
void writeOgg(AssetStaging& out, const std::string& name, View bytes) {
    require(bytes.size() >= 27 && !memcmp(bytes.data(), "OggS", 4), "Invalid model sound stream");
    out.writeFile(resourcePath("sounds", name, ".ogg"), bytes);
}
} // namespace

// 先写资源再生成 ysm.json，清单中的路径均由同一写入过程产生。
void writePlayerAssets(AssetStaging& out, View metadata, const Blobs& blobs, const ExtraAssets& extra,
                       std::string_view identity) {
    auto manifest = decode<proto::manifest::Manifest>(metadata);
    require(identity.empty() || manifest.info.properties.model_id == identity,
            "MXC manifest identity differs from container identity");
    using Kind = proto::manifest::asset::RenderTargetKind;
    auto target =
        std::find_if(manifest.render_targets.begin(), manifest.render_targets.end(), [](const auto& value) {
            return value.kind == Kind::kPlayer && value.target_id == "player";
        });
    require(target != manifest.render_targets.end(), "No player target in model");
    Json info = {{"name", "YSM Player"}, {"authors", Json::array()}};
    if (const auto& m = manifest.info.metadata) {
        info["name"] = m->name;
        info["license"] = {{"type", m->license.type}};
        if (m->license.desc)
            info["license"]["desc"] = *m->license.desc;
        if (m->tips)
            info["tips"] = *m->tips;
        info["link"] = stringPairs(m->links);
        for (const auto& a : m->authors) {
            Json author = {{"name", a.name}, {"role", a.role}, {"contact", stringPairs(a.contacts)}};
            if (a.comment)
                author["comment"] = *a.comment;
            if (a.avatar)
                author["avatar"] = writeImage(out, blobs, *a.avatar,
                                              "avatars/" + std::to_string(info["authors"].size()) + ".png");
            info["authors"].push_back(std::move(author));
        }
    }
    Json props = playerSettings(manifest.info);
    const auto& settings = manifest.info.settings;
    const auto& modelSettings = target->settings;
    props["height_scale"] = modelSettings.height_scale;
    props["width_scale"] = modelSettings.width_scale;
    props["render_layers_first"] = modelSettings.render_layers_first;
    props["all_cutout"] = modelSettings.force_culling;
    props["gui_no_lighting"] = modelSettings.gui_no_lighting;
    props["merge_multiline_expr"] = modelSettings.merge_multiline_expr;
    if (settings.gui_foreground)
        props["gui_foreground"] = writeImage(out, blobs, *settings.gui_foreground, "gui/foreground.png");
    if (settings.gui_background)
        props["gui_background"] = writeImage(out, blobs, *settings.gui_background, "gui/background.png");
    for (const auto& [name, preview] : extra.previews) {
        auto role = name == "thumb-button" ? "thumbnail" : "icon";
        auto path = std::string(role) + ".png";
        out.writeFile(path, encodePng(preview.first, preview.second));
        props[role] = path;
    }
    const bool legacyProjection = identity.empty();
    Json files = {
        {"player", playerFiles(out, blobs, *target, props, settings.default_texture, legacyProjection)}};
    size_t index = 0;
    for (const auto& other : manifest.render_targets) {
        if (other.kind != Kind::kProjectile && other.kind != Kind::kVehicle)
            continue;
        auto group = other.kind == Kind::kProjectile ? "projectiles" : "vehicles";
        files[group].push_back(
            replacement(out, blobs, other, "targets/" + std::to_string(index++), legacyProjection));
    }
    for (const auto& lang : manifest.info.language_files) {
        Json entries = Json::object();
        for (const auto& entry : lang.entries)
            entries[entry.key] = entry.value;
        out.writeJson(resourcePath("lang", lang.locale, ".json"), entries);
        files["language_path"] = "lang";
    }
    if (auto id = manifest.common_assets.strings_blob_id) {
        auto strings = decode<proto::asset::strings::StringData>(blobs.at(id));
        for (const auto& func : strings.user_functions) {
            auto text = programText(func.body);
            out.writeFile(resourcePath("functions", func.name, ".molang"),
                          View(reinterpret_cast<const uint8_t*>(text.data()), text.size()));
            files["function_path"] = "functions";
        }
    }
    for (const auto& [name, bytes] : extra.sounds)
        writeOgg(out, name, bytes);
    for (const auto& sound : manifest.common_assets.sounds) {
        if (extra.sounds.contains(sound.name))
            continue;
        require(sound.encoding == "OGG_OPUS" && sound.first_page.size() >= 27 && !sound.chunk_ids.empty(),
                "Invalid published sound descriptor");
        Bytes bytes(sound.first_page.begin(), sound.first_page.end());
        std::set<uint32_t> seen;
        for (auto chunk : sound.chunk_ids) {
            auto tail = blobs.at(chunk);
            require(seen.insert(chunk).second && tail.size() + uint64_t(bytes.size()) <= 32u * 1024 * 1024,
                    "Invalid published sound chunk");
            bytes.insert(bytes.end(), tail.begin(), tail.end());
        }
        writeOgg(out, sound.name, bytes);
    }
    if (!extra.sounds.empty() || !manifest.common_assets.sounds.empty())
        files["sound_path"] = "sounds";
    out.writeJson("ysm.json", {{"spec", 2}, {"metadata", info}, {"properties", props}, {"files", files}});
}

} // namespace ysm::formats
