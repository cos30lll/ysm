"""把动作轮盘与表单输入映射到动画条件及可持久化的动作编号。"""

import json
import re
import zlib

from .molang import compileClip


def actionCode(key):
    return 1 + (zlib.crc32(key.encode()) & 0x7FFFFF)


def lowerFormRead(node, reads, resolved):
    if isinstance(node, str):
        return reads.sub(resolved, node)
    if isinstance(node, dict):
        return {key: lowerFormRead(value, reads, resolved) for key, value in node.items()}
    if isinstance(node, list):
        return [lowerFormRead(value, reads, resolved) for value in node]
    return node


def bindFormInputs(properties, clips, pre, definition):
    """每个表单变量使用稳定通道号，预动画先设置默认值再向动作提供本帧标量。"""
    routes = set()
    for button in properties.get("extra_animation_buttons", []):
        for form in button.get("config_forms", []):
            for source in [form.get("value", ""), *(form.get("labels") or {}).values()]:
                for var in re.findall(
                    r"(?i)(?<![\w.])(?:v|variable)\.(?:roaming\.)?[a-z_][a-z0-9_]*(?![\w.])", source
                ):
                    routes.add(re.sub(r"^v\.", "variable.", var.lower()))
    for route in sorted(routes):
        channel = actionCode(route)
        fallbackMatch = re.search(
            r"(?:v|variable)" + re.escape(route[8:]) + r"\s*\?\?\s*([-+]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+))",
            json.dumps(clips, ensure_ascii=False),
            re.IGNORECASE,
        )
        fallback = float(fallbackMatch[1]) if fallbackMatch else 0.0
        resolved = f"variable.ysm_form_{channel}"
        pre.extend(
            [
                f"variable.ysm_act_form_key = {channel};",
                f"variable.ysm_act_form_value = {fallback};",
                f"{resolved} = variable.ysm_act_form_value;",
            ]
        )
        if not route.startswith("variable.roaming."):
            pre.append(f"{route} = {resolved};")
        # 每帧先绑定默认值，动画读取的是当前实体的标量变量。
        reads = (
            r"(?<![\w.])(?:v|variable)"
            + re.escape(route[8:])
            + r"(?![\w.])(?:\s*\?\?\s*[-+]?[0-9]+(?:\.[0-9]+)?)?"
        )
        adjusted = lowerFormRead(clips, re.compile(reads, re.IGNORECASE), resolved)
        clips.clear()
        clips.update(adjusted)
        definition[f"default_{channel}"] = fallback


def configureActions(manifest, desc, clips, main, extras, skipped):
    properties = manifest.get("properties", {})
    definition = {
        k: properties[k]
        for k in ("extra_animation", "extra_animation_buttons", "extra_animation_classify")
        if k in properties
    }
    view = "variable.ysm_is_local && !variable.is_first_person && !variable.map_face_icon"
    pre = []

    def bind(raw, name, condition):
        value = compileClip(name, raw, skipped)
        if value is None:
            return False
        identifier = "animation.ysm.player." + name
        alias = "ysm_" + name
        desc["animations"][alias] = identifier
        desc["scripts"]["animate"].append({alias: condition})
        clips[identifier] = value
        return True

    available = {}
    durations = {}
    for key, clip in sorted(extras.items()):
        channel = actionCode(key)
        if bind(clip, f"extra_{channel}", f"{view} && variable.ysm_act_id == {channel}"):
            available[key] = channel
            duration = clip.get("animation_length", 0)
            if not clip.get("loop") and isinstance(duration, (float, int)) and duration > 0:
                durations[key] = duration
    if available:
        pre.append("variable.ysm_act_clock = query.life_time;")
        pre.append(
            "variable.ysm_act_move = query.is_moving || query.is_using_item || variable.attack_time > 0.0;"
        )
        pre.append("variable.ysm_act_id = 0.0;")
    for name, condition in (
        ("use_mainhand", "query.is_using_item && query.main_hand_item_use_duration > 0.0"),
        ("use_offhand", "query.is_using_item && query.main_hand_item_use_duration <= 0.0"),
        ("swing_hand", "variable.attack_time > 0.0"),
    ):
        if name in main:
            clip = dict(main[name])
            if name.startswith("use_"):
                clip["loop"] = True
            bind(clip, name, f"{view} && !query.is_sleeping && ({condition})")
    bindFormInputs(properties, clips, pre, definition)
    if available or definition:
        definition["clips"] = available
        definition["durations"] = durations
        manifest["metadata"]["ysm_actions"] = definition
    pre.extend(desc["scripts"]["pre_animation"])
    desc["scripts"]["pre_animation"] = pre
