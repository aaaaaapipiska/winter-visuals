"""Verify imported client assets inside the distributable mod JAR (Python 3)."""
import json
from pathlib import Path
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
jar, = [p for p in (root / "build/libs").glob("*.jar") if not p.name.endswith("-sources.jar")]
archive = ZipFile(jar)
prefix = "assets/snowless/"


def data(path):
    raw = archive.read(prefix + path)
    assert raw and raw == (root / "src/main/resources" / prefix / path).read_bytes(), path
    return raw


def check_item(name):
    model = json.loads(data(f"items/{name}.json"))["model"]
    assert model["model"] == f"snowless:item/{name}"
    info = json.loads(data(f"models/item/{name}.json"))
    texture = info["textures"]["layer0"].split(":")[1]
    assert data("textures/" + texture + ".png").startswith(b"\x89PNG")
    while info["parent"].startswith("snowless:"):
        info = json.loads(data("models/" + info["parent"].split(":")[1] + ".json"))
    assert info["parent"] in ("minecraft:item/generated", "minecraft:item/handheld", "builtin/generated")


for pack in ("grey", "piglet", "pasikk"):
    for material in ("diamond", "netherite"):
        name = f"{pack}_{material}"
        layers = json.loads(data(f"equipment/{name}.json"))["layers"]
        for layer in ("humanoid", "humanoid_leggings"):
            assert layers[layer] == [{"texture": f"snowless:{name}"}]
            png = data(f"textures/entity/equipment/{layer}/{name}.png")
            assert int.from_bytes(png[16:20], "big") == 64 and int.from_bytes(png[20:24], "big") == 32
        for part in "helmet chestplate leggings boots axe shovel pickaxe hoe sword".split():
            check_item(f"{name}_{part}")
    for item in ("golden_apple", "totem_of_undying"):
        check_item(f"{pack}_{item}")
    if pack != "piglet":
        check_item(f"{pack}_ender_pearl")
        for material in ("stone", "wooden", "iron", "golden"):
            check_item(f"{pack}_{material}_sword")

sounds = json.loads(data("sounds.json"))
mix = sounds["hit.relax"]["sounds"]
assert len(mix) == 5
with ZipFile(root / "models_in/relaxingcritsound-1-21-11.zip") as original:
    for i, sample in enumerate(mix, 1):
        assert sounds[f"hit.relax{i}"]["sounds"] == [sample["name"]]
        path = "sounds/" + sample["name"].split(":")[1] + ".ogg"
        audio = data(path)
        assert audio.startswith(b"OggS") and b"vorbis" in audio
        assert audio == original.read("assets/minecraft/" + path)

hud = "textures/gui/sprites/hud/"
sprites = list((root / "src/main/resources" / prefix / hud).rglob("*.png"))
assert len(sprites) >= 13
for sprite in sprites:
    data(sprite.relative_to(root / "src/main/resources" / prefix).as_posix())
print(f"{jar.name}: 3 packs, 70 items, 12 armor layers, 5 Vorbis clips and {len(sprites)} HUD sprites OK")
