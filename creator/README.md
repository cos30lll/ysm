# 导出 YSM 的 MXC 发布文件

## 在 Android 游戏内导出

在单人世界打开 **YSM → 创作者工具 → 导出作者目录为 .mxc**，选择含 `ysm.json` 的作者文件夹。可以使用系统文件选择器，也可以浏览 `Download/YSM`。导出完成后可点 **另存到设备** 交给系统文件管理器保存。此流程在手机上离线运行。当前发布组件按 Android 8.0（API 26）编译。Bedrock 1.19.70 在分区存储下将导出结果放在应用专属目录，可通过“另存到设备”选择最终位置。

游戏优先保留清单 `properties.thumbnail` 指向的作者缩略图。缺少缩略图时，会根据所选作者目录的默认材质生成 512×512 PNG。导出进程用官方 ModelParser 编译作者文件，再用 ModelExporter 验证模型身份、内容块和预览。作者声明的 owner、name、sem-ver 参与原版的命名规则。文件名采用来源目录名加独立 UUID，可区分同一模型的多次发布。容器记录实际 Unix 发布时间、发行方 `YSM Bedrock` 与 `(unsigned)`。

设备端发布器通过 Android ARM64 模拟器上的 Default Boy 导出回归。桌面验证器重开设备生成的 MXC，确认模型身份并校验全部 9 个内容块。[桌面独立验证器](android/tests/VerifyPublication.java)

## 在 Windows 导出

在含 `ysm.json` 的作者原始目录上运行。需要 64 位 Windows、64 位 Java 17 或更新版本，以及支持 x86-64-v3 的处理器和操作系统。首次使用时，先按下方「从固定源码重建」生成导出脚本、JAR 和 Windows JNI DLL。之后可在本机离线导出。

从项目根目录打开 PowerShell，运行构建输出中的脚本。下面以 `C:\build\ysm-author` 为构建缓存，用仓库里的 Default Boy 和随模型提供的 PNG 验证导出。此例使用材质图作为演示缩略图，发布作品时可通过同一参数传入作者预览。

```powershell
C:\build\ysm-author\exporter\export-mxc.ps1 -Source .\ysm_assets\samples\default_boy -Preview .\ysm_assets\samples\default_boy\textures\blue.png -Output .\DefaultBoy.mxc
```

- `-Source` 指定模型目录。若使用游戏“创作者工具”生成的源 ZIP，请先解压并选择包含 `ysm.json` 的那一级。
- 作者清单的 `properties.thumbnail` 可指向目录内的图片。上游能读出该图片时会在发布文件中保留这张预览，可以省略 `-Preview`。其他作品可在游戏中选用对应模型，进入“创作者工具 → 生成当前模型预览图 → 另存到设备”，将 PNG 复制到电脑后传给 `-Preview`。
- `-Output` 使用源目录外尚未存在的 `.mxc` 文件名。需要选择 Java 时，可用 `-Java 'C:\path\to\jdk\bin\java.exe'`。成功后终端输出 ModelId 和文件路径，可将 MXC 放入手机的下载目录并从游戏“导入模型”选择。

## 模型身份与校验

上例生成的 Default Boy MXC 可从 Android 的系统文件选择器导入。模型由哥斯拉制作，动画由端木一动不动制作，作者清单声明 CC0。复现导出时，可将工具输出的 ModelId 与下表对照。MXC 文件带有导出时间戳，每次导出的文件摘要可能不同。[原始作者声明](../ysm_assets/samples/default_boy/ysm.json)

导出入口调用原版 `ModelParser.parse`，保留作者的动画并使用上游的模型、音频和图像编码器。随后用 `ManagedContainer` 打开编译结果，并由 `ModelExporter.export` 逐个校验复制的内容块。发布前会重开生成的文件，核对模型身份、预览来源和内容、声音资源。原始目录中未被作者清单引用的文件可使用游戏的源 ZIP 导出一同存档。

| 在 Windows 实测的作者目录 | 输出 ModelId |
| --- | --- |
| Default Boy | `hash:3e141a2bfcf9ab636ca5604a534a456935e377a4af8eb067087e92f4ec4f2317` |
| Default | `hash:338310215d8359679896e400b294ed8cc8f1b9813f928a492fabfd5783151309` |

这两项与 Android 读取作者目录所得的身份相同。给 Default Boy 的清单加入真实 PNG 作为 `properties.thumbnail` 后，也已在不传 `-Preview` 的情况下导出并通过回读。该改动给模型新增了一个参与源身份计算的资源，模型摘要随之变化。

在 Android ARM64 模拟器上，设备端发布器将 Default Boy 导出为 MXC，桌面上游读取器读回全部 9 个内容块。格式库从桌面发布的 Default Boy 提取了 12 个文件，作品身份与作者源一致。

## 源码分工

| 维护入口 | 职责 |
| --- | --- |
| [shared/src](shared/src) | Windows 和 Android 共用的 MXC 发布流程。读取作者目录，选择预览，等待上游完成校验，再移动到目标文件 |
| [desktop/src](desktop/src)、[desktop/buildTools](desktop/buildTools) | Windows 命令行参数、路径解析及 writer.jar 编译打包 |
| [android/src](android/src)、[android/buildTools](android/buildTools) | 设备端导出入口和 JDK 兼容层，合并上游覆盖类、R8 程序 DEX 与 L8 支持 DEX |
| [android/scripts](android/scripts) | expression 编译和采样骨骼与事件表达式，controller 识别作者控制器，query 映射玩家查询，platform 处理类可见性 |
| [buildTools](buildTools) | 两种构建入口共用的上游版本校验、补丁应用和 javac 参数文件 |

Android 脚本的各功能目录都是独立的 Java 源根。包名沿用 org.ysm.creator，反射入口及 R8 保留规则由调用方共同约定。修改发布器时，先从 shared/src 确认平台之间的共同行为，再到平台入口处理 JNI 加载、输出路径和后备预览。

## 从固定源码重建

重建使用 Git、Python 3.10+、JDK 17、JDK 21、w64devkit（验证版本 GCC 16.1）、Ninja、CMake 3.29+ 和 Conan 2（验证版本 2.34.0）。把 JDK 17 的 `java`、`javac`，w64devkit 的 `gcc`、`g++`、`strip`、`cmake`、`ninja` 和 `conan` 放入 PATH。上游 Forge 构建在生成映射时还会使用 JDK 21。首次下载 Git 源码及 Gradle、Conan 依赖需要联网，择一可写目录作为持久构建缓存。

```powershell
python .\creator\rebuild.py --work C:\build\ysm-author --java21 'C:\jdk\jdk-21'
C:\build\ysm-author\exporter\export-mxc.ps1 -Source .\ysm_assets\samples\default_boy -Preview .\ysm_assets\samples\default_boy\textures\blue.png -Output C:\build\ysm-author\DefaultBoy.mxc
```

脚本拉取固定版本、导出上游 Conan 配方并构建 Windows JNI，再运行上游 Gradle 编译。它将 `AssetContainerWriter` 中唯一用到的游戏字符串检查改用等价的 JDK 非空检查，用 javac 编译此类和本目录入口，只将 `com/elfmcys/ysm` 类和这些入口、许可证装入 writer.jar。独立依赖按文件名、官方地址和 SHA-256 核对。桌面交付使用 `jna-5.10.0-windows-x64.jar`，保留全部 Java 类、许可和 Windows x64 的 jnidispatch.dll。重建可复用已校验的发行文件，也可从通过上游摘要校验的 JNA 原包生成。两种文件各自的 SHA-256 均记录在依赖清单中。[Java 源码](https://github.com/YesSteveModel/YesSteveModel/tree/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85) · [Native 源码](https://github.com/YesSteveModel/YesSteveModel-Native/tree/e284742844c1e3b3fe82594c7f39990c62a5d89e) · [Java 依赖清单](dependencies.json) · [Windows 编译修改](windows-native.patch)

完整运行输出 `WORK/exporter`，其中有可复制到其他兼容电脑使用的脚本和 runtime。指定 `--output` 可选择新的目标目录。已有固定提交的构建缓存可传入 `--java-source`、`--native-source`，其中 native 源工作副本会应用 Windows 补丁。已有上游 Java 编译产物和类路径文件时可传入 `--prepared-classpath`，已有 x64 JNI DLL 时可传入 `--native-library`。[类路径生成任务](classpath.gradle)

项目曾在独立的 native 工作副本上执行上述脚本，复用已下载的 Conan、Gradle 缓存，重新编译和链接 100 个 Windows native 构建步骤，再从输出目录离线导出 Default Boy 与 Default。

### Android 发布组件

先完成桌面构建并保留 `upstream-classpath.txt`。Android 构建器从仓库的 `creator/runtime` 读取桌面生成的 JAR，复用 ARM64 格式库的 Conan 和 CMake 工作区编译 JNI，并使用 Android SDK Platform 35 与 Build-Tools 35.0.0 中的 R8、L8 生成双 DEX。以下命令从仓库根目录执行，`android-output` 应为新目录。[格式库构建步骤](../ysm_formats/README.md)

```powershell
New-Item -ItemType Directory -Force .\creator\runtime\lib | Out-Null
Copy-Item C:\build\ysm-author\exporter\runtime\writer.jar .\creator\runtime\
Copy-Item C:\build\ysm-author\exporter\runtime\lib\*.jar .\creator\runtime\lib\
pwsh -File .\ysm_formats\build.ps1 -Work C:\build\ysm-formats64
python .\creator\android\rebuild.py --work C:\build\ysm-author\android --java-source C:\build\ysm-author\java --classpath C:\build\ysm-author\upstream-classpath.txt --native-work C:\build\ysm-formats64 --output C:\build\ysm-author\android-output
New-Item -ItemType Directory -Force .\creator\android\prebuilt\arm64-v8a | Out-Null
New-Item -ItemType Directory -Force .\creator\android\prebuilt\licenses | Out-Null
Copy-Item C:\build\ysm-author\android-output\author.jar .\creator\android\prebuilt\
Copy-Item C:\build\ysm-author\android-output\arm64-v8a\libysm_author.so .\creator\android\prebuilt\arm64-v8a\
Copy-Item C:\build\ysm-author\android-output\licenses\* .\creator\android\prebuilt\licenses\
```

运行时打包器会收录上述发布组件及许可。已有 `author.jar` 且只需重建 JNI 时，可传入 `--native-only` 并省略 Java 构建参数。Android 的适配涵盖 JNI 1.6、直接缓冲区地址、资源回收与系统缺少的 JDK 方法。[Java 适配](android/java-android.patch) · [JNI 适配](android/androidJni.patch) · [构建入口](android/rebuild.py)
