"""沿父骨骼寻找左右手臂，将每一侧的几何平移到宿主的第一人称枢轴。"""

stockHandController = "controller.render.player.first_person"
armController = "controller.render.ysm.first_person"
rightHandVisible = "query.get_equipped_item_name(0, 1) == '' || query.get_equipped_item_name(0, 1) == 'map'"
leftHandVisible = (
    "(query.get_equipped_item_name(0, 1) == 'map' && query.get_equipped_item_name('off_hand') != 'shield')"
    " || (query.get_equipped_item_name('off_hand') == 'map' && !query.item_is_charged)"
    " || (!query.item_is_charged && (variable.item_use_normalized > 0 && variable.item_use_normalized < 1.0))"
)


def bindFirstPerson(source, geometries, player, controllers):
    arms = source["minecraft:geometry"][0]
    bones = {b["name"]: b for b in arms["bones"]}
    sides = {}
    for name in bones:
        ancestor = name
        visited = set()
        while ancestor in bones:
            if ancestor in visited:
                raise ValueError("Cyclic arm bone hierarchy")
            visited.add(ancestor)
            if ancestor.lower() in ("rightarm", "leftarm"):
                sides[name] = ancestor
                break
            ancestor = bones[ancestor].get("parent")
    if not sides:
        return
    offsets = {}
    for root in set(sides.values()):
        x, y, z = bones[root].setdefault("pivot", [0, 0, 0])
        offsets[root] = [(5 if root.lower() == "leftarm" else -5) - x, 22 - y, -z]
    visibility = [{"*": False}]
    for name, bone in bones.items():
        if name not in sides:
            continue
        root = sides[name]
        host = "leftArm" if root.lower() == "leftarm" else "rightArm"
        for obj in [bone, *bone.get("cubes", [])]:
            for field in ("pivot", "origin"):
                if field in obj:
                    obj[field] = [v + delta for v, delta in zip(obj[field], offsets[root])]
        mesh = bone.get("poly_mesh")
        if mesh is not None:
            mesh["positions"] = [
                [vertex[axis] + offsets[root][axis] for axis in range(3)] for vertex in mesh["positions"]
            ]
        if name == root:
            bone["name"] = host
            bone.pop("parent", None)
        elif bone.get("parent") == root:
            bone["parent"] = host
        visibility.append({bone["name"]: leftHandVisible if root.lower() == "leftarm" else rightHandVisible})
    arms["description"]["identifier"] = "geometry.ysm.first_person"
    geometries.append(arms)
    player["geometry"]["ysm_arm"] = "geometry.ysm.first_person"
    for entry in player["render_controllers"]:
        if isinstance(entry, dict) and stockHandController in entry:
            first = entry[stockHandController]
            player["scripts"]["pre_animation"].append("variable.ysm_show_arms = 0.0;")
            entry[stockHandController] = first + " && !variable.ysm_show_arms"
            player["render_controllers"].append({armController: first + " && variable.ysm_show_arms"})
            controllers[armController] = {
                "geometry": "Geometry.ysm_arm",
                "materials": [{"*": "Material.default"}],
                "textures": ["Texture.ysm"],
                "part_visibility": visibility,
            }
            return
