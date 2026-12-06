"""Check the 1.19.70 importer against the real target APK or pure Molang translations."""

import hashlib
import io
import json
import os
import tempfile
import unittest
import wave
import zipfile
from pathlib import Path

from modelPack import authorAudio, bedrock119
from modelPack.animation.playerPoses import configureAnimations
from modelPack.builder import buildPack

assetsRoot = Path(__file__).resolve().parents[1]
requiresCatalog = unittest.skipUnless(
    (assetsRoot / "official-models.zip").is_file(),
    "Build the upstream model archive with package_catalog.py",
)


class GameResourceBindingsTests(unittest.TestCase):
    @requiresCatalog
    def testAuthorOpusEventWritesPcmAndSkipsDamagedCue(self):
        with (
            tempfile.TemporaryDirectory() as tmp,
            zipfile.ZipFile(assetsRoot / "official-models.zip") as library,
        ):
            folder = Path(tmp).resolve()
            entry = next(
                m["entry"]
                for m in json.loads(library.read("index.json"))["models"]
                if m["key"] == "wine_fox/14_momo"
            )
            with zipfile.ZipFile(io.BytesIO(library.read(entry))) as source:
                opus = source.read("sounds/fly_on.ogg")
            (folder / "sounds").mkdir()
            (folder / "sounds/fly_on.ogg").write_bytes(opus)
            (folder / "sounds/broken.ogg").write_bytes(opus[:48])
            player = {"animations": {"jump": "animation.jump"}}
            cues = {"0.0": [{"effect": "stock"}, {"effect": "fly_on"}], "0.3": "broken"}
            packed = {}
            issues = authorAudio.bindAudio(
                folder, {"player": {}}, player, {"animation.jump": {"sound_effects": cues}}, packed
            )
            self.assertEqual(len(issues), 1)
            self.assertNotIn("0.3", cues)
            self.assertEqual(cues["0.0"][0], {"effect": "stock"})
            alias = cues["0.0"][1]["effect"]
            sound = player["sound_effects"][alias]
            self.assertEqual(sound, "ysm.audio." + hashlib.sha256(opus).hexdigest())
            definitions = json.loads(packed["sounds/sound_definitions.json"])
            self.assertEqual(definitions["format_version"], "1.14.0")
            sample = definitions["sound_definitions"][sound]["sounds"][0]
            with wave.open(io.BytesIO(packed[sample["name"] + ".wav"])) as wav:
                self.assertEqual((wav.getframerate(), wav.getnchannels(), wav.getsampwidth()), (48000, 1, 2))
                self.assertEqual(wav.getnframes(), 32127)

    def testPortableInputs(self):
        warnings = set()
        expression = "YSM.head_yaw + ysm.has_offhand() + ysm.food_level"
        self.assertEqual(
            bedrock119.lowerInputs(expression, warnings),
            "query.target_y_rotation + (query.get_equipped_item_name('off_hand') != '') + 20",
        )
        self.assertEqual(len(warnings), 1)
        self.assertEqual(bedrock119.lowerInputs("'ysm.food_level'", warnings), "'ysm.food_level'")

    def testPreParallelOrderAndMixedChannels(self):
        source = {
            "parallel0": {"bones": {"Head": {"position": [0, 1, 0]}}},
            "pre_parallel4": {"bones": {"gui": {"scale": 0}, "Background1": {"scale": 0}}},
            "idle": {"bones": {"Body": {"rotation": [0, 0, 0]}}},
            "pre_parallel1": {
                "bones": {"Mask": {"scale": 0, "rotation": ["ysm.bone_rot('Head').x", 0, 0]}},
                "timeline": {"0.0": "fn.missing()", "0.5": "v.ready=1;"},
            },
        }
        desc = {"scripts": {"animate": ["root"], "pre_animation": []}, "animations": {}}
        clips, skipped = configureAnimations(desc, source)
        order = [next(iter(rule)) for rule in desc["scripts"]["animate"]]
        self.assertEqual(order, ["root", "ysm_pre_parallel1", "ysm_pre_parallel4", "ysm_idle", "ysm_parallel0"])
        partial = clips["animation.ysm.player.pre_parallel1"]
        self.assertEqual(partial["bones"], {"Mask": {"scale": [0, 0, 0]}})
        self.assertEqual(partial["timeline"], {"0.5": "v.ready=1;"})
        self.assertTrue(
            all(b["scale"] == [0, 0, 0] for b in clips["animation.ysm.player.pre_parallel4"]["bones"].values())
        )
        self.assertTrue(any("Mask/rotation" in warning for warning in skipped))
        self.assertTrue(any("timeline/0.0" in warning for warning in skipped))

    def testTextureSpringAndArmorInputs(self):
        for name, expected in (("skin_pink", "1.0"), ("blue", "0.0")):
            self.assertEqual(bedrock119.lowerInputs("YSM.texture_name == 'skin_pink'", set(), name), expected)
            self.assertEqual(bedrock119.lowerInputs("'skin_pink' == YSM.texture_name()", set(), name), expected)
        expr = "ysm.second_order('hair', query.anim_time * ysm.has_helmet, 2, 0.5, 0)"
        source = {"pre_parallel0": {"bones": {"Hair": {"rotation": [expr, 0, 0]}}}}
        desc = {"scripts": {"animate": ["root"], "pre_animation": []}, "animations": {}}
        clips, warnings = configureAnimations(desc, bedrock119.lowerInputs(source, set()))
        self.assertFalse(warnings)
        self.assertEqual(
            clips["animation.ysm.player.pre_parallel0"]["bones"]["Hair"]["rotation"][0],
            "(query.anim_time * query.has_armor_slot(0))",
        )

    @unittest.skipUnless(os.environ.get("YSM_GAME_APK"), "Set YSM_GAME_APK to the 1.19.70.02 APK")
    @requiresCatalog
    def testModuleBoatPreservesHostHullAndAuthorMesh(self):
        with (
            tempfile.TemporaryDirectory() as tmp,
            zipfile.ZipFile(assetsRoot / "official-models.zip") as library,
        ):
            folder = Path(tmp) / "author"
            entry = next(
                m["entry"]
                for m in json.loads(library.read("index.json"))["models"]
                if m["key"] == "wine_fox/18_wedding"
            )
            with zipfile.ZipFile(io.BytesIO(library.read(entry))) as source:
                source.extractall(folder)
            out = Path(tmp) / "model.mcpack"
            apk = Path(os.environ["YSM_GAME_APK"])
            buildPack(folder, apk, out, target="1.19.70", nativeBoat=True)
            with zipfile.ZipFile(out) as pack:
                boat = json.loads(pack.read("entity/boat.entity.json"))["minecraft:client_entity"][
                    "description"
                ]
                self.assertEqual(boat["geometry"]["default"], "geometry.boat")
                self.assertEqual(boat["geometry"]["ysm_anchor_native"], "geometry.boat")
                self.assertEqual(
                    boat["render_controllers"], [{"controller.render.ysm.boat": "query.has_rider"}]
                )
                self.assertTrue(
                    set("oak spruce birch jungle acacia darkoak mangrove".split()) <= set(boat["textures"])
                )
                self.assertIn(boat["textures"]["ysm_projectile"] + ".png", pack.namelist())
                geometries = json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"]
                mesh = next(
                    g
                    for g in geometries
                    if g["description"]["identifier"] == boat["geometry"]["ysm_projectile"]
                )
                self.assertEqual(len(mesh["bones"]), 78)
                self.assertNotIn("entity/chest_boat.entity.json", pack.namelist())
                sounds = json.loads(pack.read("sounds/sound_definitions.json"))["sound_definitions"]
                player = json.loads(pack.read("entity/player.entity.json"))["minecraft:client_entity"][
                    "description"
                ]
                animations = json.loads(pack.read("animations/ysm_player.animation.json"))["animations"]
                for channel in (4662338, 2339299):
                    cue = animations[f"animation.ysm.player.extra_{channel}"]["sound_effects"]["0.0"]["effect"]
                    sound = player["sound_effects"][cue]
                    file = sounds[sound]["sounds"][0]["name"] + ".ogg"
                    self.assertEqual(pack.read(file)[:4], b"OggS")
            buildPack(assetsRoot / "samples/default_boy", apk, out, target="1.19.70", nativeBoat=True)
            with zipfile.ZipFile(out) as pack:
                self.assertNotIn("entity/boat.entity.json", pack.namelist())
                self.assertNotIn("entity/chest_boat.entity.json", pack.namelist())
            buildPack(assetsRoot / "samples/default", apk, out, target="1.19.70", nativeBoat=True)
            with zipfile.ZipFile(out) as pack, zipfile.ZipFile(apk) as stock:
                meshes = json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"]
                bones = {g["description"]["identifier"]: {b["name"] for b in g["bones"]} for g in meshes}
                self.assertIn("chest", bones["geometry.ysm.chest_boat"])
                self.assertNotIn("chest", bones["geometry.ysm.boat"])
                path = "entity/chest_boat.entity.json"
                chest = json.loads(pack.read(path))["minecraft:client_entity"]["description"]
                original = json.loads(stock.read("assets/resource_packs/vanilla_1.19.0/" + path))[
                    "minecraft:client_entity"
                ]["description"]
                self.assertEqual(chest["geometry"]["default"], original["geometry"]["default"])
                self.assertEqual(chest["geometry"]["ysm_projectile"], "geometry.ysm.chest_boat")
                self.assertTrue(original["textures"].items() <= chest["textures"].items())
                self.assertEqual(
                    chest["render_controllers"], [{"controller.render.ysm.chest_boat": "query.has_rider"}]
                )
                self.assertIn("animation.ysm.chest_boat.water", chest["animations"].values())
                self.assertIn(chest["textures"]["ysm_projectile"] + ".png", pack.namelist())

    @unittest.skipUnless(os.environ.get("YSM_GAME_APK"), "Set YSM_GAME_APK to the 1.19.70.02 APK")
    def testStandalonePack(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "Default.mcpack"
            apk = Path(os.environ["YSM_GAME_APK"])
            export = lambda: buildPack(assetsRoot / "samples/default", apk, out, target="1.19.70")
            export()
            original = out.read_bytes()
            export()
            self.assertEqual(original, out.read_bytes())
            with zipfile.ZipFile(out) as pack:
                client = json.loads(pack.read("entity/player.entity.json"))["minecraft:client_entity"][
                    "description"
                ]
                self.assertTrue(client["enable_attachables"])
                with zipfile.ZipFile(apk) as stock:
                    layer = "assets/resource_packs/vanilla_1.19.10/"
                    controllers = json.loads(
                        stock.read(layer + "animation_controllers/player.animation_controllers.json")
                    )
                    root = controllers["animation_controllers"][client["animations"]["root"]]
                    alias = "first_person_breathing_bob"
                    self.assertTrue(
                        any(
                            isinstance(item, dict) and alias in item
                            for item in root["states"]["first_person"]["animations"]
                        )
                    )
                    clips = json.loads(stock.read(layer + "animations/player_firstperson.animation.json"))[
                        "animations"
                    ]
                    self.assertIn("rightitem", clips[client["animations"][alias]]["bones"])
                self.assertIn(
                    "variable.ysm_is_local = query.is_local_player;", client["scripts"]["pre_animation"]
                )
                self.assertEqual(
                    json.loads(pack.read("manifest.json"))["header"]["min_engine_version"], [1, 19, 70]
                )
                self.assertTrue(
                    any(
                        "controller.render.player.third_person_spectator" in c
                        for c in client["render_controllers"]
                    )
                )
                models = {
                    g["description"]["identifier"]: g
                    for g in json.loads(pack.read("models/entity/ysm_player.geo.json"))["minecraft:geometry"]
                }
                for alias in ("ysm", "ysm_arm"):
                    bones = {b["name"]: b for b in models[client["geometry"][alias]]["bones"]}
                    for socket, grip in (("rightItem", "RightHandLocator"), ("leftItem", "LeftHandLocator")):
                        self.assertEqual(bones[socket]["parent"], grip)
                        self.assertEqual(bones[socket]["pivot"], bones[grip]["pivot"])
                cart = json.loads(pack.read("entity/minecart.entity.json"))["minecraft:client_entity"][
                    "description"
                ]
                self.assertIn({"controller.render.minecart": "!query.has_rider"}, cart["render_controllers"])
                self.assertIn({"controller.render.ysm.minecart": "query.has_rider"}, cart["render_controllers"])
                self.assertNotIn("entity/boat.entity.json", pack.namelist())
                self.assertNotIn("entity/chest_boat.entity.json", pack.namelist())
                for name in pack.namelist():
                    if name.startswith(("entity/", "animations/", "render_controllers/")):
                        self.assertNotRegex(
                            pack.read(name).decode(), r"query\.(?:has_player_rider|get_ride|get_riders)\b"
                        )
