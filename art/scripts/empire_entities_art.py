#!/usr/bin/env python3
"""
The Empire's four bespoke creatures: their box models and their 64x64 skins, from one definition.

    python3 -B art/scripts/empire_entities_art.py                 paints the skins and glow maps, and checks that the
                                                                  Kotlin layers in EmpireEntityClient.kt still match
    python3 -B art/scripts/empire_entities_art.py --kotlin        also rewrites those Kotlin layers from the models here
    python3 -B art/scripts/empire_entities_art.py --preview DIR   also renders a front/back preview sheet per creature

The creatures (entity/ and client/entity/EmpireEntityClient.kt):

  ward_golem     A Consecrated Civic Ward-Golem: a brass-and-steel sentinel with broad pauldrons, a crested helm, a
                 glowing gold rune core in its chest and heavy gauntlets.
  rival_marshal  A rival power's Marshal: blackened plate, a crested helm, a crimson cape, a halberd, a tower shield and
                 a war-banner on its back in one of four doctrine liveries (banner_0..banner_3: Iron Hounds, Scarlet
                 Ledger, Gilded Stag, Ashen Crows; the model shows only the one its doctrine asks for).
  abyss_warden   A Stratified Abyss Layer Warden: a hunched, horned deepslate-and-voidstone colossus with a hollow
                 ribcage round a burning soul core and two massive club arms. Its glow is painted near-white, and the
                 renderer tints it by the layer it guards.
  rift_archon    The Archon of the Fractured Rift: a levitating sovereign in an armoured robe, a crowned void face,
                 twin conduit staves, a spinning halo and four crystal wings that orbit it.

Every cube is box-UV mapped (modelkit's layout). A left limb is the right one mirrored and shares its UV, so it is
painted once. The skins land in textures/entity/empire/<name>.png, the glow maps (drawn with RenderTypes.eyes) in
<name>_glow.png. The Kotlin layer of each model sits between `// <generated NAME>` and `// </generated NAME>` in
EmpireEntityClient.kt; a model edited here is only right in game once --kotlin has been run.
"""
import argparse
import math
import os
import random
import sys

sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from modelkit import Cube, Part, Model, FACE_LIGHT  # noqa: E402
from PIL import Image  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(HERE))
TEX_DIR = os.path.join(ROOT, 'src', 'main', 'resources', 'assets', 'guildmark', 'textures', 'entity', 'empire')
KOTLIN = os.path.join(ROOT, 'src', 'main', 'kotlin', 'io', 'github', 'vaspyyy', 'guildmark', 'client', 'entity',
                      'EmpireEntityClient.kt')
SIZE = 64

R = random.Random(1)


# ---------------------------------------------------------------- colour helpers

def clamp(v):
    return max(0, min(255, int(round(v))))


def sh(col, k):
    """[col] lightened (or darkened, for negative [k]) by [k], opaque."""
    return (clamp(col[0] + k), clamp(col[1] + k), clamp(col[2] + k), 255)


def mix(a, b, t):
    return tuple(clamp(a[i] * (1 - t) + b[i] * t) for i in range(3)) + (255,)


def glow(col, a=255):
    return (col[0], col[1], col[2], a)


# ---------------------------------------------------------------- painters
# A painter is p(img, face, x, y, w, h), as modelkit has them: it paints one face of a cube, whose pixels are the
# rect (x, y, w, h) of the texture. For the side faces the top row is the cube's top; the front face's left column is
# the creature's right side (-x), as you'd see it facing the creature.

def surface(fn):
    """A painter from fn(face, i, j, w, h) -> colour or None (None leaves the pixel as it is)."""
    def p(img, face, x, y, w, h):
        for j in range(h):
            for i in range(w):
                c = fn(face, i, j, w, h)
                if c is not None:
                    img.putpixel((x + i, y + j), c)
    return p


def stack(*painters):
    def p(img, face, x, y, w, h):
        for q in painters:
            if q is not None:
                q(img, face, x, y, w, h)
    return p


def on(faces, fn):
    """Paints fn(i, j, w, h) -> colour or None, on [faces] only."""
    faces = set(faces.split()) if isinstance(faces, str) else set(faces)
    return surface(lambda face, i, j, w, h: fn(i, j, w, h) if face in faces else None)


def metal(base, noise=4, bevel=True, rim=None, rivet=None, brushed=False, bands=None):
    """Plate: a little grain, the top and left edges catching light and the bottom and right in shadow, an optional
    rim colour round each face, rivets in the corners and [bands], {row: colour}, across the side faces."""
    def fn(face, i, j, w, h):
        k = FACE_LIGHT[face] + R.randint(-noise, noise)
        if brushed:
            k += ((i * 5 + j * 2) % 4) - 1.5
        c = base
        side = face not in ('top', 'bottom')
        if bands and side:
            for at, col in bands.items():
                if (at if at >= 0 else h + at) == j:
                    c = col
        if rim is not None and w > 2 and h > 2 and (i in (0, w - 1) or j in (0, h - 1)):
            c = rim
        if bevel and w > 1 and h > 1:
            if j == 0 or i == 0:
                k += 13
            elif j == h - 1 or i == w - 1:
                k -= 15
        if rivet is not None and w >= 5 and h >= 5 and i in (1, w - 2) and j in (1, h - 2):
            c, k = rivet, k + 12
        return sh(c, k)
    return surface(fn)


def cloth(base, noise=3, fold=4, hem=None, hem_rows=1, inner=None):
    """Hanging cloth: soft vertical folds every [fold] pixels, a [hem] along the bottom, the [inner] face darker."""
    def fn(face, i, j, w, h):
        k = FACE_LIGHT[face] + R.randint(-noise, noise)
        k += 9 * math.sin((i / max(1, fold)) * math.pi * 2.0) if face in ('front', 'back') else 0
        c = base
        if inner is not None and face == inner:
            c = sh(base, -26)
        if hem is not None and face not in ('top', 'bottom') and j >= h - hem_rows:
            c = hem
        return sh(c, k)
    return surface(fn)


def stone(base, dark, light, noise=6, strata=3, seed=0):
    """Rough stone: blotchy grain, darker strata every [strata] rows, a lit top edge."""
    rnd = random.Random(seed)
    def fn(face, i, j, w, h):
        k = FACE_LIGHT[face] + rnd.randint(-noise, noise)
        c = base
        if face not in ('top', 'bottom') and strata and (j % strata) == strata - 1 and rnd.random() < 0.75:
            c = dark
        elif rnd.random() < 0.08:
            c = light
        elif rnd.random() < 0.08:
            c = dark
        if j == 0 and face not in ('top', 'bottom'):
            k += 10
        return sh(c, k)
    return surface(fn)


def crack_mask(w, h, seed, count=2, length=None):
    """A few wandering cracks over a w x h face, as a set of (i, j)."""
    rnd = random.Random(seed)
    cells = set()
    for _ in range(count):
        i, j = rnd.randrange(w), rnd.randrange(max(1, h // 3))
        for _ in range(length or max(3, h)):
            cells.add((i, j))
            j += 1
            i += rnd.choice((-1, 0, 0, 1))
            if not (0 <= i < w and 0 <= j < h):
                break
    return cells


def cracks(dark, faces, seed, count=2):
    """Dark cracks on [faces]; the glow map's [glow_cracks] lights the same pixels."""
    faces = set(faces.split())
    cache = {}
    def fn(face, i, j, w, h):
        if face not in faces:
            return None
        key = (face, w, h)
        if key not in cache:
            cache[key] = crack_mask(w, h, seed + len(cache) * 31, count)
        return dark if (i, j) in cache[key] else None
    return surface(fn)


def glow_cracks(col, faces, seed, count=2, halo=None):
    faces = set(faces.split())
    cache = {}
    def fn(face, i, j, w, h):
        if face not in faces:
            return None
        key = (face, w, h)
        if key not in cache:
            cache[key] = crack_mask(w, h, seed + len(cache) * 31, count)
        cells = cache[key]
        if (i, j) in cells:
            return glow(col)
        if halo and any((i + di, j + dj) in cells for di, dj in ((1, 0), (-1, 0), (0, 1), (0, -1))):
            return glow(halo)
        return None
    return surface(fn)


def pixels(rows, palette, faces, anchor='center'):
    """Pixel art (a list of strings, '.' clear) placed on [faces], centred (or at [anchor] 'top')."""
    faces = set(faces.split())
    gh, gw = len(rows), max(len(r) for r in rows)
    def fn(face, i, j, w, h):
        if face not in faces:
            return None
        ox = (w - gw) // 2
        oy = (h - gh) // 2 if anchor == 'center' else 0
        a, b = i - ox, j - oy
        if 0 <= b < gh and 0 <= a < len(rows[b]):
            ch = rows[b][a]
            if ch != '.' and ch in palette:
                c = palette[ch]
                return c if len(c) == 4 else sh(c, FACE_LIGHT[face] // 2 + R.randint(-2, 2))
        return None
    return surface(fn)


def gradient(top, bottom, noise=3, faces=None):
    faces = set(faces.split()) if faces else None
    def fn(face, i, j, w, h):
        if faces is not None and face not in faces:
            return None
        t = j / max(1, h - 1) if face not in ('top', 'bottom') else 0.0
        return sh(mix(top, bottom, t), FACE_LIGHT[face] // 2 + R.randint(-noise, noise))
    return surface(fn)


def solid_glow(col, faces=None, edge=None):
    faces = set(faces.split()) if faces else None
    def fn(face, i, j, w, h):
        if faces is not None and face not in faces:
            return None
        if edge is not None and (i in (0, w - 1) or j in (0, h - 1)):
            return glow(edge)
        return glow(col)
    return surface(fn)


# ---------------------------------------------------------------- cubes

def C(origin, size, paint, lit=None, name=None):
    """A cube with its [paint] and, if it glows, the painter of its glow map [lit]."""
    c = Cube(origin, size, paint, name=name)
    c.lit = lit
    c.share = None
    return c


def mirrored(src, origin=None, name=None):
    """[src] mirrored across x (a left limb from a right one), sharing its UV: painted once."""
    x, y, z = src.origin
    w = src.size[0]
    c = Cube(origin or (-x - w, y, z), src.size, None, mirror=True, name=name)
    c.lit = None
    c.share = src
    return c


def again(src, origin, name=None):
    """Another cube the same size as [src], somewhere else, sharing its UV."""
    c = Cube(origin, src.size, None, name=name)
    c.lit = None
    c.share = src
    return c


# ---------------------------------------------------------------- packing

def _skyline(cubes, w, h):
    """Bottom-left skyline placement of [cubes] in that order: {cube: (u, v)}, or None if they don't fit."""
    sky = [0] * w
    out = {}
    for c in cubes:
        fw, fh = c.footprint()
        best = None
        for x in range(0, w - fw + 1):
            y = max(sky[x:x + fw])
            if y + fh <= h and (best is None or y + fh < best[1] + fh or (y == best[1] and x < best[0])):
                best = (x, y)
        if best is None:
            return None
        x, y = best
        out[c] = (x, y)
        for i in range(x, x + fw):
            sky[i] = y + fh
    return out


def pack(model):
    """Packs the box UV of every cube that doesn't share another's: tries a few orders (tallest, widest, largest
    first, then shuffles from a fixed seed) and keeps the first that fits. The rest take their source's UV."""
    own = [c for c in model.all_cubes() if c.share is None]
    orders = [
        sorted(own, key=lambda c: (-c.footprint()[1], -c.footprint()[0])),
        sorted(own, key=lambda c: (-c.footprint()[0], -c.footprint()[1])),
        sorted(own, key=lambda c: -c.footprint()[0] * c.footprint()[1]),
    ]
    shuffler = random.Random(model.name)
    for _ in range(400):
        o = list(orders[0])
        shuffler.shuffle(o)
        orders.append(o)
    placed = None
    for o in orders:
        placed = _skyline(o, model.tex_w, model.tex_h)
        if placed is not None:
            break
    if placed is None:
        raise SystemExit(f'{model.name}: the cubes do not fit in {model.tex_w}x{model.tex_h}')
    for c, uv in placed.items():
        c.uv = uv
    for c in model.all_cubes():
        if c.share is not None:
            c.uv = c.share.uv
    # No two cubes may paint the same pixel
    seen = {}
    for c in own:
        for face, (x, y, w, h) in c.rects().items():
            for j in range(y, y + h):
                for i in range(x, x + w):
                    if (i, j) in seen and seen[(i, j)] is not c:
                        raise SystemExit(f'{model.name}: UV overlap at {i},{j}')
                    seen[(i, j)] = c
    return len(seen) / float(model.tex_w * model.tex_h)


def paint(model):
    tex = Image.new('RGBA', (model.tex_w, model.tex_h), (0, 0, 0, 0))
    lit = Image.new('RGBA', (model.tex_w, model.tex_h), (0, 0, 0, 0))
    for c in model.all_cubes():
        if c.share is not None:
            continue
        for face, (x, y, w, h) in c.rects().items():
            if c.paint is not None:
                c.paint(tex, face, x, y, w, h)
            if c.lit is not None:
                c.lit(lit, face, x, y, w, h)
    return tex, lit


# ================================================================ 1. Ward-Golem

def ward_golem():
    STEEL = (138, 144, 156); STEEL_D = (86, 90, 102); STEEL_L = (178, 184, 196)
    BRASS = (190, 146, 64); BRASS_D = (128, 92, 38); BRASS_L = (232, 192, 104)
    GAP = (34, 30, 28); EMBER = (120, 84, 30)
    GOLD = (255, 214, 112); GOLD_HI = (255, 246, 200); AMBER = (255, 170, 60)

    thigh = C((-2.5, 0, -2.5), (5, 6, 5), metal(STEEL_D, bands={1: BRASS, 4: BRASS_D}))
    boot = C((-3, 5, -3), (6, 6, 6), stack(
        metal(STEEL, rim=BRASS_D, rivet=BRASS_L),
        on('front', lambda i, j, w, h: sh(GAP, 0) if j == h - 2 and 0 < i < w - 1 and i % 2 else None)))

    hips = C((-5, -4, -3), (10, 4, 6), stack(
        metal(BRASS, bands={0: BRASS_L}),
        on('front back left right', lambda i, j, w, h: sh(GAP, 4) if i % 3 == 2 and j > 0 else None)))

    def chest_front(i, j, w, h):
        cx, cy = (w - 1) / 2.0, 3.5
        d = math.hypot(i - cx, (j - cy) * 1.1)
        if 3.2 < d < 4.4:
            return sh(BRASS_L if (i + j) % 2 else BRASS, 0)
        if abs(i - cx) < 0.6 and j > 7:
            return sh(BRASS_D, 0)
        return None

    def chest_back(i, j, w, h):
        if 2 <= j <= 7 and 3 <= i <= w - 4 and j % 2 == 0:
            return sh(GAP, 0)
        return None

    chest = C((-7, -14, -4.5), (14, 10, 9), stack(
        metal(STEEL, rim=BRASS_D, brushed=True),
        on('front', chest_front),
        on('back', chest_back),
        on('top', lambda i, j, w, h: sh(STEEL_L, R.randint(-4, 4)) if 0 < j < h - 1 and 0 < i < w - 1 else None)),
        lit=on('back', lambda i, j, w, h: glow(AMBER, 255) if 2 <= j <= 7 and 3 <= i <= w - 4 and j % 2 == 0 else None))

    RUNE_ROWS = ['.#.#.', '#####', '.###.', '#####', '.#.#.']
    core = C((-2, -12, -5.5), (4, 4, 1), stack(
        metal(BRASS_D, bevel=False),
        on('front', lambda i, j, w, h: sh(EMBER, 0))),
        lit=stack(
            on('front', lambda i, j, w, h: glow(GOLD_HI if (1 <= i <= 2 and 1 <= j <= 2) else GOLD)),
            on('left right top bottom', lambda i, j, w, h: glow(AMBER, 255))))

    vent = C((-3, -13, 4.5), (6, 5, 2), stack(
        metal(BRASS, rim=BRASS_D),
        on('back', lambda i, j, w, h: sh(GAP, 0) if j in (1, 3) and 0 < i < w - 1 else None)),
        lit=on('back', lambda i, j, w, h: glow(AMBER) if j in (1, 3) and 0 < i < w - 1 else None))

    def visor(i, j, w, h):
        if j == 2 and 0 < i < w - 1:
            return (26, 20, 16, 255)
        if j >= 3 and i in (w // 2 - 1, w // 2) and j < h - 1:
            return (26, 20, 16, 255)
        if j == 1:
            return sh(BRASS, 0)
        return None

    helm = C((-3, -6, -3), (6, 6, 6), stack(
        metal(STEEL, rivet=None),
        on('front', visor),
        on('left right', lambda i, j, w, h: sh(BRASS_D, 0) if j == 1 else None),
        on('back', lambda i, j, w, h: sh(BRASS_D, 0) if j == 1 else None)),
        lit=on('front', lambda i, j, w, h: glow(GOLD_HI if i in (1, w - 2) else GOLD) if j == 2 and 0 < i < w - 1 else None))
    crest = C((-0.5, -9, -3.5), (1, 3, 7), gradient(BRASS_L, BRASS_D, faces=None))

    upper = C((-3, -1, -2.5), (5, 8, 5), metal(STEEL_D, bands={2: BRASS_D, 6: BRASS}))
    gauntlet = C((-3.5, 7, -3), (6, 8, 6), stack(
        metal(STEEL, rim=BRASS_D),
        on('front', lambda i, j, w, h: sh(BRASS_L if i % 2 else BRASS, 0) if j >= h - 3 else None),
        on('bottom', lambda i, j, w, h: sh(GAP, 10) if (i + j) % 2 else None),
        on('right', lambda i, j, w, h: (40, 30, 18, 255) if i == w // 2 and 1 < j < h - 3 else None)),
        lit=on('right', lambda i, j, w, h: glow(GOLD) if i == w // 2 and 1 < j < h - 3 else None))

    def pauldron_top(i, j, w, h):
        cx, cy = (w - 1) / 2.0, (h - 1) / 2.0
        return sh(BRASS_L, 0) if abs(math.hypot(i - cx, j - cy) - 1.6) < 0.6 else None

    pauldron = C((-5, -3, -3.5), (7, 5, 7), stack(
        metal(BRASS, rim=STEEL_D, rivet=STEEL_L),
        on('top', pauldron_top)))

    right_arm = Part('right_arm', pivot=(-8.5, -12, 0), cubes=[upper, gauntlet], children=[
        Part('r_pauldron', pivot=(0, 0, 0), rot=(0, 0, -12), cubes=[pauldron])])
    left_arm = Part('left_arm', pivot=(8.5, -12, 0), cubes=[mirrored(upper), mirrored(gauntlet)], children=[
        Part('l_pauldron', pivot=(0, 0, 0), rot=(0, 0, 12), cubes=[mirrored(pauldron)])])
    head = Part('head', pivot=(0, -14, -1), cubes=[helm, crest])
    body = Part('body', pivot=(0, 13, 0), cubes=[hips, chest, core, vent], children=[head, right_arm, left_arm])
    right_leg = Part('right_leg', pivot=(-3.2, 13, 0), cubes=[thigh, boot])
    left_leg = Part('left_leg', pivot=(3.2, 13, 0), cubes=[mirrored(thigh), mirrored(boot)])
    return Model('ward_golem', SIZE, SIZE, [body, right_leg, left_leg])


# ================================================================ 2. Rival Marshal

DOCTRINES = [
    # field, border, emblem colour, emblem
    ('iron_hounds', (64, 80, 108), (150, 154, 166), (214, 218, 226),
     ['..##', '.###', '####', '.##.', '.#..']),
    ('scarlet_ledger', (164, 30, 40), (206, 162, 72), (238, 196, 92),
     ['.##.', '#..#', '#..#', '.##.', '####']),
    ('gilded_stag', (38, 88, 52), (206, 162, 72), (238, 200, 98),
     ['#..#', '#..#', '.##.', '.##.', '.##.']),
    ('ashen_crows', (112, 110, 106), (30, 30, 34), (24, 22, 28),
     ['.#..', '###.', '.###', '..##', '.#.#']),
]


def rival_marshal():
    PLATE = (68, 70, 80); PLATE_D = (42, 44, 52); PLATE_L = (108, 112, 126)
    GOLD = (198, 156, 70); GOLD_D = (132, 98, 40)
    CRIMSON = (140, 30, 36); CRIMSON_D = (90, 18, 24)
    LEATHER = (86, 60, 38); WOOD = (112, 80, 48); BLADE = (180, 188, 200); BLADE_HI = (226, 232, 240)
    SLIT = (22, 16, 16, 255); EYE = (255, 112, 52)

    def visor(i, j, w, h):
        if j == 3 and 0 < i < w - 1:
            return SLIT
        if j == 1:
            return sh(GOLD, 0)
        if j >= 5 and i % 2 == 1 and 0 < i < w - 1 and j < h - 1:
            return sh(PLATE_D, -6)
        if i == w // 2 and 1 < j < h - 1 and j != 3:
            return sh(GOLD_D, 0)
        return None

    helm = C((-3.5, -7, -3.5), (7, 7, 7), stack(
        metal(PLATE, rivet=None),
        on('front', visor),
        on('left right back', lambda i, j, w, h: sh(GOLD_D, 0) if j == 1 else None)),
        lit=on('front', lambda i, j, w, h: glow(EYE if i in (2, w - 3) else (170, 60, 30)) if j == 3 and 0 < i < w - 1 else None))
    crest = C((-0.5, -10, -4), (1, 3, 8), cloth(CRIMSON, fold=2))

    def torso_front(i, j, w, h):
        if j in (8, 9):
            return sh(GOLD, 6) if j == 8 and i in (3, 4) else sh(LEATHER, 0)
        if 1 <= j <= 5 and abs(i - (w - 1) / 2.0) <= (j - 0.5) * 0.7 and abs(i - (w - 1) / 2.0) >= (j - 1.5) * 0.7:
            return sh(GOLD, 0)
        if j >= 10:
            return sh(PLATE_D if i % 3 == 0 else PLATE, 0)
        return None

    torso = C((-4, 0, -2), (8, 12, 4), stack(
        metal(PLATE, rim=GOLD_D, brushed=True),
        on('front', torso_front),
        on('back left right', lambda i, j, w, h: sh(LEATHER, 0) if j in (8, 9) else None)))
    cape = C((-4, 0, 0), (8, 16, 1), cloth(CRIMSON, fold=3, hem=GOLD, inner='front'))

    pole = C((-0.5, -16, -0.5), (1, 25, 1), metal(WOOD, bevel=False, bands={0: GOLD, 24: GOLD}))
    crossbar = C((-3.5, -15.5, -0.5), (7, 1, 1), metal(GOLD, bevel=False))

    banners = []
    for n, (name, field, border, ink, emblem) in enumerate(DOCTRINES):
        def cloth_face(i, j, w, h, field=field, border=border):
            if i in (0, w - 1) or j == 0:
                return sh(border, 0)
            if j == h - 1:
                return sh(border, -10) if i % 2 == 0 else None
            return sh(field, 6 * math.sin(i * 1.6) + R.randint(-3, 3))
        banners.append(C((-3, 0, -0.5), (6, 8, 1), stack(
            surface(lambda face, i, j, w, h, field=field: sh(field, FACE_LIGHT[face])),
            on('front back', cloth_face),
            pixels(emblem, {'#': ink}, 'front back'))))

    arm = C((-3, -2, -2), (4, 12, 4), metal(PLATE, bands={5: GOLD_D, 6: PLATE_L, 9: PLATE_D, 10: PLATE_D, 11: PLATE_D}))
    pauldron = C((-4.5, -3, -3), (6, 4, 6), stack(
        metal(PLATE_L, rim=GOLD, rivet=GOLD),
        on('front back left right', lambda i, j, w, h: sh(PLATE_D, 0) if j == 2 and 0 < i < w - 1 else None)))

    # The halberd is built along +y from the fist (the blade end at +y, its axe blade toward +z) and turned upright
    shaft = C((-0.5, -8, -0.5), (1, 24, 1), metal(WOOD, bevel=False, bands={7: LEATHER, 8: LEATHER, 9: LEATHER, 10: LEATHER}))
    blade = C((-0.5, 11, 0.5), (1, 5, 3), stack(
        metal(BLADE, bevel=False),
        on('left right', lambda i, j, w, h: sh(BLADE_HI, 0) if i == w - 1 else None)))
    tip = C((-0.5, 16, -0.5), (1, 4, 1), gradient(BLADE_HI, BLADE))
    hook = C((-0.5, 12, -2.5), (1, 2, 2), metal(PLATE_L, bevel=False))

    def shield_face(i, j, w, h):
        if i in (0, w - 1) or j in (0, h - 1):
            return sh(GOLD, 0)
        if i == w // 2 or j == h // 2 - 1:
            return sh(GOLD_D, 0)
        return sh(CRIMSON if (i < w // 2) == (j < h // 2 - 1) else CRIMSON_D, R.randint(-3, 3))

    shield = C((0, -5, -4), (1, 11, 8), stack(metal(PLATE_D), on('left', shield_face)))
    boss = C((1, -1.5, -1.5), (1, 3, 3), metal(GOLD, rim=GOLD_D))

    leg = C((-2, 0, -2), (4, 12, 4), stack(
        metal(PLATE, bands={4: PLATE_L, 5: GOLD_D, 10: PLATE_D, 11: PLATE_D}),
        on('front', lambda i, j, w, h: sh(PLATE_L, 8) if j == 4 and 0 < i < w - 1 else None)))

    banner_parts = [Part(f'banner_{n}', pivot=(0, 0, 0), cubes=[b]) for n, b in enumerate(banners)]
    standard = Part('standard', pivot=(4.6, 1, 3.6), rot=(-6, 0, 0), cubes=[pole, crossbar], children=[
        Part('banner', pivot=(0, -15, 0), children=banner_parts)])
    body = Part('body', pivot=(0, 0, 0), cubes=[torso], children=[
        Part('cape', pivot=(0, 0.5, 2.2), rot=(6, 0, 0), cubes=[cape]), standard])
    head = Part('head', pivot=(0, 0, 0), cubes=[helm, crest])
    right_arm = Part('right_arm', pivot=(-5, 2, 0), cubes=[arm], children=[
        Part('r_pauldron', rot=(0, 0, -8), cubes=[pauldron]),
        Part('halberd', pivot=(-1, 10, 0), rot=(-165, 0, 0), cubes=[shaft, blade, tip, hook])])
    left_arm = Part('left_arm', pivot=(5, 2, 0), cubes=[mirrored(arm)], children=[
        Part('l_pauldron', rot=(0, 0, 8), cubes=[mirrored(pauldron)]),
        Part('shield', pivot=(2.2, 6, 0), cubes=[shield, boss])])
    right_leg = Part('right_leg', pivot=(-1.9, 12, 0), cubes=[leg])
    left_leg = Part('left_leg', pivot=(1.9, 12, 0), cubes=[mirrored(leg)])
    return Model('rival_marshal', SIZE, SIZE, [head, body, right_arm, left_arm, right_leg, left_leg])


# ================================================================ 3. Abyss Warden

def abyss_warden():
    DEEP = (82, 82, 94); DEEP_D = (50, 50, 62); DEEP_L = (112, 112, 126)
    VOID = (44, 28, 62); VOID_D = (26, 16, 38); VOID_L = (70, 48, 96)
    BONE = (150, 144, 156); BONE_D = (104, 98, 112)
    CRACK = (18, 12, 26, 255)
    LIGHT = (214, 246, 255); LIGHT_HI = (255, 255, 255); HALO = (90, 120, 140)

    leg = C((-2.5, 0, -2.5), (5, 9, 5), stack(
        stone(DEEP, DEEP_D, DEEP_L, seed=11),
        cracks(CRACK, 'front left right', 21, 1)),
        lit=glow_cracks(LIGHT, 'front left right', 21, 1))
    pelvis = C((-5, -3, -3), (10, 3, 6), metal(VOID, rim=DEEP_D, noise=5))

    def bricks(i, j, w, h):
        if j % 3 == 2:
            return sh(DEEP_D, -4)
        if (i + (3 if (j // 3) % 2 else 0)) % 6 == 5:
            return sh(DEEP_D, 0)
        return None

    back = C((-6, -14, 1), (12, 11, 3), stack(
        stone(DEEP, DEEP_D, DEEP_L, strata=0, seed=12),
        on('front back', bricks),
        cracks(CRACK, 'back', 22, 2)),
        lit=stack(
            glow_cracks(LIGHT, 'back', 22, 2),
            on('front', lambda i, j, w, h: glow(HALO) if 3 <= i <= w - 4 and 2 <= j <= h - 4 else None)))
    rib_wall = C((-7, -13, -4), (1, 10, 5), stack(
        metal(BONE_D, noise=5),
        on('left right', lambda i, j, w, h: sh(VOID_D, 0) if j % 3 == 2 else None)))
    rib = C((-6, -12, -4.5), (12, 1, 1), metal(BONE, noise=5, bevel=False))
    sternum = C((-1, -13, -5), (2, 9, 1), metal(BONE, noise=4))

    def core_face(i, j, w, h):
        return glow(LIGHT_HI if (i, j) in ((1, 1), (2, 2), (1, 2), (2, 1)) else LIGHT)

    core = C((-2, -11.5, -2.5), (4, 4, 4), metal((120, 200, 220), bevel=False),
             lit=surface(lambda face, i, j, w, h: core_face(i, j, w, h)))

    def yoke_top(i, j, w, h):
        return sh(DEEP_L, 10) if (i * 7 + j * 3) % 5 == 0 else None

    yoke = C((-8, -17, -3.5), (16, 4, 7), stack(
        stone(DEEP, DEEP_D, DEEP_L, strata=2, seed=13),
        on('top', yoke_top),
        cracks(CRACK, 'front back', 23, 2)),
        lit=glow_cracks(LIGHT, 'front back', 23, 2, halo=HALO))

    def face_front(i, j, w, h):
        if j == 2 and i in (1, 4):
            return (10, 8, 14, 255)
        if j == 4 and 0 < i < w - 1:
            return sh(VOID_D, 0) if i % 2 else sh(BONE_D, 0)
        if j == 1 and 0 < i < w - 1:
            return sh(DEEP_D, -6)
        return None

    skull = C((-3, -5, -4), (6, 6, 6), stack(
        stone(VOID, VOID_D, VOID_L, strata=0, seed=14),
        on('front', face_front)),
        lit=on('front', lambda i, j, w, h: glow(LIGHT_HI) if j == 2 and i in (1, 4) else (glow(HALO) if j in (1, 3) and i in (1, 4) else None)))
    horn = C((-1, -1, 0), (2, 2, 5), stack(
        metal(VOID_D, noise=4),
        on('top left right', lambda i, j, w, h: sh(VOID_L, 0) if (i + j) % 3 == 0 else None)))
    horn_tip = C((-0.5, -0.5, 4.5), (1, 1, 3), gradient(BONE_D, BONE))

    upper = C((-3, -1, -2.5), (5, 9, 5), stack(
        stone(DEEP, DEEP_D, DEEP_L, seed=15),
        cracks(CRACK, 'right front', 25, 1)),
        lit=glow_cracks(LIGHT, 'right front', 25, 1))

    def club_bands(i, j, w, h):
        return sh(DEEP_L, 0) if j in (1, 2) else (sh(DEEP_D, 0) if j == 3 else None)

    club = C((-4, 7, -3.5), (7, 10, 7), stack(
        stone(VOID, VOID_D, VOID_L, strata=4, seed=16),
        on('front back left right', club_bands),
        on('bottom', lambda i, j, w, h: sh(VOID_L, 14) if (i + j) % 2 == 0 else None),
        cracks(CRACK, 'front right left back', 26, 1)),
        lit=glow_cracks(LIGHT, 'front right left back', 26, 1, halo=HALO))
    spike = C((-5, 10, -1), (1, 2, 2), gradient(BONE, BONE_D))

    ribs = [rib, again(rib, (-6, -9.5, -4.5)), again(rib, (-6, -7, -4.5))]
    head = Part('head', pivot=(0, -16, -3), rot=(-8, 0, 0), cubes=[skull], children=[
        Part('horn_r', pivot=(-3, -4, -2), rot=(30, -40, 10), cubes=[horn, horn_tip]),
        Part('horn_l', pivot=(3, -4, -2), rot=(30, 40, -10), cubes=[mirrored(horn), mirrored(horn_tip)])])
    right_arm = Part('right_arm', pivot=(-9.5, -14, 0), cubes=[upper, club, spike, again(spike, (-5, 14, 0))])
    left_arm = Part('left_arm', pivot=(9.5, -14, 0), cubes=[mirrored(upper), mirrored(club), mirrored(spike),
                                                             mirrored(spike, (4, 14, 0))])
    body = Part('body', pivot=(0, 15, 0), rot=(12, 0, 0),
                cubes=[pelvis, back, rib_wall, mirrored(rib_wall), *ribs, sternum, core, yoke],
                children=[head, right_arm, left_arm])
    right_leg = Part('right_leg', pivot=(-3.5, 15, 0), cubes=[leg])
    left_leg = Part('left_leg', pivot=(3.5, 15, 0), cubes=[mirrored(leg)])
    return Model('abyss_warden', SIZE, SIZE, [body, right_leg, left_leg])


# ================================================================ 4. Rift Archon

def rift_archon():
    ROBE = (60, 30, 94); ROBE_D = (36, 16, 60); ROBE_L = (88, 50, 128)
    GOLD = (216, 172, 80); GOLD_D = (150, 112, 44)
    SILVER = (178, 180, 198); SILVER_D = (118, 120, 142)
    VOIDK = (12, 6, 20, 255)
    MAGENTA = (255, 96, 232); MAGENTA_HI = (255, 214, 250); CYAN = (120, 240, 255); CYAN_HI = (226, 252, 255)
    STAR = (200, 180, 255)
    rnd = random.Random(44)
    stars = {}

    def starry(face, w, h):
        """A few star specks scattered over a face of this size (the same for every face of that size)."""
        return stars.setdefault((face, w, h), {(rnd.randrange(w), rnd.randrange(h)) for _ in range(max(1, w * h // 22))})

    def robe_paint(rows_hem):
        def fn(face, i, j, w, h):
            if face in ('front', 'back', 'left', 'right'):
                if j >= h - rows_hem:
                    return sh(GOLD if j == h - rows_hem else GOLD_D, R.randint(-3, 3))
                if face == 'front' and i in (w // 2 - 1, w // 2):
                    return sh(GOLD_D, 0)
                if (i, j) in starry(face, w, h):
                    return sh(STAR, 0)
            return None
        return fn

    def robe_lit(rows_hem):
        def fn(face, i, j, w, h):
            if face in ('front', 'back', 'left', 'right'):
                if j == h - rows_hem - 1 and i % 2 == 0:
                    return glow(MAGENTA, 255)
                if j < h - rows_hem and not (face == 'front' and i in (w // 2 - 1, w // 2)) and (i, j) in starry(face, w, h):
                    return glow((150, 120, 220))
            return None
        return fn

    robe_lower = C((-5.5, 4, -4), (11, 8, 8), stack(cloth(ROBE, fold=4), surface(robe_paint(2))), lit=surface(robe_lit(2)))
    robe_upper = C((-4.5, -2, -3), (9, 6, 6), stack(cloth(ROBE_L, fold=3), surface(robe_paint(1))), lit=surface(robe_lit(1)))

    def breast(i, j, w, h):
        cx = (w - 1) / 2.0
        if j in (0, 1):
            return None
        if abs(i - cx) < 3.2 and j < 8:
            if abs(abs(i - cx) - (j - 2) * 0.45) < 0.5:
                return sh(GOLD, 0)
            return sh(SILVER, R.randint(-4, 4))
        return None

    torso = C((-4, -12, -2.5), (8, 10, 5), stack(cloth(ROBE_D, fold=2), on('front', breast),
                                                 on('left right back', lambda i, j, w, h: sh(GOLD_D, 0) if j == h - 1 else None)))
    gem = C((-1, -9, -3.5), (2, 3, 1), metal((150, 40, 130), bevel=False),
            lit=surface(lambda face, i, j, w, h: glow(MAGENTA_HI if face == 'front' and j == 1 else MAGENTA)))
    mantle = C((-5, -13, -3), (10, 3, 6), stack(metal(SILVER, rim=GOLD, rivet=GOLD_D),
                                                 on('top', lambda i, j, w, h: sh(GOLD, 0) if (i + j) % 4 == 0 else None)))

    def visage(i, j, w, h):
        if j == 3 and i in (1, 4):
            return (60, 10, 50, 255)
        return VOIDK

    head_cube = C((-3, -7, -3), (6, 7, 6), stack(
        cloth(ROBE_D, fold=2),
        on('front', visage),
        on('left right', lambda i, j, w, h: VOIDK if i == 0 and j > 1 else None)),
        lit=on('front', lambda i, j, w, h: glow(MAGENTA_HI) if j == 3 and i in (1, 4) else (
            glow((90, 40, 110)) if (i, j) in ((2, 5), (3, 1), (0, 6), (5, 4)) else (glow(MAGENTA) if j == 3 and i in (0, 5) else None))))
    band = C((-3.5, -1, -3.5), (7, 1, 7), stack(metal(GOLD, bevel=False),
                                                 on('front back left right', lambda i, j, w, h: (120, 30, 100, 255) if i % 3 == 1 else None)),
             lit=on('front back left right', lambda i, j, w, h: glow(MAGENTA) if i % 3 == 1 else None))
    spike = C((-0.5, -4, -3.5), (1, 3, 1), gradient((250, 214, 120), GOLD_D))
    spikes = [spike, again(spike, (-3, -3, -3.5)), again(spike, (2, -3, -3.5)),
              again(spike, (-3.5, -3, 0)), again(spike, (2.5, -3, 0))]
    bar_h = C((-3, -4, 0), (6, 1, 1), metal(GOLD, bevel=False), lit=solid_glow((255, 200, 120)))
    bar_v = C((-4, -3, 0), (1, 6, 1), metal(GOLD, bevel=False), lit=solid_glow((255, 200, 120)))

    sleeve = C((-2.5, -1, -2), (4, 11, 4), stack(cloth(ROBE, fold=2, hem=GOLD, hem_rows=2),
                                                 surface(lambda face, i, j, w, h: sh(GOLD_D, 0) if face != 'top' and face != 'bottom' and j == h - 3 else None)))
    pauldron = C((-3.5, -2, -2.5), (5, 3, 5), metal(SILVER, rim=GOLD, rivet=None))
    shaft = C((-0.5, -12, -0.5), (1, 22, 1), metal((40, 30, 56), bevel=False, bands={0: GOLD, 1: GOLD_D, 10: GOLD, 21: GOLD}))
    crystal = C((-1, -16, -1), (2, 4, 2), gradient(CYAN_HI, (60, 150, 200)),
                lit=surface(lambda face, i, j, w, h: glow(CYAN_HI if j == 0 or (i == 0 and face != 'top') else CYAN)))
    shard = C((-1, -6, -1), (2, 10, 2), gradient((250, 170, 250), (110, 60, 190)),
              lit=surface(lambda face, i, j, w, h: glow(mix(MAGENTA_HI, CYAN, j / 9.0)[:3] if face not in ('top', 'bottom') else MAGENTA_HI)))
    shard_tip = C((-0.5, -8, -0.5), (1, 2, 1), gradient((255, 255, 255), (230, 200, 255)),
                  lit=solid_glow((255, 240, 255)))

    def wing(n, angle):
        a = math.radians(angle)
        r = 9.0
        return Part(f'wing_{n}', pivot=(round(r * math.sin(a), 3), 0, round(r * math.cos(a), 3)), rot=(-18, angle, 0),
                    cubes=[shard if n == 0 else again(shard, shard.origin), shard_tip if n == 0 else again(shard_tip, shard_tip.origin)])

    wings = Part('wings', pivot=(0, -6, 0), children=[wing(n, 45 + 90 * n) for n in range(4)])
    halo = Part('halo', pivot=(0, -4, 4.5), rot=(0, 0, 45), cubes=[bar_h, again(bar_h, (-3, 3, 0)), bar_v, again(bar_v, (3, -3, 0))])
    crown = Part('crown', pivot=(0, -7, 0), cubes=[band, *spikes])
    head = Part('head', pivot=(0, -13, 0), cubes=[head_cube], children=[crown, halo])
    staff_r = Part('staff_r', pivot=(-0.5, 9, -3), rot=(-8, 0, -10), cubes=[shaft, crystal])
    staff_l = Part('staff_l', pivot=(0.5, 9, -3), rot=(-8, 0, 10), cubes=[mirrored(shaft, (-0.5, -12, -0.5)), mirrored(crystal, (-1, -16, -1))])
    right_arm = Part('right_arm', pivot=(-5.5, -11, 0), rot=(0, 0, 10), cubes=[sleeve, pauldron], children=[staff_r])
    left_arm = Part('left_arm', pivot=(5.5, -11, 0), rot=(0, 0, -10), cubes=[mirrored(sleeve), mirrored(pauldron)], children=[staff_l])
    body = Part('body', pivot=(0, 10, 0), cubes=[robe_lower, robe_upper, torso, gem, mantle],
                children=[head, right_arm, left_arm, wings])
    return Model('rift_archon', SIZE, SIZE, [body])


MODELS = [ward_golem, rival_marshal, abyss_warden, rift_archon]


# ---------------------------------------------------------------- Kotlin

def sync_kotlin(models, write):
    """Checks (or with [write], rewrites) each model's generated layer in EmpireEntityClient.kt."""
    if not os.path.exists(KOTLIN):
        raise SystemExit(f'missing {KOTLIN}')
    src = open(KOTLIN, encoding='utf-8').read()
    stale = []
    for m in models:
        start, end = f'// <generated {m.name}>', f'// </generated {m.name}>'
        a = src.find(start)
        b = src.find(end)
        if a < 0 or b < 0:
            raise SystemExit(f'{KOTLIN}: no {start} ... {end} region')
        head = src[:a + len(start)]
        tail = src[src.rfind('\n', 0, b) + 1:]
        body = '\n' + m.kotlin() + '\n'
        if src[a + len(start):src.rfind('\n', 0, b) + 1] != body:
            stale.append(m.name)
            src = head + body + tail
    if stale and write:
        open(KOTLIN, 'w', encoding='utf-8').write(src)
        print('rewrote the Kotlin layers of', ', '.join(stale))
    elif stale:
        raise SystemExit('the Kotlin layers of ' + ', '.join(stale) + ' are out of date: run with --kotlin')


def preview(model, tex, lit, out):
    # modelkit's renderer skews mirrored cubes (it swaps two corners of a face but not the third); the game mirrors
    # only the texture, so the preview draws them unmirrored
    flipped = [c for c in model.all_cubes() if c.mirror]
    for c in flipped:
        c.mirror = False
    try:
        shots = [model.render(tex, yaw=yaw, pitch=-10, scale=5, size=(220, 300), glow=lit) for yaw in (25, 155, 270)]
    finally:
        for c in flipped:
            c.mirror = True
    sheet = Image.new('RGBA', (220 * len(shots) + 4 * 64 + 8, 300), (40, 38, 46, 255))
    for n, s in enumerate(shots):
        sheet.paste(s, (220 * n, 0))
    big = tex.resize((4 * 64, 4 * 64), Image.NEAREST)
    bg = Image.new('RGBA', big.size, (60, 60, 70, 255))
    bg.alpha_composite(big)
    sheet.paste(bg, (220 * len(shots) + 4, 22))
    sheet.save(os.path.join(out, f'{model.name}_preview.png'))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--kotlin', action='store_true', help='rewrite the generated Kotlin layers')
    ap.add_argument('--preview', metavar='DIR', help='also render preview sheets into DIR')
    args = ap.parse_args()
    models = []
    os.makedirs(TEX_DIR, exist_ok=True)
    for make in MODELS:
        global R
        R = random.Random(make.__name__)
        m = make()
        used = pack(m)
        tex, lit = paint(m)
        tex.save(os.path.join(TEX_DIR, f'{m.name}.png'))
        lit.save(os.path.join(TEX_DIR, f'{m.name}_glow.png'))
        print(f'{m.name}: {sum(1 for _ in m.all_cubes())} cubes, {used * 100:.0f}% of the 64x64 skin used')
        if args.preview:
            os.makedirs(args.preview, exist_ok=True)
            preview(m, tex, lit, args.preview)
        models.append(m)
    sync_kotlin(models, args.kotlin)


if __name__ == '__main__':
    main()
