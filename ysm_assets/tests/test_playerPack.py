import io
import json
import shutil
import tempfile
import unittest
import zipfile
from pathlib import Path

from modelPack import bedrock119
from modelPack.animation.channels import normalizeAnimationChannels
from modelPack.animation.molang import translateExpression, translateSprings
from modelPack.animation.playerPoses import (
    bindFirstPersonAnimations,
    configureAnimations,
    posePriorities,
)
from modelPack.builder import buildPack
from modelPack.entities.minecart import (
    cartEntity,
    cartPass,
    cartSkin,
    stockPass,
)
from modelPack.rendering.firstPerson import bindFirstPerson
from modelPack.rendering.materials import bakeFaceRotations
from modelPack.rendering.player import thirdPerson, ysmRender
from modelPack.source import loadJson, modelFile
from PIL import Image

sampleBoy = Path(__file__).resolve().parents[1] / "samples" / "default_boy"


class ImportTests(unittest.TestCase):
    def testRiderExactAndOrderedTagRoutes(self):
        desc = {"animations": {}, "scripts": {"animate": ["root"]}}
        source = {
            "vehicle#minecraft:missing": {},
            "vehicle#minecraft:impact_projectiles": {},
            "vehicle#minecraft:arrows": {"loop": False},
            "vehicle$minecraft:arrow": {},
            "vehicle$other:arrow": {"bones": {"head": {"rotation": 23}}},
            "vehicle$minecraft:bad": {"bones": {"head": {"rotation": "ysm.unknown"}}},
            "idle": {},
        }
        clips, skipped = configureAnimations(desc, source)
        base = len(posePriorities) + 1
        self.assertTrue(any("vehicle$minecraft:bad" in message for message in skipped))
        pre = desc["scripts"]["pre_animation"]
        hud = pre.index("variable.ysm_hud_pose = variable.ysm_pose;")
        for identifier, pose in (
            ("minecraft:spectral_arrow", base),
            ("minecraft:arrow", base + 2),
            ("other:arrow", base + 3),
        ):
            field = "variable.ysm_rider_" + identifier.encode("utf-8").hex()
            init = field + " = -819.75;"
            route = f"variable.ysm_pose = (query.is_alive && query.is_riding && {field} == 1) ? {pose} : variable.ysm_pose;"
            self.assertEqual(pre.count(init), 1)
            self.assertLess(pre.index(init), pre.index(route))
            self.assertLess(pre.index(route), hud)
        for index in range(base, base + 4):
            alias = f"ysm_rider_{index}"
            self.assertEqual(desc["animations"][alias], f"animation.ysm.player.rider_{index}")
            self.assertEqual(clips[desc["animations"][alias]]["loop"], True)
        self.assertEqual(clips[f"animation.ysm.player.rider_{base + 2}"], {"loop": True})

    def testRiderClipsAcrossPlayerAnimationFiles(self):
        model = self.directory / "rider"
        shutil.copytree(sampleBoy, model)
        manifest = loadJson(model / "ysm.json")
        groups = manifest["files"]["player"]["animation"]
        for group, entries in (
            ("arm", {"vehicle$demo:kart": 12}),
            ("extra", {"vehicle$demo:kart": 99, "vehicle$demo:skiff": 34}),
        ):
            groups[group] = f"animations/test_{group}.json"
            clips = {name: {"bones": {"Head": {"rotation": value}}} for name, value in entries.items()}
            (model / groups[group]).write_text(json.dumps({"animations": clips}), encoding="utf-8")
        (model / "ysm.json").write_text(json.dumps(manifest), encoding="utf-8")
        buildPack(model, self.apk, self.output)
        with zipfile.ZipFile(self.output) as pack:
            clips = json.loads(pack.read("animations/ysm_player.animation.json"))["animations"]
            rotations = [
                clip["bones"]["Head"]["rotation"]
                for name, clip in clips.items()
                if name.startswith("animation.ysm.player.rider_") and "Head" in clip.get("bones", {})
            ]
            self.assertEqual(rotations, [12, 34])

    def testBodyAndArmRotationsShareOneAtlas(self):
        source = Image.new("RGBA", (3, 2))
        source.putdata([(n, 0, 0, 255) for n in range(1, 7)])
        encoded = io.BytesIO()
        source.save(encoded, format="PNG")
        bodyFace = {"uv": [0, 0], "uv_size": [3, 2], "uv_rotation": 90}
        armFace = {"uv": [6, 0], "uv_size": [-6, 4], "uv_rotation": 180}

        def model(width, height, face):
            return {
                "description": {"texture_width": width, "texture_height": height},
                "bones": [
                    {"cubes": [{"uv": {"south": face}}], "poly_mesh": {"normalized_uvs": True, "uvs": [[1, 1]]}}
                ],
            }

        body, arm = model(3, 2, bodyFace), model(6, 4, armFace)
        atlas = Image.open(io.BytesIO(bakeFaceRotations(body, encoded.getvalue(), arm)))
        self.assertEqual(bodyFace["uv_size"], [2, 3])
        self.assertEqual(armFace["uv_size"], [6, 4])
        self.assertEqual(atlas.size, (3, 8))
        for geo, face, expected in ((body, bodyFace, [4, 1, 5, 2, 6, 3]), (arm, armFace, [4, 5, 6, 1, 2, 3])):
            self.assertNotIn("uv_rotation", face)
            desc = geo["description"]
            sx = atlas.width / desc["texture_width"]
            sy = atlas.height / desc["texture_height"]
            x, y = face["uv"]
            w, h = face["uv_size"]
            tile = atlas.crop((round(x * sx), round(y * sy), round((x + w) * sx), round((y + h) * sy)))
            self.assertEqual(list(tile.getchannel("R").tobytes()), expected)
            self.assertEqual(geo["bones"][0]["poly_mesh"]["uvs"][0], [1, 0.25])

    def testCrossbowQueriesUseTheSelectedHand(self):
        main, off = "variable.ysm_mainhand_charged_crossbow", "variable.ysm_offhand_charged_crossbow"
        self.assertEqual(
            translateExpression("ysm.mainhand_charged_crossbow && !YSM.OFFHAND_CHARGED_CROSSBOW ( )"),
            f"{main} && !{off}",
        )
        self.assertEqual(
            translateSprings("ysm.second_order('pull',ysm.offhand_charged_crossbow,2,1,0)"), f"({off})"
        )
        with self.assertRaises(ValueError):
            translateExpression("ysm.mainhand_charged_crossbow(3)")

    def testFishingAuthorQuery(self):
        self.assertEqual(
            translateExpression("YSM.IS_FISHING() && !ysm.is_fishing"),
            "variable.ysm_is_fishing && !variable.ysm_is_fishing",
        )
        with self.assertRaises(ValueError):
            translateExpression("ysm.is_fishing(1)")

    def testShoulderColourQueries(self):
        left, right = "ysm.left_shoulder_parrot_variant", "ysm.right_shoulder_parrot_variant"
        lv, rv = "variable.ysm_left_shoulder_colour", "variable.ysm_right_shoulder_colour"
        for i, name in enumerate(("empty", "red_blue", "blue", "green", "yellow_blue", "gray")):
            self.assertEqual(translateExpression(f"'{name}' == ({left}())"), f"({i} == {lv})")
            self.assertEqual(translateExpression(f'{right} != "{name}"'), f"({rv} != {i})")
        self.assertEqual(translateExpression(f"{left} == {right}"), f"({lv} == {rv})")
        self.assertEqual(translateExpression("ysm.has_left_shoulder_parrot()"), f"({lv} != 0)")
        self.assertEqual(translateExpression(f"{right} != 'grey'"), f"({rv} != -1)")
        with self.assertRaises(ValueError):
            translateExpression(left)

    def testTerminalCubicHoldsItsAuthoredPost(self):
        final = {"pre": [1, 1, 1], "post": [1, 1, 1], "lerp_mode": "catmullrom"}
        curve = {"0": [1, 1, 1], "0.2083": [1, 0, 1], "0.2917": final}
        single = {"0.1": {"pre": [0, 0, 0], "post": [3, 2, 1], "lerp_mode": "catmullrom"}}
        clips = {
            "blink": {
                "loop": True,
                "animation_length": 5,
                "bones": {"Eyelid": {"scale": curve}, "Face": {"position": single}},
            }
        }
        normalizeAnimationChannels(clips)
        self.assertNotIn("lerp_mode", final)
        self.assertEqual(final["post"], [1, 1, 1])
        self.assertIn("query.anim_time", final["pre"][1])
        self.assertEqual(single["0.1"], {"pre": [0, 0, 0], "post": [3, 2, 1]})
        snapshot = json.dumps(clips)
        normalizeAnimationChannels(clips)
        self.assertEqual(json.dumps(clips), snapshot)

    def testEmptyChannelsKeepAnimationTimingAndValidNeighbors(self):
        clips = {
            "idle": {"bones": {}},
            "hold": {"animation_length": 2, "loop": "hold_on_last_frame", "bones": {"Head": {}}},
            "parallel0": {"bones": {"Grip": {"position": [12, 0, 0], "rotation": {}}}},
            "cue": {"timeline": {"0.5": "v.play=1;"}, "particle_effects": {}},
            "reset": {"override_previous_animation": True, "bones": {"Head": {"scale": []}}},
        }
        normalizeAnimationChannels(clips)
        self.assertEqual(clips["idle"], {"loop": False})
        self.assertEqual(clips["hold"], {"animation_length": 2, "loop": "hold_on_last_frame"})
        self.assertEqual(clips["parallel0"], {"bones": {"Grip": {"position": [12, 0, 0]}}})
        self.assertEqual(clips["cue"], {"timeline": {"0.5": "v.play=1;"}})
        self.assertEqual(clips["reset"]["bones"]["Head"], {"position": [0, 0, 0]})

    def testAuthoredFirstPersonTracksReachOnlyTheHandView(self):
        desc = {"animations": {}, "scripts": {"animate": [], "pre_animation": []}}
        clips, skipped = {}, []
        authored = {"bones": {"RightArm": {"rotation": [0, 2, 0]}, "RightForeArm": {"position": [1, 0, 0]}}}
        bindFirstPersonAnimations(
            {
                "parallel2": authored,
                "head:default": authored,
                "parallel8": authored,
                "parallel1": {"loop": True},
            },
            desc,
            clips,
            skipped,
        )
        self.assertEqual(skipped, [])
        self.assertEqual(
            set(clips), {"animation.ysm.player.fp_parallel2", "animation.ysm.player.fp_head_default"}
        )
        self.assertIn("rightArm", clips["animation.ysm.player.fp_parallel2"]["bones"])
        self.assertIn("RightForeArm", clips["animation.ysm.player.fp_parallel2"]["bones"])
        self.assertIn("RightArm", authored["bones"])
        condition = desc["scripts"]["animate"][1]["ysm_fp_head_default"]
        self.assertIn("variable.is_first_person && variable.ysm_show_arms", condition)
        self.assertIn("query.has_armor_slot(0)", condition)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        self.apk = self.directory / "stock.apk"
        self.output = self.directory / "player.mcpack"
        desc = {
            "identifier": "minecraft:player",
            "geometry": {"default": "geometry.humanoid.custom"},
            "textures": {"default": "textures/entity/steve"},
            "animations": {
                "root": "controller.animation.player.root",
                "blink": "controller.animation.persona.blink",
            },
            "scripts": {"pre_animation": [], "animate": ["root"]},
            "render_controllers": [
                {"controller.render.player.first_person": "variable.is_first_person"},
                {thirdPerson: "!variable.is_first_person && !variable.map_face_icon"},
                {"controller.render.player.map": "variable.map_face_icon"},
            ],
        }
        with zipfile.ZipFile(self.apk, "w") as stock:
            desc["enable_attachables"] = True
            desc["animations"]["first_person_breathing_bob"] = "animation.player.first_person.breathing_bob"
            desc["render_controllers"].append(
                {"controller.render.player.third_person_spectator": "query.is_spectator"}
            )
            stock.writestr(
                bedrock119.playerTemplate, json.dumps({"minecraft:client_entity": {"description": desc}})
            )
            stock.writestr(bedrock119.personaTemplate, json.dumps({"render_controllers": {}}))
            stock.writestr(bedrock119.cartTemplate, json.dumps(self.cartTemplate()))
            for kind in ("horse", "mule"):
                stock.writestr(bedrock119.resourcePrefix + "entity/" + kind + "_v3.entity.json", b"{}")

    def testSourceAssetsReachRenderAndAnimationControllers(self):
        result = buildPack(sampleBoy, self.apk, self.output)
        with zipfile.ZipFile(self.output) as pack:
            entity = json.loads(pack.read("entity/player.entity.json"))
            desc = entity["minecraft:client_entity"]["description"]
            render = json.loads(pack.read("render_controllers/ysm_player.render_controllers.json"))
            self.assertEqual(
                desc["render_controllers"][1],
                {thirdPerson: "!variable.is_first_person && !variable.map_face_icon && !variable.ysm_is_local"},
            )
            self.assertEqual(
                desc["render_controllers"][2],
                {ysmRender: "!variable.is_first_person && !variable.map_face_icon && variable.ysm_is_local"},
            )
            route = render["render_controllers"][ysmRender]
            geoAlias = route["geometry"].split(".")[1]
            geo = json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"][0]
            source = loadJson(sampleBoy / "models/main.json")["minecraft:geometry"][0]
            self.assertEqual(geo["description"]["identifier"], desc["geometry"][geoAlias])
            originals = source["bones"]
            self.assertEqual(geo["bones"][: len(originals)], originals)
            self.assertEqual(
                geo["bones"][len(originals) :],
                [
                    {
                        "name": side.lower() + "Item",
                        "parent": side + "HandLocator",
                        "pivot": next(b["pivot"] for b in originals if b["name"] == side + "HandLocator"),
                    }
                    for side in ("Right", "Left")
                ],
            )
            textureAlias = route["textures"][0].split(".")[1]
            self.assertEqual(
                pack.read(desc["textures"][textureAlias] + ".png"),
                (sampleBoy / "textures/blue.png").read_bytes(),
            )
            animations = json.loads(pack.read("animations/ysm_player.animation.json"))["animations"]
            original = loadJson(sampleBoy / "animations/main.animation.json")["animations"]
            self.assertEqual(animations["animation.ysm.player.walk"], original["walk"])
            poseProgram = " ".join(desc["scripts"]["pre_animation"])
            self.assertIn("query.is_on_ground && math.abs(query.modified_move_speed) > 0.05", poseProgram)
            self.assertIn(
                "query.is_on_ground && query.is_sneaking && math.abs(query.modified_move_speed) > 0.05",
                poseProgram,
            )
            self.assertNotIn("ysm.head_yaw", json.dumps(animations))
            self.assertIn("query.target_y_rotation", json.dumps(animations["animation.ysm.player.parallel1"]))
            self.assertIn("variable.is_blinking", json.dumps(animations["animation.ysm.player.parallel0"]))
            bound = {desc["animations"][next(iter(entry))] for entry in desc["scripts"]["animate"]}
            self.assertTrue(set(animations).issubset(bound))
            self.assertEqual(json.loads(pack.read("manifest.json"))["header"]["uuid"], result["uuid"])

    def testDefaultIsReproducibleAndVariantsHaveDistinctAssets(self):
        blue = buildPack(sampleBoy, self.apk, self.output)
        data = self.output.read_bytes()
        self.assertEqual(buildPack(sampleBoy, self.apk, self.output, "blue")["uuid"], blue["uuid"])
        self.assertEqual(self.output.read_bytes(), data)
        red = buildPack(sampleBoy, self.apk, self.output, "red")
        self.assertNotEqual(red["uuid"], blue["uuid"])
        with zipfile.ZipFile(self.output) as pack:
            self.assertEqual(
                pack.read("textures/entity/ysm/player.png"), (sampleBoy / "textures/red.png").read_bytes()
            )

    def testUnreadableInputPreservesPreviousOutput(self):
        self.output.write_bytes(b"previous")
        with self.assertRaisesRegex(ValueError, "Unknown texture"):
            buildPack(sampleBoy, self.apk, self.output, "green")
        self.assertEqual(self.output.read_bytes(), b"previous")
        with self.assertRaisesRegex(ValueError, "outside"):
            modelFile(sampleBoy, "../outside.json")

    def testHandMeshPositionsFollowTheAuthoredPivot(self):
        mesh = {
            "positions": [[1, 2, 3], [3, 2, 3], [3, 5, 3], [1, 5, 3]],
            "uvs": [[0, 0], [1, 0], [1, 1], [0, 1]],
            "normals": [[0, 0, 1]],
            "polys": [[[0, 0, 0], [1, 0, 1], [2, 0, 2], [3, 0, 3]]],
        }
        arm = {
            "description": {},
            "bones": [
                {"name": "RightArm", "pivot": [-7, 12, 3]},
                {"name": "Glove", "parent": "RightArm", "pivot": [0, 0, 0], "poly_mesh": mesh},
            ],
        }
        topology = {key: json.dumps(mesh[key]) for key in ("normals", "polys", "uvs")}
        bindFirstPerson({"minecraft:geometry": [arm]}, [], {"geometry": {}, "render_controllers": []}, {})
        self.assertEqual(arm["bones"][0]["pivot"], [-5, 22, 0])
        self.assertEqual(arm["bones"][1]["pivot"], [2, 10, -3])
        self.assertEqual(mesh["positions"], [[3, 12, 0], [5, 12, 0], [5, 15, 0], [3, 15, 0]])
        self.assertEqual({key: json.dumps(mesh[key]) for key in topology}, topology)

    def testAuthoredLightAndTextureAlphaReachHostPasses(self):
        model = self.directory / "model"
        shutil.copytree(sampleBoy, model)
        skin = Image.new("RGBA", (16, 16), (255, 255, 255, 255))
        skin.putpixel((0, 0), (255, 255, 255, 0))
        skin.save(model / "textures/blue.png")
        skin.putpixel((4, 5), (255, 255, 255, 127))
        skin.save(model / "textures/red.png")

        def cube(u, v):
            return {
                "origin": [0, 0, 0],
                "size": [1, 1, 1],
                "uv": {"up": {"uv": [u + 1, v + 1], "uv_size": [-1, -1]}},
            }

        solid, translucent = cube(0, 0), cube(4, 5)
        bones = [
            {"name": "Root", "pivot": [0, 0, 0], "cubes": [solid, translucent]},
            {"name": "ysmGlowLamp", "parent": "Root", "pivot": [0, 1, 0], "cubes": [solid, translucent]},
            {"name": "UnlitChild", "parent": "ysmGlowLamp", "cubes": [solid]},
        ]
        geometry = loadJson(model / "models/main.json")
        main = geometry["minecraft:geometry"][0]
        main["description"].update(texture_width=16, texture_height=16)
        main["bones"] = bones
        (model / "models/main.json").write_text(json.dumps(geometry))
        buildPack(model, self.apk, self.output, "red")
        with zipfile.ZipFile(self.output) as pack:
            desc = json.loads(pack.read("entity/player.entity.json"))["minecraft:client_entity"]["description"]
            passes = json.loads(pack.read("render_controllers/ysm_player.render_controllers.json"))[
                "render_controllers"
            ]
            models = json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"]
        self.assertEqual(desc["materials"]["ysm_blend"], "slime_outer")
        self.assertEqual(models[0]["bones"], bones)
        conditions = {key: value for obj in desc["render_controllers"] for key, value in obj.items()}
        for suffix, expected in (
            ("lit", [[solid], [], [solid]]),
            ("glow", [[], [solid], []]),
            ("blend", [[translucent], [], []]),
            ("glow_blend", [[], [translucent], []]),
        ):
            key = ysmRender if suffix == "lit" else ysmRender + "." + suffix
            route = passes[key]
            self.assertEqual(conditions[key], conditions[ysmRender])
            self.assertEqual(route.get("ignore_lighting", False), "glow" in suffix)
            self.assertEqual(
                route["materials"][0]["*"], "Material.ysm_blend" if "blend" in suffix else "Material.default"
            )
            alias = route["geometry"].split(".")[1]
            variant = next(m for m in models if m["description"]["identifier"] == desc["geometry"][alias])
            self.assertEqual([b.get("cubes", []) for b in variant["bones"]], expected)
            self.assertEqual([b.get("parent") for b in variant["bones"]], [None, "Root", "ysmGlowLamp"])
        buildPack(model, self.apk, self.output, "blue")
        with zipfile.ZipFile(self.output) as pack:
            desc = json.loads(pack.read("entity/player.entity.json"))["minecraft:client_entity"]["description"]
            self.assertNotIn("ysm_blend", desc.get("materials", {}))
            self.assertIn("ysm_glow", desc["geometry"])

    @staticmethod
    def cartTemplate():
        return {
            "format_version": "1.10.0",
            "minecraft:client_entity": {
                "description": {
                    "identifier": "minecraft:minecart",
                    "geometry": {"default": "geometry.minecart.v1.8"},
                    "textures": {"default": "textures/entity/minecart"},
                    "materials": {"default": "minecart"},
                    "render_controllers": [stockPass],
                    "animations": {"move": "animation.minecart.move"},
                    "scripts": {"animate": ["move"]},
                }
            },
        }

    def testMinecartPreservesStockControllerAndRecoversWhenAssetMissing(self):
        model = self.directory / "model"
        shutil.copytree(sampleBoy.parent / "default", model)
        manifest = loadJson(model / "ysm.json")
        cart = next(v for v in manifest["files"]["vehicles"] if "minecraft:minecart" in v["match"])
        cart["animation"] = "animations/boat.animation.json"
        (model / "ysm.json").write_text(json.dumps(manifest))
        self.assertFalse(
            any(s.startswith("minecart:") for s in buildPack(model, self.apk, self.output)["skipped"])
        )
        with zipfile.ZipFile(self.output) as pack:
            desc = json.loads(pack.read(cartEntity))["minecraft:client_entity"]["description"]
            route = json.loads(pack.read("render_controllers/ysm_player.render_controllers.json"))[
                "render_controllers"
            ]
            clips = json.loads(pack.read("animations/ysm_player.animation.json"))["animations"]
            self.assertEqual(
                desc["render_controllers"], [{stockPass: "!" + bedrock119.rider}, {cartPass: bedrock119.rider}]
            )
            self.assertEqual(desc["scripts"]["animate"][0], "move")
            self.assertIn("animation.ysm.minecart.water", clips)
            self.assertEqual(route[cartPass]["geometry"], "Geometry.ysm_cart")
            self.assertEqual(pack.read(cartSkin), (model / "textures/minecart.png").read_bytes())
            models = json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"]
            geometry = next(g for g in models if g["description"]["identifier"] == desc["geometry"]["ysm_cart"])
            self.assertEqual(geometry["bones"][0], {"name": "bottom", "pivot": [0, 6, 0]})
            self.assertEqual(geometry["bones"][1]["parent"], "bottom")
        (model / cart["texture"]).unlink()
        self.assertTrue(
            any(s.startswith("minecart:") for s in buildPack(model, self.apk, self.output)["skipped"])
        )
        with zipfile.ZipFile(self.output) as pack:
            self.assertNotIn(cartEntity, pack.namelist())
            self.assertNotIn(cartSkin, pack.namelist())
            self.assertIn("entity/player.entity.json", pack.namelist())


if __name__ == "__main__":
    unittest.main()
