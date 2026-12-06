param(
    [Parameter(Mandatory=$true)][string]$Output,
    [string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$BuildDirectory = "$env:TEMP\ysm-native-runtime-arm64-build",
    [string]$DobbySource
)
$ErrorActionPreference = 'Stop'
$ndk = Join-Path $Sdk 'ndk\26.3.11579264'
$cmake = Join-Path $Sdk 'cmake\3.22.1\bin\cmake.exe'
$ninja = Join-Path $Sdk 'cmake\3.22.1\bin\ninja.exe'
$options = @(
    '-S', $PSScriptRoot, '-B', $BuildDirectory, '-G', 'Ninja',
    "-DCMAKE_MAKE_PROGRAM=$ninja", "-DCMAKE_TOOLCHAIN_FILE=$ndk\build\cmake\android.toolchain.cmake",
    '-DANDROID_ABI=arm64-v8a', '-DANDROID_PLATFORM=android-26',
    '-DANDROID_STL=c++_static', '-DCMAKE_BUILD_TYPE=Release'
)
if ($DobbySource) {
    $revision = git -C $DobbySource rev-parse HEAD
    if ($LASTEXITCODE -ne 0 -or $revision -ne 'b0176de574104726bb68dff3b77ee666300fc338') {
        throw 'Unexpected Dobby source revision'
    }
    $options += "-DFETCHCONTENT_SOURCE_DIR_DOBBY=$DobbySource"
}
& $cmake @options
if ($LASTEXITCODE -ne 0) { throw 'CMake configuration failed' }
& $cmake --build $BuildDirectory --target ysm_runtime --parallel 8
if ($LASTEXITCODE -ne 0) { throw 'Native build failed' }
$target = [IO.Path]::GetFullPath($Output)
New-Item -ItemType Directory -Force ([IO.Path]::GetDirectoryName($target)) | Out-Null
$strip = Join-Path $ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe'
$unstripped = [IO.Path]::GetFullPath((Join-Path $BuildDirectory 'libysm_runtime.so'))
if ($unstripped -eq $target) { throw 'Output must differ from the development symbol file' }
& $strip --strip-unneeded -o $target $unstripped
if ($LASTEXITCODE -ne 0) { throw 'Stripping the APK native library failed' }
Write-Output $target
