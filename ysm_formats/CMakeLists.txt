cmake_minimum_required(VERSION 3.29)
project(ysm_formats LANGUAGES C CXX)
if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "Use the Android arm64-v8a toolchain")
endif()
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(YSM_DEPENDENCY_PROVIDER conan)
# SQLiteCpp's Conan recipe lists pthread on Android. Bionic provides those
# symbols in libc, with no separate libpthread in the NDK.
add_library(pthread INTERFACE)
include("${YSM_NATIVE_SOURCE}/third-party/import.cmake")
add_subdirectory("${YSM_NATIVE_SOURCE}" official EXCLUDE_FROM_ALL)
target_link_options(ysm-lib-jni PRIVATE -Wl,-mllvm,-emulated-tls)
add_library(ysm_formats SHARED
    src/jni/BinaryModels.cpp
    src/container/ModelInput.cpp
    src/container/MxcReader.cpp
    src/io/AssetStaging.cpp
    src/projection/AnimationProjection.cpp
    src/projection/GeometryProjection.cpp
    src/projection/ImageProjection.cpp
    src/projection/PlayerAssets.cpp
)
target_compile_features(ysm_formats PRIVATE cxx_std_23)
target_include_directories(ysm_formats PRIVATE src "${YSM_JSON_INCLUDE}")
target_compile_options(ysm_formats PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(ysm_formats PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
# API 26 的静态依赖在 ThinLTO 链接时仍需使用模拟 TLS。
target_link_options(ysm_formats PRIVATE -Wl,-mllvm,-emulated-tls)
target_link_libraries(ysm_formats PRIVATE ysm-legacy ysm-proto ysm-codec spng_static blake3 libzstd_static cryptopp log)
