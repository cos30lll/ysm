"""按源码位置查找随仓库分发的输入，允许在任意工作目录执行构建。"""

from pathlib import Path

moduleRoot = Path(__file__).resolve().parents[1]
projectRoot = moduleRoot.parent

sharedJavaRoots = (moduleRoot / "src", *(moduleRoot / "upstream" / name for name in ("io", "animation", "gui")))
