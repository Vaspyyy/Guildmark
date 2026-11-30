#!/usr/bin/env python3
"""
Procedural HD art, models, item definitions, loot tables, and compounding Era IV -> Era V
crafting recipes for Guildmark Slice 6: Era V Transcendent Magitech, Rift-Freight Gates,
Harmonized Aether Reactors, Distant Horizons World-Wonders & Sovereign Crown.

Run from repo root: python3 -B art/scripts/era5_art.py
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


OBSIDIAN = (26, 22, 38, 255)
SLATE = (48, 52, 68, 255)
GOLD = (242, 198, 72, 255)
GOLD_BRIGHT = (255, 240, 152, 255)
AETHER = (106, 236, 255, 255)
AETHER_CORE = (224, 252, 255, 255)
RIFT = (176, 72, 248, 255)
RIFT_CORE = (246, 206, 255, 255)
MARBLE = (232, 230, 222, 255)
CLEAR = (0, 0, 0, 0)


def make_aether_reactor():
    W = 32
    top = [[SLATE for _ in range(W)] for _ in range(W)]
    side = [[SLATE for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 13) % 13) - 6
            top[y][x] = shade(SLATE, n)
            side[y][x] = shade(SLATE, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                top[y][x] = shade(GOLD, n // 2)
                side[y][x] = shade(GOLD, n // 2)
            # Harmonized dual-ring top core (Gold Prayer ring + Cyan Aether core)
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            if 58 <= d2 <= 86:
                top[y][x] = shade(GOLD_BRIGHT, n)
            elif 20 <= d2 < 58:
                top[y][x] = shade(AETHER, n)
            elif d2 < 20:
                top[y][x] = AETHER_CORE
            # Side plasma containment window with gold ribs
            if 9 <= x <= 22 and 6 <= y <= 25:
                if y in (11, 12, 19, 20):
                    side[y][x] = shade(GOLD, n)
                elif 12 <= x <= 19:
                    side[y][x] = AETHER_CORE if 14 <= x <= 17 else shade(AETHER, n)
                else:
                    side[y][x] = OBSIDIAN
    write_png(os.path.join(ASSETS, "textures/block/aether_reactor_top.png"), W, W, top)
    write_png(os.path.join(ASSETS, "textures/block/aether_reactor_side.png"), W, W, side)


def make_rift_gate():
    W = 32
    px = [[OBSIDIAN for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 31) % 15) - 7
            px[y][x] = shade(OBSIDIAN, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                px[y][x] = shade(GOLD, n // 2) if (x + y) % 4 < 2 else shade(SLATE, n)
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            if 78 <= d2 <= 112:
                px[y][x] = shade(GOLD, n)
            elif 34 <= d2 < 78:
                px[y][x] = shade(RIFT, n)
            elif 12 <= d2 < 34:
                px[y][x] = shade(AETHER, n)
            elif d2 < 12:
                px[y][x] = RIFT_CORE
    write_png(os.path.join(ASSETS, "textures/block/rift_gate.png"), W, W, px)


def make_wonder_plinth():
    W = 32
    top = [[MARBLE for _ in range(W)] for _ in range(W)]
    side = [[MARBLE for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 53) % 11) - 5
            top[y][x] = shade(MARBLE, n)
            side[y][x] = shade(MARBLE, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                top[y][x] = shade(GOLD, n)
                side[y][x] = shade(GOLD, n)
            # Top sovereign star inlay
            dx = abs(x - 15.5)
            dy = abs(y - 15.5)
            if dx + dy <= 10.5 and (dx <= 2.2 or dy <= 2.2 or abs(dx - dy) <= 1.6):
                top[y][x] = GOLD_BRIGHT if dx + dy < 4.5 else shade(AETHER, n)
            # Side monumental frieze + central rift gem
            if y in (6, 7, 24, 25):
                side[y][x] = shade(GOLD, n)
            if 11 <= x <= 20 and 11 <= y <= 20:
                if abs(x - 15.5) + abs(y - 15.5) <= 5.5:
                    side[y][x] = RIFT_CORE if abs(x - 15.5) + abs(y - 15.5) <= 2.2 else shade(RIFT, n)
                else:
                    side[y][x] = shade(OBSIDIAN, n)
    write_png(os.path.join(ASSETS, "textures/block/wonder_plinth_top.png"), W, W, top)
    write_png(os.path.join(ASSETS, "textures/block/wonder_plinth_side.png"), W, W, side)


def make_transcendent_capacitor():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(4, 28):
        for x in range(8, 24):
            n = (hash2(x, y, 71) % 13) - 6
            if y < 8 or y >= 24:
                if 10 <= x <= 21:
                    px[y][x] = shade(GOLD, n)
            else:
                if x in (8, 9, 22, 23):
                    px[y][x] = shade(SLATE, n)
                elif x in (10, 21):
                    px[y][x] = shade(GOLD, n)
                elif y in (12, 19):
                    px[y][x] = GOLD_BRIGHT
                elif 14 <= x <= 17 and 13 <= y <= 18:
                    px[y][x] = AETHER_CORE
                else:
                    px[y][x] = shade(RIFT if (x + y) % 2 == 0 else AETHER, n)
    write_png(os.path.join(ASSETS, "textures/item/transcendent_capacitor.png"), W, W, px)


def make_sovereign_crown():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(7, 25):
        for x in range(4, 28):
            n = (hash2(x, y, 97) % 13) - 6
            # Crown base band
            if 18 <= y <= 23 and 5 <= x <= 26:
                px[y][x] = shade(GOLD, n) if y != 20 else shade(GOLD_BRIGHT, n)
                if y == 20 and x in (9, 15, 16, 22):
                    px[y][x] = AETHER_CORE if x in (15, 16) else RIFT
            # Five regal spires rising from the band
            elif 8 <= y < 18:
                dist_center = abs(x - 15.5)
                spire_h = None
                if dist_center <= 2.0:
                    spire_h = 8
                elif 4.5 <= dist_center <= 7.5:
                    spire_h = 11
                elif 8.5 <= dist_center <= 11.0:
                    spire_h = 13
                if spire_h is not None and y >= spire_h:
                    if y == spire_h and dist_center <= 1.2:
                        px[y][x] = AETHER_CORE
                    elif y == spire_h + 1 and dist_center <= 1.2:
                        px[y][x] = RIFT
                    else:
                        px[y][x] = shade(GOLD_BRIGHT if y <= spire_h + 2 else GOLD, n)
    write_png(os.path.join(ASSETS, "textures/item/sovereign_crown.png"), W, W, px)


def make_models_and_data():
    for block in ("aether_reactor", "wonder_plinth"):
        write_json(os.path.join(ASSETS, f"blockstates/{block}.json"), {
            "variants": {"": {"model": f"guildmark:block/{block}"}}
        })
        write_json(os.path.join(ASSETS, f"models/block/{block}.json"), {
            "parent": "minecraft:block/cube_column",
            "textures": {
                "end": f"guildmark:block/{block}_top",
                "side": f"guildmark:block/{block}_side",
            }
        })

    write_json(os.path.join(ASSETS, "blockstates/rift_gate.json"), {
        "variants": {"": {"model": "guildmark:block/rift_gate"}}
    })
    write_json(os.path.join(ASSETS, "models/block/rift_gate.json"), {
        "parent": "minecraft:block/cube_all",
        "textures": {"all": "guildmark:block/rift_gate"}
    })

    for block in ("aether_reactor", "rift_gate", "wonder_plinth"):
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

    for item in ("transcendent_capacitor", "sovereign_crown"):
        write_json(os.path.join(ASSETS, f"models/item/{item}.json"), {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"guildmark:item/{item}"}
        })
        write_json(os.path.join(ASSETS, f"items/{item}.json"), {
            "model": {"type": "minecraft:model", "model": f"guildmark:item/{item}"}
        })

    # Compounding Era IV -> Era V Survival Recipes
    write_json(os.path.join(DATA, "recipe/transcendent_capacitor.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "C": "guildmark:abyssal_core",
            "D": "guildmark:deep_iron",
            "V": "guildmark:voidstone",
            "W": "guildmark:ward_alloy",
        },
        "pattern": [
            "DWD",
            "VCV",
            "DWD",
        ],
        "result": {"count": 1, "id": "guildmark:transcendent_capacitor"}
    })
    write_json(os.path.join(DATA, "recipe/aether_reactor.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "T": "guildmark:transcendent_capacitor",
            "S": "guildmark:starforged_ingot",
            "L": "guildmark:ley_tap",
            "P": "guildmark:ward_pylon",
        },
        "pattern": [
            "SPS",
            "LTL",
            "SPS",
        ],
        "result": {"count": 1, "id": "guildmark:aether_reactor"}
    })
    write_json(os.path.join(DATA, "recipe/rift_gate.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "T": "guildmark:transcendent_capacitor",
            "V": "guildmark:voidstone",
            "D": "guildmark:deep_iron",
            "O": "minecraft:crying_obsidian",
        },
        "pattern": [
            "OVO",
            "DTD",
            "OVO",
        ],
        "result": {"count": 1, "id": "guildmark:rift_gate"}
    })
    write_json(os.path.join(DATA, "recipe/wonder_plinth.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "T": "guildmark:transcendent_capacitor",
            "S": "guildmark:starforged_ingot",
            "B": "minecraft:beacon",
            "D": "guildmark:deep_iron",
        },
        "pattern": [
            "STS",
            "DBD",
            "SDS",
        ],
        "result": {"count": 1, "id": "guildmark:wonder_plinth"}
    })
    write_json(os.path.join(DATA, "recipe/sovereign_crown.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "equipment",
        "key": {
            "T": "guildmark:transcendent_capacitor",
            "S": "guildmark:starforged_ingot",
            "G": "minecraft:gold_block",
        },
        "pattern": [
            "S S",
            "STS",
            "GGG",
        ],
        "result": {"count": 1, "id": "guildmark:sovereign_crown"}
    })


def main():
    make_aether_reactor()
    make_rift_gate()
    make_wonder_plinth()
    make_transcendent_capacitor()
    make_sovereign_crown()
    make_models_and_data()
    print("Generated Slice 6 Era V Transcendent Magitech, Rift-Gate, World-Wonder & Sovereign Crown assets.")


if __name__ == "__main__":
    main()
