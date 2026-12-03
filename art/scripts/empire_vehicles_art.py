#!/usr/bin/env python3
"""
Paints and writes everything the Empire's rideable vehicles need besides their Kotlin:

  textures/entity/empire/airship.png           128x64, painted to AirshipModel's boxes
  textures/entity/empire/steam_locomotive.png   64x64, painted to SteamLocomotiveModel's boxes
  textures/item/airship_kit.png, locomotive_kit.png   32x32 icons
  models/item/{airship_kit,locomotive_kit}.json and items/{airship_kit,locomotive_kit}.json
  data/guildmark/recipe/{airship_kit,locomotive_kit}.json
  data/guildmark/advancement/recipes/empire/{airship_kit,locomotive_kit}.json

The models' boxes are read from client/vehicle/EmpireVehicleClient.kt itself (every `part("name", u, v, x, y, z, w, h, d,
...)` call inside each `create...Layer()` function), so the texture always matches the UVs there: change a box in the
Kotlin, run this again. Each part name is given a material below; the script stops if a part has none, if a box's UV net
runs off its texture, or if two parts of different materials claim the same texels (parts of one material may share).

Run from anywhere: python3 -B art/scripts/empire_vehicles_art.py      (Python 3 standard library only)
"""

import json
import math
import os
import re
import struct
import sys
import zlib

sys.dont_write_bytecode = True

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
KOTLIN = os.path.join(ROOT, "src/main/kotlin/io/github/vaspyyy/guildmark/client/vehicle/EmpireVehicleClient.kt")
ASSETS = os.path.join(ROOT, "src/main/resources/assets/guildmark")
DATA = os.path.join(ROOT, "src/main/resources/data/guildmark")

# ---------------------------------------------------------------- files


def write_png(path, width, height, pixels):
    """pixels: a list of rows of (r, g, b, a)."""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixels[y][x])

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
    # Read back: what was written must be valid JSON equal to what was meant
    with open(path, encoding="utf-8") as f:
        assert json.load(f) == obj, path


# ---------------------------------------------------------------- reading the models

FLOAT = r"(-?\d+(?:\.\d+)?)f"
PART = re.compile(r'\.part\(\s*"(\w+)",\s*(\d+),\s*(\d+),\s*' + r",\s*".join([FLOAT] * 6))
LAYER_FUN = re.compile(r"fun (create\w+Layer)\(\): LayerDefinition \{")
SIZE = re.compile(r"LayerDefinition\.create\(mesh,\s*(\d+),\s*(\d+)\)")


def read_layers():
    """{function name: (texture width, texture height, [(name, u, v, w, h, d)])} for every layer builder in the Kotlin."""
    with open(KOTLIN, encoding="utf-8") as f:
        text = f.read()
    layers = {}
    starts = [(m.group(1), m.end()) for m in LAYER_FUN.finditer(text)]
    for name, start in starts:
        end = text.find("\n}\n", start)
        body = text[start:end]
        size = SIZE.search(body)
        if not size:
            sys.exit(f"{name}: no LayerDefinition.create(mesh, w, h) found")
        parts = []
        for m in PART.finditer(body):
            pname, u, v = m.group(1), int(m.group(2)), int(m.group(3))
            w, h, d = (float(m.group(i)) for i in (7, 8, 9))
            for dim in (w, h, d):
                if dim != int(dim):
                    sys.exit(f"{name}/{pname}: box sizes must be whole pixels for the UV net, got {w}x{h}x{d}")
            parts.append((pname, u, v, int(w), int(h), int(d)))
        if not parts:
            sys.exit(f"{name}: no part(...) calls found")
        layers[name] = (int(size.group(1)), int(size.group(2)), parts)
    return layers


def faces(u, v, w, h, d):
    """The six face rectangles of a box's UV net, as ModelPart.Cube lays them out: (x, y, width, height)."""
    return {
        "top": (u + d, v, w, d),          # the model's -y face: up as drawn (after the renderer's flip)
        "bottom": (u + d + w, v, w, d),   # +y: down
        "west": (u, v + d, d, h),         # -x: the starboard side
        "north": (u + d, v + d, w, h),    # -z: forward
        "east": (u + d + w, v + d, d, h),  # +x: the port side
        "south": (u + d + w + d, v + d, w, h),  # +z: aft
    }


# ---------------------------------------------------------------- colour helpers


def hnoise(x, y, salt=0):
    n = (x * 374761393 + y * 668265263 + salt * 2246822519) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFF) / 65535.0


def shade(c, f):
    return tuple(max(0, min(255, int(round(ch * f)))) for ch in c[:3]) + (255,)


def mix(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3)) + (255,)


def rgb(h):
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), 255)


BRASS = rgb("#c9a24a")
BRASS_HI = rgb("#f2d68c")
BRASS_LO = rgb("#8a6a2a")
GOLD = rgb("#e6bc4a")
WOOD_DARK = rgb("#5a3a22")
WOOD_MID = rgb("#8a5a32")
WOOD_LIGHT = rgb("#b48a52")
CRIMSON = rgb("#9e1b25")
CRIMSON_LO = rgb("#6e121c")
CREAM = rgb("#e8dcc0")
STEEL = rgb("#6c7480")
STEEL_HI = rgb("#9aa4b0")
STEEL_LO = rgb("#464c56")
IRON = rgb("#3a3e45")
IRON_DARK = rgb("#25282d")
BOILER = rgb("#4e6070")
BOILER_HI = rgb("#7890a4")
RED_PAINT = rgb("#a02a20")
VIOLET = rgb("#b45cff")
VIOLET_HI = rgb("#f2c4ff")
VIOLET_LO = rgb("#7a2ad0")
CYAN = rgb("#7ef0ff")
WARM = rgb("#ffcf7a")
WARM_HI = rgb("#fff4d6")
AMBER = rgb("#ffb347")
CLEAR = None


def edge_dark(i, j, fw, fh, amount=0.82):
    """Darker toward the edges of a face, for a rounder look on blocky surfaces."""
    if fw > 2 and (i == 0 or i == fw - 1):
        return amount
    if fh > 2 and (j == 0 or j == fh - 1):
        return 0.5 + amount * 0.5
    return 1.0


# ---------------------------------------------------------------- materials
# Each takes (face, i, j, fw, fh, ax, ay): i runs across the face (u), j down it (v), fw x fh its size, (ax, ay) the
# texel on the texture. A box built long in y has its length down j on its four side faces.


def planks(base, plank_w, salt, trim=None):
    def paint(face, i, j, fw, fh, ax, ay):
        if face in ("top", "bottom"):
            ring = hnoise(i // 2, j // 2, salt)
            return shade(base, 0.72 + 0.18 * ring)
        col = i // plank_w
        f = 0.92 + 0.14 * hnoise(col, j // 3, salt) + 0.05 * (hnoise(ax, ay, salt + 1) - 0.5)
        if plank_w > 1 and i % plank_w == plank_w - 1:
            f *= 0.72  # the seam between planks
        if (j + col * 5 + salt) % 11 == 0:
            f *= 0.7  # a butt joint
        c = shade(base, f)
        if trim is not None and fw > 3 and (i == 0 or i == fw - 1):
            c = shade(trim, 0.9 + 0.2 * hnoise(ax, ay, salt + 2))
        return c

    return paint


def hull_side(face, i, j, fw, fh, ax, ay):
    if face == "south":  # the gunwale's top edge
        return shade(BRASS, 0.95 + 0.15 * hnoise(ax, ay, 3))
    if face in ("top", "bottom", "north"):
        return shade(WOOD_MID, 0.75)
    # The big outer and inner faces: strakes along the hull, brass trim along both edges, a row of portholes
    if i == 0 or i == fw - 1:
        return shade(BRASS, 0.9 + 0.2 * hnoise(ax, ay, 4))
    if i == fw // 2 and j % 4 == 2 and 1 < j < fh - 2:
        return BRASS_HI
    if i == fw // 2 and j % 4 in (1, 3) and 1 < j < fh - 2:
        return shade(AMBER, 0.85)
    f = 0.9 + 0.15 * hnoise(i, j // 4, 5)
    if i % 2 == 0:
        f *= 0.86
    return shade(WOOD_MID, f)


def stern(face, i, j, fw, fh, ax, ay):
    base = planks(WOOD_DARK, 2, 7)(face, i, j, fw, fh, ax, ay)
    if face != "south":
        return base
    if j == 0:
        return GOLD
    # Two brass-framed stern windows glowing amber
    for cx in (fw // 2 - 3, fw // 2 + 2):
        if cx <= i <= cx + 1 and 2 <= j <= 5:
            return mix(AMBER, WARM_HI, 0.3 if j == 3 else 0.0)
        if cx - 1 <= i <= cx + 2 and 1 <= j <= 6:
            return BRASS
    return base


def brass(face, i, j, fw, fh, ax, ay):
    f = 0.9 + 0.18 * hnoise(ax, ay, 11)
    if (ax * 3 + ay * 5) % 9 == 0:
        return BRASS_HI
    if (ax * 3 + ay * 5) % 9 == 1:
        return BRASS_LO
    return shade(BRASS, f)


def helm(face, i, j, fw, fh, ax, ay):
    if face in ("north", "south"):
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        dx, dy = i - cx, j - cy
        r = math.hypot(dx, dy)
        if r < 1.0:
            return BRASS_HI
        if 2.4 <= r <= 3.4:
            return BRASS if (i + j) % 3 else BRASS_LO
        on_axis = abs(dx) < 0.6 or abs(dy) < 0.6 or abs(abs(dx) - abs(dy)) < 0.6
        if on_axis and r <= 4.2:
            return WOOD_MID if r > 3.4 else BRASS
        return CLEAR
    long = fw if face in ("top", "bottom") else fh
    k = i if face in ("top", "bottom") else j
    return BRASS if abs(k - (long - 1) / 2) < 1.0 else CLEAR


def canvas(stripe=2, emblem=False):
    def paint(face, i, j, fw, fh, ax, ay):
        if face in ("top", "bottom"):
            # An end of the envelope: a gilt sunburst on crimson
            cx, cy = (fw - 1) / 2, (fh - 1) / 2
            r = math.hypot(i - cx, j - cy)
            ang = math.atan2(j - cy, i - cx)
            if r < 1.6:
                return GOLD
            if math.cos(ang * 8) > 0.6 and r < min(fw, fh) / 2 - 0.5:
                return shade(GOLD, 0.85)
            return shade(CRIMSON, 0.85 + 0.1 * hnoise(ax, ay, 13))
        f = edge_dark(i, j, fw, fh, 0.8) * (0.95 + 0.08 * hnoise(ax, ay, 12))
        # A gilt band at each end and round the middle
        if j == 0 or j == fh - 1 or (fh > 12 and j == fh // 2):
            return shade(GOLD, f)
        if emblem and face in ("north", "south"):
            # The imperial crest, on the caps' broad faces: the ones turned outward on the gasbag's sides, top and bottom
            cx, cy = (fw - 1) / 2, (fh - 1) / 2
            r = math.hypot(i - cx, (j - cy) * 0.8)
            if r < 0.9:
                return shade(CRIMSON_LO, 1.0)
            if r < 1.9:
                return shade(GOLD, 1.05 if (i + j) % 2 else 0.9)
            if r < 2.6:
                return shade(CREAM, 0.9)
        c = CRIMSON if (i // stripe) % 2 == 0 else CREAM
        return shade(c, f)

    return paint


def canvas_end(face, i, j, fw, fh, ax, ay):
    if face in ("top", "bottom"):
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        r = math.hypot(i - cx, j - cy)
        if r < 1.2:
            return GOLD
        if r < 2.2:
            return CRIMSON_LO
        return shade(CRIMSON if (int(math.atan2(j - cy, i - cx) * 3) % 2) else CREAM, 0.9)
    if j == 0 or j == fh - 1:
        return shade(GOLD, 0.9)
    c = CRIMSON if (i // 1) % 2 == 0 else CREAM
    return shade(c, edge_dark(i, j, fw, fh, 0.78))


def gilt(face, i, j, fw, fh, ax, ay):
    if (i + j) % 3 == 0:
        return shade(GOLD, 1.15)
    return shade(GOLD, 0.85 + 0.15 * hnoise(ax, ay, 14))


def turbine(face, i, j, fw, fh, ax, ay):
    if face == "top":  # the intake, facing forward: a dark grille
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        r = math.hypot(i - cx, j - cy)
        if r < 1.0:
            return BRASS
        return IRON_DARK if (i + j) % 2 else IRON
    if face == "bottom":
        return IRON_DARK
    if j % 5 == 0 or j == fh - 1:
        return shade(BRASS, 0.95 + 0.15 * hnoise(ax, ay, 15))
    if j % 5 == 1 and i % 2 == 0:
        return STEEL_HI
    f = edge_dark(i, j, fw, fh, 0.8) * (0.95 + 0.1 * hnoise(ax, ay, 16))
    if i == 1:
        f *= 1.18
    return shade(STEEL, f)


def nozzle(face, i, j, fw, fh, ax, ay):
    if face in ("top", "bottom"):
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        return CYAN if math.hypot(i - cx, j - cy) < 1.2 else IRON_DARK
    heat = j / max(1, fh - 1)
    return mix(shade(IRON, 1.0), rgb("#5a4a8a"), heat * 0.6)


def blade(face, i, j, fw, fh, ax, ay):
    if face == "top" or (face != "bottom" and j < 2):
        return shade(BRASS, 1.0 + 0.1 * (i % 2))
    if face in ("west", "east"):
        return shade(WOOD_LIGHT, 0.75)
    f = 0.95 + 0.1 * hnoise(ax, ay, 17)
    if i == 1:
        f *= 1.12
    return shade(WOOD_LIGHT, f)


def fin(face, i, j, fw, fh, ax, ay):
    if face not in ("west", "east"):
        return shade(GOLD, 0.9)
    if i == 0 or i == fw - 1 or j == 0 or j == fh - 1:
        return shade(GOLD, 0.95 + 0.1 * hnoise(ax, ay, 18))
    if j in (fh // 2 - 1, fh // 2):
        return shade(CREAM, 0.95)
    if abs(i - (fw - 1) / 2) < 1 and abs(j - fh // 4) < 1:
        return GOLD
    return shade(CRIMSON, 0.92 + 0.1 * hnoise(ax, ay, 19))


def bowsprit(face, i, j, fw, fh, ax, ay):
    if face == "bottom" or j >= fh - 2:
        return BRASS_HI if (i + j) % 2 else BRASS
    if j % 6 == 0:
        return BRASS
    return shade(WOOD_DARK, 0.95 + 0.12 * hnoise(i, j // 3, 20))


def glow_crystal(face, i, j, fw, fh, ax, ay):
    t = j / max(1, fh - 1)
    if face in ("top", "bottom"):
        return VIOLET_HI
    if i == 0 or i == fw - 1:
        return mix(VIOLET, CYAN, 0.35)
    return mix(VIOLET_HI, VIOLET, abs(t - 0.4) * 1.4) if (i + j) % 3 else CYAN


def glow_lantern(face, i, j, fw, fh, ax, ay):
    if face in ("top", "bottom"):
        return BRASS
    if fw > 1 and (i == 0 or i == fw - 1):
        return BRASS_LO
    return WARM_HI if j == fh // 2 else WARM


# The locomotive's


def iron_frame(face, i, j, fw, fh, ax, ay):
    if i % 3 == 1 and j % 4 == 1:
        return shade(IRON, 1.5)
    return shade(IRON_DARK, 0.95 + 0.12 * hnoise(ax, ay, 21))


def boiler(face, i, j, fw, fh, ax, ay):
    if face == "top":  # the smokebox front
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        r = math.hypot(i - cx, j - cy)
        return shade(IRON_DARK, 1.3 if abs(r - 2.2) < 0.5 else 1.0)
    if face == "bottom":
        return IRON_DARK
    if j % 6 == 0 or j == fh - 1:
        return shade(BRASS, 0.95 + 0.15 * hnoise(ax, ay, 22))
    if j % 6 == 1 and i % 2 == 1:
        return BOILER_HI
    f = edge_dark(i, j, fw, fh, 0.82) * (0.95 + 0.08 * hnoise(ax, ay, 23))
    if i == fw // 2 - 1:
        f *= 1.15  # a polished highlight along the boiler
    return shade(BOILER, f)


def door(face, i, j, fw, fh, ax, ay):
    if face in ("north", "south"):
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        r = math.hypot(i - cx, j - cy)
        if r > fw / 2:
            return CLEAR
        if r < 0.8:
            return IRON_DARK
        if abs(r - 2.0) < 0.45:
            return BRASS_LO
        return BRASS_HI if (i == j) else BRASS
    long = fw if face in ("top", "bottom") else fh
    k = i if face in ("top", "bottom") else j
    return BRASS_LO if abs(k - (long - 1) / 2) < 2.0 else CLEAR


def stack(face, i, j, fw, fh, ax, ay):
    if face == "top":
        return shade(IRON_DARK, 0.6)
    if j == fh - 1:
        return BRASS
    soot = 0.65 + 0.35 * min(1.0, j / 4.0)
    return shade(IRON, soot * edge_dark(i, j, fw, fh, 0.85) * (0.95 + 0.1 * hnoise(ax, ay, 24)))


def cab(face, i, j, fw, fh, ax, ay):
    if face in ("north", "south", "top", "bottom"):
        return shade(GOLD, 0.85)
    if i == 0 or i == fw - 1 or j == 0 or j == fh - 1:
        return shade(GOLD, 0.95)
    if i == 1 or i == fw - 2 or j == 1 or j == fh - 2:
        return shade(CRIMSON_LO, 0.95)
    return shade(CRIMSON, 0.95 + 0.1 * hnoise(ax, ay, 25))


def cab_front(face, i, j, fw, fh, ax, ay):
    if face != "south":
        return shade(IRON_DARK, 0.95 + 0.1 * hnoise(ax, ay, 26))
    # The backhead: two brass gauges up top, the brass frame of the Ley firebox window lower down
    if j == 1 and i in (1, fw - 2):
        return WARM_HI
    if j in (0, 2) and i in (1, fw - 2) or j == 1 and i in (0, 2, fw - 3, fw - 1):
        return BRASS
    if 4 <= j <= 7 and 1 <= i <= fw - 2:
        if j in (4, 7) or i in (1, fw - 2):
            return BRASS
        return VIOLET_LO
    if j == fh - 1:
        return BRASS_LO
    return shade(IRON, 0.95 + 0.1 * hnoise(ax, ay, 27))


def roof(face, i, j, fw, fh, ax, ay):
    if face == "top":
        return shade(IRON, 1.15 if i % 2 == 0 else 0.85)
    if face == "bottom":
        return shade(WOOD_DARK, 0.8)
    return BRASS


def cowcatcher(face, i, j, fw, fh, ax, ay):
    k = i if face in ("north", "south", "top", "bottom") else j
    if face in ("north", "south") and k % 2 == 1 and 0 < j < fh - 1:
        return CLEAR  # the gaps between the slats
    if face in ("north", "south") and (j == 0 or j == fh - 1):
        return shade(BRASS, 0.9)
    return shade(RED_PAINT, 0.95 + 0.1 * hnoise(ax, ay, 28))


def red_beam(face, i, j, fw, fh, ax, ay):
    if face == "north" and j == fh // 2 and abs(i - (fw - 1) / 2) < 1.6:
        return GOLD  # the engine's number plate
    if face == "north" and i in (0, fw - 1):
        return BRASS
    return shade(RED_PAINT, 0.92 + 0.12 * hnoise(ax, ay, 29))


def wheel(face, i, j, fw, fh, ax, ay):
    if face in ("west", "east"):
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        dx, dy = i - cx, j - cy
        r = math.hypot(dx, dy)
        if r > fw / 2 + 0.2:
            return CLEAR
        if r > fw / 2 - 0.6:
            return STEEL_HI  # the tyre's running edge
        if r > fw / 2 - 1.4:
            return IRON  # the tyre
        if r < 1.0:
            return BRASS_HI  # the hub
        if abs(dx) < 0.6 and -3.0 < dy < -1.5:
            return BRASS  # the crank pin, up top at rest
        if dy > 1.4 and abs(dx) < 2.4 and r > 1.8:
            return IRON_DARK  # the counterweight
        ang = math.atan2(dy, dx)
        if abs(math.sin(ang * 4)) < 0.38:
            return RED_PAINT  # spokes
        return CLEAR
    long = fh if face in ("north", "south") else fw if face in ("top", "bottom") and fw > 1 else fh
    k = j if face in ("north", "south") else (i if fw > 1 else j)
    return IRON if abs(k - (long - 1) / 2) < 2.0 else CLEAR


def cylinder(face, i, j, fw, fh, ax, ay):
    if face in ("top", "bottom"):
        return STEEL_HI
    if j == 0 or j == fh - 1:
        return BRASS
    return shade(STEEL, edge_dark(i, j, fw, fh, 0.82) * (0.95 + 0.1 * hnoise(ax, ay, 30)))


def glow_violet(face, i, j, fw, fh, ax, ay):
    flame = hnoise(i, j, 31)
    if face in ("top", "bottom"):
        return VIOLET_HI
    if flame > 0.7:
        return VIOLET_HI
    if flame < 0.25:
        return VIOLET_LO
    return mix(VIOLET, VIOLET_HI, j / max(1, fh - 1) * 0.5)


def headlamp(face, i, j, fw, fh, ax, ay):
    if face == "north":
        cx, cy = (fw - 1) / 2, (fh - 1) / 2
        return WARM_HI if math.hypot(i - cx, j - cy) < 1.2 else WARM
    return BRASS if (i + j) % 2 else BRASS_LO


MATERIALS = {
    "wood_dark": planks(WOOD_DARK, 3, 1),
    "deck": planks(WOOD_LIGHT, 2, 2),
    "hull_side": hull_side,
    "stern": stern,
    "brass": brass,
    "helm": helm,
    "canvas": canvas(2),
    "canvas_cap": canvas(2, emblem=True),
    "canvas_end": canvas_end,
    "gilt": gilt,
    "turbine": turbine,
    "nozzle": nozzle,
    "blade": blade,
    "fin": fin,
    "bowsprit": bowsprit,
    "glow_crystal": glow_crystal,
    "glow_lantern": glow_lantern,
    "iron_frame": iron_frame,
    "boiler": boiler,
    "door": door,
    "stack": stack,
    "cab": cab,
    "cab_front": cab_front,
    "roof": roof,
    "cowcatcher": cowcatcher,
    "red_beam": red_beam,
    "wheel": wheel,
    "cylinder": cylinder,
    "glow_violet": glow_violet,
    "headlamp": headlamp,
}

# Which material each part is painted in (by its name in the Kotlin)
AIRSHIP_PARTS = {
    "hull_base": "wood_dark", "bow_floor": "wood_dark", "bow_deck": "wood_dark",
    "hull_side_s": "hull_side", "hull_side_p": "hull_side", "bow_s": "hull_side", "bow_p": "hull_side",
    "stern": "stern", "deck": "deck",
    "keel": "brass", "stem": "brass", "rail_s": "brass", "rail_p": "brass", "rail_stern": "brass",
    "helm_post": "brass", "crystal_cradle": "brass", "env_keel": "brass",
    "strut_fs": "brass", "strut_fp": "brass", "strut_as": "brass", "strut_ap": "brass",
    "ring_s": "brass", "ring_p": "brass", "pylon_sf": "brass", "pylon_sa": "brass", "pylon_pf": "brass", "pylon_pa": "brass",
    "fan_s_x": "brass", "fan_s_y": "brass", "fan_p_x": "brass", "fan_p_y": "brass",
    "prop_shaft": "brass", "prop_mount": "brass", "prop_hub": "brass",
    "helm_wheel": "helm", "bowsprit": "bowsprit",
    "env_core": "canvas",
    "env_cap_top": "canvas_cap", "env_cap_bottom": "canvas_cap", "env_cap_s": "canvas_cap", "env_cap_p": "canvas_cap",
    "env_nose": "canvas_end", "env_tail": "canvas_end", "env_tip_n": "gilt", "env_tip_t": "gilt",
    "turbine_s": "turbine", "turbine_p": "turbine", "nozzle_s": "nozzle", "nozzle_p": "nozzle",
    "prop_blade_1": "blade", "prop_blade_2": "blade", "prop_blade_3": "blade", "prop_blade_4": "blade",
    "fin_top": "fin", "fin_s": "fin", "fin_p": "fin", "rudder_fin": "fin",
    "glow_crystal": "glow_crystal", "glow_core_s": "glow_crystal", "glow_core_p": "glow_crystal",
    "glow_lantern_s": "glow_lantern", "glow_lantern_p": "glow_lantern", "glow_lantern_bow": "glow_lantern",
}

LOCOMOTIVE_PARTS = {
    "frame": "iron_frame", "boiler": "boiler", "boiler_top": "boiler", "boiler_s": "boiler", "boiler_p": "boiler",
    "smokebox_door": "door", "stack": "stack",
    "stack_flare": "brass", "stack_rim": "brass", "dome": "brass", "buffer_s": "brass", "buffer_p": "brass",
    "pillar_fs": "brass", "pillar_fp": "brass", "pillar_as": "brass", "pillar_ap": "brass", "whistle": "brass",
    "rod_s": "brass", "rod_p": "brass",
    "buffer_beam": "red_beam", "cowcatcher_s": "cowcatcher", "cowcatcher_p": "cowcatcher",
    "cylinder_s": "cylinder", "cylinder_p": "cylinder",
    "cab_wall_s": "cab", "cab_wall_p": "cab", "cab_back": "cab", "cab_front": "cab_front", "roof": "roof",
    "wheel_s1": "wheel", "wheel_s2": "wheel", "wheel_s3": "wheel", "wheel_p1": "wheel", "wheel_p2": "wheel", "wheel_p3": "wheel",
    "pony_s": "wheel", "pony_p": "wheel",
    "glow_ley_core": "glow_violet", "glow_firebox": "glow_violet", "glow_headlamp": "headlamp",
}


# ---------------------------------------------------------------- painting a model's texture


def paint_texture(label, layer_names, layers, materials_by_part):
    for name in layer_names:
        if name not in layers:
            sys.exit(f"{label}: the Kotlin has no {name}()")
    width, height, _ = layers[layer_names[0]]
    parts = []
    for name in layer_names:
        w, h, ps = layers[name]
        if (w, h) != (width, height):
            sys.exit(f"{label}: {name} declares {w}x{h}, the others {width}x{height}")
        parts += ps
    problems = []
    owner = {}  # texel -> (material, part)
    for pname, u, v, w, h, d in parts:
        mat = materials_by_part.get(pname)
        if mat is None:
            problems.append(f"{pname}: no material given in this script")
            continue
        if u + 2 * (d + w) > width or v + d + h > height:
            problems.append(f"{pname}: its UV net ({u},{v}) {2 * (d + w)}x{d + h} runs off the {width}x{height} texture")
            continue
        for fname, (fx, fy, fw, fh) in faces(u, v, w, h, d).items():
            for y in range(fy, fy + fh):
                for x in range(fx, fx + fw):
                    prev = owner.get((x, y))
                    if prev and prev[0] != mat:
                        problems.append(f"{pname} ({mat}) and {prev[1]} ({prev[0]}) both use texel {x},{y}")
                    owner[(x, y)] = (mat, pname)
    if problems:
        seen = []
        for p in problems:
            if p not in seen:
                seen.append(p)
        sys.exit(f"{label}:\n  " + "\n  ".join(seen[:40]))
    pixels = [[(0, 0, 0, 0) for _ in range(width)] for _ in range(height)]
    for pname, u, v, w, h, d in parts:
        paint = MATERIALS[materials_by_part[pname]]
        for fname, (fx, fy, fw, fh) in faces(u, v, w, h, d).items():
            for j in range(fh):
                for i in range(fw):
                    c = paint(fname, i, j, fw, fh, fx + i, fy + j)
                    pixels[fy + j][fx + i] = c if c is not None else (0, 0, 0, 0)
    used = len(owner)
    print(f"{label}: {len(parts)} boxes, {used} of {width * height} texels used ({100 * used // (width * height)}%)")
    return width, height, pixels


# ---------------------------------------------------------------- item icons


class Canvas:
    def __init__(self, size=32):
        self.size = size
        self.px = [[None] * size for _ in range(size)]

    def set(self, x, y, c):
        if 0 <= x < self.size and 0 <= y < self.size:
            self.px[y][x] = c

    def rect(self, x0, y0, x1, y1, color_at):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                self.set(x, y, color_at(x, y))

    def ellipse(self, cx, cy, rx, ry, color_at):
        for y in range(self.size):
            for x in range(self.size):
                if ((x + 0.5 - cx) / rx) ** 2 + ((y + 0.5 - cy) / ry) ** 2 <= 1.0:
                    self.set(x, y, color_at(x, y))

    def disc(self, cx, cy, r, color_at):
        self.ellipse(cx, cy, r, r, color_at)

    def line(self, x0, y0, x1, y1, c):
        steps = max(abs(x1 - x0), abs(y1 - y0)) * 2 + 1
        for s in range(steps + 1):
            t = s / steps
            self.set(int(round(x0 + (x1 - x0) * t)), int(round(y0 + (y1 - y0) * t)), c)

    def outline(self, color):
        """A dark line round everything drawn, the way item sprites have one."""
        out = [row[:] for row in self.px]
        for y in range(self.size):
            for x in range(self.size):
                if self.px[y][x] is not None:
                    continue
                for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    nx, ny = x + dx, y + dy
                    if 0 <= nx < self.size and 0 <= ny < self.size and self.px[ny][nx] is not None:
                        out[y][x] = color
                        break
        self.px = out

    def pixels(self):
        return [[c if c is not None else (0, 0, 0, 0) for c in row] for row in self.px]


OUTLINE = rgb("#1e1714")


def airship_icon():
    cv = Canvas()
    # Rigging struts first, so the hull and the gasbag sit over their ends
    for x0, x1 in ((10, 12), (21, 19)):
        cv.line(x0, 21, x1, 15, BRASS_LO)
    # The gondola hull: a boat shape with a brass rail and portholes
    for y in range(20, 26):
        inset = max(0, y - 22)
        cv.rect(7 + inset + (1 if y == 20 else 0), y, 24 - inset, y, lambda x, yy: shade(WOOD_MID if yy < 24 else WOOD_DARK, 0.95 + 0.1 * hnoise(x, yy, 40)))
    cv.rect(7, 20, 24, 20, lambda x, y: BRASS)
    for x in (11, 15, 19):
        cv.set(x, 22, AMBER)
    cv.line(5, 19, 8, 21, BRASS)  # the bowsprit
    # Side turbine and its exhaust glow
    cv.rect(13, 23, 18, 24, lambda x, y: STEEL if y == 23 else STEEL_LO)
    cv.set(19, 23, CYAN)
    # The rear propeller
    cv.rect(26, 18, 26, 25, lambda x, y: BRASS)
    cv.rect(25, 21, 27, 22, lambda x, y: WOOD_LIGHT)
    cv.line(24, 21, 25, 21, BRASS_LO)
    # The gasbag: crimson and cream gores with gilt ends, and the tail fins
    cv.rect(26, 6, 28, 9, lambda x, y: CRIMSON if (x + y) % 2 else GOLD)
    cv.rect(26, 13, 28, 15, lambda x, y: CRIMSON if (x + y) % 2 else GOLD)
    cv.ellipse(15.5, 10.5, 13.0, 6.2, lambda x, y: shade(CRIMSON if (y // 2) % 2 == 0 else CREAM, 1.0 - 0.18 * abs(y - 10.5) / 6.2))
    cv.rect(3, 10, 3, 11, lambda x, y: GOLD)
    cv.rect(15, 5, 16, 16, lambda x, y: shade(GOLD, 0.95))  # the gilt belt round its middle
    cv.disc(9.5, 10.5, 1.6, lambda x, y: GOLD)  # the imperial crest
    cv.set(9, 10, CRIMSON_LO)
    for x in range(6, 25):
        if cv.px[6][x] is not None:
            cv.set(x, 6, shade(cv.px[6][x], 1.15))  # a highlight along its top
    cv.outline(OUTLINE)
    return cv.pixels()


def locomotive_icon():
    cv = Canvas()
    # Boiler, banded in brass
    cv.rect(6, 14, 19, 20, lambda x, y: BRASS if x in (9, 14, 19) else shade(BOILER, 1.2 if y == 15 else (0.8 if y == 20 else 1.0)))
    # Smokestack with its flare, the steam dome and the Ley core
    cv.rect(8, 8, 10, 13, lambda x, y: shade(IRON, 0.7 if y < 10 else 1.0))
    cv.rect(7, 6, 11, 7, lambda x, y: BRASS_HI if y == 6 else BRASS)
    cv.rect(13, 12, 15, 13, lambda x, y: BRASS)
    cv.rect(17, 12, 17, 13, lambda x, y: VIOLET_HI)
    # The cab: crimson walls with gilt lining, the glowing firebox window, a dark roof on brass pillars
    cv.rect(19, 9, 28, 9, lambda x, y: IRON)
    cv.rect(18, 8, 29, 8, lambda x, y: IRON_DARK)
    cv.rect(20, 10, 20, 13, lambda x, y: BRASS)
    cv.rect(27, 10, 27, 13, lambda x, y: BRASS)
    cv.rect(20, 14, 27, 21, lambda x, y: GOLD if x in (20, 27) or y in (14, 21) else CRIMSON)
    cv.rect(22, 15, 25, 17, lambda x, y: VIOLET if (x + y) % 2 else VIOLET_HI)
    # Headlamp, frame, buffer beam and cowcatcher
    cv.rect(5, 12, 6, 13, lambda x, y: WARM_HI)
    cv.rect(3, 21, 28, 22, lambda x, y: IRON_DARK)
    cv.rect(2, 20, 4, 21, lambda x, y: RED_PAINT)
    for k in range(4):
        cv.line(2 + k, 23 + k // 2, 5, 23 + k // 2, RED_PAINT)
    # Wheels: dark tyres, red spokes, brass hubs, and the coupling rod across them
    for cx in (10.5, 17.5, 24.5):
        cv.disc(cx, 25.5, 3.4, lambda x, y: IRON)
        cv.disc(cx, 25.5, 2.3, lambda x, y: RED_PAINT)
        cv.set(int(cx), 25, BRASS_HI)
    cv.disc(6.0, 26.5, 2.0, lambda x, y: IRON)
    cv.rect(10, 24, 24, 24, lambda x, y: BRASS)
    # Puffs of smoke over the stack
    cv.rect(10, 3, 11, 4, lambda x, y: rgb("#c8c8c8"))
    cv.rect(12, 1, 14, 2, lambda x, y: rgb("#e0e0e0"))
    cv.outline(OUTLINE)
    return cv.pixels()


# ---------------------------------------------------------------- JSON


def item_files(name):
    write_json(os.path.join(ASSETS, "models/item", name + ".json"), {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": "guildmark:item/" + name},
    })
    write_json(os.path.join(ASSETS, "items", name + ".json"), {
        "model": {"type": "minecraft:model", "model": "guildmark:item/" + name},
    })


def recipe(name, pattern, key):
    rows = set("".join(pattern)) - {" "}
    assert rows == set(key), f"{name}: pattern letters {sorted(rows)} vs key {sorted(key)}"
    write_json(os.path.join(DATA, "recipe", name + ".json"), {
        "type": "minecraft:crafting_shaped",
        "category": "misc",
        "key": key,
        "pattern": pattern,
        "result": {"count": 1, "id": "guildmark:" + name},
    })


def recipe_advancement(name, unlocked_by):
    criteria = {}
    for item in unlocked_by:
        criteria["has_" + item.split(":")[1]] = {
            "trigger": "minecraft:inventory_changed",
            "conditions": {"items": [{"items": item}]},
        }
    criteria["has_the_recipe"] = {
        "trigger": "minecraft:recipe_unlocked",
        "conditions": {"recipes": "guildmark:" + name},
    }
    write_json(os.path.join(DATA, "advancement/recipes/empire", name + ".json"), {
        "parent": "minecraft:recipes/root",
        "criteria": criteria,
        "requirements": [list(criteria)],
        "rewards": {"recipes": ["guildmark:" + name]},
    })


# ---------------------------------------------------------------- main


def main():
    layers = read_layers()
    for label, names, mats, out in (
        ("airship", ("createAirshipLayer", "createAirshipGlowLayer"), AIRSHIP_PARTS, "airship.png"),
        ("steam_locomotive", ("createLocomotiveLayer", "createLocomotiveGlowLayer"), LOCOMOTIVE_PARTS, "steam_locomotive.png"),
    ):
        named = {p[0] for n in names for p in layers.get(n, (0, 0, []))[2]}
        unused = sorted(set(mats) - named)
        if unused:
            sys.exit(f"{label}: materials given for parts the Kotlin doesn't have: {', '.join(unused)}")
        w, h, pixels = paint_texture(label, names, layers, mats)
        write_png(os.path.join(ASSETS, "textures/entity/empire", out), w, h, pixels)

    write_png(os.path.join(ASSETS, "textures/item/airship_kit.png"), 32, 32, airship_icon())
    write_png(os.path.join(ASSETS, "textures/item/locomotive_kit.png"), 32, 32, locomotive_icon())
    item_files("airship_kit")
    item_files("locomotive_kit")

    # Era IV: a gasbag of wool on chains, lifted by an Aether shard and driven by a starforged engine, over a wooden gondola
    recipe("airship_kit", ["WWW", "CAC", "PSP"], {
        "W": "#minecraft:wool",
        "C": "minecraft:iron_chain",
        "A": "guildmark:aether_shard",
        "P": "#minecraft:planks",
        "S": "guildmark:starforged_ingot",
    })
    # Era III: a tempered-steel boiler with a ward-alloy Ley firebox, on a minecart chassis with Aether-shard drive
    recipe("locomotive_kit", ["TTC", "TWP", "AMA"], {
        "T": "guildmark:tempered_steel",
        "C": "minecraft:iron_chain",
        "W": "guildmark:ward_alloy",
        "P": "#minecraft:planks",
        "A": "guildmark:aether_shard",
        "M": "minecraft:minecart",
    })
    recipe_advancement("airship_kit", ["guildmark:starforged_ingot", "guildmark:aether_shard"])
    recipe_advancement("locomotive_kit", ["guildmark:tempered_steel", "guildmark:ward_alloy"])
    print("wrote 4 PNGs and 8 JSON files")


if __name__ == "__main__":
    main()
