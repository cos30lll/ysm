[CmdletBinding()]
param(
    [Parameter(Position=0)]
    [ValidateSet('Prepare', 'Start')]
    [string] $Action = 'Prepare',
    [string] $Serial,
    [string] $GameApk,
    [string] $ModuleApk,
    [string] $DocumentsApk,
    [string] $Adb,
    [ValidatePattern('^[0-9]+(?:\.[0-9]+)+$')]
    [string] $Target = '1.19.70.02'
)

$ErrorActionPreference = 'Stop'
$boxPackage = 'org.ysm.launcher'
$gamePackage = 'com.mojang.minecraftpe'
$abi = 'arm64-v8a'
$defaultModule = '..\module\runtime\YsmModule-arm64.apk'
$unified = -not $ModuleApk -and -not $DocumentsApk
$launcherFile = if ($unified) { '..\YSM.apk' } else { 'YsmLauncher-arm64.apk' }

# 安装入口与构建器读取同一版本配置。完整版本号和发行包摘要共同确定目标游戏。
$configPath = Join-Path $PSScriptRoot ("..\config\{0}.cfg" -f $Target)
if (-not (Test-Path -LiteralPath $configPath -PathType Leaf)) { throw "Missing game version config: $Target" }
$config = ConvertFrom-StringData -StringData (Get-Content -LiteralPath $configPath -Raw -Encoding UTF8)
if ($config.version -ne $Target -or $config.gameApkSha256 -notmatch '^[0-9a-f]{64}$') {
    throw "Invalid version or APK SHA-256 in $configPath"
}
$gameHash = $config.gameApkSha256
if (-not $Serial) { $Serial = '127.0.0.1:16448' }

if (-not $Adb) {
    $Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
    if (-not (Test-Path -LiteralPath $Adb)) {
        $Adb = (Get-Command adb -ErrorAction Stop).Source
    }
}

function Invoke-Device {
    & $Adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) {
        throw "ADB command failed (exit $LASTEXITCODE): $args"
    }
}

if ($Action -eq 'Start') {
    Invoke-Device shell am start -W -n "$boxPackage/.LauncherActivity" -a org.ysm.launcher.PLAY
    return
}

$launcher = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot $launcherFile)).Path
# 随发行包维护两个外层安装包的摘要。自定义模块仍按调用方传入的路径安装。
$boxHash = if ($unified) { '058FF3566AF18999B8D3DE26D5E1EA225938A345F80D8B9D6FA0572D95032AA9' }
           else { '8B255C1EBBD73D856AFFF2D5FC3A2B21862DDD4F00C26EE548749D550164A560' }
if ((Get-FileHash -LiteralPath $launcher).Hash -ne $boxHash) {
    throw "The launcher differs from the pinned release: $launcherFile"
}
if (-not $unified) {
    if (-not $ModuleApk) { $ModuleApk = Join-Path $PSScriptRoot $defaultModule }
    $module = (Resolve-Path -LiteralPath $ModuleApk).Path
    if (-not $DocumentsApk) {
        $DocumentsApk = Join-Path (Split-Path $module) 'YsmDocuments.apk'
        if (-not (Test-Path -LiteralPath $DocumentsApk)) { $DocumentsApk = Join-Path $PSScriptRoot '..\module\runtime\YsmDocuments.apk' }
    }
    $documents = (Resolve-Path -LiteralPath $DocumentsApk).Path
}
$info = (Invoke-Device shell dumpsys package $gamePackage) -join [Environment]::NewLine
if ($info -notmatch ('(?m)^\s*versionName=' + [regex]::Escape($Target) + '\s*$') -or
    $info -notmatch ('(?m)^\s*primaryCpuAbi=' + [regex]::Escape($abi) + '\s*$')) {
    if ($info -match '(?m)^\s*versionName=') {
        throw 'A different Minecraft version is installed on this device. Select the test emulator.'
    }
    if (-not $GameApk -or (Get-FileHash -LiteralPath $GameApk).Hash -ne $gameHash) {
        throw "Supply the matching $Target APK using -GameApk."
    }
    Invoke-Device install (Resolve-Path -LiteralPath $GameApk).Path
}
Invoke-Device install -r $launcher
if (-not $unified) {
    Invoke-Device install -r $module
    Invoke-Device install -r $documents
}
Invoke-Device shell am start -W -n "$boxPackage/.LauncherActivity"
Write-Output 'Open ysm launcher, select the YSM switch, then tap the game launch button.'
