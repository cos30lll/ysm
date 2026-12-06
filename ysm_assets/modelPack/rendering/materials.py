"""烘焙旋转 UV，并将共用骨架的几何分配到不透明、发光和半透明绘制层。"""

import io
import math

from PIL import Image

geometryFields = ("cubes", "poly_mesh", "texture_meshes")
materialPasses = ("lit", "glow", "blend", "glow_blend")
blendMaterial = "slime_outer"  # 目标原包中支持骨骼蒙皮和透明混合的材质。
wholeSkin = object()


def rotatedFaces(geometry):
    for bone in geometry["bones"]:
        for cube in bone.get("cubes", []):
            sides = cube.get("uv")
            if not isinstance(sides, dict):
                continue
            for face in sides.values():
                if not isinstance(face, dict) or "uv_rotation" not in face:
                    continue
                degrees = face.pop("uv_rotation")
                if not math.isfinite(degrees) or degrees % 90:
                    raise ValueError("Expected a quarter-turn face UV")
                if degrees % 360:
                    yield face, int(degrees) % 360, geometry["description"]


def bakeFaceRotations(geometry, png, *sharingTexture):
    """身体与手部共用一张纹理时，统一扩展图集，再按扩展后的高度修正 UV。"""
    geometries = (geometry, *sharingTexture)
    faces = [face for model in geometries for face in rotatedFaces(model)]
    if not faces:
        return png

    with Image.open(io.BytesIO(png)) as source:
        if source.width * source.height > 16 * 1024 * 1024:
            raise ValueError("Rotated face atlas exceeds sixteen megapixels")
        source = source.convert("RGBA")
    width, height = source.size
    tiles = []
    x, y, row = 0, height, 0
    for face, degrees, desc in faces:
        sx, sy = width / desc["texture_width"], height / desc["texture_height"]
        u, v = face["uv"]
        du, dv = face["uv_size"]
        coords = (u * sx, v * sy, (u + du) * sx, (v + dv) * sy)
        if any(not math.isfinite(n) or abs(round(n) - n) > 0.001 for n in coords):
            raise ValueError("Rotated face does not align to source texels")
        x0, y0, x1, y1 = map(round, coords)
        if min(x0, x1, y0, y1) < 0 or max(x0, x1) > width or max(y0, y1) > height:
            raise ValueError("Rotated face exceeds source atlas")
        tile = source.crop((min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1)))
        if x1 < x0:
            tile = tile.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
        if y1 < y0:
            tile = tile.transpose(Image.Transpose.FLIP_TOP_BOTTOM)
        tile = tile.transpose(
            {90: Image.Transpose.ROTATE_270, 180: Image.Transpose.ROTATE_180, 270: Image.Transpose.ROTATE_90}[
                degrees
            ]
        )
        if tile.width > width:
            raise ValueError("Rotated face exceeds target atlas width")
        if x + tile.width > width:
            x, y, row = 0, y + row, 0
        face["uv"] = [x / sx, y / sy]
        face["uv_size"] = [tile.width / sx, tile.height / sy]
        tiles.append((tile, (x, y)))
        x += tile.width
        row = max(row, tile.height)
        if width * (y + row) > 16 * 1024 * 1024:
            raise ValueError("Rotated face atlas exceeds sixteen megapixels")
    factor = math.ceil((y + row) / height)
    if width * height * factor > 16 * 1024 * 1024:
        raise ValueError("Rotated face atlas exceeds sixteen megapixels")
    target = Image.new("RGBA", (width, height * factor))
    target.paste(source, (0, 0))
    for tile, at in tiles:
        target.paste(tile, at)
    for model in geometries:
        model["description"]["texture_height"] *= factor
        for bone in model["bones"]:
            mesh = bone.get("poly_mesh", {})
            if mesh.get("normalized_uvs"):
                for uv in mesh["uvs"]:
                    uv[1] /= factor
    encoded = io.BytesIO()
    target.save(encoded, format="PNG")
    return encoded.getvalue()


def partialAlpha(png):
    with Image.open(io.BytesIO(png)) as skin:
        if skin.width * skin.height > 16 * 1024 * 1024:
            return wholeSkin
        alpha = skin.convert("RGBA").getchannel("A")
        mask = alpha.point([0] + [255] * 254 + [0])
        return mask if mask.getbbox() else None


def overlaps(mask, rectangle, units):
    if mask is wholeSkin or min(units) <= 0:
        return True
    x, y, width, height = rectangle
    x0, x1 = sorted((x / units[0], (x + width) / units[0]))
    y0, y1 = sorted((y / units[1], (y + height) / units[1]))
    if x0 < 0 or y0 < 0 or x1 > 1 or y1 > 1:
        return True  # 平铺 UV 可以访问整张图集，因此需按可能半透明处理。
    left = min(mask.width - 1, math.floor(x0 * mask.width))
    top = min(mask.height - 1, math.floor(y0 * mask.height))
    right = max(left + 1, math.ceil(x1 * mask.width))
    bottom = max(top + 1, math.ceil(y1 * mask.height))
    return mask.crop((left, top, right, bottom)).getbbox() is not None


def cubeRegions(cube):
    uv = cube.get("uv", [0, 0])
    width, height, depth = map(abs, cube["size"])
    if isinstance(uv, dict):
        for name, face in uv.items():
            if name not in ("north", "south", "east", "west", "up", "down"):
                continue
            size = (width, height)
            if name in ("east", "west"):
                size = (depth, height)
            elif name in ("up", "down"):
                size = (width, depth)
            yield (*face.get("uv", (0, 0)), *face.get("uv_size", size))
    else:
        u, v = uv
        # 展开盒体的上、下表面位于上排，其余四个面共用下排。
        yield (u + depth, v, 2 * width, depth)
        yield (u, v + depth, 2 * (width + depth), height)


def meshRegion(mesh, units):
    uv = mesh.get("uvs", [])
    if not uv:
        return None
    u, v = zip(*uv)
    return (min(u), min(v), max(u) - min(u), max(v) - min(v)), ((1, 1) if mesh.get("normalized_uvs") else units)


def splitDraws(geometry, mask):
    desc = geometry["description"]
    units = (desc.get("texture_width") or 64, desc.get("texture_height") or 64)
    parts = {name: [] for name in materialPasses}
    used = set()
    for bone in geometry["bones"]:
        transform = {k: v for k, v in bone.items() if k not in geometryFields}
        groups = {name: dict(transform) for name in materialPasses}
        glow = int(bone["name"].startswith("ysmGlow"))
        for cube in bone.get("cubes", []):
            blend = mask is not None and any(overlaps(mask, region, units) for region in cubeRegions(cube))
            name = materialPasses[glow + 2 * blend]
            groups[name].setdefault("cubes", []).append(cube)
            used.add(name)
        mesh = bone.get("poly_mesh")
        if mesh:
            region = meshRegion(mesh, units) if mask is not None else None
            blend = mask is not None and (region is None or overlaps(mask, *region))
            name = materialPasses[glow + 2 * blend]
            groups[name]["poly_mesh"] = mesh
            used.add(name)
        if bone.get("texture_meshes"):
            name = materialPasses[glow + 2 * (mask is not None)]
            groups[name]["texture_meshes"] = bone["texture_meshes"]
            used.add(name)
        for name in materialPasses:
            parts[name].append(groups[name])
    return [(name, parts[name]) for name in materialPasses if name in used]


def bindLayers(geometries, entity, controllers, png):
    mask = partialAlpha(png)
    bindLayer(geometries, entity, controllers, "controller.render.ysm.player", "ysm", mask)
    bindLayer(geometries, entity, controllers, "controller.render.ysm.first_person", "ysm_arm", mask)


def bindLayer(geometries, entity, controllers, controller, alias, mask):
    names = entity["geometry"]
    render = controllers.get(controller)
    if render is None:
        return
    original = next(g for g in geometries if g["description"]["identifier"] == names[alias])
    if mask is None and not any(b["name"].startswith("ysmGlow") for b in original["bones"]):
        return
    parts = splitDraws(original, mask)
    if not parts or [n for n, _ in parts] == ["lit"]:
        return
    active = entity["render_controllers"]
    index = next(i for i, b in enumerate(active) if b == controller or isinstance(b, dict) and controller in b)
    rule = active[index]
    for order, (suffix, bones) in enumerate(parts):
        entry = dict(render)
        if len(parts) > 1:
            identifier = names[alias] + "." + suffix
            geometries.append(
                {
                    **original,
                    "description": {**original["description"], "identifier": identifier},
                    "bones": bones,
                }
            )
            names[alias + "_" + suffix] = identifier
            entry["geometry"] = "Geometry." + alias + "_" + suffix
        if "glow" in suffix:
            entry["ignore_lighting"] = True
        if "blend" in suffix:
            entity.setdefault("materials", {})["ysm_blend"] = blendMaterial
            entry["materials"] = [{"*": "Material.ysm_blend"}]
        name = controller if order == 0 else controller + "." + suffix
        controllers[name] = entry
        if order:
            active.insert(index + order, {name: rule[controller]} if isinstance(rule, dict) else name)
