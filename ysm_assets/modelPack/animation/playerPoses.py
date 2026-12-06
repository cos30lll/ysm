"""按状态优先级写玩家动画，并登记坐骑姿态与手部动画的触发条件。"""

import re
from pathlib import Path

from ..source import loadJson
from .molang import compileClip

# 从高到低声明姿态优先级。仅作者提供且条件成立的姿态参与选择。
posePriorities = (
    ("death", "!query.is_alive"),
    ("ride_pig", "variable.ysm_locomotion == 4"),
    ("boat", "variable.ysm_locomotion == 5"),
    ("ride", "variable.ysm_locomotion == 6"),
    ("sit", "query.is_riding"),
    ("riptide", "variable.ysm_locomotion == 3"),
    ("sleep", "query.is_sleeping"),
    ("swim", "query.is_swimming"),
    ("ladder_up", "variable.ysm_locomotion == 2 && query.vertical_speed > 0"),
    ("ladder_down", "variable.ysm_locomotion == 2 && query.vertical_speed < 0"),
    ("ladder_stillness", "variable.ysm_locomotion == 2"),
    ("fly", "variable.ysm_locomotion == 1"),
    ("elytra_fly", "query.is_gliding"),
    ("swim_stand", "query.is_in_water && !query.is_on_ground"),
    ("attacked", "query.hurt_time > 0"),
    ("jump", "!query.is_on_ground && !query.is_in_water"),
    ("sneak", "query.is_on_ground && query.is_sneaking && math.abs(query.modified_move_speed) > 0.05"),
    ("sneaking", "query.is_on_ground && query.is_sneaking"),
    ("run", "query.is_on_ground && query.is_sprinting"),
    ("walk", "query.is_on_ground && math.abs(query.modified_move_speed) > 0.05"),
    ("idle", "1.0"),
)

parallelSlots = [f"{prefix}{i}" for prefix in ("pre_parallel", "parallel") for i in range(8)]


def bindRiderPoses(description, source, clips, skipped):
    scripts = description["scripts"]
    exact, byTag = {}, {}
    tags = None
    index = len(posePriorities)
    for name, raw in source.items():
        match = re.fullmatch(r"vehicle([$#])([a-z0-9_.-]+:[a-z0-9_./-]+)", name)
        if not match or not isinstance(raw, dict):
            continue
        kind, identifier = match.groups()
        if kind == "#":
            if tags is None:
                tags = loadJson(Path(__file__).resolve().parents[2] / "rider_entity_tags.json")
            if identifier not in tags:
                continue
        clip = compileClip(name, raw, skipped)
        if clip is None:
            continue
        index += 1
        alias = f"ysm_rider_{index}"
        animation = f"animation.ysm.player.rider_{index}"
        clip["loop"] = True
        clips[animation] = clip
        description["animations"][alias] = animation
        scripts["animate"].append({alias: f"variable.ysm_pose == {index}"})
        if kind == "$":
            exact[identifier] = index
        else:
            for member in tags[identifier]:
                byTag.setdefault(member, index)
    for member, pose in byTag.items():
        exact.setdefault(member, pose)
    fields = {
        f"variable.ysm_rider_{identifier.encode('utf-8').hex()}": pose for identifier, pose in exact.items()
    }
    pre = scripts["pre_animation"]
    pre[:0] = [f"{field} = -819.75;" for field in fields]
    for field, pose in fields.items():
        pre.append(
            f"variable.ysm_pose = (query.is_alive && query.is_riding && {field} == 1) ? {pose} : variable.ysm_pose;"
        )


def configureAnimations(description, source, riderClips=None):
    clips = {}
    scripts = description["scripts"]
    shoulderInputs = "variable.ysm_left_shoulder_colour = 0; variable.ysm_right_shoulder_colour = 0;"
    chargedInputs = "variable.ysm_mainhand_charged_crossbow = 0; variable.ysm_offhand_charged_crossbow = 0;"
    for phase in ("initialize", "pre_animation"):
        scripts.setdefault(phase, [])[0:0] = [shoulderInputs, chargedInputs, "variable.ysm_is_fishing = 0;"]
    # 第一人称、地图头像与其他玩家继续由原版根动画驱动。
    vanilla = scripts["animate"]
    if vanilla != ["root"]:
        raise ValueError("Unexpected vanilla animation root for 1.19.70")
    firstPerson = "variable.is_first_person || variable.map_face_icon || !variable.ysm_is_local"
    scripts["animate"] = [{"root": firstPerson}]
    conditions = []
    skipped = []
    for name, predicate in posePriorities:
        if name not in source:
            continue
        clip = compileClip(name, source[name], skipped)
        if clip is None:
            continue
        if not clip.get("loop"):
            clip["loop"] = "hold_on_last_frame"
        index = len(conditions) + 1
        conditions.append(f"variable.ysm_pose = ({predicate}) ? {index} : variable.ysm_pose;")
        alias = f"ysm_{name}"
        identifier = f"animation.ysm.player.{name}"
        description["animations"][alias] = identifier
        scripts["animate"].append({alias: f"variable.ysm_pose == {index}"})
        clips[identifier] = clip
    # 脚本按顺序执行赋值，最高优先级最后写入，覆盖先前候选姿态。
    scripts["pre_animation"].extend(["variable.ysm_locomotion = 0;", "variable.ysm_pose = 0;"])
    scripts["pre_animation"].extend(reversed(conditions))
    bindRiderPoses(description, source if riderClips is None else riderClips, clips, skipped)
    scripts["pre_animation"].append("variable.ysm_hud_pose = variable.ysm_pose;")
    scripts["pre_animation"].append(f"variable.ysm_pose = ({firstPerson}) ? 0 : variable.ysm_pose;")
    if "blink" in description["animations"]:
        scripts["animate"].append({"blink": f"!({firstPerson})"})
    early = []
    for name in parallelSlots:
        clip = source.get(name)
        if not clip:
            continue
        if not clip.get("bones") and not clip.get("timeline"):
            continue
        translated = compileClip(name, clip, skipped)
        if translated is None:
            continue
        identifier = f"animation.ysm.player.{name}"
        alias = f"ysm_{name}"
        description["animations"][alias] = identifier
        clips[identifier] = translated
        translated["loop"] = True
        layers = early if name.startswith("pre_parallel") else scripts["animate"]
        layers.append({alias: f"!({firstPerson})"})
    scripts["animate"][1:1] = early
    return clips, skipped


def bindFirstPersonAnimations(source, desc, clips, skipped):
    armorSlots = ("head:default", "chest:default", "legs:default", "feet:default")
    order = parallelSlots + list(armorSlots)
    for key in order:
        raw = source.get(key)
        if not raw or not raw.get("bones"):
            continue
        condition = "variable.is_first_person && variable.ysm_show_arms && !variable.map_face_icon"
        if not re.fullmatch(r"(?:pre_)?parallel[0-7]", key):
            if key not in armorSlots:
                continue
            condition += f" && query.has_armor_slot({armorSlots.index(key)})"
        clip = compileClip("fp_arm/" + key, raw, skipped)
        if clip is None:
            continue
        for root in list(clip.get("bones", {})):
            if root.lower() in ("leftarm", "rightarm"):
                host = "leftArm" if root.lower() == "leftarm" else "rightArm"
                clip["bones"][host] = clip["bones"].pop(root)
        clip["loop"] = True
        name = "fp_" + key.replace(":", "_")
        identifier = "animation.ysm.player." + name
        clips[identifier] = clip
        desc["animations"]["ysm_" + name] = identifier
        desc["scripts"]["animate"].append({"ysm_" + name: condition})
