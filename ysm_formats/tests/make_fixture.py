"""使用固定版本的上游 protobuf 生成正常、损坏及不受支持的 CC0 测试模型。"""
import argparse
import base64
import struct
import subprocess
import sys
import tempfile
import zlib
from pathlib import Path

import blake3
import zstandard


def png():
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    header = struct.pack(">IIBBBBB", 2, 2, 8, 6, 0, 0, 0)
    row = b"\x00\xff\x00\x00\xff\x00\xff\x00\xff"
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(row * 2)) + chunk(b"IEND", b"")


def oggSilence():
    """构造一段 20 毫秒 Opus 静音，覆盖拆分在多个内容块中的单条 Ogg 流。"""
    def page(index, flags, granule, packet):
        record = bytearray(b"OggS" + bytes([0, flags]) + struct.pack("<QII", granule, 13, index)
                           + bytes(4) + bytes([1, len(packet)]) + packet)
        crc = 0
        for value in record:
            crc ^= value << 24
            for _ in range(8):
                crc = ((crc << 1) ^ (0x04c11db7 if crc & 0x80000000 else 0)) & 0xffffffff
        struct.pack_into("<I", record, 22, crc)
        return bytes(record)
    head = b"OpusHead" + struct.pack("<BBHIhB", 1, 1, 0, 48000, 0, 0)
    comments = b"OpusTags" + struct.pack("<II", 0, 0)
    return page(0, 2, 0, head), page(1, 0, 0, comments) + page(2, 4, 960, b"\xf8\xff\xfe")


def player(proto, generated):
    files = [str(p.relative_to(proto).as_posix()) for p in sorted(proto.rglob("*.proto"))]
    subprocess.run([sys.executable, "-m", "grpc_tools.protoc", "-I.", "--python_out=" + str(generated), *files], cwd=proto, check=True)
    sys.path.insert(0, str(generated))
    from manifest import manifest_pb2
    from asset.model import ModelData_pb2
    from asset.model.data import geo_model_pb2
    identity = "local-test/quad"
    manifest = manifest_pb2.Manifest()
    manifest.common_assets.SetInParent()
    manifest.info.settings.SetInParent()
    manifest.info.properties.model_id = identity
    manifest.info.properties.free = True
    manifest.info.properties.origin_ver = "0.1.1-unstable"
    manifest.info.metadata.name = "MXC Test Quad"
    manifest.info.metadata.license.type = "CC0"
    manifest.info.metadata.authors.add(name="Fixture", role="Model")
    target = manifest.render_targets.add(kind=1, target_id="player", blob_id=1)
    target.settings.SetInParent()
    target.stats.SetInParent()
    image = target.textures["uv"].uv
    image.blob_id, image.format, image.width, image.height, image.frame_count = 2, "PNG", 2, 2, 1
    geometry = geo_model_pb2.GeoModel()
    geometry.properties.texture_width = geometry.properties.texture_height = 2
    geometry.bones.add(name="Body", pivot=[0.] * 3, rotate=[0.] * 3, cubeCount=1)
    cubes = geo_model_pb2.Cubes()
    cubes.cubes_legacy.add(faceCount=1, pos=[-0.25, 0, 0, 0.25, 0, 0, 0.25, 1.5, 0, -0.25, 1.5, 0],
                           uv=[0, 0, 1, 0, 1, 1, 0, 1], normal=[0, 0, 1], pos_indices=range(4), uv_indices=range(4))
    geometry.cubes = cubes.SerializeToString()
    model = ModelData_pb2.ModelData()
    model.geo_models["main"] = geometry.SerializeToString()
    geometry.bones[0].name = "RightArm"
    geometry.bones[0].pivot[:] = [7, 12, 3]
    model.geo_models["arm"] = geometry.SerializeToString()
    # Encoded on Android ART by the upstream PortableProgramCodecs.v1() API.
    # Its AST is SIN_DEGREES(MUL(F32(90), EXTERNAL(READ, "query:anim_time"))).
    clip = model.animation_files["main"].animations.add(name="idle", length=20, loop=1)
    bone = clip.bone_animations.add(bone_name="Body")
    frame = bone.rotation.add()
    program = frame.pre.add().program
    program.format = 1
    program.payload = base64.b64decode("ARINAQkLAQAAtEIFAw9xdWVyeTphbmltX3RpbWUA")
    frame.pre.add(num=0)
    frame.pre.add(num=0)
    validModel = model.SerializeToString()
    # Unset 节点的编码合法，但在动画标量位置没有可生成的 Molang 表达式。
    program.payload = bytes([1, 4])
    unsupported = model.SerializeToString()
    baseManifest = manifest.SerializeToString()
    model.ParseFromString(validModel)
    literal = bytes([1, 1]) + struct.pack("<f", 1.0)
    program = model.animation_files["main"].animations[0].bone_animations[0].rotation[0].pre[0].program
    for key in ["arm", "fp_arm", "extra"]:
        model.animation_files[key].CopyFrom(model.animation_files["main"])
        model.animation_files[key].animations[0].name = key + "_animation"
    # The official two-operand conditional uses an Unset false branch.
    weight = model.animation_files["fp_arm"].animations[0].blend_weight.program
    weight.format = 1
    weight.payload = bytes([1, 11, 2, 1]) + literal[1:] + bytes([4])
    clip = model.animation_files["main"].animations[0]
    clip.blend_weight.num = 0.75
    event = clip.instruction_keyframes.add(start_tick=10)
    event.programs.add(format=1, payload=literal)
    event.programs.add().CopyFrom(program)
    for name in ["audio/cue", "minecraft:block.click"]:
        clip.sound_keyframes.add(start_tick=10, data=name)
    ctrl = model.animation_controllers["main"].controllers.add(name="controller.animation.quad", default_state="idle")
    state = ctrl.states.add(name="idle", blend_via_shortest_path=True)
    state.animations.add(name="idle").condition.CopyFrom(program)
    state.transitions.add(dst="idle").condition.CopyFrom(program)
    state.on_entry.add(format=1, payload=literal)
    state.on_entry.add().CopyFrom(program)
    state.sound_effects.append("audio/cue")
    state.blend_transition.linear_length = 0.25
    manifest.info.metadata.authors[0].avatar.CopyFrom(image)
    manifest.info.settings.gui_background.CopyFrom(image)
    manifest.info.settings.gui_foreground.CopyFrom(image)
    manifest.info.settings.default_texture = "uv"
    target.textures["uv"].normal.CopyFrom(image)
    target.textures["uv"].specular.CopyFrom(image)
    target.settings.height_scale, target.settings.width_scale = 0.7, 0.8
    target.settings.force_culling = True
    form = manifest.info.settings.extra_animation_buttons.add(id="config").config_forms.add(type="radio", title="Select")
    form.read_program.CopyFrom(program)
    form.labels.add(name="first").action_program.CopyFrom(program)
    for kind, entity in [(3, "arrow"), (4, "boat")]:
        other = manifest.render_targets.add(kind=kind, target_id=entity, blob_id=1, match=["minecraft:" + entity])
        other.textures["default"].uv.CopyFrom(image)
    manifest.info.language_files.add(locale="zh_cn").entries["fixture"] = "语音"
    head, remainder = oggSilence()
    manifest.common_assets.sounds.add(name="audio/cue", encoding="OGG_OPUS", channels=1, sample_rate=48000,
                                      samples=960, first_page=head, chunk_ids=[3])
    manifest.common_assets.strings_blob_id = 4
    from asset.strings import StringData_pb2
    strings = StringData_pb2.StringData()
    strings.user_functions.add(name="custom").body.CopyFrom(program)
    thumbnails = [(role, "PNG", png(), (2 << 16) | 2) for role in ["thumb-button", "thumb-icon"]]
    presentation = container(identity, manifest.SerializeToString(), model.SerializeToString(), png(),
                             [("blob-3", "", remainder, 0), ("blob-4", "", strings.SerializeToString(), 0), *thumbnails])
    return identity, baseManifest, validModel, unsupported, presentation


def short(value):
    data = value.encode("ascii")
    return bytes([len(data)]) + data


def container(identity, manifest, model, texture, additional=()):
    properties = b"".join(struct.pack("<H", i) + short(v) for i, v in enumerate(("0.1.1-unstable", "Local Test", identity, "(unsigned)")))
    chunks = [("verification", "BLAKE3", 34, 0, 0, bytes(32)),
              ("manifest", "", len(manifest), 0, 0, blake3.blake3(manifest).digest())]
    compressed = zstandard.ZstdCompressor().compress(model)
    chunks.extend([("blob-1", "zstd", len(compressed), len(model), 3, blake3.blake3(model).digest()),
                   ("blob-2", "PNG", len(texture), (2 << 16) | 2, 2, blake3.blake3(texture).digest())])
    additionalData = []
    for name, encoding, logical, decoded in additional:
        stored = zstandard.ZstdCompressor().compress(logical) if encoding == "zstd" else logical
        chunks.append((name, encoding, len(stored), decoded, 0, blake3.blake3(logical).digest()))
        additionalData.append(stored)
    table = b"".join(short(name) + short(enc) + struct.pack("<iiiB", size, decoded, 0, shift) + digest
                     for name, enc, size, decoded, shift, digest in chunks)
    header = struct.pack("<HBHH13s32shhii", 64, 0, 1, 1, b"unstable", b"mixel/character", 4, len(chunks), len(properties), len(table))
    prefix = b"\xef\xbb\xbfYSGP2\n\nMXC Test Quad\x00" + header + properties + table
    payload = bytearray(prefix)
    for item, data in zip(chunks, [blake3.blake3(prefix).digest() + b"\0\0", manifest, compressed, texture,
                                   *additionalData]):
        payload.extend(b"\0" * (-len(payload) % (1 << item[4])))
        payload.extend(data)
    return payload


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("proto", type=Path, help="Upstream docs/standards/model-schema/proto")
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    with tempfile.TemporaryDirectory() as temp:
        identity, manifest, model, unsupported, presentation = player(args.proto.resolve(), Path(temp))
    args.output.mkdir(parents=True, exist_ok=True)
    valid = container(identity, manifest, model, png())
    damaged = bytearray(valid)
    damaged[-1] ^= 1
    (args.output / "quad.mxc").write_bytes(valid)
    (args.output / "quad-corrupt.mxc").write_bytes(damaged)
    (args.output / "quad-incomplete.mxc").write_bytes(valid[:-1])
    (args.output / "quad-unsupported.mxc").write_bytes(container(identity, manifest, unsupported, png()))
    (args.output / "quad-presentation.mxc").write_bytes(presentation)
    # Upstream exports an empty compressed protobuf blob for Default Boy's empty string data.
    (args.output / "quad-empty-zstd.mxc").write_bytes(
        container(identity, manifest, model, png(), [("blob-3", "zstd", b"", 0)]))
    (args.output / "quad-wrong-zstd-size.mxc").write_bytes(
        container(identity, manifest, model, png(), [("blob-3", "zstd", b"x", 0)]))


if __name__ == "__main__":
    main()

