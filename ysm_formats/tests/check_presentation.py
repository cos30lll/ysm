"""逐项核对 quad-presentation.mxc 解包后的动画、控制器、界面和声音。"""
import json
import sys
from pathlib import Path

from make_fixture import oggSilence, png


def check(root):
    def read(path):
        return json.loads((root / path).read_text("utf-8"))

    manifest = read("ysm.json")
    props, files = manifest["properties"], manifest["files"]
    player = files["player"]
    clips = player["animation"]
    assert set(clips) == {"main", "extra", "fp_arm", "arm"}
    for name in ["extra", "arm", "fp_arm"]:
        assert name + "_animation" in read(clips[name])["animations"]
    assert read(clips["fp_arm"])["animations"]["fp_arm_animation"]["blend_weight"] == "(1.0 ? 1)"
    expr = "math.sin((90 * query.anim_time))"
    idle = read(clips["main"])["animations"]["idle"]
    assert idle["blend_weight"] == 0.75
    assert idle["timeline"]["0.500000"] == ["1", expr]
    assert idle["sound_effects"]["0.500000"] == [{"effect": "audio/cue"}, {"effect": "minecraft:block.click"}]
    state = read(player["animation_controllers"][0])["animation_controllers"]["controller.animation.quad"]["states"]["idle"]
    assert state["on_entry"] == ["1", expr] and state["blend_via_shortest_path"]
    assert state["sound_effects"] == [{"effect": "audio/cue"}] and state["blend_transition"] == 0.25
    assert state["animations"] == state["transitions"] == [{"idle": expr}]
    for group, entity in [("projectiles", "arrow"), ("vehicles", "boat")]:
        entry = files[group][0]
        assert entry["match"] == ["minecraft:" + entity]
        assert (root / entry["texture"]).read_bytes() == png()
        assert read(entry["model"]) == read(player["model"]["main"])
        assert read(entry["animation"]) == read(clips["main"])
        assert read(entry["controller"]) == read(player["animation_controllers"][0])
    images = [props[key] for key in ["icon", "thumbnail", "gui_foreground", "gui_background"]]
    images.extend(player["texture"][0].values())
    images.append(manifest["metadata"]["authors"][0]["avatar"])
    assert all((root / asset).read_bytes() == png() for asset in images)
    assert props["all_cutout"] and props["default_texture"] == "uv"
    form = props["extra_animation_buttons"][0]["config_forms"][0]
    assert form["value"] == expr and form["labels"] == {"first": expr}
    assert read(files["language_path"] + "/zh_cn.json") == {"fixture": "语音"}
    assert (root / files["function_path"] / "custom.molang").read_text() == expr
    assert (root / files["sound_path"] / "audio/cue.ogg").read_bytes() == b"".join(oggSilence())
    print("Verified animation groups, frames, controllers, targets, UI, language, functions, PBR and Ogg bytes")


if __name__ == "__main__":
    check(Path(sys.argv[1]))
