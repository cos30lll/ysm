"""按旧版基岩版的插值规则整理关键帧，并保留最后一帧的姿势。"""

import math
import re


def finishCubicChannel(curve):
    if not isinstance(curve, dict) or not curve:
        return
    try:
        times = sorted((float(name), name) for name in curve)
    except ValueError:
        return
    if any(not math.isfinite(t) or t < 0 for t, _ in times):
        return
    lastTime, name = times[-1]
    last = curve[name]
    if not isinstance(last, dict) or str(last.get("lerp_mode", "")).lower() != "catmullrom":
        return
    del last["lerp_mode"]
    if len(times) == 1:
        return
    startTime, startName = times[-2]
    if lastTime == startTime:
        return
    start = curve[startName]
    # 前一帧的出切线已经覆盖本插值区间。若前帧为线性，YSM 也允许末帧使用入切线。
    # 只将修正写入末帧的 pre，保持播放结束后 post 的定格值。
    if isinstance(start, dict) and str(start.get("lerp_mode", "")).lower() == "catmullrom":
        return

    def point(key, side):
        if isinstance(key, dict):
            other = "pre" if side == "post" else "post"
            key = key.get(side, key.get(other, key.get("vector")))
        if isinstance(key, list):
            return key * 3 if len(key) == 1 else key
        return [key] * 3

    def pure(value):
        if isinstance(value, (int, float)):
            return True
        if not isinstance(value, str) or re.search(r"""[;'"{}]|(?<![=!<>])=(?!=)""", value):
            return False
        names = re.findall(r"[a-z_][a-z0-9_]*(?:\.[a-z0-9_]+)*", value.lower())
        return all(
            n in ("e", "true", "false")
            or n.startswith(("q.", "query.", "v.", "variable."))
            or n.startswith("math.")
            and "random" not in n
            and "die_roll" not in n
            for n in names
        )

    def delta(value, a, b):
        if all(isinstance(v, (int, float)) for v in (value, a, b)):
            return value - (a + b) / 2
        return 0 if value == a == b else f"(({value})-0.5*(({a})+({b})))"

    incoming = point(last, "pre")
    if any(str(v).startswith("((1-math.clamp((query.anim_time-(") for v in incoming):
        return
    u = f"math.clamp((query.anim_time-({startTime}))/{lastTime - startTime},0,1)"
    previous = curve[times[-3][1]] if len(times) > 2 else start
    corrected = []
    for left, begin, end in zip(point(previous, "post"), point(start, "post"), incoming):
        if not all(pure(v) for v in (left, begin, end)):
            # 表达式可能赋值或调用随机函数，重复求值会改变作者动作。
            corrected.append(end)
            continue
        c0 = delta(begin, left, end)
        c1 = delta(end, begin, end)
        corrected.append(f"((1-{u})*((1-{u})*({c0})+{u}*({c1}))+({end}))" if c0 or c1 else end)
    if corrected != incoming:
        if "post" not in last:
            last["post"] = last.get("vector", last.get("pre"))
        last["pre"] = corrected


def normalizeAnimationChannels(clips):
    """清理空通道与空事件，在覆盖式动画中为仅含骨骼名的轨道补上归零位移。"""
    for clip in clips.values():
        bones = clip.get("bones")
        if isinstance(bones, dict):
            for name, tracks in list(bones.items()):
                if not isinstance(tracks, dict):
                    continue
                for key in ("position", "rotation", "scale"):
                    if tracks.get(key) in ({}, []):
                        del tracks[key]
                    else:
                        finishCubicChannel(tracks.get(key))
                if not tracks:
                    if clip.get("override_previous_animation") is True:
                        tracks["position"] = [0, 0, 0]
                    else:
                        del bones[name]
            if not bones:
                del clip["bones"]
        for key in ("timeline", "sound_effects", "particle_effects"):
            if clip.get(key) in ({}, []):
                del clip[key]
        if not clip:
            clip["loop"] = False
