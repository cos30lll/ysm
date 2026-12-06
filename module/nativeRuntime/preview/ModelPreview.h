#pragma once
#include "menu/Painter.h"
#include "menu/MenuEvents.h"
#include "ui_vendor/json11.hpp"
namespace ysmui {
bool preview(Painter &p, const json11::Json &model, Rect destination, const std::string &clip, double seconds,
             float yaw, float pitch, float zoom, Dispatch dispatch);
std::vector<std::string> previewClips(const json11::Json &model);
double previewDuration(const json11::Json &model, const std::string &clip);
void clearPreviewFrames();
bool exportPreview(Painter &p, const std::string &dir, const std::string &pose, Rect dest);
} // namespace ysmui
