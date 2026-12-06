"""从游戏原包提取镜头、界面和盔甲定义，生成模型覆盖资源。"""

import json
import re
import zipfile

from buildTools.stockResources import readPauseScreen


def writeGameScreens(archive, apk):
    with zipfile.ZipFile(apk) as game:
        firstPerson = "render_controllers/player.render_controllers.json"
        archive.writestr(
            "assets/runtime/" + firstPerson, game.read("assets/resource_packs/vanilla_1.19.50/" + firstPerson)
        )
        camera = "animation_controllers/player.animation_controllers.json"
        archive.writestr(
            "assets/runtime/" + camera, game.read("assets/resource_packs/vanilla_1.19.10/" + camera)
        )
        path, pause = readPauseScreen(game)
        page = json.loads(pause)
        panel = next(
            control["paper_doll_panel"]
            for control in page["skin_viewer_panel"]["controls"]
            if "paper_doll_panel" in control
        )
        actor = next(control["paper_doll"] for control in panel["controls"] if "paper_doll" in control)
        actor.clear()
        actor.update(
            type="custom",
            renderer="live_player_renderer",
            property_bag={"#look_at_cursor": False},
            anchor_from="center",
            anchor_to="center",
            offset=[0, -12],
            size=[23, 23],
            layer=2,
        )
        archive.writestr("assets/runtime/" + path, json.dumps(page, separators=(",", ":")).encode())
        path = "ui/hud_screen.json"
        raw = game.read("assets/resource_packs/vanilla/" + path).decode("utf-8-sig")
        tokens = r'"(?:\\.|[^"\\])*"|//[^\r\n]*|/\*.*?\*/|,(?=\s*[}\]])'
        hud = json.loads(re.sub(tokens, lambda m: m[0] if m[0].startswith('"') else "", raw, flags=re.S))
        hud["root_panel"]["controls"].append(
            {
                "ysm_player": {
                    "type": "custom",
                    "renderer": "live_player_renderer",
                    "property_bag": {"#look_at_cursor": False},
                    "anchor_from": "top_right",
                    "anchor_to": "top_right",
                    "offset": [-43, 29],
                    "size": [21, 24],
                    "layer": 2,
                }
            }
        )
        archive.writestr("assets/runtime/" + path, json.dumps(hud, separators=(",", ":")).encode())


def writePlayerArmor(archive, apk):
    # 替换本地玩家的盔甲渲染条件，保留装备槽驱动、附魔染色及其他生物的原版模型。
    prefix = "assets/definitions/attachables/"
    with zipfile.ZipFile(apk) as game:
        for name in game.namelist():
            if not name.startswith(prefix) or not name.endswith(".player.json"):
                continue
            document = json.loads(game.read(name))
            desc = document["minecraft:attachable"]["description"]
            if not desc["geometry"]["default"].startswith("geometry.player.armor."):
                continue
            desc["render_controllers"] = [
                {controller: "!query.has_any_family('ysm:local_player')"}
                for controller in desc["render_controllers"]
            ]
            archive.writestr(
                "assets/runtime/attachables/" + name[len(prefix) :],
                json.dumps(document, separators=(",", ":")).encode(),
            )
