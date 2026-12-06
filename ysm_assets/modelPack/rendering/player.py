"""装配玩家的几何、渲染视角与动作，最后统一烘焙身体和手臂的 UV。"""

import math
import re
from dataclasses import dataclass

from .. import bedrock119
from ..animation.actions import configureActions
from ..animation.playerPoses import bindFirstPersonAnimations, configureAnimations
from ..source import importLanguages
from .firstPerson import bindFirstPerson
from .materials import bakeFaceRotations, bindLayers

thirdPerson = "controller.render.player.third_person"
ysmRender = "controller.render.ysm.player"


def bindWorldItems(bones, *, normalizeExistingNames=True):
    for hostName, locatorName in (("rightItem", "RightHandLocator"), ("leftItem", "LeftHandLocator")):
        item = next((bone for bone in bones if bone["name"].lower() == hostName.lower()), None)
        if item is not None:
            if not normalizeExistingNames:
                continue
            item["name"] = hostName
            for bone in bones:
                if bone.get("parent", "").lower() == hostName.lower():
                    bone["parent"] = hostName
            continue
        locator = next((bone for bone in bones if bone["name"] == locatorName), None)
        if locator is None:
            locator = next(
                (bone for bone in bones if re.fullmatch(locatorName + r"[0-9]+", bone["name"])), None
            )
        if locator is not None:
            bones.append(
                {"name": hostName, "parent": locator["name"], "pivot": locator.get("pivot", [0, 0, 0])}
            )


@dataclass
class PlayerScene:
    """实体、几何列表和动画库供坐骑等追加资源，顺序决定控制器和播放动画的优先级。"""

    description: dict
    geometries: list
    controllers: dict
    clips: dict
    pixels: bytes
    skipped: list
    limitations: set


def configureView(desc):
    desc["min_engine_version"] = "1.19.70"
    desc["geometry"]["ysm"] = "geometry.ysm.player"
    desc["textures"]["ysm"] = "textures/entity/ysm/player"
    desc["scripts"]["pre_animation"].insert(0, "variable.ysm_is_local = 0.0;")
    for index, controller in enumerate(desc["render_controllers"]):
        if isinstance(controller, dict) and thirdPerson in controller:
            predicate = controller[thirdPerson]
            controller[thirdPerson] = predicate + " && !variable.ysm_is_local"
            desc["render_controllers"].insert(index + 1, {ysmRender: predicate + " && variable.ysm_is_local"})
            break
    else:
        raise ValueError("The APK has no supported third-person player controller")


def collectAnimations(model, desc, loadAnimation):
    groups = model.player.get("animation", {})

    def readGroup(group):
        reference = groups.get(group)
        return loadAnimation(reference)["animations"] if reference else {}

    main = readGroup("main")
    extras = readGroup("extra")
    clips, skipped = {}, []
    if groups.get("main"):
        riderClips = dict(main)
        # 主文件优先，其余来源按作者分组的历史顺序补齐同名坐骑动作。
        for group in (
            "arm",
            "extra",
            "tac",
            "carryon",
            "parcool",
            "swem",
            "slashblade",
            "tlm",
            "immersive_melodies",
            "irons_spell_books",
        ):
            animations = extras if group == "extra" else readGroup(group)
            for name, clip in animations.items():
                if name.startswith(("vehicle$", "vehicle#")):
                    riderClips.setdefault(name, clip)
        clips, skipped = configureAnimations(desc, main, riderClips)
    configureActions(model.manifest, desc, clips, main, extras, skipped)
    return clips, skipped


def bindArms(model, entries, desc, controllers, clips, skipped, loadAnimation):
    armPath = model.player["model"].get("arm")
    if not model.hasFile(armPath):
        return
    bindFirstPerson(model.readJson(armPath), entries, desc, controllers)
    if "ysm_arm" not in desc["geometry"]:
        return
    arms = next(entry for entry in entries if entry["description"]["identifier"] == desc["geometry"]["ysm_arm"])
    bindWorldItems(arms["bones"], normalizeExistingNames=False)
    armAnimation = model.player.get("animation", {}).get("fp_arm")
    if model.hasFile(armAnimation):
        source = loadAnimation(armAnimation)["animations"]
        bindFirstPersonAnimations(source, desc, clips, skipped)


def configureHeadAndScale(manifest, body, desc, clips):
    headNames = [bone["name"] for bone in body["bones"] if re.fullmatch(r"Head[0-9]*", bone["name"])]
    if headNames:
        headLook = "animation.ysm.player.head_look"
        rotation = ["query.target_x_rotation", "math.clamp(query.target_y_rotation, -85, 85)", 0]
        clips[headLook] = {"loop": True, "bones": {name: {"rotation": rotation} for name in headNames}}
        desc["animations"]["ysm_head_look"] = headLook
        desc["scripts"]["animate"].append(
            {"ysm_head_look": "variable.ysm_is_local && !variable.is_first_person && !variable.map_face_icon"}
        )
    originalScale = desc["scripts"].pop("scale", "1.0")
    enabled = "!variable.map_face_icon && ((!variable.is_first_person && variable.ysm_is_local)"
    if "ysm_arm" in desc["geometry"]:
        enabled += " || (variable.is_first_person && variable.ysm_show_arms)"
    enabled += ")"
    for axis in "XYZ":
        dimension = "height_scale" if axis == "Y" else "width_scale"
        value = float(manifest.get("properties", {}).get(dimension, 0.7))
        if value == 0.7:
            value = float(body["description"].get("ysm_" + dimension, 0.7))
        if not math.isfinite(value):
            raise ValueError("Invalid model dimension " + dimension)
        desc["scripts"]["scale" + axis] = f"({enabled}) ? {value} : ({originalScale})"
        body["description"]["ysm_" + dimension] = value


def buildPlayer(model, entity):
    geometry = model.geometry
    geometry["format_version"] = "1.12.0"
    entries = geometry["minecraft:geometry"]
    body = entries[0]
    body["description"]["identifier"] = "geometry.ysm.player"
    bindWorldItems(body["bones"])

    desc = entity["minecraft:client_entity"]["description"]
    configureView(desc)
    limitations = set()

    def loadAnimation(reference):
        raw = model.readJson(reference)
        return bedrock119.lowerInputs(raw, limitations, model.skin.stem)

    clips, skipped = collectAnimations(model, desc, loadAnimation)
    importLanguages(model.folder, model.manifest)
    controllers = {
        ysmRender: {
            "geometry": "Geometry.ysm",
            "materials": [{"*": "Material.default"}],
            "textures": ["Texture.ysm"],
        }
    }
    bindArms(model, entries, desc, controllers, clips, skipped, loadAnimation)
    pixels = bakeFaceRotations(body, model.pixels, *entries[1:])
    bindLayers(entries, desc, controllers, pixels)
    configureHeadAndScale(model.manifest, body, desc, clips)
    return PlayerScene(desc, entries, controllers, clips, pixels, skipped, limitations)
