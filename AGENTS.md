# AGENTS.md — Guildmark (Frozen Gameplay Oracle & Asset Source)

This repository (`https://github.com/Vaspyyy/Guildmark.git`, ~342k LOC Kotlin / NeoForge 26.3 + 241 MB assets) serves as the **authoritative gameplay, balance, narrative, and zero-conversion asset reference** for **Guildmark Fusion** — the native Rust Solo & Co-Op RPG running inside **PunyPumpkin** (server) and **PunyHorizon** (Vulkan client + GPUI Guildmark Launcher).

## Core Rules for AI Agents (Read First)

1. **Read-Only Gameplay Oracle by Default:** Do **not** add new gameplay features to the Kotlin/NeoForge codebase unless the user explicitly asks. Active RPG implementation happens in Rust (`guildmark-rust`, PunyPumpkin, and PunyHorizon).
2. **Start With the Fusion Architecture Hub:** Read [docs/guildmark-fusion/README.md](docs/guildmark-fusion/README.md) before porting any mechanic or asset.
   - This repo holds a **manifest-verified mirror** ([docs/guildmark-fusion/MANIFEST.json](docs/guildmark-fusion/MANIFEST.json)).
   - Do **not** edit `docs/guildmark-fusion/*.md` directly here — edit canonically in PunyPumpkin and sync via `python3 tools/sync_guildmark_docs.py --update-manifest --sync`.
   - Run `python3 tools/sync_guildmark_docs.py --check` to verify these docs match PunyPumpkin & PunyHorizon.
3. **Zero-Conversion 241 MB Asset Corpus:** Never re-author existing assets. PunyHorizon (`guildmark-assets`) directly loads `src/main/resources/` (`6,668` `.ogg` voices/SFX/music across 32 categories, `1,098` HD `.png` textures, `480` animation JSON clips across 13 entity/first-person families, fonts, lang files, and `data/guildmark/` quest pools, recipes, trade sets, loot modifiers, cook roles, damage types, and tags).
4. **Port Cleanly to Idiomatic Rust:** Extract exact game rules, constants, dialogue, and balance from `src/main/kotlin/io/github/vaspyyy/guildmark/<pkg>/`, then implement cleanly over PunyPumpkin + `chronicle.sqlite` + persistent namespaced `registry_id_map` + explicit Co-Op authority rules (see [01-SYSTEM-ARCHITECTURE.md](docs/guildmark-fusion/01-SYSTEM-ARCHITECTURE.md) & [05-PORTING-ROADMAP-AND-SLICES.md](docs/guildmark-fusion/05-PORTING-ROADMAP-AND-SLICES.md)).
5. **Working Tree Hygiene & Git Safety:** Leave untracked local build folders (such as `.kotlin/`) untouched. **Never** open pull requests autonomously.

## Quick Reference Map Inside This Repo

| Path | Contents |
|---|---|
| `src/main/kotlin/io/github/vaspyyy/guildmark/` | 1,300 Kotlin files across 53 top-level RPG packages (mapped to Rust slices D1–D6 in [05-PORTING-ROADMAP-AND-SLICES.md](docs/guildmark-fusion/05-PORTING-ROADMAP-AND-SLICES.md)) |
| `src/main/kotlin/io/github/vaspyyy/guildmark/registry/` | 12 registry catalogs (`ModBlocks`, `ModItems`, `ModEntities`, `ModSounds`, `ModAttachments`, `ModStructures`, etc.) |
| `src/main/kotlin/io/github/vaspyyy/guildmark/network/` | 25 NeoForge payload files (294 messages consolidated into 11 binary `guildmark:*` channels in Rust) |
| `src/main/resources/assets/guildmark/` | 241 MB zero-conversion client assets (`animations/`, `sounds/`, `textures/`, `models/`, `blockstates/`, `font/`, `lang/`) |
| `src/main/resources/data/guildmark/` | Authoritative gameplay JSON data (`quest_pool/`, `recipe/`, `trade_set/`, `villager_trade/`, `loot_table/`, `loot_modifiers/`, `cook_roles/`, `damage_type/`, `worldgen/`) |
| `docs/empire-vision.md`, `docs/empire-slice1-design.md`, `docs/questions-answered.md` | Authoritative 5-Era Living Empire design & historical RPG design answers |
| `art/` | 234 Python scripts used to generate original textures, audio, and animation clips |
