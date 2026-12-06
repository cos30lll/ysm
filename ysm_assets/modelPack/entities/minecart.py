"""注册矿车模型、贴图和行驶状态；空车沿用原版控制器。"""

import json
import re

cartEntity = "entity/minecart.entity.json"
cartSkin = "textures/entity/ysm/minecart.png"
cartPass = "controller.render.ysm.minecart"
stockPass = "controller.render.minecart"
stateConditions = {
    "water": "query.is_in_water",
    "ground": "query.is_on_ground && !query.is_in_water",
    "fly": "!query.is_on_ground && !query.is_in_water",
    "forward": "query.ground_speed > 1.0",
    "idle": "query.ground_speed <= 1.0",
    "has_ride": "query.has_rider",
    "not_ride": "!query.has_rider",
}


def anchorMinecart(raw):
    client = json.loads(raw)
    desc = client["minecraft:client_entity"]["description"]
    desc["geometry"]["ysm_anchor_minecart"] = desc["geometry"]["default"]
    return client


def findTarget(targets, name):
    entries = targets.items() if isinstance(targets, dict) else ((None, t) for t in (targets or []))
    names = {name, name.removeprefix("minecraft:")}
    return next(
        (
            t
            for key, t in entries
            if isinstance(t, dict) and (key in names or any(id in names for id in (t.get("match") or [])))
        ),
        None,
    )


def bindMinecart(raw, targets, loadJson, loadBytes, geometries, clips, passes, *, rider):
    entry = findTarget(targets, "minecraft:minecart")
    if entry is None:
        return {}
    model = loadJson(entry["model"])
    if model.get("format_version") != "1.12.0" or len(model.get("minecraft:geometry", [])) != 1:
        raise ValueError("Expected one 1.12.0 minecart geometry")
    geometry = model["minecraft:geometry"][0]
    bones = geometry["bones"]
    if not bones:
        raise ValueError("Empty minecart geometry")
    if not any(b["name"] == "bottom" for b in bones):
        for b in bones:
            if not b.get("parent"):
                b["parent"] = "bottom"
        bones.insert(0, {"name": "bottom", "pivot": [0, 6, 0]})
    geometry["description"]["identifier"] = "geometry.ysm.minecart"
    ref = entry["texture"]
    png = loadBytes(ref["uv"] if isinstance(ref, dict) else ref)
    if not png.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("Expected a PNG minecart texture")
    client = anchorMinecart(raw)
    desc = client["minecraft:client_entity"]["description"]
    active = desc["render_controllers"]
    index = active.index(stockPass)
    active[index : index + 1] = [{stockPass: "!" + rider}, {cartPass: rider}]
    desc["textures"]["ysm_cart"] = cartSkin[:-4]
    desc["geometry"]["ysm_cart"] = "geometry.ysm.minecart"
    desc["materials"]["ysm_cart"] = "entity_alphatest"
    cartClips = {}
    if entry.get("animation"):
        for key, clip in loadJson(entry["animation"])["animations"].items():
            if not clip.get("bones") or re.search(r"\bysm\.", json.dumps(clip)):
                continue
            condition = "1.0" if re.fullmatch("(pre_)?parallel[0-7]", key) else stateConditions.get(key)
            if condition is None:
                continue
            name = "animation.ysm.minecart." + key
            cartClips[name] = clip
            desc["animations"]["ysm_cart_" + key] = name
            desc["scripts"]["animate"].append({"ysm_cart_" + key: rider + " && (" + condition + ")"})
    geometries.append(geometry)
    clips.update(cartClips)
    passes[cartPass] = {
        "geometry": "Geometry.ysm_cart",
        "materials": [{"*": "Material.ysm_cart"}],
        "textures": ["Texture.ysm_cart"],
    }
    return {cartEntity: json.dumps(client, ensure_ascii=False, separators=(",", ":")).encode(), cartSkin: png}
