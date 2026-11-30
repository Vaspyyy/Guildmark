#!/usr/bin/env python3
"""
Procedural HD art, models, item definitions, loot tables, and crafting recipes for
Guildmark Slice 5: Era IV Sky-Docks, Golem Fabricators, Stratified Abyss Lifts & Exotic Alloys.

Run from repo root: python3 -B art/scripts/era4_art.py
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


STEEL = (132, 150, 172, 255)
IRON_DARK = (36, 40, 48, 255)
BRASS = (224, 180, 74, 255)
SKY = (126, 206, 248, 255)
SKY_BRIGHT = (224, 246, 255, 255)
DEEP = (64, 76, 98, 255)
VOID = (138, 62, 214, 255)
VOID_CORE = (232, 188, 255, 255)
GOLD_GLOW = (255, 224, 118, 255)
CLEAR = (0, 0, 0, 0)


def make_sky_dock():
    W = 32
    top = [[STEEL for _ in range(W)] for _ in range(W)]
    side = [[STEEL for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 17) % 13) - 6
            top[y][x] = shade(STEEL, n)
            side[y][x] = shade(STEEL, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                top[y][x] = shade(BRASS, n // 2)
                side[y][x] = shade(IRON_DARK, n // 2)
            # Compass rose & sky-lift beacon on top
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            if 36 <= d2 <= 64:
                top[y][x] = shade(BRASS, n)
            elif d2 < 36:
                top[y][x] = SKY_BRIGHT if d2 < 12 else shade(SKY, n)
            # Side mooring rings & wind-vane glow
            if y in (7, 8, 23, 24):
                side[y][x] = shade(BRASS, n)
            if 13 <= x <= 18 and 10 <= y <= 21:
                side[y][x] = SKY_BRIGHT if 15 <= x <= 16 else shade(SKY, n)
    write_png(os.path.join(ASSETS, "textures/block/sky_dock_top.png"), W, W, top)
    write_png(os.path.join(ASSETS, "textures/block/sky_dock_side.png"), W, W, side)


def make_golem_assembler():
    W = 32
    px = [[IRON_DARK for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 43) % 13) - 6
            px[y][x] = shade(STEEL, n - 18)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                px[y][x] = shade(IRON_DARK, n // 2)
            if (x < 5 or x >= W - 5) and (y < 5 or y >= W - 5):
                px[y][x] = shade(BRASS, n)
            # Consecrated golem head/rune core emblem in center
            if 9 <= x <= 22 and 8 <= y <= 23:
                px[y][x] = shade(IRON_DARK, n)
                if 11 <= x <= 20 and 10 <= y <= 21:
                    px[y][x] = shade(BRASS, n) if (x in (11, 20) or y in (10, 21)) else shade(STEEL, n)
                if y in (13, 14) and (x in (13, 14, 17, 18)):
                    px[y][x] = GOLD_GLOW
                if 14 <= x <= 17 and 17 <= y <= 19:
                    px[y][x] = SKY
    write_png(os.path.join(ASSETS, "textures/block/golem_assembler.png"), W, W, px)


def make_abyss_lift():
    W = 32
    top = [[DEEP for _ in range(W)] for _ in range(W)]
    side = [[DEEP for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 67) % 15) - 7
            top[y][x] = shade(DEEP, n)
            side[y][x] = shade(DEEP, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                top[y][x] = shade(IRON_DARK, n // 2)
                side[y][x] = shade(IRON_DARK, n // 2)
            # Heavy hoist chains & abyssal void core
            if x in (7, 8, 23, 24):
                side[y][x] = shade(BRASS, n) if y % 4 < 2 else IRON_DARK
            if 12 <= x <= 19 and 12 <= y <= 19:
                side[y][x] = VOID_CORE if 14 <= x <= 17 and 14 <= y <= 17 else shade(VOID, n)
                top[y][x] = VOID_CORE if 14 <= x <= 17 and 14 <= y <= 17 else shade(VOID, n)
            if x in (11, 20) and 11 <= y <= 20:
                top[y][x] = BRASS
            if y in (11, 20) and 11 <= x <= 20:
                top[y][x] = BRASS
    write_png(os.path.join(ASSETS, "textures/block/abyss_lift_top.png"), W, W, top)
    write_png(os.path.join(ASSETS, "textures/block/abyss_lift_side.png"), W, W, side)


def make_ingot(name, base_rgb, hi_rgb, accent=None):
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(9, 24):
        for x in range(5, 27):
            dx = x - 15.5
            dy = y - 16.0
            if abs(dx) + abs(dy) * 1.45 <= 12.5:
                n = (hash2(x, y, 89) % 13) - 6
                if dy < -2:
                    col = shade(hi_rgb, n)
                elif abs(dx) + abs(dy) * 1.45 >= 10.8:
                    col = shade(base_rgb, -40)
                else:
                    col = shade(base_rgb, n)
                if accent and abs(dx) < 2.4 and abs(dy) < 2.0:
                    col = accent
                px[y][x] = col
    write_png(os.path.join(ASSETS, "textures/item", f"{name}.png"), W, W, px)


def make_orb(name, outer_rgb, mid_rgb, core_rgb):
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            n = (hash2(x, y, 103) % 15) - 7
            if 80 <= d2 <= 128:
                px[y][x] = shade(outer_rgb, n)
            elif 32 <= d2 < 80:
                px[y][x] = shade(mid_rgb, n)
            elif d2 < 32:
                px[y][x] = shade(core_rgb, n)
    write_png(os.path.join(ASSETS, "textures/item", f"{name}.png"), W, W, px)


def make_models_and_data():
    for block in ("sky_dock", "abyss_lift"):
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

    write_json(os.path.join(ASSETS, "blockstates/golem_assembler.json"), {
        "variants": {"": {"model": "guildmark:block/golem_assembler"}}
    })
    write_json(os.path.join(ASSETS, "models/block/golem_assembler.json"), {
        "parent": "minecraft:block/cube_all",
        "textures": {"all": "guildmark:block/golem_assembler"}
    })

    for block in ("sky_dock", "golem_assembler", "abyss_lift"):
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

    for item in ("deep_iron", "voidstone", "abyssal_core"):
        write_json(os.path.join(ASSETS, f"models/item/{item}.json"), {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"guildmark:item/{item}"}
        })
        write_json(os.path.join(ASSETS, f"items/{item}.json"), {
            "model": {"type": "minecraft:model", "model": f"guildmark:item/{item}"}
        })

    # Compounding Era III -> Era IV survival recipes
    write_json(os.path.join(DATA, "recipe/sky_dock.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "S": "guildmark:starforged_ingot",
            "W": "guildmark:ward_alloy",
            "T": "guildmark:tempered_steel",
            "A": "guildmark:aether_shard",
        },
        "pattern": [
            "SAS",
            "TWT",
            "TTT",
        ],
        "result": {"count": 1, "id": "guildmark:sky_dock"}
    })
    write_json(os.path.join(DATA, "recipe/golem_assembler.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "W": "guildmark:ward_alloy",
            "T": "guildmark:tempered_steel",
            "C": "guildmark:spell_core",
            "I": "minecraft:iron_block",
        },
        "pattern": [
            "WCW",
            "TIT",
            "WTW",
        ],
        "result": {"count": 1, "id": "guildmark:golem_assembler"}
    })
    write_json(os.path.join(DATA, "recipe/abyss_lift.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "T": "guildmark:tempered_steel",
            "S": "guildmark:starforged_ingot",
            "C": "minecraft:iron_chain",
            "B": "minecraft:deepslate_bricks",
        },
        "pattern": [
            "TST",
            "BCB",
            "TCT",
        ],
        "result": {"count": 1, "id": "guildmark:abyss_lift"}
    })


def main():
    make_sky_dock()
    make_golem_assembler()
    make_abyss_lift()
    make_ingot("deep_iron", DEEP, (112, 134, 168, 255), SKY)
    make_orb("voidstone", IRON_DARK, VOID, VOID_CORE)
    make_orb("abyssal_core", BRASS, VOID, GOLD_GLOW)
    make_models_and_data()
    print("Generated Slice 5 Sky-Dock, Golem Assembler, Abyss Lift & Exotic Alloy assets.")


if __name__ == "__main__":
    main()
