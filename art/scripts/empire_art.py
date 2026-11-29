#!/usr/bin/env python3
"""
Procedural HD art, models, item definitions, loot tables, and crafting recipes for
Guildmark's Living Empire spine (Slice 1B).

Run from repo root: python3 -B art/scripts/empire_art.py
"""

import json
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ASSETS = os.path.join(ROOT, "src/main/resources/assets/guildmark")
DATA = os.path.join(ROOT, "src/main/resources/data/guildmark")


def write_png(path, width, height, pixels):
    """Writes an RGBA PNG using stdlib zlib only (zero external deps)."""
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


# Guildmark warm oak, dark iron, parchment, crimson wax, and antique gold palette
OAK = (128, 92, 54, 255)
OAK_DARK = (86, 58, 32, 255)
IRON = (58, 60, 66, 255)
GOLD = (218, 174, 72, 255)
PARCH = (224, 206, 168, 255)
WAX = (168, 36, 36, 255)
INK = (44, 30, 18, 255)
LOAM = (76, 52, 34, 255)
LOAM_RICH = (54, 36, 22, 255)
SPROUT = (98, 158, 64, 255)
CLEAR = (0, 0, 0, 0)


def make_charter_desk_top():
    W = 32
    px = [[OAK for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            grain = (hash2(x // 2, y, 11) % 15) - 7
            px[y][x] = shade(OAK, grain)
            # Outer iron-and-oak frame
            if x in (0, 1, W - 2, W - 1) or y in (0, 1, W - 2, W - 1):
                px[y][x] = shade(OAK_DARK, grain // 2)
            if (x < 4 or x >= W - 4) and (y < 4 or y >= W - 4):
                px[y][x] = shade(IRON, (hash2(x, y, 2) % 10) - 5)
            # Gold rivets in corners
            if (x, y) in ((2, 2), (W - 3, 2), (2, W - 3), (W - 3, W - 3)):
                px[y][x] = GOLD
            # Unrolled parchment charter in centre
            if 5 <= x <= 23 and 5 <= y <= 26:
                p_noise = (hash2(x, y, 31) % 11) - 5
                px[y][x] = shade(PARCH, p_noise)
                if x in (5, 23) or y in (5, 26):
                    px[y][x] = shade(PARCH, -28)
                # Ink lines on charter
                if 8 <= x <= 20 and y in (9, 12, 15, 18) and (x + y) % 5 != 0:
                    px[y][x] = INK
            # Wax seal & gold ribbon
            if (x - 19) ** 2 + (y - 22) ** 2 <= 7:
                px[y][x] = WAX
            if (x, y) in ((19, 22), (18, 22), (19, 21)):
                px[y][x] = GOLD
            # Quill resting along the right edge
            if 25 <= x <= 27 and 8 <= y <= 22:
                if x == 26:
                    px[y][x] = (238, 234, 222, 255)
                elif y < 18:
                    px[y][x] = (210, 206, 196, 255)
            if x == 26 and y in (23, 24):
                px[y][x] = INK
    write_png(os.path.join(ASSETS, "textures/block/charter_desk_top.png"), W, W, px)


def make_charter_desk_side(front=False):
    W = 32
    px = [[OAK for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            grain = (hash2(x, y // 2, 19 if front else 23) % 15) - 7
            px[y][x] = shade(OAK, grain)
            # Top moulding & base plinth
            if y < 4 or y >= W - 3:
                px[y][x] = shade(OAK_DARK, grain // 2)
            if y == 4 or y == W - 4:
                px[y][x] = IRON
            # Vertical framing stiles
            if x < 3 or x >= W - 3:
                px[y][x] = shade(OAK_DARK, grain // 2)
            # Recessed drawers / panel
            if 5 <= x <= W - 6 and 7 <= y <= W - 6:
                if x in (5, W - 6) or y in (7, W - 6):
                    px[y][x] = shade(OAK_DARK, -10)
                elif front and y in (15, 16):
                    px[y][x] = OAK_DARK
            # Gold handles & emblem on front
            if front:
                if y in (11, 21) and 13 <= x <= 18:
                    px[y][x] = GOLD
                if y == 10 and x in (14, 17):
                    px[y][x] = IRON
                if y == 20 and x in (14, 17):
                    px[y][x] = IRON
            else:
                # Side brass crest
                if 14 <= x <= 17 and 14 <= y <= 17:
                    px[y][x] = GOLD
    name = "charter_desk_front.png" if front else "charter_desk_side.png"
    write_png(os.path.join(ASSETS, "textures/block", name), W, W, px)


def make_survey_stake():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    # Diagonal wooden stake with iron tip and gold ribbon
    for i in range(4, 28):
        x = i
        y = 31 - i
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                if abs(dx) + abs(dy) > 1:
                    continue
                nx, ny = x + dx, y + dy
                if 0 <= nx < W and 0 <= ny < W:
                    if i < 10:
                        px[ny][nx] = shade(IRON, (dx - dy) * 14)
                    elif i in (21, 22, 23):
                        px[ny][nx] = shade(GOLD, (dx - dy) * 16)
                    else:
                        px[ny][nx] = shade(OAK, (dx - dy) * 14 + ((hash2(nx, ny, 7) % 9) - 4))
    # Fluttering crimson-and-gold pennant near top right
    for y in range(4, 11):
        for x in range(21, 29 - (y - 4) // 2):
            px[y][x] = GOLD if y in (4, 10) else WAX
    write_png(os.path.join(ASSETS, "textures/item/survey_stake.png"), W, W, px)


def make_rich_mulch():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            dx = (x - 15.5) / 11.0
            dy = (y - 18.0) / 8.5
            dist = dx * dx + dy * dy
            noise = (hash2(x, y, 41) % 21) - 10
            if dist <= 1.0 + (noise * 0.015):
                base = LOAM_RICH if (x + y + noise) % 3 == 0 else LOAM
                px[y][x] = shade(base, noise)
                if hash2(x, y, 59) % 19 == 0:
                    px[y][x] = GOLD  # chaff / grain flecks
                elif hash2(x, y, 73) % 23 == 0:
                    px[y][x] = SPROUT
    # Little sprout rising from top of mulch mound
    for y in range(7, 13):
        px[y][15] = SPROUT
        px[y][16] = shade(SPROUT, -18)
    for x, y in ((13, 8), (14, 9), (17, 9), (18, 8), (12, 7), (19, 7)):
        px[y][x] = shade(SPROUT, 22)
    write_png(os.path.join(ASSETS, "textures/item/rich_mulch.png"), W, W, px)


def make_models_and_data():
    # Blockstate for directional Charter Desk
    write_json(os.path.join(ASSETS, "blockstates/charter_desk.json"), {
        "variants": {
            "facing=north": {"model": "guildmark:block/charter_desk"},
            "facing=east": {"model": "guildmark:block/charter_desk", "y": 90},
            "facing=south": {"model": "guildmark:block/charter_desk", "y": 180},
            "facing=west": {"model": "guildmark:block/charter_desk", "y": 270},
        }
    })
    write_json(os.path.join(ASSETS, "models/block/charter_desk.json"), {
        "parent": "minecraft:block/orientable",
        "textures": {
            "top": "guildmark:block/charter_desk_top",
            "front": "guildmark:block/charter_desk_front",
            "side": "guildmark:block/charter_desk_side",
        }
    })
    write_json(os.path.join(ASSETS, "models/item/charter_desk.json"), {
        "parent": "guildmark:block/charter_desk"
    })
    write_json(os.path.join(ASSETS, "items/charter_desk.json"), {
        "model": {"type": "minecraft:model", "model": "guildmark:item/charter_desk"}
    })

    for item in ("survey_stake", "rich_mulch"):
        write_json(os.path.join(ASSETS, f"models/item/{item}.json"), {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"guildmark:item/{item}"}
        })
        write_json(os.path.join(ASSETS, f"items/{item}.json"), {
            "model": {"type": "minecraft:model", "model": f"guildmark:item/{item}"}
        })

    # Loot table so breaking Charter Desk drops itself
    write_json(os.path.join(DATA, "loot_table/blocks/charter_desk.json"), {
        "type": "minecraft:block",
        "pools": [{
            "rolls": 1,
            "condition": {"type": "minecraft:survives_explosion"},
            "entries": [{"type": "minecraft:item", "name": "guildmark:charter_desk"}]
        }],
        "random_sequence": "guildmark:blocks/charter_desk"
    })

    # Crafting recipes
    write_json(os.path.join(DATA, "recipe/charter_desk.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "B": "minecraft:book",
            "G": "minecraft:gold_ingot",
            "I": "minecraft:iron_ingot",
            "#": "#minecraft:planks",
        },
        "pattern": [
            "GBG",
            "###",
            "I#I",
        ],
        "result": {"count": 1, "id": "guildmark:charter_desk"}
    })
    write_json(os.path.join(DATA, "recipe/survey_stake.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "equipment",
        "key": {
            "G": "minecraft:gold_nugget",
            "I": "minecraft:iron_nugget",
            "S": "minecraft:stick",
            "P": "minecraft:paper",
        },
        "pattern": [
            " GP",
            " S ",
            "I  ",
        ],
        "result": {"count": 1, "id": "guildmark:survey_stake"}
    })
    write_json(os.path.join(DATA, "recipe/rich_mulch.json"), {
        "type": "minecraft:crafting_shapeless",
        "category": "misc",
        "ingredients": [
            "minecraft:bone_meal",
            "minecraft:bone_meal",
            "minecraft:wheat",
            "minecraft:dirt",
        ],
        "result": {"count": 4, "id": "guildmark:rich_mulch"}
    })


def main():
    make_charter_desk_top()
    make_charter_desk_side(front=False)
    make_charter_desk_side(front=True)
    make_survey_stake()
    make_rich_mulch()
    make_models_and_data()
    print("Generated Slice 1B Empire textures, models, loot table, and recipes.")


if __name__ == "__main__":
    main()
