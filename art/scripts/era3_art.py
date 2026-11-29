#!/usr/bin/env python3
"""
Procedural HD art, models, item definitions, loot tables, and crafting recipes for
Guildmark Slice 3: Era III Ley-Line Tap Spire, Ley Compass & Imperial Rail Terminus.

Run from repo root: python3 -B art/scripts/era3_art.py
"""

import json
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ASSETS = os.path.join(ROOT, "src/main/resources/assets/guildmark")
DATA = os.path.join(ROOT, "src/main/resources/data/guildmark")


def write_png(path, width, height, pixels):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            r, g, b, a = pixels[y][x]
            raw.extend((r, g, b, a))

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=2)
        f.write("\n")


def shade(rgb, delta):
    return (
        max(0, min(255, rgb[0] + delta)),
        max(0, min(255, rgb[1] + delta)),
        max(0, min(255, rgb[2] + delta)),
        rgb[3] if len(rgb) == 4 else 255,
    )


def hash2(x, y, seed=0):
    n = (x * 374761393 + y * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return (n ^ (n >> 16)) & 0xFF


BASALT = (48, 48, 56, 255)
IRON = (60, 64, 72, 255)
IRON_DARK = (36, 38, 44, 255)
BRASS = (214, 170, 68, 255)
ARCANE = (182, 134, 252, 255)
ARCANE_CORE = (236, 218, 255, 255)
OAK = (118, 82, 48, 255)
CREAM = (232, 222, 194, 255)
SIGNAL_GREEN = (92, 214, 126, 255)
CLEAR = (0, 0, 0, 0)


def make_ley_tap():
    W = 32
    side = [[BASALT for _ in range(W)] for _ in range(W)]
    top = [[BASALT for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 21) % 15) - 7
            side[y][x] = shade(BASALT, n)
            top[y][x] = shade(BASALT, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                side[y][x] = shade(IRON_DARK, n // 2)
                top[y][x] = shade(BRASS, n // 2)
            # Brass containment bands
            if y in (6, 7, 24, 25):
                side[y][x] = shade(BRASS, n)
            # Vertical glowing ley conduit
            if 13 <= x <= 18 and 4 <= y <= 27:
                side[y][x] = ARCANE_CORE if 15 <= x <= 16 else shade(ARCANE, n)
            # Top nexus crystal emitter
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            if d2 <= 52:
                top[y][x] = ARCANE_CORE if d2 <= 16 else shade(ARCANE, n)
    write_png(os.path.join(ASSETS, "textures/block/ley_tap_side.png"), W, W, side)
    write_png(os.path.join(ASSETS, "textures/block/ley_tap_top.png"), W, W, top)


def make_rail_terminus():
    W = 32
    front = [[IRON for _ in range(W)] for _ in range(W)]
    side = [[OAK for _ in range(W)] for _ in range(W)]
    top = [[IRON for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 37) % 15) - 7
            front[y][x] = shade(IRON, n)
            side[y][x] = shade(OAK, n)
            top[y][x] = shade(IRON, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                front[y][x] = shade(IRON_DARK, n // 2)
                side[y][x] = shade(IRON_DARK, n // 2)
                top[y][x] = shade(IRON_DARK, n // 2)
            # Brass station clock on front top
            d2 = (x - 15.5) ** 2 + (y - 10.5) ** 2
            if 22 <= d2 <= 36:
                front[y][x] = shade(BRASS, n)
            elif d2 < 22:
                front[y][x] = CREAM
                if (x == 16 and 6 <= y <= 11) or (y == 11 and 15 <= x <= 19):
                    front[y][x] = IRON_DARK
            # Green departure signal & ticket slot below
            if 7 <= x <= 11 and 20 <= y <= 24:
                front[y][x] = SIGNAL_GREEN if 8 <= x <= 10 and 21 <= y <= 23 else BRASS
            if 14 <= x <= 25 and 20 <= y <= 25:
                front[y][x] = BRASS if y in (20, 25) or x in (14, 25) else shade(OAK, n)
            # Side iron rail bars
            if y in (10, 21):
                side[y][x] = shade(IRON, n)
            # Top crossed iron rails
            if x in (9, 10, 21, 22) or y in (9, 10, 21, 22):
                top[y][x] = shade(BRASS, n // 2)
    write_png(os.path.join(ASSETS, "textures/block/rail_terminus_front.png"), W, W, front)
    write_png(os.path.join(ASSETS, "textures/block/rail_terminus_side.png"), W, W, side)
    write_png(os.path.join(ASSETS, "textures/block/rail_terminus_top.png"), W, W, top)


def make_ley_compass():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            n = (hash2(x, y, 71) % 13) - 6
            if 80 <= d2 <= 135:
                px[y][x] = shade(BRASS, n)
            elif d2 < 80:
                px[y][x] = shade(BASALT, n)
            # Glowing violet needle pointing north-east
            if d2 < 68 and abs((x - 15.5) + (y - 15.5)) < 1.8:
                px[y][x] = ARCANE_CORE if y < 16 else shade(ARCANE, -30)
            if d2 < 6:
                px[y][x] = BRASS
    write_png(os.path.join(ASSETS, "textures/item/ley_compass.png"), W, W, px)


def make_models_and_data():
    write_json(os.path.join(ASSETS, "blockstates/ley_tap.json"), {
        "variants": {"": {"model": "guildmark:block/ley_tap"}}
    })
    write_json(os.path.join(ASSETS, "models/block/ley_tap.json"), {
        "parent": "minecraft:block/cube_column",
        "textures": {
            "end": "guildmark:block/ley_tap_top",
            "side": "guildmark:block/ley_tap_side",
        }
    })

    write_json(os.path.join(ASSETS, "blockstates/rail_terminus.json"), {
        "variants": {
            "facing=north": {"model": "guildmark:block/rail_terminus"},
            "facing=east": {"model": "guildmark:block/rail_terminus", "y": 90},
            "facing=south": {"model": "guildmark:block/rail_terminus", "y": 180},
            "facing=west": {"model": "guildmark:block/rail_terminus", "y": 270},
        }
    })
    write_json(os.path.join(ASSETS, "models/block/rail_terminus.json"), {
        "parent": "minecraft:block/orientable",
        "textures": {
            "top": "guildmark:block/rail_terminus_top",
            "front": "guildmark:block/rail_terminus_front",
            "side": "guildmark:block/rail_terminus_side",
        }
    })

    for block in ("ley_tap", "rail_terminus"):
        write_json(os.path.join(ASSETS, f"models/item/{block}.json"), {"parent": f"guildmark:block/{block}"})
        write_json(os.path.join(ASSETS, f"items/{block}.json"), {
            "model": {"type": "minecraft:model", "model": f"guildmark:item/{block}"}
        })
        write_json(os.path.join(DATA, f"loot_table/blocks/{block}.json"), {
            "type": "minecraft:block",
            "pools": [{
                "rolls": 1,
                "condition": {"type": "minecraft:survives_explosion"},
                "entries": [{"type": "minecraft:item", "name": f"guildmark:{block}"}]
            }],
            "random_sequence": f"guildmark:blocks/{block}"
        })

    write_json(os.path.join(ASSETS, "models/item/ley_compass.json"), {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": "guildmark:item/ley_compass"}
    })
    write_json(os.path.join(ASSETS, "items/ley_compass.json"), {
        "model": {"type": "minecraft:model", "model": "guildmark:item/ley_compass"}
    })

    # Compounding Era II -> Era III recipes using Tempered Steel & Ward Alloy!
    write_json(os.path.join(DATA, "recipe/ley_tap.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "S": "guildmark:tempered_steel",
            "C": "guildmark:spell_core",
            "W": "guildmark:ward_alloy",
            "B": "minecraft:stone_bricks",
        },
        "pattern": [
            "SCS",
            "BWB",
            "BSB",
        ],
        "result": {"count": 1, "id": "guildmark:ley_tap"}
    })
    write_json(os.path.join(DATA, "recipe/rail_terminus.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "S": "guildmark:tempered_steel",
            "R": "minecraft:rail",
            "G": "minecraft:gold_ingot",
            "#": "#minecraft:planks",
        },
        "pattern": [
            "SGS",
            "#R#",
            "SRS",
        ],
        "result": {"count": 1, "id": "guildmark:rail_terminus"}
    })
    write_json(os.path.join(DATA, "recipe/ley_compass.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "equipment",
        "key": {
            "G": "minecraft:gold_ingot",
            "A": "minecraft:amethyst_shard",
            "S": "guildmark:tempered_steel",
        },
        "pattern": [
            " G ",
            "SAS",
            " G ",
        ],
        "result": {"count": 1, "id": "guildmark:ley_compass"}
    })


def main():
    make_ley_tap()
    make_rail_terminus()
    make_ley_compass()
    make_models_and_data()
    print("Generated Slice 3 Ley-Line & Rail Terminus art and recipes.")


if __name__ == "__main__":
    main()
