"""为马、骡、船与运输船编译作者外观，模板以当前版本的乘员状态切换绘制。"""

import json
import re

from ..rendering.materials import bakeFaceRotations, bindLayer, partialAlpha
from .minecart import stateConditions

equines = {"horse", "mule"}
riderVariable = "variable.ysm_vehicle_rider"


def convertEquineClip(clip, host, key, issues):
    """马和骡保留可执行的骨骼通道，缺少宿主输入的部分逐项进入转换报告。"""
    clip = json.loads(json.dumps(clip).replace("ysm.ground_speed2", "query.ground_speed"))
    timeline = json.dumps(clip.get("timeline", {}))
    if "fn." in timeline or "ysm." in timeline:
        issues.append(f"{host}/{key}: author vehicle timeline")
        clip.pop("timeline", None)
    for bone, channels in list(clip.get("bones", {}).items()):
        for prop in list(channels):
            value = json.dumps(channels[prop])
            if any(token in value for token in ("ysm.", "v.roaming.", "v.realrpm", "fn.")):
                issues.append(f"{host}/{key}/{bone}/{prop}: author vehicle inputs")
                del channels[prop]
        if not channels:
            del clip["bones"][bone]
    return clip


def bindMountClips(authored, host, alias, desc, issues):
    scripts = desc["scripts"]
    pending = {}
    for key, clip in authored.items():
        condition = "1.0" if re.fullmatch(r"(pre_)?parallel[0-7]", key) else stateConditions.get(key)
        if host in equines and condition:
            clip = convertEquineClip(clip, host, key, issues)
        if not condition or not (clip.get("bones") or (host in equines and clip.get("sound_effects"))):
            continue
        text = json.dumps(clip, ensure_ascii=False)
        text = re.sub(
            r"ysm\.shoot_item_id\s*(!=|==)\s*'minecraft:crossbow'",
            lambda m: ("!" if m[1] == "!=" else "") + "variable.ysm_crossbow",
            text,
        )
        if "ysm." in text or (host in equines and "v.roaming." in text):
            continue
        poseAlias = alias + "_" + key
        identifier = "animation.ysm." + host + "." + key
        converted = json.loads(text)
        pending[identifier] = converted
        desc.setdefault("animations", {})[poseAlias] = identifier
        condition = riderVariable + " && (" + condition + ")"
        scripts.setdefault("animate", []).append({poseAlias: condition})
    return pending


def loadMountGeometry(target, host, readJson, readBytes):
    model = readJson(target["model"])
    if model.get("format_version") not in ("1.12.0", "1.21.0") or len(model.get("minecraft:geometry", [])) != 1:
        raise ValueError("Expected a 1.12.0 or 1.21.0 actor geometry")
    geometry = model["minecraft:geometry"][0]
    bones = geometry["bones"]
    if not bones:
        raise ValueError("Empty mount geometry")
    name = "geometry.ysm." + host
    geometry["description"]["identifier"] = name
    texture = target["texture"]
    pixels = readBytes(texture["uv"] if isinstance(texture, dict) else texture)
    if not pixels.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("Expected a PNG mount texture")
    pixels = bakeFaceRotations(geometry, pixels)
    return geometry, pixels


def bindMount(raw, target, host, readJson, readBytes, geometries, clips, passes, issues):
    geometry, pixels = loadMountGeometry(target, host, readJson, readBytes)
    definition = host + "_v2" if host in equines else host
    entityPath = f"entity/{definition}.entity.json"
    texturePath = f"textures/entity/ysm/{host}.png"
    client = json.loads(raw)
    desc = client["minecraft:client_entity"]["description"]
    desc["geometry"]["ysm_anchor_native"] = desc["geometry"]["default"]
    scripts = desc.setdefault("scripts", {})
    # 船的资源别名已随 1.19.70 资源包发布，目录内已有动画和渲染控制器会引用它。
    alias = "ysm_mount" if host in equines else "ysm_projectile"
    desc["geometry"][alias] = geometry["description"]["identifier"]
    desc["textures"][alias] = texturePath[:-4]
    desc.setdefault("materials", {})[alias] = "entity_alphatest"
    custom = "controller.render.ysm." + host
    client["format_version"] = "1.10.0"
    desc["min_engine_version"] = "1.19.70"
    desc["render_controllers"] = [{custom: riderVariable}]
    scripts.setdefault("pre_animation", []).append(riderVariable + " = 0.0;")
    if host in equines:
        desc["materials"].update(default="horse", horse_hair="horse_hair", horse_saddle="horse_saddle")
        desc["render_controllers"].append({"controller.render.horse": "!" + riderVariable})
    animationPath = target.get("animation")
    authored = readJson(animationPath)["animations"] if animationPath else {}
    pending = bindMountClips(authored, host, alias, desc, issues)
    passes[custom] = {
        "geometry": "Geometry." + alias,
        "materials": [{"*": "Material." + alias}],
        "textures": ["Texture." + alias],
    }
    geometries.append(geometry)
    if host in equines:
        bindLayer(geometries, desc, passes, custom, alias, partialAlpha(pixels))
    clips.update(pending)
    return {entityPath: json.dumps(client, separators=(",", ":")).encode(), texturePath: pixels}
