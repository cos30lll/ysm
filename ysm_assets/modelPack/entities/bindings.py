"""将作者定义与 APK 中的坐骑相交，可选资源转换失败时继续处理其他实体。"""

from .. import bedrock119
from . import minecart, mounts


def buildEntityFiles(model, templates, scene):
    vehicles = model.manifest["files"].get("vehicles", [])
    resources = {}
    try:
        resources.update(
            minecart.bindMinecart(
                templates.cart,
                vehicles,
                model.readJson,
                model.readBytes,
                scene.geometries,
                scene.clips,
                scene.controllers,
                rider=bedrock119.rider,
            )
        )
    except (KeyError, TypeError, OSError, ValueError) as error:
        scene.skipped.append(f"minecart: {error}")
    for kind, raw in templates.actors.items():
        target = minecart.findTarget(vehicles, "minecraft:" + kind)
        if target is None:
            continue
        try:
            bound = mounts.bindMount(
                raw,
                target,
                kind,
                model.readJson,
                model.readBytes,
                scene.geometries,
                scene.clips,
                scene.controllers,
                scene.skipped,
            )
            if kind in mounts.equines:
                bedrock119.equineBindings(kind, raw, bound)
            else:
                bedrock119.boatBindings(bound, kind)
            resources.update(bound)
        except (KeyError, TypeError, OSError, ValueError) as error:
            scene.skipped.append(f"{kind}: {error}")
    return resources
