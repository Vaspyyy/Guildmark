#!/usr/bin/env python3
"""
Procedural HD art, models, item definitions, loot tables, and crafting recipes for
Guildmark Slice 4: Imperial War Table & Marshal's War Horn.

Run from repo root: python3 -B art/scripts/war_art.py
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


OAK_DARK = (74, 48, 28, 255)
IRON = (54, 58, 66, 255)
GOLD = (224, 178, 72, 255)
PARCH = (220, 200, 160, 255)
SEA = (146, 174, 186, 255)
LAND = (164, 180, 128, 255)
CRIMSON = (182, 38, 42, 255)
HORN = (206, 188, 146, 255)
CLEAR = (0, 0, 0, 0)


def make_war_table():
    W = 32
    top = [[OAK_DARK for _ in range(W)] for _ in range(W)]
    side = [[OAK_DARK for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 53) % 13) - 6
            top[y][x] = shade(OAK_DARK, n)
            side[y][x] = shade(OAK_DARK, n)
            # Iron-bound border
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                top[y][x] = shade(IRON, n // 2)
                side[y][x] = shade(IRON, n // 2)
            if (x, y) in ((1, 1), (W - 2, 1), (1, W - 2), (W - 2, W - 2)):
                top[y][x] = GOLD
            # Parchment continental war map on top
            if 4 <= x <= W - 5 and 4 <= y <= W - 5:
                if x < 11 and y > 18:
                    top[y][x] = shade(SEA, n)
                elif (x - 16) ** 2 + (y - 14) ** 2 <= 64:
                    top[y][x] = shade(LAND, n)
                else:
                    top[y][x] = shade(PARCH, n)
            # Strategic pawns (gold allied vs crimson enemy)
            for px, py in ((10, 11), (14, 15)):
                if abs(x - px) <= 1 and abs(y - py) <= 1:
                    top[y][x] = GOLD
            for px, py in ((21, 10), (22, 20)):
                if abs(x - px) <= 1 and abs(y - py) <= 1:
                    top[y][x] = CRIMSON
            # Side crossed-swords gold crest & iron bands
            if y in (6, 25):
                side[y][x] = shade(GOLD, n // 2)
            if 12 <= x <= 19 and 12 <= y <= 19 and (abs(x - y) <= 1 or abs((x - 12) + (y - 12) - 7) <= 1):
                side[y][x] = GOLD
    write_png(os.path.join(ASSETS, "textures/block/war_table_top.png"), W, W, top)
    write_png(os.path.join(ASSETS, "textures/block/war_table_side.png"), W, W, side)


def make_war_horn():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    # Curved ivory & gold-banded marshal's war horn
    for t in range(40):
        u = t / 39.0
        cx = 7 + u * 18.0
        cy = 23 - (u ** 1.4) * 15.0 + (1.0 - u) * 2.0
        rad = 1.6 + (u ** 1.3) * 4.2
        for y in range(W):
            for x in range(W):
                d = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
                if d <= rad:
                    n = (hash2(x, y, 77) % 13) - 6
                    if t in (12, 13, 27, 28, 37, 38, 39):
                        px[y][x] = shade(GOLD, n)
                    elif d >= rad - 1.0:
                        px[y][x] = shade(HORN, -45)
                    else:
                        px[y][x] = shade(HORN, n + (14 if y < cy else -10))
    write_png(os.path.join(ASSETS, "textures/item/war_horn.png"), W, W, px)


def make_models_and_data():
    write_json(os.path.join(ASSETS, "blockstates/war_table.json"), {
        "variants": {"": {"model": "guildmark:block/war_table"}}
    })
    write_json(os.path.join(ASSETS, "models/block/war_table.json"), {
        "parent": "minecraft:block/cube_column",
        "textures": {
            "end": "guildmark:block/war_table_top",
            "side": "guildmark:block/war_table_side",
        }
    })
    write_json(os.path.join(ASSETS, "models/item/war_table.json"), {"parent": "guildmark:block/war_table"})
    write_json(os.path.join(ASSETS, "items/war_table.json"), {
        "model": {"type": "minecraft:model", "model": "guildmark:item/war_table"}
    })
    write_json(os.path.join(DATA, "loot_table/blocks/war_table.json"), {
        "type": "minecraft:block",
        "pools": [{
            "rolls": 1,
            "condition": {"type": "minecraft:survives_explosion"},
            "entries": [{"type": "minecraft:item", "name": "guildmark:war_table"}]
        }],
        "random_sequence": "guildmark:blocks/war_table"
    })

    write_json(os.path.join(ASSETS, "models/item/war_horn.json"), {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": "guildmark:item/war_horn"}
    })
    write_json(os.path.join(ASSETS, "items/war_horn.json"), {
        "model": {"type": "minecraft:model", "model": "guildmark:item/war_horn"}
    })

    write_json(os.path.join(DATA, "recipe/war_table.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "M": "minecraft:map",
            "S": "guildmark:tempered_steel",
            "G": "minecraft:gold_ingot",
            "#": "#minecraft:planks",
        },
        "pattern": [
            "GMG",
            "###",
            "S#S",
        ],
        "result": {"count": 1, "id": "guildmark:war_table"}
    })
    write_json(os.path.join(DATA, "recipe/war_horn.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "equipment",
        "key": {
            "G": "minecraft:gold_ingot",
            "W": "guildmark:ward_alloy",
            "B": "minecraft:bone",
        },
        "pattern": [
            " GB",
            "WBG",
            "B  ",
        ],
        "result": {"count": 1, "id": "guildmark:war_horn"}
    })


def main():
    make_war_table()
    make_war_horn()
    make_models_and_data()
    print("Generated Slice 4 War Table & War Horn art and recipes.")


if __name__ == "__main__":
    main()
