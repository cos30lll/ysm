# YSM Android 移植

唉，先叠一下甲，这个项目完全是我为了宣传我的中转站[ECAPI 中转站](https://ecmod.zhake.win)做的，所以是纯ai生成，大概率不会维护吧，也只是给大家提供一下思路吧，基岩版1.16.201是全符号的版本所以可以先利用这个版本进行mod移植，做完以后再利用pdb文件辅助移植到高版本

这是 Yes Steve Model 的 Android 移植，面向 Minecraft 基岩版 **1.19.70.02**（**arm64-v8a**）。可以在游戏内导入作者模型、切换材质和播放轮盘动作，也可以在电脑上转换模型资源包。

仓库提供启动器、运行时、格式转换器的源码和两份 CC0 模型示例。构建安装包需要自备与版本配置匹配的 Minecraft APK，并按说明准备模型目录和编译依赖。[从源码构建与安装](module/runtime/README.md#构建与核验) · [示例模型与转换工具](ysm_assets/README.md)

## 许可证

本移植项目的原创代码采用 Apache License 2.0。上游代码、界面素材和模型保留各自的许可证与作者署名。两份示例的许可和作者列在各自的 `ysm.json` 中。[项目许可证](LICENSE) · [第三方来源与许可](THIRD_PARTY.md)

## 源码导航

| 要修改的功能 | 位置 | 职责 |
| --- | --- | --- |
| 游戏版本与函数表 | [config](config) | 每个发行版本一份 cfg，包含游戏身份、函数与数据 RVA、虚表槽和结构字段 |
| 启动器 | [launcher/ysm](launcher/ysm) | 首页与输入、查询已安装的游戏、选择启动方式。phone 目录处理手机端客体 Activity 和资源上下文 |
| 模块启动 | [bootstrap](module/runtime/src/bootstrap) | 根据 Minecraft 的版本读取模块 APK 中的 cfg，加载并配置原生库，再向游戏注册资源包 |
| 模型导入与发布 | [importer](module/runtime/src/importer)、[resourcePack](module/runtime/src/resourcePack) | 导入器保留作者源和各材质身份。发布器在临时目录准备完整资源，再替换游戏当前使用的资源包 |
| 目录与菜单 | [catalog](module/runtime/src/catalog)、[menu](module/runtime/src/menu) | 目录负责模型列表、选择与重载。菜单负责界面状态、轮盘与工具事件 |
| 玩家表现 | [animation](module/runtime/src/animation)、[render](module/runtime/src/render)、[audio](module/runtime/src/audio)、[debug](module/runtime/src/debug) | 动画输入与模型表单、人物和装备渲染、声音、调试观测 |
| 原生运行时 | [module/nativeRuntime](module/nativeRuntime) | version 解析并绑定配置，runtime 对接游戏更新与资源重载。actors、animation、equipment、menu、preview 分管实体、动画、手持物、界面与预览 |
| 打包与验收 | [packagingTools](module/runtime/packagingTools)、[check_apk.py](module/runtime/check_apk.py) | 按游戏原包摘要选择版本，编译作者资源、合入配置与原生库，核对最终 APK |
| Java 模型业务 | [module/src](module/src) | 按导入、目录、预览、世界场景、动作、音频等职责分目录。ARM64 模块编译这些源码根以及 runtime 下的接入层 |
| 转换与发布 | [modelPack](ysm_assets/modelPack)、[creator](creator)、[格式库](ysm_formats/src) | 离线转换器把作者源编成基岩资源包，作者工具发布 MXC，格式库负责解码并为运行时准备资源 |
| Android 构建工具 | [buildTools](module/buildTools) | 管理 Android 编译工具链、模块签名、版本配置、装备图集和粒子。启动器与模块直接调用所需工具 |
| 包结构审核 | [audit](module/runtime/audit) | 分别核对 DEX 入口、原生库页对齐、菜单资产，以及模型资源和作者声明之间的引用 |
| 原生预览 | [ARM64 预览](module/nativeRuntime/preview) | 菜单预览按几何、模型缓存、姿态帧、装备与绘制划分 |

### 源码约定

自有类型使用大驼峰，方法、字段、变量和内部函数使用小驼峰。源码目录按功能划分。JNI 导出符号、Android 回调、外部 API 名、已发布的 Python 调用名、游戏资源键与文件格式字段按各自契约拼写。Java 业务目录是独立源码根，仍然共享包名 org.ysm.bedrock，便于 JNI、反射和已有包内调用准确定位类。

涉及不直观的逻辑时，在所属代码旁用中文说明输入单位、数据顺序、缓存生命周期或失败后的状态。修改导入算法从 [模型转换目录](ysm_assets/README.md) 开始，修改局内选模或重载从 [运行时源码](module/runtime/src) 开始，修改 APK 的组成从 [模块打包入口](module/runtime/build.py) 开始。

运行时的 Java 入口为 GameModuleEntry，原生库为 libysm_runtime.so，随包游戏资源位于 assets/runtime/。独立模组继续使用已发布的 Android 包名，便于覆盖安装。旧设置、资源包目录与模型绑定名仅在升级时读取。[迁移逻辑](module/runtime/src/resourcePack/org/ysm/bedrock/LegacyStorageMigration.java)

## 添加游戏版本

1. 在 config 中添加以游戏完整 versionName 命名的文件。文件内的 version 与文件名一致，末段前导零也参与匹配。当前文件可作为字段模板。[1.19.70.02.cfg](config/1.19.70.02.cfg)
2. 填写该发行包的 gameApkSha256、游戏原生库的 GNU Build ID 和各适配项。函数与静态对象使用相对于 libminecraftpe.so 的 RVA，结构偏移与虚表槽均按字节填写。字段类型由原生清单集中定义。[字段定义](module/nativeRuntime/version/GameBindingFields.inc)
3. 核对新版本的调用签名、对象布局和资源包格式。地址变化可直接更新 cfg。调用参数或返回值变化要同步修改对应 C++ 调用点；资源定义变化要同步修改资源转换器和发布逻辑。
4. 用该版本原包运行构建。打包工具自动收录 config 中的 cfg。启动时模块按包管理器报告的完整版本选择一份配置，原生层验证字段并在游戏库加载后校验 Build ID。缺少配置或校验失败会停止相关绑定。

## 构建与核验

在仓库根目录执行下列命令。Python、JDK、SDK、NDK 及通用原生库的准备步骤见[构建说明](module/runtime/README.md)。

```powershell
pwsh -File .\module\nativeRuntime\build.ps1 -Output .\module\nativeRuntime\prebuilt\arm64-v8a\libysm_runtime.so
python .\launcher\ysm\build.py --game "C:\games\1.19.70.02_v8a.apk"
python .\module\runtime\check_apk.py .\YSM.apk
```

APK 检查会比较包内配置与工作区原文，核对 DEX 入口、原生库对齐及模型目录。版本选择和原生解析的边界用例分别在 [GameVersionConfigCheck.java](module/runtime/tests/GameVersionConfigCheck.java) 和 [GameVersionCheck.cpp](module/tests/GameVersionCheck.cpp)。

本版曾在 MuMu Android 12 上验证覆盖安装、从启动器进入 Minecraft 和加载模型目录。游戏进程先读取 `1.19.70.02.cfg`，在游戏原生库加载时校验 Build ID。
