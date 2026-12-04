package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.city.Capitals
import io.github.vaspyyy.guildmark.city.CityStyle
import io.github.vaspyyy.guildmark.economy.Good
import io.github.vaspyyy.guildmark.economy.Markets
import io.github.vaspyyy.guildmark.economy.Site
import io.github.vaspyyy.guildmark.economy.fortune.Fortunes
import io.github.vaspyyy.guildmark.economy.fortune.Times
import io.github.vaspyyy.guildmark.faction.Faction
import io.github.vaspyyy.guildmark.townsfolk.Furnish
import io.github.vaspyyy.guildmark.townsfolk.Names
import io.github.vaspyyy.guildmark.townsfolk.Places
import io.github.vaspyyy.guildmark.townsfolk.Resident
import io.github.vaspyyy.guildmark.townsfolk.Residents
import io.github.vaspyyy.guildmark.townsfolk.Town
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.townsfolk.TownZones
import io.github.vaspyyy.guildmark.townsfolk.Towns
import io.github.vaspyyy.guildmark.townsfolk.Townsfolk
import io.github.vaspyyy.guildmark.townsfolk.Townsperson
import io.github.vaspyyy.guildmark.townsfolk.streets.Rationing
import io.github.vaspyyy.guildmark.townsfolk.talk.Witness
import io.github.vaspyyy.guildmark.village.live.Live
import io.github.vaspyyy.guildmark.village.live.VillageLamps
import io.github.vaspyyy.guildmark.village.live.VillageRec
import io.github.vaspyyy.guildmark.village.live.Villages
import io.github.vaspyyy.guildmark.village.live.folk.VillageAdopt
import io.github.vaspyyy.guildmark.village.live.grow.Births
import io.github.vaspyyy.guildmark.village.live.grow.VillageGrowth
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BellBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BellAttachType
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Living Town Bridge (Pillar #1, "Real Living Cities"): a [CharterCity] rung by a real Guildmark village bell, so its people
 * are [Villages]' people. Once the city has a bell the whole living-village pipeline runs on its ground with nothing faked:
 *
 * - [Villages.sight] makes the bell's [VillageRec]; its census ([io.github.vaspyyy.guildmark.village.live.VillageCensus], asked
 *   again by [triggerRecount]) finds the city's real homes, beds, job blocks, wells, benches and street lamps as [VillagePlaces];
 * - its [Residents] ([spawnLivingResident], [adoptBareFolk]) live [io.github.vaspyyy.guildmark.townsfolk.Days.life] through
 *   [io.github.vaspyyy.guildmark.village.live.days.VillageLife]: a daily agenda, sleeping in a real bed, a real work block, the
 *   village's carters, stall keepers and bellman ([io.github.vaspyyy.guildmark.village.live.days.VillageHands]), its lamp keepers
 *   ([VillageLamps]), its births and newcomers ([VillageGrowth]);
 * - its market ([Markets.find] by the bell's key, [io.github.vaspyyy.guildmark.economy.VillageMarkets]) is what [CityStockpile]
 *   fills from the city's larder plots, its times are [Fortunes.times], its candles ration its lamps ([Rationing]);
 * - its chronicle carries the city's history ([noteChronicle]).
 *
 * What the bell must never be is the city's own centre: [TownZones.add] keeps one zone per exact centre, so a crowd zone added at
 * a village's bell would wipe the village's zone (and VillageTick would put it back, every 100 ticks, wiping the city's). A
 * Homestead or Grant city's Civic Bell Post is raised a few blocks off the centre ([ensureTownBell]) and the two zones are kept
 * apart and in order by [syncZoneSafely].
 *
 * Nothing here is saved: the bell's position is kept on the city ([CharterCity.bellPos], saved as `bell_pos`) and handed back each day.
 */
object LivingCityBridge {
    // ---- Chronicle kinds (each has a `village.guildmark.chronicle.<kind>` line, as `village info` reads every kind) ----

    const val NOTE_LAW_ENACTED = "empire_law_on"
    const val NOTE_LAW_REPEALED = "empire_law_off"
    const val NOTE_BUILT = "empire_built"
    const val NOTE_ERA = "empire_era"
    const val NOTE_TIER = "empire_tier"
    const val NOTE_FEAST = "empire_feast"
    const val NOTE_WONDER = "empire_wonder"
    const val NOTE_STAKED = "empire_staked"

    // ---- Why the town's morale moves (empire.guildmark.living.reason.*) ----

    const val REASON_HUNGRY = "empire.guildmark.living.reason.hungry"
    const val REASON_AETHER = "empire.guildmark.living.reason.aether_smog"
    const val REASON_OVERCROWDED = "empire.guildmark.living.reason.overcrowded"
    const val REASON_DARK = "empire.guildmark.living.reason.dark_streets"
    const val REASON_HARD_TIMES = "empire.guildmark.living.reason.hard_times"
    const val REASON_GRANARIES = "empire.guildmark.living.reason.thriving_granaries"
    const val REASON_GOOD_TIMES = "empire.guildmark.living.reason.good_times"
    const val REASON_UNLINKED = "empire.guildmark.living.reason.unlinked"
    const val REASON_STEADY = "empire.guildmark.living.reason.steady"
    const val REASON_FEAST = "empire.guildmark.living.reason.feast"
    const val REASON_TITHE = "empire.guildmark.living.reason.tithe_anger"
    const val REASON_FINE_FARE = "empire.guildmark.living.reason.fine_fare"

    // ---- Other lang keys ----

    const val KEY_SUMMARY = "message.guildmark.empire.living.summary"
    const val KEY_BELL_BUILT = "message.guildmark.empire.living.bell.built"
    const val KEY_BELL_NO_SITE = "message.guildmark.empire.living.bell.no_site"
    const val KEY_PULSE_VILLAGE = "empire.guildmark.living.pulse.village"
    const val KEY_PULSE_UNLINKED = "empire.guildmark.living.pulse.unlinked"
    const val KEY_PULSE_CAPITAL = "empire.guildmark.living.pulse.capital"
    const val KEY_PULSE_FOLK = "empire.guildmark.living.pulse.folk"
    const val KEY_PULSE_LARDER = "empire.guildmark.living.pulse.larder"
    const val KEY_PULSE_STORES = "empire.guildmark.living.pulse.stores"
    const val KEY_PULSE_RATIONING = "empire.guildmark.living.pulse.rationing"
    const val KEY_PULSE_LAMPS = "empire.guildmark.living.pulse.lamps"
    const val KEY_PULSE_LAMPS_SHORT = "empire.guildmark.living.pulse.lamps_short"
    const val KEY_PULSE_FORTUNE = "empire.guildmark.living.pulse.fortune"
    const val KEY_PULSE_AETHER = "empire.guildmark.living.pulse.aether"
    const val KEY_PULSE_UNREST = "empire.guildmark.living.pulse.unrest"
    const val KEY_PULSE_WAITING = "empire.guildmark.living.pulse.waiting"
    const val KEY_PULSE_MOOD = "empire.guildmark.living.pulse.mood"

    /** The label of a [Times] id ("hard" to "thriving"). */
    fun fortuneKey(id: String): String = "empire.guildmark.living.fortune.$id"

    /** Aether-Strain at or past this stirs industrial unrest. */
    const val UNREST_STRAIN = 45

    /** Where a Homestead or Grant city's bell post may stand, off its centre (never on it: see the head of this file). */
    private val BELL_OFFSETS: List<Pair<Int, Int>> = listOf(3 to 3, -3 to 3, 3 to -3, -3 to -3, 5 to 0, -5 to 0, 0 to 5, 0 to -5)

    /** Ticks between two adoption passes of one city, and the most folk one pass takes in. */
    private const val ADOPT_EVERY = 200L
    private const val ADOPT_MAX = 4

    private val lastAdopt = HashMap<Int, Long>()
    private val toldNoSite = HashSet<Int>()

    /** Everything kept in memory is forgotten (EmpireSim.reset, at server stop). */
    fun reset() {
        lastAdopt.clear()
        toldNoSite.clear()
    }

    // ---- The bell ----

    /** Whether a bell stands at [pos]: true or false where its chunk is loaded, null where it is not (nothing is loaded to look). */
    fun bellStands(level: ServerLevel, pos: BlockPos): Boolean? {
        if (level.chunkSource.getChunkNow(pos.x shr 4, pos.z shr 4) == null) return null
        return level.getBlockState(pos).`is`(Blocks.BELL)
    }

    /** Whether [pos] is a capital's ground: loaded chunks first (as [Villages.sight] asks), then the capital's own references. */
    fun insideCapital(level: ServerLevel, pos: BlockPos): Boolean {
        if (level.dimension() != Level.OVERWORLD) return false
        if (Furnish.capitalAt(level, pos) != null) return true
        return Capitals.enabled() && Capitals.covering(level, pos) != null
    }

    /** The living village whose bell is [bellPos]: Living Villages on, a record that is not lost and still takes folk in; else null. */
    fun livingVillage(level: ServerLevel, bellPos: BlockPos?): VillageRec? {
        if (bellPos == null || !Villages.enabled()) return null
        return Villages.byKey(level, bellPos.asLong())?.takeIf { it.state != Live.LOST && it.folk }
    }

    /**
     * The bell [city] rings, made sure of, or null where it can have none (Living Villages off, inside a capital, no clean ground,
     * the land not loaded). In order:
     *
     * 1. [existingBellPos], if a bell still stands there (sighted again if the registry lost it), or its land is not loaded;
     * 2. a VILLAGE-origin city's own village: its [CharterCity.originKey] is the guild holding's board anchor, so the record is
     *    found by its board ([VillageRec.board]), or as the village whose box takes the anchor in;
     * 3. a village already standing on the city's ground that no other city rings;
     * 4. a Civic Bell Post raised a few blocks off the centre (see [BELL_OFFSETS]) on clean ground outside
     *    every plot and construction site and outside any capital: two oak posts under a plank beam, the bell hanging from it
     *    ([BellAttachType.CEILING]) over a chiseled stone plinth, and the village's own street lamp on top ([VillageLamps.lantern],
     *    lit at dusk by its lamp keepers). It is sighted at once ([Villages.sight]) and the founder told.
     *
     * A post this raises is never on [CharterCity.center] (a village found standing there is used as it is, and [syncZoneSafely]
     * then adds no crowd zone over it). Cheap to call daily: a standing bell is one block read.
     */
    fun ensureTownBell(level: ServerLevel, city: CharterCity, existingBellPos: BlockPos?): BlockPos? {
        if (level.dimension() != Level.OVERWORLD) return existingBellPos
        if (!Villages.enabled()) return existingBellPos?.takeIf { bellStands(level, it) != false }
        if (existingBellPos != null) {
            when (bellStands(level, existingBellPos)) {
                true -> {
                    if (Villages.byKey(level, existingBellPos.asLong()) == null) Villages.sight(level, existingBellPos)
                    return existingBellPos
                }
                null -> return existingBellPos
                false -> {} // gone: found or raised again below
            }
        }
        if (city.origin == CityOrigin.VILLAGE && city.originKey != 0L) {
            villageOfOrigin(level, city)?.let { rec ->
                val bell = BlockPos.of(rec.key)
                if (bellStands(level, bell) == true) Villages.sight(level, bell)
                return bell
            }
        }
        villageOnGround(level, city)?.let { return BlockPos.of(it.key) }
        // Unloaded ground is not "no clean ground": try again on a day someone is there
        if (!Places.loaded(level, city.center, 8) || insideCapital(level, city.center)) return null
        val bell = raiseBellPost(level, city)
        if (bell == null) {
            if (toldNoSite.add(city.id)) {
                level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
                    Component.translatable(KEY_BELL_NO_SITE, city.name).withStyle(ChatFormatting.GRAY),
                )
            }
            return null
        }
        toldNoSite.remove(city.id)
        Villages.sight(level, bell)
        level.playSound(null, bell, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 0.9f)
        level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
            Component.translatable(KEY_BELL_BUILT, city.name).withStyle(ChatFormatting.GOLD),
        )
        return bell
    }

    /** A VILLAGE-origin city's own village: by its key, by its board (the holding's anchor), or the village whose ground the anchor is. */
    private fun villageOfOrigin(level: ServerLevel, city: CharterCity): VillageRec? {
        val anchor = BlockPos.of(city.originKey)
        Villages.byKey(level, city.originKey)?.takeIf { it.state != Live.LOST }?.let { return it }
        Villages.all(level).firstOrNull { it.board == city.originKey && it.state != Live.LOST }?.let { return it }
        return Villages.at(level, anchor) ?: Villages.near(level, anchor, 64).firstOrNull()
    }

    /**
     * A village whose bell stands on [city]'s ground, nearest its centre, that no other chartered city takes in. A bell on the very
     * centre is taken too ([syncZoneSafely] then adds no crowd zone over it): a post raised beside it would be refused as its spare.
     */
    private fun villageOnGround(level: ServerLevel, city: CharterCity): VillageRec? {
        val others = Empires.peek(level)?.cities?.filter { it.id != city.id }.orEmpty()
        return Villages.near(level, city.center, minOf(city.radius, 64)).firstOrNull { rec ->
            val bell = BlockPos.of(rec.key)
            city.contains(bell) && others.none { it.contains(bell) }
        }
    }

    /** How near another village's bell a new post may not stand: [Villages.sight] refuses a bell within 16 blocks (each way) of one as its spare. */
    private const val SPARE_CLEAR = 24

    /** Raises the Civic Bell Post at the first clean spot of [BELL_OFFSETS]; the bell's position, or null if none would do. */
    private fun raiseBellPost(level: ServerLevel, city: CharterCity): BlockPos? {
        for ((dx, dz) in BELL_OFFSETS) {
            val x = city.center.x + dx
            val z = city.center.z + dz
            val base = BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z)
            if (!fits(level, city, base) || insideCapital(level, base)) continue
            // A bell this near another village's would be refused as its spare: no post that cannot ring for a village
            if (Villages.near(level, base, SPARE_CLEAR).isNotEmpty()) continue
            return raise(level, base)
        }
        return null
    }

    /**
     * Whether a post three wide (along X) and five tall fits with its foot at [base]: loaded, each column's ground level with the
     * foot or one below it (then a foundation stone fills the gap), solid dry ground under it, nothing but air or plants in the way,
     * no block entity, and no plot (protected or not) or construction site taking any of it in.
     */
    private fun fits(level: ServerLevel, city: CharterCity, base: BlockPos): Boolean {
        if (!city.contains(base)) return false
        for (ox in -1..1) {
            val x = base.x + ox
            val col = BlockPos(x, base.y, base.z)
            if (!level.isLoaded(col)) return false
            val ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, base.z)
            if (ground > base.y || ground < base.y - 1) return false
            val support = level.getBlockState(BlockPos(x, ground - 1, base.z))
            if (support.isAir || !support.fluidState.isEmpty || support.hasBlockEntity()) return false
            for (dy in (ground - base.y)..4) {
                val p = BlockPos(x, base.y + dy, base.z)
                val s = level.getBlockState(p)
                if (!(s.isAir || s.canBeReplaced()) || !s.fluidState.isEmpty || s.hasBlockEntity()) return false
                if (city.plots.any { it.contains(p) } || city.buildSites.any { it.takesIn(p) }) return false
            }
        }
        return true
    }

    /**
     * The Civic Bell Post, its foot at [base] (3 wide along X, 5 tall):
     *
     * ```
     * y+4  slab   lamp   slab
     * y+3  plank  plank  plank
     * y+2  log    BELL   log      (the bell hangs from the beam)
     * y+1  log    .      log
     * y    log    plinth log
     * ```
     */
    private fun raise(level: ServerLevel, base: BlockPos): BlockPos {
        fun put(dx: Int, dy: Int, state: BlockState) {
            level.setBlock(BlockPos(base.x + dx, base.y + dy, base.z), state, Block.UPDATE_ALL)
        }
        // A foundation stone where the ground dips one below the foot
        for (ox in -1..1) {
            if (level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, base.x + ox, base.z) == base.y - 1) {
                put(ox, -1, Blocks.STONE_BRICKS.defaultBlockState())
            }
        }
        val log = Blocks.OAK_LOG.defaultBlockState()
        for (dy in 0..2) {
            put(-1, dy, log)
            put(1, dy, log)
        }
        put(0, 0, Blocks.CHISELED_STONE_BRICKS.defaultBlockState())
        for (ox in -1..1) put(ox, 3, Blocks.OAK_PLANKS.defaultBlockState())
        // The beam first: a hanging bell needs it above to stand
        put(0, 2, Blocks.BELL.defaultBlockState().setValue(BellBlock.ATTACHMENT, BellAttachType.CEILING).setValue(BellBlock.FACING, Direction.NORTH))
        put(0, 4, VillageLamps.lantern())
        put(-1, 4, Blocks.STONE_BRICK_SLAB.defaultBlockState())
        put(1, 4, Blocks.STONE_BRICK_SLAB.defaultBlockState())
        level.playSound(null, base, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1.0f, 0.9f)
        return base.above(2)
    }

    // ---- The zones ----

    /**
     * Keeps [city]'s crowd zone in [TownZones] without ever clobbering its village's zone. What it guards against: [TownZones.add]
     * first removes every zone whose centre is exactly the new one's (`zones.removeIf { it.center == center }`), and [Towns.at]
     * answers with the FIRST zone in the list that takes a position in.
     *
     * - No living village ([bellPos] null, no record, or Living Villages off): the old behaviour, a crowd zone of [CharterCity.radius]
     *   round the centre, unless a village zone sits on that exact centre (then it is left to the village).
     * - The bell IS the centre: no crowd zone at all; the village's zone is the town (its people, no passers-by).
     * - Otherwise: the crowd zone round the centre is added only when missing or its radius changed (so the list is not churned
     *   daily), and any village zone that overlaps the city is moved ahead of it, so that inside the village's own square
     *   [Towns.at] answers with the village (its folk adopted to the bell, no crowds) and outside it with the city (crowds).
     */
    fun syncZoneSafely(level: ServerLevel, city: CharterCity, bellPos: BlockPos?) {
        val zones = TownZones.get(level.server.overworld())
        val linked = bellPos != null && Villages.enabled() && Villages.byKey(level, bellPos.asLong())?.let { it.state != Live.LOST } == true
        if (!linked) {
            if (zones.zones.none { it.village && it.center == city.center }) cityZone(zones, city)
            return
        }
        if (bellPos == city.center) return
        cityZone(zones, city)
        val cityAt = zones.zones.indexOfFirst { !it.village && it.center == city.center }
        if (cityAt < 0) return
        val behind = zones.zones.subList(cityAt + 1, zones.zones.size).filter { it.village && overlaps(it, city) }
        if (behind.isEmpty()) return
        zones.zones.removeAll(behind.toSet())
        zones.zones.addAll(cityAt, behind)
        zones.setDirty()
    }

    /**
     * The crowd zone round [city]'s centre, added or put right only if it is missing or its radius is not the city's; never where a
     * village's own zone sits on that exact centre ([TownZones.add] would remove it).
     */
    private fun cityZone(zones: TownZones, city: CharterCity) {
        val have = zones.zones.firstOrNull { it.center == city.center }
        if (have != null && have.village) return
        if (have == null || have.radius != city.radius) zones.add(city.center, city.radius)
    }

    private fun overlaps(z: TownZones.Zone, city: CharterCity): Boolean =
        abs(z.center.x - city.center.x) <= z.radius + city.radius && abs(z.center.z - city.center.z) <= z.radius + city.radius

    // ---- The people ----

    /** [r]'s body, if it is about. */
    private fun bodyOf(level: ServerLevel, r: Resident): Townsperson? =
        r.uuid?.let { level.getEntity(it) as? Townsperson }?.takeIf { it.isAlive && it.resident == r.id }

    /** The town a body of the village [rec] belongs to, as VillageGrowth gives its newcomers. */
    private fun villageTown(level: ServerLevel, rec: VillageRec): Town {
        val bell = BlockPos.of(rec.key)
        return Town(bell, rec.radius, Villages.places(level, rec.key)?.market ?: bell, null, true)
    }

    /**
     * A new resident of [city], on the record and in the world: a [Resident] of the village whose bell is [bellPos] (of the city's
     * centre where it has no living village), named in the land's tongue ([VillageGrowth.style]), with a look of their [role], a free
     * home and bed of the village's (the nearest free one to [home], else to [pos]), and a body made at [pos] with [work] as their
     * work block, bound to the record at once. From the next look their [io.github.vaspyyy.guildmark.townsfolk.Days.life] is the
     * village's: agenda, bed, lamps, stall, hauling. The street hears of them ([Witness.newcomer]).
     *
     * With no free bed today they come all the same, homeless until VillageLife finds them one. Null (and nothing made) if [pos] is
     * not loaded or the village is at Village Folk's cap ([VillageAdopt.maxFolk]). With no living village there is no home or bed to
     * give, and none is asked for.
     */
    private fun spawnLivingResident(
        level: ServerLevel,
        city: CharterCity,
        bellPos: BlockPos?,
        pos: BlockPos,
        role: TownRole,
        work: BlockPos?,
        home: BlockPos?,
        post: BlockPos?,
        facing: Direction?,
    ): Townsperson? {
        if (level.dimension() != Level.OVERWORLD || !level.isLoaded(pos)) return null
        val rec = livingVillage(level, bellPos)
        val centre = rec?.let { BlockPos.of(it.key) } ?: city.center
        val residents = Residents.get(level)
        val living = residents.byCentre(centre).filter { it.alive }
        val places = rec?.let { Villages.places(level, it.key) }
        var homeId = -1
        var bed: BlockPos? = null
        if (rec != null) {
            if (living.size >= VillageAdopt.maxFolk()) return null
            val used = living.groupingBy { it.home }.eachCount()
            val from = home ?: pos
            val free = rec.homes.filter { !it.gone && it.beds.isNotEmpty() && (used[it.id] ?: 0) < it.beds.size }
                .minByOrNull { BlockPos.of(it.door).distSqr(from) }
            if (free != null) {
                homeId = free.id
                bed = Births.freeBed(level, free.beds.map { BlockPos.of(it) }, living)
            }
        }
        val id = residents.newId()
        val seed = centre.asLong() * 31 + id
        val look: Int
        val woman: Boolean
        if (role == TownRole.CHILD) {
            look = Math.floorMod(seed ushr 3, maxOf(1, TownRole.CHILD.common).toLong()).toInt()
            woman = Names.woman(TownRole.CHILD, look, seed)
        } else {
            woman = (seed ushr 17) and 1L == 0L
            look = VillageGrowth.look(role, woman, seed)
        }
        val style = rec?.let { VillageGrowth.style(level, it) } ?: CityStyle.forBiome(level.getBiome(centre))
        val kin = if (homeId >= 0) living.firstOrNull { it.home == homeId && it.role != TownRole.CHILD } else null
        val family = kin?.family ?: Names.family(style, seed)
        val town = if (rec != null) villageTown(level, rec) else Towns.at(level, city.center)
        val homePos = home ?: places?.lodgings?.get(homeId)?.front?.inside ?: pos
        val p = Townsfolk.spawn(level, pos, role, work = work, home = homePos, post = post, facing = facing, town = town, look = look) ?: return null
        if (p.isRemoved) return null
        val r = Resident(
            id, p.uuid, centre, -1, Names.given(style, woman, seed), family, role, look, homeId, bed, false,
            Residents.traits(seed), true, -1L, VillageBoards.day(level),
        )
        p.resident = id
        Residents.named(p, r)
        residents.add(r)
        bed?.let { if (Places.loaded(level, it, 16)) Furnish.hold(level, it) }
        Witness.newcomer(level, r)
        return p
    }

    /**
     * One of [city]'s people at [pos]: a living resident of its bell ([spawnLivingResident]), or where none can
     * be made (Village Folk's cap reached, Living Villages off) one of its plain townsfolk of the crowd zone's town, as the city
     * always had. [post] and [facing] are where they stand to work (behind a counter, at a gate). Null if nobody could be made.
     */
    fun spawnTownsperson(
        level: ServerLevel,
        city: CharterCity,
        pos: BlockPos,
        role: TownRole,
        work: BlockPos? = null,
        home: BlockPos? = null,
        post: BlockPos? = null,
        facing: Direction? = null,
    ): Townsperson? =
        spawnLivingResident(level, city, city.bellPos, pos, role, work, home, post, facing)
            ?: Townsfolk.spawn(level, pos, role, work = work, home = home ?: pos, post = post, facing = facing, town = Towns.at(level, city.center))

    /**
     * Takes [city]'s folk who live no village life into the village whose bell is [bellPos], [ADOPT_MAX] at most a pass and a pass
     * every [ADOPT_EVERY] ticks a city (a call in between does nothing), never past Village Folk's cap. Two kinds, in this order:
     *
     * 1. residents the game took in centred on the city's centre (founding folk, builders' hands, all set down with the old crowd
     *    zone's town): moved to the bell as [VillageAdopt]'s own migration moves those in a village's box (same id, name and ways;
     *    their old home number and bed meant nothing to the village and are let go, so VillageLife gives them one of its own);
     * 2. bare bodies (no resident yet, not a crowd passer-by, captive, watcher, tale's or faction's, not named by hand) loaded on
     *    the city's ground: given the village's town and taken in by [Residents.adopt], which centres them on the bell.
     *
     * How many were taken in. Nothing without a living village, or with the city's centre in a capital.
     */
    fun adoptBareFolk(level: ServerLevel, city: CharterCity, bellPos: BlockPos?): Int {
        val rec = livingVillage(level, bellPos) ?: return 0
        val now = level.gameTime
        val last = lastAdopt[city.id]
        if (last != null && now - last in 0 until ADOPT_EVERY) return 0
        lastAdopt[city.id] = now
        if (insideCapital(level, city.center)) return 0
        val bell = BlockPos.of(rec.key)
        val town = villageTown(level, rec)
        val residents = Residents.get(level)
        var room = VillageAdopt.maxFolk() - residents.byCentre(bell).count { it.alive }
        var done = 0
        if (city.center != bell) {
            for (r in residents.byCentre(city.center)) {
                if (done >= ADOPT_MAX || room <= 0) break
                if (!r.alive || r.planned >= 0) continue
                r.bed?.let { if (level.isLoaded(it)) Furnish.release(level, it) }
                val moved = Resident(
                    r.id, r.uuid, bell, r.planned, r.given, r.family, r.role, r.look, -1, null, false, r.traits, r.alive, r.died,
                    r.since, r.left, r.craft, r.pinned,
                )
                residents.add(moved)
                bodyOf(level, moved)?.let { p ->
                    p.town = town
                    p.life = null
                    p.lifeLooked = 0
                }
                done++
                room--
            }
        }
        if (done >= ADOPT_MAX || room <= 0) return done
        val c = city.center
        val box = AABB(
            (c.x - city.radius).toDouble(), (c.y - 48).toDouble(), (c.z - city.radius).toDouble(),
            (c.x + city.radius + 1).toDouble(), (c.y + 48).toDouble(), (c.z + city.radius + 1).toDouble(),
        )
        val bare = level.getEntitiesOfClass(Townsperson::class.java, box) { p ->
            p.isAlive && p.resident < 0 && !p.crowd && !p.watcher && p.captiveOf < 0 && p.tale < 0 && p.director == null &&
                p.customName == null && Faction.of(p.role) == null
        }
        for (p in bare) {
            if (done >= ADOPT_MAX || room <= 0) break
            p.town = town
            Residents.adopt(level, p)
            if (p.resident >= 0) {
                done++
                room--
            }
        }
        return done
    }

    /**
     * Asks the census to count the village whose bell is [bellPos] again now, ahead of the others (a [CivicBuilder] site finished,
     * a plot surveyed), so new beds, ovens, stalls and lamps are its people's at once; [notify] is told the count when it is done.
     * Whether a count was asked for (false with no village there).
     */
    fun triggerRecount(level: ServerLevel, bellPos: BlockPos?, notify: UUID? = null): Boolean {
        val bell = bellPos ?: return false
        val rec = Villages.byKey(level, bell.asLong()) ?: return false
        if (rec.state == Live.LOST) return false
        Villages.recount(level, rec.key, notify)
        return true
    }

    /**
     * A line in the chronicle of the village whose bell is [bellPos] ([kind]: one of the NOTE_ constants; [arg]: the words it is
     * about, already readable, as `village info` shows them in `village.guildmark.chronicle.<kind>`). Whether it was written. The
     * chronicle keeps its last 12 lines: note what the town will talk of, not every small thing.
     */
    fun noteChronicle(level: ServerLevel, bellPos: BlockPos?, kind: String, arg: String = ""): Boolean {
        val bell = bellPos ?: return false
        if (!Villages.enabled() || Villages.byKey(level, bell.asLong()) == null) return false
        Villages.note(level, bell.asLong(), kind, arg)
        return true
    }

    /** [law] enacted or repealed, in the village's chronicle by its name. */
    fun noteLaw(level: ServerLevel, bellPos: BlockPos?, law: CivicLaw, enacted: Boolean): Boolean =
        noteChronicle(level, bellPos, if (enacted) NOTE_LAW_ENACTED else NOTE_LAW_REPEALED, law.label.string)

    // ---- The pulse ----

    /**
     * What [city] really is today, read from the world. [livingResidents] and [realBeds] are the village's (its census homes) when it
     * has one, else the residents set down at the city's centre and its plots' housing; the stocks are its village market's (meals
     * by [Good.food]; ale on tap and on the shelf; coal and iron in the market and the smithy) or, with no market, what its larder
     * plots hold (read, not moved, see [CityStockpile.countPlotGoods]). [waitingBuildMaterials] and [waitingSummary] are filled by
     * whoever shows it (`pulse.copy(...)` with [BuildStockpile.missingSummary]). [moodReasonKey] says in a few words why morale moves.
     */
    data class CityPulse(
        val linkedVillage: Boolean,
        val bellPos: BlockPos?,
        val insideCapital: Boolean,
        val villageName: String,
        val livingResidents: Int,
        val realBeds: Int,
        val emptyBeds: Int,
        val foodStock: Int,
        val foodTarget: Int,
        val rationing: Boolean,
        val hungryYesterday: Int,
        val breadStock: Int,
        val aleStock: Int,
        val candleStock: Int,
        val coalStock: Int,
        val ironStock: Int,
        val fortuneState: String,
        val fortuneScore: Int,
        val aetherStrain: Int,
        val aetherTierId: String,
        val industrialUnrest: Boolean,
        val lampCount: Int,
        val candlesShort: Boolean,
        val waitingBuildMaterials: Boolean = false,
        val waitingSummary: String = "",
        val moodReasonKey: String = REASON_STEADY,
    ) {
        val overcrowded: Boolean get() = livingResidents > realBeds && livingResidents > 0
        val surplus: Boolean get() = foodTarget > 0 && foodStock >= foodTarget
    }

    /**
     * [city]'s [CityPulse] now. Cheap with a living village (it reads what the registry, the market and the fortunes keep in memory);
     * without one, and with [scanPlots], it reads the larder plots' chests in loaded chunks for its stocks, so call it once a day or
     * on demand, not every tick.
     */
    fun samplePulse(level: ServerLevel, city: CharterCity, bellPos: BlockPos?, scanPlots: Boolean = true): CityPulse {
        val rec = bellPos?.takeIf { Villages.enabled() }?.let { Villages.byKey(level, it.asLong()) }?.takeIf { it.state != Live.LOST }
        val capital = insideCapital(level, bellPos ?: city.center)
        val centre = rec?.let { BlockPos.of(it.key) } ?: city.center
        val living = Residents.get(level).byCentre(centre).count { it.alive }
        val beds = rec?.homes?.filter { !it.gone }?.sumOf { it.beds.size } ?: city.plots.sumOf { it.role.housing }
        val entry = rec?.let { Markets.find(level, it.key) }
        val food: Double
        val target: Double
        val hungry: Double
        val bread: Double
        val ale: Double
        val candle: Double
        val coal: Double
        val iron: Double
        if (entry != null) {
            val m = entry.market
            food = CityStockpile.meals(m)
            target = CityStockpile.mealTarget(entry)
            hungry = m.hungry.lastOrNull() ?: 0.0
            bread = m.stock(Good.BREAD)
            ale = CityStockpile.ale(m)
            candle = m.stock(Good.CANDLE)
            coal = m.stock(Good.COAL) + m[Site.SMITHY, Good.COAL]
            iron = m.stock(Good.IRON) + m[Site.SMITHY, Good.IRON]
        } else {
            val held: Map<Good, Double> = if (scanPlots) CityStockpile.countPlotGoods(level, city) else emptyMap()
            food = held.entries.sumOf { (g, u) -> u * g.food }
            target = maxOf(6.0, living * 2.0)
            hungry = 0.0
            bread = held[Good.BREAD] ?: 0.0
            ale = 0.0
            candle = held[Good.CANDLE] ?: 0.0
            coal = held[Good.COAL] ?: 0.0
            iron = held[Good.IRON] ?: 0.0
        }
        val rationing = if (entry != null) food < target * 0.35 || hungry >= 1.0 else scanPlots && living > 0 && food < target * 0.35
        val times = rec?.let { Fortunes.times(level, it.key) } ?: Times.STEADY
        val score = rec?.let { Fortunes.score(level, it.key) } ?: 0
        val strain = AetherData.strainAt(level, city.center)
        val tier = AetherTier.of(strain)
        val lamps = rec?.let { Villages.places(level, it.key)?.lamps?.size } ?: 0
        val candlesShort = rec != null && entry != null && Rationing.short(level, rec.key)
        val pulse = CityPulse(
            linkedVillage = rec != null,
            bellPos = rec?.let { BlockPos.of(it.key) } ?: bellPos,
            insideCapital = capital,
            villageName = rec?.name ?: "",
            livingResidents = living,
            realBeds = beds,
            emptyBeds = (beds - living).coerceAtLeast(0),
            foodStock = food.roundToInt(),
            foodTarget = target.roundToInt(),
            rationing = rationing,
            hungryYesterday = hungry.roundToInt(),
            breadStock = bread.roundToInt(),
            aleStock = ale.roundToInt(),
            candleStock = candle.roundToInt(),
            coalStock = coal.roundToInt(),
            ironStock = iron.roundToInt(),
            fortuneState = times.id,
            fortuneScore = score,
            aetherStrain = strain.roundToInt(),
            aetherTierId = tier.id,
            industrialUnrest = strain >= UNREST_STRAIN,
            lampCount = lamps,
            candlesShort = candlesShort,
        )
        return pulse.copy(moodReasonKey = moodReason(pulse, times))
    }

    /** Why morale moves, the most pressing first: hunger, factory smog, crowding, dark streets, hard times, then the good news. */
    private fun moodReason(p: CityPulse, times: Times): String = when {
        p.rationing -> REASON_HUNGRY
        p.industrialUnrest -> REASON_AETHER
        p.linkedVillage && p.overcrowded -> REASON_OVERCROWDED
        p.candlesShort || (p.linkedVillage && p.livingResidents > 0 && p.lampCount == 0) -> REASON_DARK
        times <= Times.LEAN -> REASON_HARD_TIMES
        p.surplus -> REASON_GRANARIES
        times >= Times.GOOD -> REASON_GOOD_TIMES
        !p.linkedVillage -> REASON_UNLINKED
        else -> REASON_STEADY
    }

    /** [pulse] as a few short lines for the Imperial Ledger, `/empire` or the founder's talk. */
    fun pulseLines(pulse: CityPulse): List<Component> {
        val out = ArrayList<Component>()
        out.add(
            when {
                pulse.insideCapital -> Component.translatable(KEY_PULSE_CAPITAL)
                pulse.linkedVillage && pulse.bellPos != null -> Component.translatable(KEY_PULSE_VILLAGE, pulse.villageName, pulse.bellPos.toShortString())
                else -> Component.translatable(KEY_PULSE_UNLINKED)
            },
        )
        out.add(Component.translatable(KEY_PULSE_FOLK, pulse.livingResidents, pulse.realBeds, pulse.emptyBeds))
        out.add(Component.translatable(KEY_PULSE_LARDER, pulse.foodStock, pulse.foodTarget, pulse.breadStock, pulse.aleStock))
        out.add(Component.translatable(KEY_PULSE_STORES, pulse.candleStock, pulse.coalStock, pulse.ironStock))
        if (pulse.rationing) out.add(Component.translatable(KEY_PULSE_RATIONING).withStyle(ChatFormatting.RED))
        if (pulse.linkedVillage) {
            out.add(Component.translatable(if (pulse.candlesShort) KEY_PULSE_LAMPS_SHORT else KEY_PULSE_LAMPS, pulse.lampCount))
            out.add(Component.translatable(KEY_PULSE_FORTUNE, Component.translatable(fortuneKey(pulse.fortuneState)), signed(pulse.fortuneScore)))
        }
        val tier = AetherTier.entries.firstOrNull { it.id == pulse.aetherTierId } ?: AetherTier.CALM
        out.add(Component.translatable(KEY_PULSE_AETHER, pulse.aetherStrain, tier.label))
        if (pulse.industrialUnrest) out.add(Component.translatable(KEY_PULSE_UNREST).withStyle(ChatFormatting.LIGHT_PURPLE))
        if (pulse.waitingBuildMaterials) out.add(Component.translatable(KEY_PULSE_WAITING, pulse.waitingSummary))
        out.add(Component.translatable(KEY_PULSE_MOOD, Component.translatable(pulse.moodReasonKey)))
        return out
    }

    // ---- The real day ----

    /**
     * One civic day of [city] as the world really has it. [moraleDelta] and [prosperityDelta] are what to ADD to the city's morale
     * and prosperity (each eased toward a target, as EmpireSim always eased them); [taxMarks] is the day's whole income, to add to
     * the treasury and show as `dailyTaxIncome` (the excise of the larder's intake and the tithe's take in it, the feast's and the
     * ward-lights' cost out of it; never below 1 unless the laws cost more than the day brought). [pulse] is the town as the day
     * leaves it, [laws] what its physical laws did, and [summary] the Morning Herald's line. Nothing on [city] is changed here:
     * EmpireSim applies the numbers.
     */
    data class DayOutcome(
        val moraleDelta: Int,
        val prosperityDelta: Int,
        val taxMarks: Int,
        val pulse: CityPulse,
        val laws: CityStockpile.LawReport,
        val summary: Component,
    )

    /** How each [Times] weighs on morale and on prosperity. */
    private fun timesMorale(t: Times): Int = when (t) {
        Times.HARD -> -8
        Times.LEAN -> -4
        Times.STEADY -> 0
        Times.GOOD -> 4
        Times.THRIVING -> 7
    }

    private fun timesProsperity(t: Times): Int = when (t) {
        Times.HARD -> -8
        Times.LEAN -> -4
        Times.STEADY -> 0
        Times.GOOD -> 4
        Times.THRIVING -> 8
    }

    /** What Aether-Strain's tier costs a town's morale and prosperity: nothing while calm, heavily once Scarred or Fractured. */
    private fun aetherMorale(t: AetherTier): Int = when (t) {
        AetherTier.CALM -> 0
        AetherTier.HUMMING -> -2
        AetherTier.SCARRED -> -8
        AetherTier.FRACTURED -> -15
    }

    private fun aetherProsperity(t: AetherTier): Int = when (t) {
        AetherTier.CALM, AetherTier.HUMMING -> 0
        AetherTier.SCARRED -> -4
        AetherTier.FRACTURED -> -8
    }

    /**
     * [city]'s day, from its [CityPulse], its larder ([CityStockpile.harvestPlotContainers]), its physical laws
     * ([CityStockpile.applyPhysicalLaws]: a real feast, a real tithe, real ward-lights) and its other laws' flat numbers. With
     * [runStockpile] false the chests and the market are left alone (a preview). The larder and the laws act once a day per city,
     * so EmpireSim's catch-up of several days gets the same reports back and changes nothing twice.
     *
     * Morale: 50, plus its plots (20 at most), its stewards and laws, a living village (+3), food (rationing -15, a surplus +6),
     * meals gone without, crowding, its lamps, its times (-8 to +7), Aether-Strain (to -15 when Fractured) and fine Hearthcraft fare
     * in its larder. Prosperity: as EmpireSim had it (plots, districts, era, laws) with food, the times, the larder's goods and the
     * strain. Taxes: as EmpireSim had them, morale-weighted, cut to 60% while rationing, plus the excise and the laws' net Marks.
     */
    fun computeRealDayOutcome(level: ServerLevel, city: CharterCity, bellPos: BlockPos?, runStockpile: Boolean = true): DayOutcome {
        val intake = if (runStockpile) CityStockpile.harvestPlotContainers(level, city, bellPos) else null
        val laws = if (runStockpile) CityStockpile.applyPhysicalLaws(level, city, bellPos) else CityStockpile.LawReport()
        // After the larder and the laws, so the pulse is the market as the day leaves it
        val pulse = samplePulse(level, city, bellPos)
        val times = Times.entries.firstOrNull { it.id == pulse.fortuneState } ?: Times.STEADY
        val tier = AetherTier.entries.firstOrNull { it.id == pulse.aetherTierId } ?: AetherTier.CALM
        val physical = setOf(CivicLaw.FEAST_DAYS, CivicLaw.HARVEST_TITHE, CivicLaw.WARD_LIGHTING)
        val flat = if (runStockpile) city.activeLaws.filter { it !in physical } else city.activeLaws.toList()
        val lawMorale = flat.sumOf { it.moraleDelta } + laws.moraleDelta
        val lawProsperity = flat.sumOf { it.prosperityDelta } + laws.prosperityDelta
        val lawTax = flat.sumOf { it.taxDelta }

        var morale = 50
        morale += city.plots.sumOf { it.role.moraleScore }.coerceAtMost(20)
        morale += city.stewards.size * 2
        morale += lawMorale
        if (pulse.linkedVillage) morale += 3
        when {
            pulse.rationing -> morale -= 15
            pulse.surplus -> morale += 6
            pulse.foodTarget > 0 && pulse.foodStock * 10 >= pulse.foodTarget * 6 -> morale += 2
        }
        morale -= pulse.hungryYesterday.coerceAtMost(10)
        if (pulse.linkedVillage) {
            if (pulse.overcrowded) morale -= 6 else if (pulse.emptyBeds > 0) morale += 1
            if (pulse.candlesShort) morale -= 4 else if (pulse.lampCount >= 4) morale += 2
        }
        morale += timesMorale(times)
        morale += aetherMorale(tier)
        val fine = intake?.fineDishes ?: 0
        if (fine > 0) morale += (1 + fine / 4).coerceAtMost(4)
        val targetMorale = morale.coerceIn(5, 100)
        val moraleDelta = ((targetMorale - city.morale) * 0.3).roundToInt()

        var prosperity = 28
        prosperity += (city.districts.size * 4).coerceAtMost(24)
        prosperity += (city.plots.size * 3).coerceAtMost(30)
        prosperity += (city.era.number - 1) * 6
        prosperity += lawProsperity
        when {
            pulse.rationing -> prosperity -= 12
            pulse.surplus -> prosperity += 8
            pulse.foodTarget > 0 && pulse.foodStock * 10 >= pulse.foodTarget * 6 -> prosperity += 3
        }
        prosperity += timesProsperity(times)
        prosperity += aetherProsperity(tier)
        val supplied = intake?.goodsAdded ?: 0
        if (supplied > 0) prosperity += (supplied / 8).coerceIn(1, 6)
        val targetProsperity = prosperity.coerceIn(10, 100)
        val prosperityDelta = ((targetProsperity - city.prosperity) * 0.25).roundToInt()

        val newMorale = (city.morale + moraleDelta).coerceIn(0, 100)
        val baseTax = 4 + city.tier.ordinal * 8 + city.plots.sumOf { it.role.dailyMarks } + lawTax
        var factor = 0.6 + (newMorale / 100.0) * 0.6
        if (pulse.rationing) factor *= 0.6
        val income = (baseTax * factor).roundToInt().coerceAtLeast(1)
        val taxMarks = income + (intake?.exciseMarks ?: 0) + laws.taxDelta

        val reason = when {
            laws.titheAngered -> REASON_TITHE
            laws.feastHeld && !pulse.rationing -> REASON_FEAST
            fine > 0 && pulse.moodReasonKey == REASON_STEADY -> REASON_FINE_FARE
            else -> pulse.moodReasonKey
        }
        val summary = Component.empty()
            .append(Component.translatable(KEY_SUMMARY, city.name, signed(moraleDelta), taxMarks, Component.translatable(reason)))
        intake?.takeIf { it.any }?.let { summary.append(" ").append(it.summary) }
        for (line in laws.lines) summary.append(" ").append(line)
        return DayOutcome(moraleDelta, prosperityDelta, taxMarks, pulse, laws, summary)
    }

    /** [n] with its sign ("+3", "-2", "+0"). */
    private fun signed(n: Int): String = String.format(Locale.ROOT, "%+d", n)
}
