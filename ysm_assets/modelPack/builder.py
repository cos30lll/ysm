"""YSM 离线编译入口，按版本读取模板并将各类资源交给确定性归档器。"""

import json

from . import bedrock119
from .animation.channels import normalizeAnimationChannels
from .authorAudio import bindAudio
from .entities.bindings import buildEntityFiles
from .hostTemplates import loadHostTemplates
from .packArchive import addManifest, writeArchive
from .rendering.player import buildPlayer
from .source import loadModel


def buildPack(folder, apk, output, texture=None, *, target="1.19.70", nativeBoat=False):
    if target != "1.19.70":
        raise ValueError(f"Unsupported Bedrock target {target}")
    model = loadModel(folder, texture)
    templates = loadHostTemplates(apk, nativeBoat)
    scene = buildPlayer(model, templates.player)
    entityFiles = buildEntityFiles(model, templates, scene)
    metadata = model.manifest["metadata"]
    name = metadata["name"]
    if not isinstance(name, str):
        raise ValueError("Expected a model name in metadata.name")
    documents = {
        "entity/player.entity.json": templates.player,
        "models/entity/ysm_player.geo.json": model.geometry,
        "render_controllers/ysm_player.render_controllers.json": {
            "format_version": "1.8.0",
            "render_controllers": scene.controllers,
        },
    }
    scene.skipped.extend(
        bindAudio(model.folder, model.manifest["files"], scene.description, scene.clips, entityFiles)
    )
    bedrock119.playerBindings(scene.description, templates.persona)
    documents["render_controllers/persona.render_controllers.json"] = templates.persona
    scene.skipped.extend(sorted(scene.limitations))
    scene.skipped.extend(bedrock119.unsupportedEntities(model.manifest, nativeBoat))
    if scene.clips:
        normalizeAnimationChannels(scene.clips)
        documents["animations/ysm_player.animation.json"] = {
            "format_version": "1.8.0",
            "animations": scene.clips,
        }
    packed = {
        path: json.dumps(document, ensure_ascii=False, separators=(",", ":")).encode()
        for path, document in documents.items()
    }
    packed.update(entityFiles)
    packed["textures/entity/ysm/player.png"] = scene.pixels
    packed["YSM-model-metadata.json"] = json.dumps(metadata, ensure_ascii=False, indent=2).encode()
    identity = addManifest(packed, name, model.skin.stem)
    path = writeArchive(output, packed)
    return {
        "path": str(path),
        "name": name,
        "uuid": str(identity),
        "texture": model.skin.stem,
        "bones": len(scene.geometries[0]["bones"]),
        "clips": list(scene.clips),
        "skipped": scene.skipped,
    }
