param(
    [string]$Work,
    [string]$Sdk = (Join-Path $env:LOCALAPPDATA "Android/Sdk"),
    [int]$Jobs = 8,
    [string]$OutputDirectory,
    [ValidateSet("arm64-v8a")]
    [string]$Abi = "arm64-v8a"
)
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true
$here = $PSScriptRoot
if (!$OutputDirectory) { $OutputDirectory = Join-Path $here "prebuilt/$Abi" }
$profile = "android-arm64"
if (!$Work) { $Work = Join-Path $env:TEMP "ysm-formats-arm64-build" }
$nativeRevision = "e284742844c1e3b3fe82594c7f39990c62a5d89e"
$jsonHash = "aaf127c04cb31c406e5b04a63f1ae89369fccde6d8fa7cdda1ed4f32dfc5de63"
$ndk = (Join-Path $Sdk "ndk/29.0.14206865").Replace('\','/')
if (!(Test-Path -LiteralPath "$ndk/build/cmake/android.toolchain.cmake")) { throw "Missing Android NDK: $ndk" }
New-Item -ItemType Directory -Force $Work | Out-Null
$Work = (Resolve-Path -LiteralPath $Work).Path
$native = Join-Path $Work "official"
if (!(Test-Path -LiteralPath "$native/.git")) {
    git clone --filter=blob:none --no-checkout https://github.com/YesSteveModel/YesSteveModel-Native.git $native
    git -C $native checkout --detach $nativeRevision
}
if ((git -C $native rev-parse HEAD) -ne $nativeRevision) { throw "Expected the pinned upstream checkout" }
# 固定版本的 StrBuf 需要显式构造字节视图，旧缓存中已应用的改动也可直接复用。
if (!(Select-String -LiteralPath "$native/modules/core/src/buffer.h" -SimpleMatch 'std::string_view(str).size()' -Quiet)) {
    git -C $native apply --ignore-space-change "$here/androidBuffer.patch"
}
# NDK r29 的 Clang 不识别上游预设中的新版源文件标志。
$preset = Join-Path $native "conan/cmake/targets/android-arm64.cmake"
$flags = [IO.File]::ReadAllText($preset)
if ($flags.Contains("-funique-source-file-names")) {
    [IO.File]::WriteAllText($preset,($flags -replace '(?m)^\s*-funique-source-file-names\r?\n',''))
}
$json = Join-Path $Work "json.hpp"
if (!(Test-Path $json)) {
    Invoke-WebRequest "https://raw.githubusercontent.com/nlohmann/json/v3.12.0/single_include/nlohmann/json.hpp" -OutFile $json
}
if ((Get-FileHash $json).Hash.ToLowerInvariant() -ne $jsonHash) { throw "Unexpected nlohmann/json header" }
$venv = Join-Path $Work "python"
if (!(Test-Path "$venv/Scripts/conan.exe") -or !(Test-Path "$venv/Scripts/python.exe")) {
    python -m venv $venv
    & "$venv/Scripts/python.exe" -m pip install conan==2.34.0
}
$env:PATH = "$venv/Scripts;$env:PATH"
$env:CONAN_HOME = Join-Path $native "conan/cache"
Push-Location -LiteralPath $native
try {
    & "$native/bootstrap.cmd" setup
    @"
[settings]
os=Android
os.api_level=26
arch=armv8
compiler=clang
compiler.version=21
compiler.libcxx=c++_static
compiler.cppstd=23
build_type=Release
[conf]
tools.android:ndk_path=$ndk
tools.build:jobs=$Jobs
user.target:profile=$profile
tools.cmake.cmaketoolchain:extra_variables={"CMAKE_CXX_SCAN_FOR_MODULES":"OFF"}
dav1d/*:tools.cmake.cmaketoolchain:extra_variables={"CMAKE_CXX_SCAN_FOR_MODULES":"OFF","DAV1D_ENABLE_ASM":"OFF"}
"@ | Set-Content "$Work/$profile" -Encoding utf8NoBOM
    @'
[settings]
os=Windows
arch=x86_64
compiler=gcc
compiler.version=16
compiler.libcxx=libstdc++11
compiler.cppstd=23
build_type=Release
'@ | Set-Content "$Work/host" -Encoding utf8NoBOM
    conan install . --build=missing --no-remote -pr:h "$Work/$profile" -pr:h conan/profile-override -pr:b "$Work/host" -c:h tools.build:skip_test=True -c:h user.ysm:build_only=True
} finally { Pop-Location }
$gen = Join-Path $native "build/$profile-release/generators"
$toolchain = Join-Path $gen "conan_toolchain.cmake"
$bridge = Join-Path $Work "bridge-arm64"
cmake -S $here -B $bridge -G Ninja "-DCMAKE_TOOLCHAIN_FILE=$toolchain" "-DYSM_NATIVE_SOURCE=$native" "-DYSM_JSON_INCLUDE=$Work" -DTARGET_ARCH=ARM64 -DCMAKE_CXX_SCAN_FOR_MODULES=OFF -DCMAKE_BUILD_TYPE=Release
cmake --build $bridge --target ysm_formats -j $Jobs
$out = $OutputDirectory
New-Item -ItemType Directory -Force $out | Out-Null
& "$ndk/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" --strip-unneeded -o "$out/libysm_formats.so" "$bridge/libysm_formats.so"
Get-FileHash "$out/libysm_formats.so"
