#!/usr/bin/env python3
"""
Procedural HD art, models, item definitions, loot tables, and crafting recipes for
Guildmark Slice 2: Era II Civic Blast Foundries, Mechanical Power, Spell-Core Sockets & Prayer Wards.

Run from repo root: python3 -B art/scripts/industry_art.py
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


IRON = (56, 60, 68, 255)
IRON_DARK = (36, 38, 44, 255)
STONE = (108, 110, 114, 255)
GOLD = (224, 180, 74, 255)
EMBER = (242, 118, 34, 255)
EMBER_HOT = (255, 208, 96, 255)
ARCANE = (176, 130, 246, 255)
ARCANE_DEEP = (104, 58, 188, 255)
STEEL = (156, 174, 196, 255)
OAK = (128, 92, 54, 255)
MUTANT = (124, 224, 148, 255)
CLEAR = (0, 0, 0, 0)


def make_foundry_core_textures():
    W = 32
    # Front: heavy dark iron casing, glowing furnace maw at bottom, brass Spell-Core socket ring at top
    front = [[IRON for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 13) % 15) - 7
            front[y][x] = shade(IRON, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                front[y][x] = shade(IRON_DARK, n // 2)
            # Rivets
            if x in (1, W - 2) and y in (1, 10, 20, W - 2):
                front[y][x] = GOLD
            # Top Spell-Core socket bezel (centred at 16, 10)
            d2 = (x - 15.5) ** 2 + (y - 9.5) ** 2
            if 10 <= d2 <= 24:
                front[y][x] = shade(GOLD, n)
            elif d2 < 10:
                front[y][x] = shade(ARCANE, n * 2) if d2 < 4 else ARCANE_DEEP
            # Lower blast crucible grate (y 18..28, x 7..24)
            if 7 <= x <= 24 and 18 <= y <= 28:
                if y in (18, 28) or x in (7, 24) or x in (12, 19):
                    front[y][x] = IRON_DARK
                else:
                    front[y][x] = EMBER_HOT if y >= 24 else shade(EMBER, n * 2)
    write_png(os.path.join(ASSETS, "textures/block/foundry_core_front.png"), W, W, front)

    # Side & Top: bolted iron plating with brass bands and vent grille
    side = [[IRON for _ in range(W)] for _ in range(W)]
    top = [[IRON for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 29) % 15) - 7
            side[y][x] = shade(IRON, n)
            top[y][x] = shade(IRON, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                side[y][x] = shade(IRON_DARK, n // 2)
                top[y][x] = shade(IRON_DARK, n // 2)
            if y in (14, 15, 16, 17):
                side[y][x] = shade(GOLD, n // 2) if y in (15, 16) else IRON_DARK
            if 8 <= x <= 23 and 8 <= y <= 23:
                top[y][x] = IRON_DARK if (x + y) % 2 == 0 else shade(EMBER, -40)
    write_png(os.path.join(ASSETS, "textures/block/foundry_core_side.png"), W, W, side)
    write_png(os.path.join(ASSETS, "textures/block/foundry_core_top.png"), W, W, top)


def make_power_axle_textures():
    W = 32
    px = [[OAK for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 47) % 13) - 6
            px[y][x] = shade(OAK, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                px[y][x] = shade(IRON_DARK, n // 2)
            # Gear / flywheel motif in centre
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            if 36 <= d2 <= 90:
                px[y][x] = shade(IRON, n)
            if 10 <= d2 < 36 and (abs(x - 15.5) < 2.2 or abs(y - 15.5) < 2.2):
                px[y][x] = shade(IRON, 18)
            if d2 < 10:
                px[y][x] = GOLD
    write_png(os.path.join(ASSETS, "textures/block/power_axle.png"), W, W, px)


def make_ward_pylon_textures():
    W = 32
    side = [[STONE for _ in range(W)] for _ in range(W)]
    top = [[STONE for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            n = (hash2(x, y, 61) % 15) - 7
            side[y][x] = shade(STONE, n)
            top[y][x] = shade(STONE, n)
            if x < 3 or x >= W - 3 or y < 3 or y >= W - 3:
                side[y][x] = shade(IRON, n)
                top[y][x] = shade(GOLD, n // 2)
            # Radiant golden Prayer rune channel running vertically
            if 13 <= x <= 18 and 4 <= y <= 27:
                side[y][x] = EMBER_HOT if 15 <= x <= 16 else GOLD
            if (x - 15.5) ** 2 + (y - 15.5) ** 2 <= 42:
                top[y][x] = EMBER_HOT if (x - 15.5) ** 2 + (y - 15.5) ** 2 <= 16 else GOLD
    write_png(os.path.join(ASSETS, "textures/block/ward_pylon_side.png"), W, W, side)
    write_png(os.path.join(ASSETS, "textures/block/ward_pylon_top.png"), W, W, top)


def make_ingot(name, base_rgb, highlight_rgb, accent_rgb=None):
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(9, 24):
        for x in range(5, 27):
            # Angled isometric bar silhouette
            dx = x - 15.5
            dy = y - 16.0
            if abs(dx) + abs(dy) * 1.45 <= 12.5:
                n = (hash2(x, y, 83) % 13) - 6
                if dy < -2:
                    col = shade(highlight_rgb, n)
                elif abs(dx) + abs(dy) * 1.45 >= 10.8:
                    col = shade(base_rgb, -42)
                else:
                    col = shade(base_rgb, n)
                if accent_rgb and abs(dx) < 2.5 and abs(dy) < 2.0:
                    col = accent_rgb
                px[y][x] = col
    write_png(os.path.join(ASSETS, "textures/item", f"{name}.png"), W, W, px)


def make_crystal(name, base_rgb, core_rgb):
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(4, 28):
        for x in range(7, 25):
            dx = abs(x - 15.5)
            dy = abs(y - 15.5)
            if dx * 1.7 + dy <= 12.0:
                n = (hash2(x, y, 97) % 15) - 7
                if dx * 1.7 + dy >= 10.2:
                    px[y][x] = shade(base_rgb, -55)
                elif dx < 2.8 and dy < 5.0:
                    px[y][x] = shade(core_rgb, n)
                else:
                    px[y][x] = shade(base_rgb, n + (18 if x < 16 else -12))
    write_png(os.path.join(ASSETS, "textures/item", f"{name}.png"), W, W, px)


def make_spell_core():
    W = 32
    px = [[CLEAR for _ in range(W)] for _ in range(W)]
    for y in range(W):
        for x in range(W):
            d2 = (x - 15.5) ** 2 + (y - 15.5) ** 2
            n = (hash2(x, y, 109) % 13) - 6
            if 64 <= d2 <= 128:
                px[y][x] = shade(GOLD, n) if (x + y) % 5 != 0 else shade(IRON, n)
            elif 36 <= d2 < 64:
                px[y][x] = shade(IRON_DARK, n)
            elif d2 < 36:
                px[y][x] = shade(ARCANE, n * 2) if d2 >= 12 else EMBER_HOT
    write_png(os.path.join(ASSETS, "textures/item/spell_core.png"), W, W, px)


def make_models_and_data():
    # Foundry Core (orientable)
    write_json(os.path.join(ASSETS, "blockstates/foundry_core.json"), {
        "variants": {
            "facing=north": {"model": "guildmark:block/foundry_core"},
            "facing=east": {"model": "guildmark:block/foundry_core", "y": 90},
            "facing=south": {"model": "guildmark:block/foundry_core", "y": 180},
            "facing=west": {"model": "guildmark:block/foundry_core", "y": 270},
        }
    })
    write_json(os.path.join(ASSETS, "models/block/foundry_core.json"), {
        "parent": "minecraft:block/orientable",
        "textures": {
            "top": "guildmark:block/foundry_core_top",
            "front": "guildmark:block/foundry_core_front",
            "side": "guildmark:block/foundry_core_side",
        }
    })
    # Power Axle (cube_all)
    write_json(os.path.join(ASSETS, "blockstates/power_axle.json"), {
        "variants": {"": {"model": "guildmark:block/power_axle"}}
    })
    write_json(os.path.join(ASSETS, "models/block/power_axle.json"), {
        "parent": "minecraft:block/cube_all",
        "textures": {"all": "guildmark:block/power_axle"}
    })
    # Ward Pylon (cube_column)
    write_json(os.path.join(ASSETS, "blockstates/ward_pylon.json"), {
        "variants": {"": {"model": "guildmark:block/ward_pylon"}}
    })
    write_json(os.path.join(ASSETS, "models/block/ward_pylon.json"), {
        "parent": "minecraft:block/cube_column",
        "textures": {
            "end": "guildmark:block/ward_pylon_top",
            "side": "guildmark:block/ward_pylon_side",
        }
    })

    for block in ("foundry_core", "power_axle", "ward_pylon"):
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

    for item in ("tempered_steel", "ward_alloy", "starforged_ingot", "aether_shard", "mutant_essence", "spell_core"):
        write_json(os.path.join(ASSETS, f"models/item/{item}.json"), {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"guildmark:item/{item}"}
        })
        write_json(os.path.join(ASSETS, f"items/{item}.json"), {
            "model": {"type": "minecraft:model", "model": f"guildmark:item/{item}"}
        })

    # Survival recipes
    write_json(os.path.join(DATA, "recipe/foundry_core.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "I": "minecraft:iron_ingot",
            "B": "minecraft:blast_furnace",
            "G": "minecraft:gold_ingot",
            "S": "minecraft:stone_bricks",
        },
        "pattern": [
            "IGI",
            "SBS",
            "SIS",
        ],
        "result": {"count": 1, "id": "guildmark:foundry_core"}
    })
    write_json(os.path.join(DATA, "recipe/power_axle.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "I": "minecraft:iron_ingot",
            "L": "#minecraft:logs",
            "P": "#minecraft:planks",
        },
        "pattern": [
            "PIP",
            "ILI",
            "PIP",
        ],
        "result": {"count": 2, "id": "guildmark:power_axle"}
    })
    write_json(os.path.join(DATA, "recipe/ward_pylon.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "G": "minecraft:gold_ingot",
            "L": "minecraft:lantern",
            "S": "minecraft:stone_bricks",
            "I": "minecraft:iron_ingot",
        },
        "pattern": [
            "GLG",
            "SIS",
            "SSS",
        ],
        "result": {"count": 1, "id": "guildmark:ward_pylon"}
    })
    write_json(os.path.join(DATA, "recipe/spell_core.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": {
            "G": "minecraft:gold_ingot",
            "A": "minecraft:amethyst_shard",
            "I": "minecraft:iron_ingot",
        },
        "pattern": [
            " G ",
            "IAI",
            " G ",
        ],
        "result": {"count": 1, "id": "guildmark:spell_core"}
    })


def main():
    make_foundry_core_textures()
    make_power_axle_textures()
    make_ward_pylon_textures()
    make_ingot("tempered_steel", STEEL, (214, 228, 242, 255))
    make_ingot("ward_alloy", (196, 174, 114, 255), (248, 224, 146, 255), EMBER_HOT)
    make_ingot("starforged_ingot", (92, 68, 148, 255), ARCANE, EMBER_HOT)
    make_crystal("aether_shard", ARCANE, (238, 224, 255, 255))
    make_crystal("mutant_essence", MUTANT, (226, 255, 232, 255))
    make_spell_core()
    make_models_and_data()
    print("Generated Slice 2 Industry & Aether textures, models, loot tables, and recipes.")


if __name__ == "__main__":
    main()
