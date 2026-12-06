# YSM 基岩版移植与验收

当前交付目标是 Minecraft Android 1.19.70.02，应用与模型运行库均使用 arm64-v8a。

| 工作 | 维护入口 |
| --- | --- |
| 从源码构建、增加游戏版本 | [项目说明](README.md)、[版本配置](config/1.19.70.02.cfg) |
| 安装、局内选模、导入和发布 | [运行时说明与实测记录](module/runtime/README.md) |
| 生成模型资源包 | [离线资源工具](ysm_assets/README.md) |
| 发布或读取 MXC、YSM 作者文件 | [作者工具](creator/README.md)、[模型格式库](ysm_formats/README.md) |
| 核对成品 | [APK 验收入口](module/runtime/check_apk.py)、[构建与核验](module/runtime/README.md#构建与核验) |
