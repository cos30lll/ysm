# YSM 模型资源导入

导入器读取 YSM spec 2 作者源，为 Android 基岩版 1.19.70.02 导出独立资源包。Python 3.9 及以上可运行转换器。作者已经发布的 1.12.0 和 1.21.0 几何由同一条路径读取，导出器将旋转面和第一人称手臂的贴图一起烘焙到图集。

## 源码目录

`import_model.py` 是命令行入口。项目根目录的 Python 调用方可以从 `ysm_assets.modelPack.builder` 导入 `buildPack`。项目原有的批处理入口 `import_model.build_pack` 同样支持 1.19.70。

| 修改需求 | 源码位置 |
| --- | --- |
| 清单解析、资产路径、语言文件、纹理选择 | [source.py](modelPack/source.py) |
| 目标 APK 模板选择、1.19.70 查询与资源差异 | [hostTemplates.py](modelPack/hostTemplates.py) · [bedrock119.py](modelPack/bedrock119.py) |
| 姿态与弹簧、动作轮盘、骨骼关键帧 | [animation](modelPack/animation) |
| 玩家几何、第一人称手部、透明图层、UV 图集 | [rendering](modelPack/rendering) |
| 矿车与坐骑的绑定、投射物图集烘焙 | [entities](modelPack/entities) |
| 作者录音与实体声音别名 | [authorAudio.py](modelPack/authorAudio.py) |
| 转换流程、稳定 UUID、原子写入 MCPACK | [builder.py](modelPack/builder.py) · [packArchive.py](modelPack/packArchive.py) |
| 官方源模型目录、回归测试与样例生成 | [package_catalog.py](package_catalog.py) · [tests](tests) |

转换器先读取作者目录和目标 APK，再为玩家建立几何、动画与控制器。坐骑和投射物可以追加动画，随后音频处理才有完整的片段和实体列表可用于登记声音。归档器根据最终内容计算包 UUID，同一输入可再次构建出相同的 MCPACK。

## Android 1.19.70.02 独立资源包

从仓库根目录运行转换器，将示例中的 APK 路径换成本地 Minecraft Android 1.19.70.02 ARM64 原版安装包。生成的 `.mcpack` 可在 Android 上用 Minecraft 打开，导入完成后到对应世界的「资源包 → 我的包」激活，再进入世界切换到第三人称。也可在「设置 → 全局资源」激活。多个人物包修改同一份玩家定义，每次激活所需的人物和纹理即可。

```powershell
python -m pip install Pillow soundfile==0.13.1
python .\ysm_assets\import_model.py .\ysm_assets\samples\default --apk 'C:\games\1.19.70.02_v8a.apk' --target 1.19.70 --output .\ysm_assets\Default-1.19.70.mcpack
```

脚本批量调用时可使用 `build_pack(model_folder, apk, output, texture, target="1.19.70")`。每种纹理生成一个确定性的包，返回的 `skipped` 包含该纹理缺少运行时输入的动作和实体。默认目标为 1.19.70。

作者动画在 `sound_effects` 关键帧中引用模型内的录音时，导入器会登记实体的声音别名、生成声音定义并打包音频。Ogg Vorbis 和 WAV 使用作者文件，Ogg Opus 通过 SoundFile 转换成 PCM WAV。原版声音仍按原名引用。[音频转换与坏帧测试](tests/test_bedrock119.py)

人物的 `pre_parallel0` 到 `pre_parallel7` 按编号先于主姿势执行，普通 `parallel` 层在主姿势之后执行。转换器按骨骼的位移、旋转和缩放分别编译。某个通道依赖专有骨骼读回或控制器时，报告会列出动作、骨骼和通道，其余可用动作继续执行。独立资源包按所选纹理判断 `ysm.texture_name`，在作者调用弹簧的位置读取该帧的目标值。

目标模板保留旁观者、地图图标以及左右手物品附着点。第三人称作者模型和第一人称作者手臂由 `query.is_local_player` 选择。提供矿车、马或骡子模型的作者包使用 `query.has_rider`，任何乘员上车会显示作者外观，下车后恢复原外观。马和骡保留 V3 鞍具与毛色材质。1.19.70.02 对按乘员身份筛选的查询要求实验开关，原生船、运输船和投射物使用游戏自带外观。独立资源包使用常饱食动作分支。作者表单交互、原生弹簧物理和脚本音效需要额外的运行时。 [Mojang 1.19.70.2 Molang 手册](https://raw.githubusercontent.com/Mojang/bedrock-samples/v1.19.70.2/documentation/Molang.html) · [资源包清单](https://learn.microsoft.com/en-us/minecraft/creator/reference/content/addonsreference/packmanifest) · [渲染控制器](https://learn.microsoft.com/en-us/minecraft/creator/documents/animations/animationrendercontroller)

## 运行测试

先安装上文的 Python 依赖，再从仓库根目录运行测试。只需仓库自带样例的用例会直接运行，需要本地模型归档或游戏原包的用例会标为跳过。

```powershell
python -B -m unittest discover -s ysm_assets
```

完整测试中的 Opus 和载具用例还会读取上游模型目录。若已按作者工具说明完成桌面构建，可直接将其上游 Java 源码目录传给 `package_catalog.py`。从空目录准备时，按以下命令获取同一固定版本。生成的本地 `ysm_assets/official-models.zip` 包含 25 份附加模型，其署名和使用条件见各模型的 `ysm.json`。将 `YSM_GAME_APK` 指向原版安装包后，还可运行真实游戏模板和确定性输出测试。

```powershell
git init C:\build\ysm-upstream
git -C C:\build\ysm-upstream fetch --depth=1 https://github.com/YesSteveModel/YesSteveModel.git 3ec7068136f9a6a07d0eb227d69b20b8bcc00d85
python .\ysm_assets\package_catalog.py C:\build\ysm-upstream
$env:YSM_GAME_APK = 'C:\games\1.19.70.02_v8a.apk'
python -B -m unittest discover -s ysm_assets
```

## 作者样例

样例 **Default Boy** 来自官方仓库固定提交 `3ec7068136f9a6a07d0eb227d69b20b8bcc00d85`。模型作者为哥斯拉，动画作者为端木一动不动。随附的原始 `ysm.json` 标记源版本为 2.6.5、资产许可为 CC0。样例包含原始模型、动画和两张 128×128 材质。[源模型目录](https://github.com/YesSteveModel/YesSteveModel/tree/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/src/main/resources/assets/ysm/builtin/misc/3_default_boy)

第二个样例 **Default** 使用同一提交的 CC0 模型，保留清单内完整作者署名。所附 64 骨主模型包括丝带和四片独立裙摆。目录 `samples/default` 中的 `animations/extra.animation.json` 提供八个轮盘动作，`ysm.json` 还声明了红色头饰复选框。Android 模块把动作和表单值应用到本地玩家，独立资源包使用作者指定的头饰默认值。[源模型目录](https://github.com/YesSteveModel/YesSteveModel/tree/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/src/main/resources/assets/ysm/builtin/default)
