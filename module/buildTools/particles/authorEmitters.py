"""从原版特效生成作者动作可以驱动的一次性粒子发射器。"""

import json


def particleEmitters(stock):
    sources = {
        "soul_fire_flame": "vanilla_1.16/particles/blue_flame.json",
        "flame": "vanilla/particles/basic_flame.json",
        "note": "vanilla/particles/note.json",
        "lava": "vanilla/particles/lava_particle.json",
    }
    for name, source in sources.items():
        effect = json.loads(stock.read("assets/resource_packs/" + source))
        body = effect["particle_effect"]
        body["description"]["identifier"] = "ysm:author_" + name
        components = body["components"]
        for key in list(components):
            if key.startswith(
                ("minecraft:emitter_shape_", "minecraft:emitter_rate_", "minecraft:emitter_lifetime_")
            ):
                del components[key]
        components["minecraft:emitter_lifetime_once"] = {"active_time": 0.05}
        components["minecraft:emitter_rate_instant"] = {"num_particles": "math.max(1,v.ysm_count)"}
        # 偏移和速度的每个轴独立进行正态抽样。Molang 三角函数使用角度。
        gaussian = "math.sqrt(-2*math.ln(math.max(0.0000001,math.random(0,1))))*math.cos(math.random(0,360))"
        components["minecraft:emitter_shape_point"] = {
            "offset": [
                f"v.ysm_count > 0 ? v.ysm_p{axis}+v.ysm_s{axis}*{gaussian} : v.ysm_p{axis}" for axis in "xyz"
            ]
        }
        components["minecraft:particle_initial_speed"] = [
            f"v.ysm_count > 0 ? v.ysm_spread_speed*{gaussian} : v.ysm_v{axis}" for axis in "xyz"
        ]
        if name == "note":
            # 音符颜色取决于第一个速度分量，粒子自身的随机数在整个生命周期内固定。
            hue = (
                "(v.ysm_count > 0 ? v.ysm_spread_speed/20*"
                "math.sqrt(-2*math.ln(math.max(0.0000001,v.particle_random_1)))*"
                "math.cos(360*v.particle_random_2) : v.ysm_vx/20)"
            )
            components["minecraft:particle_appearance_tinting"]["color"] = [
                f"math.clamp(math.sin(360*{hue}+{phase})*0.65+0.35,0,1)" for phase in (0, 120, 240)
            ]
            components["minecraft:particle_initial_speed"] = [0, 4, 0]
        components["minecraft:particle_lifetime_expression"] = {"max_lifetime": "v.ysm_seconds"}
        components.setdefault("minecraft:particle_motion_dynamic", {})
        yield "particles/ysm_author_" + name + ".json", json.dumps(effect, separators=(",", ":")).encode()
