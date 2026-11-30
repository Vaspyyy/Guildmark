#!/usr/bin/env python3
"""
Generates Survival Discoverability & Visual Spectacle assets for Guildmark's Empire Expansion:
  - 19 Recipe Book unlock advancements (data/guildmark/advancement/recipes/empire/*.json)
  - 6 Progression advancements branching from guildmark:guildmark/root
  - Soft radial glow & vertical beam textures for the custom 3D Magitech BlockEntityRenderers

Run from repo root: python3 -B art/scripts/empire_discoverability.py
"""

import json
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ASSETS = os.path.join(ROOT, "src/main/resources/assets/guildmark")
DATA = os.path.join(ROOT, "src/main/resources/data/guildmark")


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, indent=2)
        f.write("\n")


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


def make_recipe_advancements():
    # (recipe_id, unlock_trigger_item_id)
    unlocks = [
        # Era I
        ("charter_desk", "guildmark:guild_mark"),
        ("survey_stake", "guildmark:guild_mark"),
        ("rich_mulch", "minecraft:bone_meal"),
        # Era II
        ("foundry_core", "minecraft:iron_ingot"),
        ("power_axle", "minecraft:iron_ingot"),
        ("ward_pylon", "minecraft:gold_ingot"),
        ("spell_core", "minecraft:amethyst_shard"),
        # Era III
        ("ley_compass", "guildmark:aether_shard"),
        ("ley_tap", "guildmark:tempered_steel"),
        ("rail_terminus", "guildmark:tempered_steel"),
        # Era III / IV War
        ("war_table", "guildmark:tempered_steel"),
        ("war_horn", "guildmark:tempered_steel"),
        # Era IV
        ("sky_dock", "guildmark:starforged_ingot"),
        ("golem_assembler", "guildmark:ward_alloy"),
        ("abyss_lift", "guildmark:starforged_ingot"),
        # Era V
        ("transcendent_capacitor", "guildmark:abyssal_core"),
        ("aether_reactor", "guildmark:transcendent_capacitor"),
        ("rift_gate", "guildmark:transcendent_capacitor"),
        ("wonder_plinth", "guildmark:transcendent_capacitor"),
        ("sovereign_crown", "guildmark:transcendent_capacitor"),
    ]
    for recipe_id, trigger_item in unlocks:
        obj = {
            "parent": "minecraft:recipes/root",
            "criteria": {
                "has_ingredient": {
                    "trigger": "minecraft:inventory_changed",
                    "conditions": {
                        "items": [{"items": trigger_item}]
                    }
                },
                "has_the_recipe": {
                    "trigger": "minecraft:recipe_unlocked",
                    "conditions": {"recipes": f"guildmark:{recipe_id}"}
                }
            },
            "requirements": [["has_ingredient", "has_the_recipe"]],
            "rewards": {"recipes": [f"guildmark:{recipe_id}"]}
        }
        write_json(os.path.join(DATA, f"advancement/recipes/empire/{recipe_id}.json"), obj)


def make_progression_advancements():
    # (id, parent, icon, frame, list_of_item_ids_any_triggers)
    steps = [
        ("empire_charter", "guildmark:guildmark/root", "guildmark:charter_desk", "task",
         ["guildmark:charter_desk", "guildmark:survey_stake"]),
        ("empire_foundry", "guildmark:guildmark/empire_charter", "guildmark:foundry_core", "task",
         ["guildmark:foundry_core", "guildmark:ward_pylon", "guildmark:tempered_steel"]),
        ("empire_ley", "guildmark:guildmark/empire_foundry", "guildmark:ley_tap", "goal",
         ["guildmark:ley_compass", "guildmark:ley_tap", "guildmark:rail_terminus"]),
        ("empire_war", "guildmark:guildmark/empire_ley", "guildmark:war_table", "goal",
         ["guildmark:war_table", "guildmark:war_horn"]),
        ("empire_abyss", "guildmark:guildmark/empire_war", "guildmark:abyss_lift", "goal",
         ["guildmark:abyss_lift", "guildmark:sky_dock", "guildmark:golem_assembler"]),
        ("empire_wonder", "guildmark:guildmark/empire_abyss", "guildmark:wonder_plinth", "challenge",
         ["guildmark:wonder_plinth", "guildmark:aether_reactor", "guildmark:rift_gate", "guildmark:sovereign_crown"]),
    ]
    for adv_id, parent, icon, frame, triggers in steps:
        criteria = {}
        req = []
        for idx, item_id in enumerate(triggers):
            cname = f"has_{idx}"
            criteria[cname] = {
                "trigger": "minecraft:inventory_changed",
                "conditions": {"items": [{"items": item_id}]}
            }
            req.append(cname)
        obj = {
            "parent": parent,
            "display": {
                "icon": {"id": icon},
                "title": {"translate": f"advancements.guildmark.{adv_id}.title"},
                "description": {"translate": f"advancements.guildmark.{adv_id}.description"},
                "frame": frame,
                "show_toast": True,
                "announce_to_chat": frame == "challenge",
                "hidden": False
            },
            "criteria": criteria,
            "requirements": [req]
        }
        write_json(os.path.join(DATA, f"advancement/guildmark/{adv_id}.json"), obj)


def make_renderer_textures():
    # 1. Soft white radial orb glow (tinted dynamically in vertex color)
    W = 32
    glow = []
    for y in range(W):
        row = []
        for x in range(W):
            dx = (x - 15.5) / 15.5
            dy = (y - 15.5) / 15.5
            d = math.hypot(dx, dy)
            v = max(0.0, 1.0 - d)
            intensity = int(255 * (v ** 2.1))
            row.append((intensity, intensity, intensity, intensity))
        glow.append(row)
    write_png(os.path.join(ASSETS, "textures/effect/magitech_glow.png"), W, W, glow)

    # 2. Vertical shimmering beam texture (bright core down the center, soft horizontal falloff, subtle banding)
    beam = []
    for y in range(W):
        row = []
        band = 0.85 + 0.15 * math.sin((y / W) * math.pi * 4.0)
        for x in range(W):
            dx = abs(x - 15.5) / 15.5
            v = max(0.0, 1.0 - dx) ** 1.8 * band
            val = int(255 * min(1.0, v))
            row.append((val, val, val, val))
        beam.append(row)
    write_png(os.path.join(ASSETS, "textures/effect/magitech_beam.png"), W, W, beam)


def main():
    make_recipe_advancements()
    make_progression_advancements()
    make_renderer_textures()
    print("Generated 20 recipe unlock advancements, 6 Empire progression advancements & 2 3D renderer effect textures.")


if __name__ == "__main__":
    main()
