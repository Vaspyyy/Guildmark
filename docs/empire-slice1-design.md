# Slice 1A Technical Design & Test Guide — The Morning Charter

## Goal
Deliver the foundational **Empire Spine** directly inside Guildmark so players can earn a real **Settlement/City Charter** through any of the four life paths (Agrarian, Commercial, Martial, Artisan), found or elevate a living city, designate district wards that drive Guildmark's ElevenLabs `CityAmbience`, survey hand-built buildings to move living townsfolk into them, enact civic laws, and wake up to dawn bells and citizens greeting them as founder.

## Package Layout (`io.github.vaspyyy.guildmark.empire`)
- `EmpireData.kt` — Schema-versioned SavedData (`guildmark:empires`, defensive `keptList`/`keptField` codecs): `Era`, `CityTier`, `CharterPath`, `DistrictKind`, `PlotRole`, `CivicLaw`, `StewardOffice`, `RecognizedPlot`, `DistrictZone`, `StewardRec`, `CharterApplication`, `CharterCity`, `Empires`.
- `CivicLegitimacy.kt` — Evaluates all four parallel legitimacy paths against real Guildmark state (`Homesteads`, `Suppliers`, `TradeHouses`, `Progression`, `Skills`, `Holdings`, `Standing`, `Guilds`), handles Charter Petitions, approval review, Guild Mark seal fees, and founding (`TownZones` registration + founding civic nucleus).
- `PlotSurveyor.kt` — Bounded structural & functional scanner for **Hand-Built Plot Recognition** (`HOME`, `MARKET_STALL`, `SMITHY`, `BAKERY`, `TAVERN`, `FARMHOUSE`, `GRANARY`, `TEMPLE`, `WORKSHOP`, `KEEP`). Validates real floors/walls/roofs + role workstations, registers protected plots, and staffs them with matching `Townsperson` residents.
- `EmpireSim.kt` — Throttled abstract daily simulation (prosperity, morale, treasury tax income, petition review approvals, `TownZones` sync) + **Morning Awakening** (`PlayerWakeUpEvent` / dawn crossing inside your city: dawn bell + morning civic herald).
- `EmpireTalk.kt` — `TopicSource` registered with `Topics`: street chatter, greetings, and a clickable talk-screen dialogue choice (`About the city...`) reacting to the founder's civic title, city tier/era, active laws, and recognized plots.
- `EmpireCommand.kt` — Player `/empire` ledger & management commands + op `/guildmark empire` test helpers.
- `Empire.kt` — Single entry point wired into `Guildmark.kt` + 2-line `CapitalVisits.kt` district ambience hook.

## In-Game Test Guide (Slice 1A)
1. **Check Civic Legitimacy:** Run `/empire paths` to see live progress across Agrarian, Commercial, Martial, and Artisan paths.
2. **Test Organic Charter Petition (or Instant Op Grant):**
   - Organic: Build a Tier 2+ Homestead (or claim a village), meet any 1 of the 4 path bars + 120 Guild Marks, and run `/empire petition <CityName>`. Wait 1 in-game day (or run `/guildmark empire approve`) for the Charter to be sealed.
   - Instant test: Stand at an open site and run `/guildmark empire grant Dawnreach`.
3. **Hear the City Wake Up:** Notice `TownZones` crowds gathering and `CityAmbience` switching to city beds. Zone a ward with `/empire district add market` or `/empire district add harbour` and listen to the ambience shift. Sleep in a bed inside your city and wake up at dawn (or run `/guildmark empire morning`).
4. **Hand-Built Plot Recognition:** Build an enclosed room with a roof, door, anvil/blast furnace, and barrel (a Smithy) or bed + torch (a Home) inside your city radius. Stand inside it and run `/empire plot survey "Ironworks"`. Watch it validate, protect the plot, and spawn a living Townsperson assigned to that exact workstation!
5. **Laws, Stewards & Street Chatter:** Run `/empire law enact feast_days` and `/empire steward appoint Aldric steward`. Talk to a nearby Townsperson — check their new `"About <CityName>..."` dialogue choice and street greetings recognizing your title and decrees.
6. **Elevate Tier & Era Preview:** Run `/empire status`, `/guildmark empire tickday`, `/guildmark empire settier free_city`, and `/guildmark empire setera foundry` to verify smooth persistence across save/reload.
