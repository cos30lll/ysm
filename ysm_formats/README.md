# Android 模型输入

此目录生成用于 Android 模型导入的 ARM64 动态库。游戏侧版本选择、模型目录和菜单由运行时模块负责。

| 输入 | 读取路径 | 已验证的结果 |
| --- | --- | --- |
| 作者目录、ZIP | Java 模型发现、YSM Directory VFS、spec 2 或旧目录清单 | 官方 Default 与 Default Boy 的第三人称、手臂、PNG 与动作资源 |
| 作者 7z | 上游 SevenZip、CRC 检查、Java 模型发现 | 含一个子目录的 Default Boy 实际归档，蓝和红材质分别产生 58 骨、14 动画的模型 |
| 历史 YSM v1/v2 | 上游 LegacyBundle | 用 CC0 Default Boy 自建的 v1 样本通过，两个纹理与 7z 路径结果一致。社区公开的 v2 明石轻量版，108 骨、17 动画和 3 种材质 |
| 历史 YSM v3 | 上游 v3::Import、官方 protobuf 结构 | 社区动力臂，23 骨、18 个多边形骨、25 动画，112 个第一人称顶点通过位移校验 |
| 公开 MXC 0.1.1-unstable | 公开容器布局、上游 BLAKE3 与 zstd、官方 protobuf 结构 | 官方写入器生成的两份 Default Boy 均通过 ARM 解码，覆盖真实空 zstd 块、动画、预览和变体材质。另覆盖手臂、单帧 PNG、对齐、format 1 表达式及损坏输入。[生成 Default Boy MXC](../creator/README.md) |

## 源码分工

| 修改场景 | 目录 | 输入与输出 |
| --- | --- | --- |
| Java 与 C++ 互调 | [src/jni](src/jni) | 接受 Java 字节数组和路径，将本地异常转换成调用方能处理的 IOException |
| 新容器或已有容器变体 | [src/container](src/container) | 从文件头选择读取器，校验 MXC 描述表与 BLAKE3，将逻辑数据块交给投影层 |
| 几何、动画、表单、声音和材质 | [src/projection](src/projection) | 使用对应 protobuf 结构生成 spec 2 的 ysm.json 与资源。PublishedWire.h 的反射字段顺序对应线上的 protobuf 编号 |
| 临时目录写入 | [src/io](src/io) | 按相对路径落盘，统一限制写入体积并检查重名。容器持有原始缓冲区，投影在该缓冲区释放前消费借用的数据视图 |

## 单机作者源导出

创作者工具可将 spec 2 原始目录导出为 YSGP v1 模型（.ysm）或可编辑的源 ZIP。两种输出都保留文件路径和原始字节，包括未引用的音频、作者声明和附带的许可文件。导出范围为非隐藏资源，源目录中含独立模型发布包时会列出冲突文件。

在后台线程调用 AuthorModelExport.export(authorDirectory, outputDirectory)，返回的 File 是已发布的模型。目标目录必须在源目录外。导出先写同目录的临时文件，再调用上游 LegacyBundle 逐条读回，按相同目录顺序对照文件名、原始长度和全部文件内容的 SHA-256。匹配后才移动到带独立后缀的 .ysm 文件。该输出对应 v1 源归档；现代 MXC 的编译、完整动画程序和媒体编码属于另一种导出流程。[Android 回归测试](../module/tests/AuthorExportCheck.java)

选择 ZIP 时，导出器会用 ZipFile 重开临时文件，逐项检查成员名和 SHA-256。桌面回归使用真实 Default Boy 源与一份附加声明，核对了 12 个成员的原始字节。游戏所用的 Java 转换器读回 ZIP 和原目录时，生成了相同的两个材质包。

在 Android 游戏里打开“YSM → 创作者工具 → 导出作者目录为 .mxc”，选择含 ysm.json 的文件夹即可生成现代 MXC。Windows 可将同一份作者源交给桌面构建输出中的 `export-mxc.ps1`。两个平台均使用官方发布器，支持作者缩略图和游戏生成的透明 PNG。Default Boy 和 Default 已通过导出与回读。[离线导出和重建](../creator/README.md)

“查看作者目录的 ModelId”读取原始 ysm.json 的命名声明。未命名作品使用官方 raw 解析器的资源角色与 UTF-8 排序，通过格式库的 BLAKE3 计算来源摘要。Default Boy 的参考值为 `hash:3e141a2bfcf9ab636ca5604a534a456935e377a4af8eb067087e92f4ec4f2317`。导入目录的记录另存文档来源及材质路径，用于重复导入后恢复选择。 [上游 ModelParser 对照测试](https://github.com/YesSteveModel/YesSteveModel/blob/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/src/verification/test/java/com/elfmcys/ysm/format/parser/ModelParserTest.java) · [移植回归](../module/tests/AuthorIdentityCheck.java)

本地导入通过游戏进程内的 JNI 完成。公开容器的预检、逻辑块哈希、模型身份一致性检查和几何转换位于此目录，渲染缓存由 LooseModelImporter 写入模块的专用目录。可使用仓库内的 CC0 Default Boy 作者源生成发布样本。社区测试样本的来源见下方。[Default Boy 作者源](../ysm_assets/samples/default_boy)

**资源与运行时。** 适配器重建主视角与第一人称几何，保留作者骨骼、四边形、UV、法线与变体纹理。发布格式可还原玩家动作组、作者控制器、载具和投射物定义、音频、预览图与表单。渲染侧按游戏支持的查询、材质和脚本类型加载这些资源。完整 PBR、任意作者脚本及其他 Java 模组独有的状态仍有缺口。[表现验证程序](tests/check_presentation.py)

**Portable Program。** 官方 SemaWeave codec 可经 D8 编译，在 Android 12 ART 编码、解码 format 1 表达式树。PortableMolang.h 将支持的数值、布尔、变量、查询、运算、条件、语句块、赋值和循环节点还原成 Molang 源文本。作者模型中出现未知节点时会返回诊断。在当前目标上，实际执行取决于 Bedrock 1.19.70.02 支持的表达式及已接入的本地查询与函数。探针使用固定上游 codec 对照表达式字节和还原结果。[表达式读取器](src/projection/PortableMolang.h) · [官方 codec 探针](tests/PortableCodecProbe.java)

## 重建

在已安装 Git、Python 3、PowerShell 7、CMake、Ninja 与 Android SDK 的 Windows 终端，从仓库根目录执行以下命令。脚本需要访问固定版本的上游 Native 源码、nlohmann/json 头文件和 Conan 依赖。本机构建配置使用 GCC 16，Android 目标使用 NDK 29.0.14206865、Clang 21 与 C++23 编译。目标为 Android API 26，C++ 运行库静态链接。

~~~powershell
pwsh -File .\ysm_formats\build.ps1
~~~

默认生成 `prebuilt/arm64-v8a/libysm_formats.so`。可用 `-Sdk`、`-Work`、`-Jobs` 和 `-OutputDirectory` 分别指定 SDK、缓存、并行度和格式库目录。打包器将格式库及对应许可装入 ARM64 APK。上游字符串缓冲区的转换适配见 [androidBuffer.patch](androidBuffer.patch)。

## 验证与来源

自有测试输入生成器读取上游 Java 源码中的 `docs/standards/model-schema/proto`。下例使用桌面作者工具构建取得的固定版本源码，在指定的输出目录生成带 2×2 PNG、单面几何、手臂几何与时间驱动动画的模型，以及损坏、截断、未知动画节点和错误 zstd 长度的输入。[上游 proto 目录](https://github.com/YesSteveModel/YesSteveModel/tree/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/docs/standards/model-schema/proto)

~~~powershell
python -m pip install blake3 zstandard grpcio-tools
python .\ysm_formats\tests\make_fixture.py C:\build\ysm-author\java\docs\standards\model-schema\proto C:\build\ysm-fixtures
~~~

ARM64 上曾用历史 v1/v2/v3、作者 7z、Default Boy 及合成 MXC 共 12 份样本核对解包结果。8 份有效输入的资源路径和文件内容与原库一致，4 份无效输入的诊断一致。复合 MXC 的动画、材质、声音与表单、第一人称网格顶点和轮盘姿态均有对应的检查程序。Python 手臂网格位移回归可从仓库根目录执行 `python -m unittest discover -s ysm_assets -p test_playerPack.py`。[表现检查](tests/check_presentation.py) · [ArmMeshCheck](tests/ArmMeshCheck.java) · [PoseTransitionsCheck](../module/runtime/tests/PoseTransitionsCheck.java)

- 官方 Java 与 CC0 公开标准 [YesSteveModel/YesSteveModel](https://github.com/YesSteveModel/YesSteveModel/tree/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85)
- 官方原生读取器、编解码库与依赖配方 [YesSteveModel/YesSteveModel-Native](https://github.com/YesSteveModel/YesSteveModel-Native/tree/e284742844c1e3b3fe82594c7f39990c62a5d89e)
- 作者/社区公开的 v3 样本，署名 kyln默寒寒冰，CC BY-NC [动力臂](https://github.com/Elaina69/Yes-Steve-Model-Repo/blob/1749b46467acea11694891c01ede24914b22dc6c/Uncategorized/Create_Mechanical-Arm.ysm)
- 社区公开的 v2 样本 [明石轻量版](https://github.com/Elaina69/Yes-Steve-Model-Repo/blob/1749b46467acea11694891c01ede24914b22dc6c/_AzurLane/AL_Akashi%28Lightweight%29.ysm)

上游 Native 原创代码的 Apache-2.0、第三方代码、工具链运行库与第三方组件通知保存在 licenses 中。模型作者的许可独立于模组代码，各作者文件及其清单保留权利声明。
