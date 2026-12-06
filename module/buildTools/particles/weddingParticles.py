"""生成婚纱模型的盾反特效。樱花贴图默认采用随包的原创像素图。"""

import hashlib
import json
import zipfile
from io import BytesIO
from pathlib import Path

from PIL import Image, PngImagePlugin

from .cherryArtwork import originalPetalAtlas


def localJavaCherryAtlas(javaClient):
    javaClient = Path(javaClient)
    if (
        hashlib.sha256(javaClient.read_bytes()).hexdigest()
        != "56b71336d2b4fdffd197f56595b0da93e32a946f78f382a299b8f4b92758bb0f"
    ):
        raise ValueError("Expected original Java 1.20.1 client JAR")
    with zipfile.ZipFile(javaClient) as java:
        frames = json.loads(java.read("assets/minecraft/particles/cherry_leaves.json"))["textures"]
        if frames != [f"minecraft:cherry_{i}" for i in range(12)]:
            raise ValueError("Unexpected cherry leaf sprite list")
        atlas = Image.new("RGBA", (36, 3))
        for index, frame in enumerate(frames):
            path = "assets/minecraft/textures/particle/" + frame.split(":")[1] + ".png"
            with java.open(path) as stream, Image.open(stream) as tile:
                atlas.paste(tile.convert("RGBA"), (index * 3, 0))
    return atlas


def shieldParticleAssets(stock, javaClient=None):
    lava = json.loads(stock.read("assets/resource_packs/vanilla/particles/lava_particle.json"))
    effect = lava["particle_effect"]
    effect["description"]["identifier"] = "ysm:wedding_deflect_lava"
    parts = effect["components"]
    parts["minecraft:emitter_rate_instant"]["num_particles"] = 10
    parts["minecraft:particle_lifetime_expression"]["max_lifetime"] = 5
    parts["minecraft:emitter_shape_point"] = {}
    axes = [f"(2*v.particle_random_{i}-1)" for i in (1, 2, 3)]
    norm = "math.max(0.0000001,math.sqrt(" + "+".join(f"{axis}*{axis}" for axis in axes) + "))"
    # 水平两轴共享三角分布的速度幅值。把固定随机数拆成两段，得到两次均匀采样。
    first = "math.floor(v.particle_random_4*4096)/4096"
    second = "math.mod(math.floor(v.particle_random_4*16777216),4096)/4096"
    scale = f"*0.96*(1+{first}+{second})/{norm}"
    parts["minecraft:particle_initial_speed"] = [axes[0] + scale, "math.random(1,9)", axes[2] + scale]
    parts["minecraft:particle_motion_dynamic"] = {
        "linear_acceleration": [0, -12, 0],
        "linear_drag_coefficient": 0.02001,
    }
    parts["minecraft:particle_motion_collision"] = {
        "enabled": True,
        "collision_radius": 0.1,
        "coefficient_of_restitution": 0,
    }
    # 对齐原版熔岩粒子的初始半宽和二次衰减曲线。基岩版年龄以秒计，要先除以寿命。
    size = "(0.1+0.1*v.particle_random_1)*(0.2+2*v.particle_random_2)*(1-math.pow(v.particle_age/v.particle_lifetime,2))"
    parts["minecraft:particle_appearance_billboard"]["size"] = [size, size]
    parts.pop("minecraft:particle_appearance_lighting", None)  # 原版熔岩粒子始终使用最大亮度。
    parts["minecraft:particle_lifetime_events"] = {
        "timeline": {str(tick / 20): f"lava_tick_{tick}" for tick in range(1, 100)}
    }
    smoke = effect["events"]["smoke"]
    effect["events"] = {
        f"lava_tick_{tick}": {
            "randomize": [{"weight": 100 - tick, **smoke}, {"weight": tick, "expression": "0;"}]
        }
        for tick in range(1, 100)
    }
    yield "particles/wedding_deflect_lava.json", json.dumps(lava, separators=(",", ":")).encode()
    yield from cherryParticleAssets(javaClient)


def cherryParticleAssets(javaClient=None):
    root = Path(__file__).resolve().parents[2] / "resources" / "particles"
    metadata = None
    if javaClient is None:
        atlas = originalPetalAtlas()
        metadata = PngImagePlugin.PngInfo()
        metadata.add_text("Title", "Wedding shield cherry petals")
        metadata.add_text("License", "CC0-1.0 https://creativecommons.org/publicdomain/zero/1.0/")
    else:
        atlas = localJavaCherryAtlas(javaClient)
    buffer = BytesIO()
    atlas.save(buffer, "PNG", pnginfo=metadata)
    yield "textures/particle/ysm_wedding_cherry.png", buffer.getvalue()

    cherry = json.loads((root / "wedding_deflect_cherry.json").read_bytes())
    billboard = cherry["particle_effect"]["components"]["minecraft:particle_appearance_billboard"]
    # 作者 UV 以单格为单位，发布时乘以图格像素宽度。
    uv = billboard["uv"]
    cell = atlas.height
    uv.update(
        texture_width=atlas.width, texture_height=cell, uv_size=[cell, cell], uv=[f"{cell} * {uv['uv'][0]}", 0]
    )
    yield "particles/wedding_deflect_cherry.json", json.dumps(cherry, separators=(",", ":")).encode()
