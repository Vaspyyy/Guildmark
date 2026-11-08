"""Guildmark music recorded with ElevenLabs Music (eleven_music_v2_5, instrumental, one take per file): the land
themes, the title theme and the short musical stings. The prompts, the take each file came from and the loudness
it is mastered to are in art/audio/eleven_music.json.

usage (from the repo root):
    python3 -B art/audio/make_eleven_music.py src/main/resources/assets/guildmark <takes dir> [--only music/menu,ui/boss_appear]

A take is <takes>/<path with "/" as "__">_a.mp3. Each one is trimmed of leading and trailing silence, cut to max_len
if it has one (with a fade over the cut), given a short fade in and a fade out (a longer one when the take stops
while still playing, so a theme always has a real ending), and mastered like the synthesised music it replaces:
gain to the old file's integrated loudness (ITU-R BS.1770, gated), then limited only where the true peak would pass
-1.8 dBTP before encoding (lower for a sting whose encoded file would still pass -1 dBTP). "channels": 1 files (sounds played at a place in the world) are folded to mono.

The scripts that synthesised these files (make_region_music.py, make_land_music.py, make_menu_music.py,
make_music.py, make_festival_music.py, make_island_audio.py, make_sfx.py, make_trade_sfx.py) leave every file listed
here alone (sfxkit.eleven_kept), unless GUILDMARK_SYNTH_ALL=1 is set.
"""
import argparse
import json
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from make_region_music import lufs, master, true_peak  # noqa: E402
from sfxkit import SR, read_audio, write_ogg  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
CEILING = -1.8  # dBTP before encoding; Vorbis adds a few tenths and the files must stay under -1 dBTP


def ramp(x, fin, fout):
    """raised-cosine fade in and out on a (channels, n) signal"""
    x = x.copy()
    a, b = int(fin * SR), min(int(fout * SR), x.shape[1])
    if a:
        x[:, :a] *= np.sin(np.linspace(0, np.pi / 2, a)) ** 2
    if b:
        x[:, -b:] *= np.cos(np.linspace(0, np.pi / 2, b)) ** 2
    return x


def env_db(x, win=0.05):
    """short-term level in dBFS, one value per window"""
    n = int(win * SR)
    m = x.shape[1] // n
    r = np.sqrt(np.mean(x[:, : m * n].reshape(x.shape[0], m, n) ** 2, axis=(0, 2)))
    return 20 * np.log10(r + 1e-12), n


def trim(x, pre, post, floor_db=-60.0):
    """cut silence before the first and after the last window within floor_db of the loudest, keeping pre/post s"""
    lv, n = env_db(x)
    on = np.nonzero(lv > lv.max() + floor_db)[0]
    a = max(0, on[0] * n - int(pre * SR))
    b = min(x.shape[1], (on[-1] + 1) * n + int(post * SR))
    return x[:, a:b]


def process(x, spec, ceiling=CEILING):
    sting = spec["kind"] == "sting"
    x = np.vstack([x, x]) if x.shape[0] == 1 else x[:2]
    x = trim(x, 0.01 if sting else 0.25, 0.3 if sting else 1.0)
    cut = False
    if spec.get("max_len") and x.shape[1] > spec["max_len"] * SR:
        x, cut = x[:, : int(spec["max_len"] * SR)], True
    # a take that stops while still sounding gets a longer fade so it ends rather than breaks off
    lv, _ = env_db(x)
    tail_loud = lv[-10:].max() > lv.max() - 30.0
    if cut:
        fout = min(1.2, 0.3 * x.shape[1] / SR) if sting else 6.0
    elif tail_loud:
        fout = min(0.8, 0.2 * x.shape[1] / SR) if sting else 5.0
    else:
        fout = 0.3 if sting else 1.0
    x = ramp(x, 0.005 if sting else 0.05, fout)
    x = master(x, spec["lufs"], ceiling)
    if spec.get("channels", 2) == 1:
        x = x.mean(axis=0)
        x = master(np.vstack([x, x]), spec["lufs"], ceiling)[0]
    return x, cut, tail_loud and not cut


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("assets")
    ap.add_argument("takes")
    ap.add_argument("--only", default=None, help="comma list of file paths (music/menu) or folders (music/region/)")
    a = ap.parse_args()
    tracks = json.load(open(os.path.join(HERE, "eleven_music.json"), encoding="utf-8"))["tracks"]
    only = a.only.split(",") if a.only else None
    done = 0
    for path, spec in tracks.items():
        if only and not any(path == o or (o.endswith("/") and path.startswith(o)) for o in only):
            continue
        take = os.path.join(a.takes, path.replace("/", "__") + "_a.mp3")
        if not os.path.exists(take):
            print(f"  no take for {path} ({take})")
            continue
        raw = read_audio(take)
        out = os.path.join(a.assets, "sounds", path + ".ogg")
        ceiling = CEILING
        for _ in range(4):  # a loud, sharp sting can gain more than a dB in encoding: master it lower until it fits
            y, cut, tail_loud = process(raw, spec, ceiling)
            write_ogg(out, y, quality=spec.get("quality", 3), force=True)
            dec = read_audio(out)
            dec2 = np.vstack([dec, dec]) if dec.shape[0] == 1 else dec
            over = true_peak(dec2) + 1.0
            if over <= 0:
                break
            ceiling -= over + 0.2
        print(f"{path:26s} take {raw.shape[1] / SR:6.2f} s -> {dec.shape[1] / SR:6.2f} s"
              f"{' (cut)' if cut else ''}{' (faded: take ended loud)' if tail_loud else ''}"
              f"  {lufs(dec2):6.2f} LUFS (want {spec['lufs']})  true peak {true_peak(dec2):5.2f} dBTP", flush=True)
        done += 1
    print(done, "written")


if __name__ == "__main__":
    main()
