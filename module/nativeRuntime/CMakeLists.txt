cmake_minimum_required(VERSION 3.22)
project(ysm_runtime LANGUAGES C CXX)
if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "The Android model runtime requires arm64-v8a")
endif()

include(FetchContent)
set("Plugin.SymbolResolver" OFF CACHE BOOL "" FORCE)
set("Plugin.ImportTableReplace" OFF CACHE BOOL "" FORCE)
set("Plugin.Android.BionicLinkerUtil" OFF CACHE BOOL "" FORCE)
set(NearBranch OFF CACHE BOOL "" FORCE)
FetchContent_Declare(dobby GIT_REPOSITORY https://github.com/jmpews/Dobby.git
    GIT_TAG b0176de574104726bb68dff3b77ee666300fc338)
FetchContent_MakeAvailable(dobby)

add_library(ysm_runtime SHARED
    version/GameVersion.cpp
    version/GameImage.cpp
    animation/ActionWheel.cpp
    actors/ActorBindings.cpp
    actors/FireworkSource.cpp
    animation/BodyForm.cpp
    animation/Observation.cpp
    equipment/WorldGrips.cpp
    menu/GameSurface.cpp
    menu/MenuInput.cpp
    menu/MenuWidgets.cpp
    menu/CatalogPages.cpp
    menu/OptionsPages.cpp
    menu/MenuScreens.cpp
    menu/Painter.cpp
    preview/ModelPreview.cpp
    preview/PoseFrames.cpp
    preview/PreviewGeometry.cpp
    preview/PreviewModelCache.cpp
    preview/PreviewEquipment.cpp
    preview/PreviewRenderer.cpp
    preview/PngExport.cpp
    runtime/LocalCommands.cpp
    runtime/ResourceReload.cpp
    ui_vendor/json11.cpp
)
target_include_directories(ysm_runtime PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}" "${CMAKE_ANDROID_NDK}/sources/android/native_app_glue")
target_compile_features(ysm_runtime PRIVATE cxx_std_17)
target_compile_options(ysm_runtime PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
target_link_options(ysm_runtime PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--exclude-libs,ALL" "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
target_link_libraries(ysm_runtime PRIVATE dobby_static android log dl EGL GLESv3 z)
