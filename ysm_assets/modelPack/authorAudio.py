"""收集作者声音，为引用录音的实体登记别名，并转换基岩版支持的音频。"""

import hashlib
import io
import json
import wave


def opusWave(payload):
    try:
        import soundfile
    except ImportError as error:
        raise RuntimeError("Install the Opus reader using python -m pip install soundfile==0.13.1") from error
    result = io.BytesIO()
    try:
        with soundfile.SoundFile(io.BytesIO(payload)) as source, wave.open(result, "wb") as output:
            if len(source) * source.channels * 2 + 44 > 32 * 1024 * 1024:
                raise ValueError("Opus source exceeds the 32 MiB model audio limit")
            output.setparams((source.channels, 2, source.samplerate, 0, "NONE", "not compressed"))
            while frames := source.buffer_read(8192, dtype="int16"):
                output.writeframesraw(frames)
    except soundfile.SoundFileError as error:
        raise ValueError(f"invalid Opus recording ({error})") from error
    return result.getvalue()


def indexRecordings(folder, source):
    soundDir = (folder / (source.get("sound_path") or source["player"].get("sound_path") or "sounds")).resolve()
    if not soundDir.is_relative_to(folder) or not soundDir.is_dir():
        return None
    candidates = {}
    for asset in sorted(soundDir.rglob("*")):
        if asset.is_file() and asset.resolve().is_relative_to(folder):
            stem = asset.relative_to(soundDir).with_suffix("").as_posix()
            candidates[stem] = None if stem in candidates else asset
    return candidates


def packRecording(asset, definitions, packed):
    """使用原始录音摘要生成稳定资源名，同一声音即使转码也可在各实体间共用。"""
    data = asset.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    if data.startswith(b"OggS") and b"OpusHead" in data[:48]:
        data = opusWave(data)
    if data.startswith(b"OggS") and b"vorbis" in data[:48]:
        extension = ".ogg"
    elif data.startswith(b"RIFF") and data[8:12] == b"WAVE":
        extension = ".wav"
    else:
        raise ValueError("unsupported Bedrock audio encoding")
    sound = "ysm.audio." + digest
    path = "sounds/ysm/" + digest
    definitions[sound] = {"category": "player", "sounds": [{"name": path, "volume": 1}]}
    packed[path + extension] = data
    return "ysm_audio_" + digest, sound


def bindAudio(folder, source, player, clips, packed):
    candidates = indexRecordings(folder, source)
    if candidates is None:
        return []
    definitions, resolved, issues = {}, {}, set()
    actors = [(None, player)]
    for name, data in packed.items():
        if name.startswith("entity/"):
            obj = json.loads(data)
            actors.append((name, obj["minecraft:client_entity"]["description"]))
    for clipId, clip in clips.items():
        effects = clip.get("sound_effects", {})
        for moment, event in list(effects.items()):
            items = event if isinstance(event, list) else [event]
            retained = []
            for item in items:
                cue = item.get("effect") if isinstance(item, dict) else item
                if not isinstance(cue, str) or candidates.get(cue) is None:
                    retained.append(item)
                    continue
                if cue not in resolved:
                    try:
                        resolved[cue] = packRecording(candidates[cue], definitions, packed)
                    except ValueError as error:
                        issues.add(f"sound {cue}: {error}")
                        resolved[cue] = None
                if resolved[cue] is None:
                    continue
                alias, sound = resolved[cue]
                if isinstance(item, str):
                    item = {"effect": alias}
                else:
                    item["effect"] = alias
                retained.append(item)
                for _, actor in actors:
                    if clipId in actor.get("animations", {}).values():
                        actor.setdefault("sound_effects", {})[alias] = sound
            if not retained:
                del effects[moment]
            else:
                effects[moment] = retained if isinstance(event, list) else retained[0]
        if "sound_effects" in clip and not effects:
            del clip["sound_effects"]
    if definitions:
        for name, actor in actors:
            if name is not None and "sound_effects" in actor:
                obj = json.loads(packed[name])
                obj["minecraft:client_entity"]["description"] = actor
                packed[name] = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode()
        document = {"format_version": "1.14.0", "sound_definitions": definitions}
        packed["sounds/sound_definitions.json"] = json.dumps(document, separators=(",", ":")).encode()
    return sorted(issues)
