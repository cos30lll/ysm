# Yes Steve Model author-source loader

The Android module runs two components ported from [YesSteveModel/YesSteveModel at 3ec7068](https://github.com/YesSteveModel/YesSteveModel/tree/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85).

* [Directory.java](https://github.com/YesSteveModel/YesSteveModel/blob/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/src/main/java/com/elfmcys/ysm/format/vfs/Directory.java) reads the manifest, model, animations and each texture from the author directory. The port preserves directory identity checks, the no-follow channel, exact byte count, before/after observations, interruption and name ordering. The Android caller receives owned byte arrays, with a 32 MiB limit per asset, in place of YSM native memory. The host uses Java 8 syntax.
* [LegacyManifestBuilder.java](https://github.com/YesSteveModel/YesSteveModel/blob/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/src/main/java/com/elfmcys/ysm/format/parser/LegacyManifestBuilder.java) identifies the original author layout, its model files, texture candidates, main animation and author information. The Android port creates the player portion of a manifest using Android JSON. Projectile data and additional animation channels are outside the scope of this reader.

`LooseModelImporter` binds these classes to the Android player entity, render controller and Bedrock geometry. It also accepts a single author model inside a ZIP, including one wrapped in a subdirectory. The source formats accepted here differ from the current [MXC model standard](https://github.com/YesSteveModel/YesSteveModel/blob/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/docs/standards/model-schema/README.md) and the upstream [legacy binary importer](https://github.com/YesSteveModel/YesSteveModel/blob/3ec7068136f9a6a07d0eb227d69b20b8bcc00d85/docs/architecture/asset-pipeline/implementation/conversion-and-export.md).

The upstream Apache 2.0 license and original notices are included alongside this file.
