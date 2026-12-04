package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.economy.Good
import io.github.vaspyyy.guildmark.economy.Market
import io.github.vaspyyy.guildmark.economy.Markets
import io.github.vaspyyy.guildmark.economy.Tally
import io.github.vaspyyy.guildmark.townsfolk.Activity
import io.github.vaspyyy.guildmark.townsfolk.Jobs
import io.github.vaspyyy.guildmark.townsfolk.Places
import io.github.vaspyyy.guildmark.townsfolk.Speech
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.townsfolk.Townsperson
import io.github.vaspyyy.guildmark.townsfolk.scenes.Aside
import io.github.vaspyyy.guildmark.townsfolk.scenes.GoTo
import io.github.vaspyyy.guildmark.townsfolk.scenes.Move
import io.github.vaspyyy.guildmark.townsfolk.scenes.Now
import io.github.vaspyyy.guildmark.townsfolk.scenes.Play
import io.github.vaspyyy.guildmark.townsfolk.scenes.Stage
import io.github.vaspyyy.guildmark.townsfolk.scenes.Turn
import io.github.vaspyyy.guildmark.townsfolk.scenes.Wait
import io.github.vaspyyy.guildmark.townsfolk.scenes.Words
import io.github.vaspyyy.guildmark.townsfolk.talk.Ask
import io.github.vaspyyy.guildmark.townsfolk.talk.Kind
import io.github.vaspyyy.guildmark.townsfolk.talk.Street
import io.github.vaspyyy.guildmark.townsfolk.talk.Topic
import io.github.vaspyyy.guildmark.townsfolk.talk.Utterance
import io.github.vaspyyy.guildmark.townsfolk.talk.sources.Say
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.Holder
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.levelgen.structure.BoundingBox
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Street life in a player-founded [CharterCity] (Pillar #1, "Real Living Cities"): walking down its streets shows and sounds what is
 * really happening in it, in its own townsfolk, in the capital's scenes' gentle style (townsfolk/scenes). Every part is an ordinary
 * [Aside] taken only from someone who is free ([Aside.free]: up and about, idle, in nobody's charge, in no danger), broken off by
 * danger, a player's word, a new stretch of their day or no player near, and a few minutes long at most; nobody is teleported, woken
 * or kept from a fight, and the days ([io.github.vaspyyy.guildmark.townsfolk.Days]) and village life stay the backbone. Six scenes, each
 * following a real record:
 *
 * 1. **The bread queue**: bread short at the city's market (else its larder thin against its beds, or the rationing it is told of,
 *    [reportRationing]) between six and one: two to four idle folk walk to the city's bakery (else granary, else stall, else its heart),
 *    stand in a loose line looking worried at the door, and mutter about bare shelves.
 * 2. **The foreman and onlookers**: a [BuildSite] going up has its builder at the lot hammering (wood thunking, sparks flying); held up
 *    (its steps standing still, or waiting on supplies as [reportSupplyWait] says) the builder stands at the supply barrel looking down
 *    the road and beckoning for the wagon. A passer-by or two stop to watch.
 * 3. **The topping out** ([triggerToppingOut]): a building just finished has up to five folk gather at its door, gaze up at the new
 *    roof, wave and cheer, with the bell, a chime and the crowd's cheer.
 * 4. **The Aether unrest**: where the regional Aether-Strain is [STRAIN] or more, the folk about drift in ash and a violet haze, and one
 *    now and then grumbles and points at the city's foundry or arcane district: a human reason to raise a Prayer Ward Pylon.
 * 5. **The feast evening** ([markFeastHeld]): on a feast day, from dusk, up to five folk gather by the tavern (else the city's heart),
 *    clapping along to a note-block chord, lanterns raised after dark.
 * 6. **The morning walk-up** ([triggerMorningGreeting]): a player wakes in the city and the nearest one or two folk walk a few steps
 *    closer and wave.
 *
 * It is decided here on the server every [EVERY] ticks, only for a city with a player inside it or within [SEEN] blocks of its heart,
 * and only round that player; no chunk is loaded for it and nothing is saved ([clearRuntime] forgets it all as the server stops). It
 * reads only types that already stand (the city, its plots and build sites, the markets, the Aether) and what it is handed as
 * primitives, so it compiles on its own; what a sibling system knows better it may be told.
 */
object CityStreetLife {
    /** Ticks between passes, and the tick of each [EVERY] a pass runs on (clear of the empire's other passes). */
    private const val EVERY = 60
    private const val PHASE = 41

    /** How near a city's heart a player must be (if not inside it) for its streets to come alive, and how near them a scene's place must be. */
    private const val SEEN = 72.0
    private const val NEAR = 64.0

    /** The fewest ticks before the same person is drawn into a street scene again, and into another morning walk-up. */
    private const val AGAIN = 6000L
    private const val MORNING_AGAIN = 1200L

    /** How long an unvoiced line stays up, and the fewest ticks between one gathering's lines. */
    private const val MURMUR = 70L
    private const val TALK_EVERY = 200L

    /** How long a gathering is kept after the last pass that wanted it, and how long a door found (or not) is believed. */
    private const val LINGER = 600L
    private const val DOOR_KEPT = 12000L

    /** The bread queue: the clock's hours it forms in, how far it draws folk from, how many stand in it, and its longest morning. */
    private const val QUEUE_FROM = 6
    private const val QUEUE_TO = 13
    private const val QUEUE_PULL = 28.0
    private const val QUEUE_LEAST = 2
    private const val QUEUE_MOST = 4
    private const val QUEUE_WINDOW = 2400L

    /** The works: how far a watcher comes from, how many watch at once and how often one stops, how long the steps must stand still to be held up, and the builder's breather between bouts. */
    private const val WORKS_PULL = 18.0
    private const val WATCHERS = 2
    private const val WATCH_EVERY = 200L
    private const val STALLED = 100L
    private const val BUILDER_REST = 120L

    /** The topping out: how far folk come from, how many, and how long the gathering lasts. */
    private const val TOPPING_PULL = 40.0
    private const val TOPPING_MOST = 5
    private const val TOPPING_WINDOW = 900L

    /** The Aether unrest: the regional strain the folk feel (Scarred is 50, a little before it they notice), how far they react from, and how often one grumbles. */
    private const val STRAIN = 45.0
    private const val AETHER_PULL = 20.0
    private const val AETHER_EVERY = 600L

    /** The feast evening, in ticks into the day (0 at six in the morning): when it gathers, from when lanterns are raised; how far folk come from and how many. */
    private const val FEAST_FROM = 11500L
    private const val FEAST_TO = 15000L
    private const val DUSK = 12000L
    private const val FEAST_PULL = 32.0
    private const val FEAST_MOST = 5

    /** The morning walk-up: how far off the folk who come over may be, and how many come. */
    private const val MORNING_PULL = 18.0
    private const val MORNING_MOST = 2

    /** The heights tried for ground, nearest first. */
    private val DY = intArrayOf(0, 1, -1, 2, -2, 3, -3)

    /** The builder's clips at the lot. */
    private val CLIPS = arrayOf(Activity.NAIL, Activity.HAMMER, Activity.SAW)

    /** A warm major chord's roots on the note block's scale (0 is F sharp): C, F and G, the town band's three. */
    private val ROOTS = intArrayOf(6, 11, 13)

    /** The crowd's cheer (works.cheer in sounds.json), as the capital's topping out has it. */
    private val CHEER: Holder<SoundEvent> = Holder.direct(SoundEvent.createFixedRangeEvent(Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "works.cheer"), 48f))

    // ---- What is kept while the server runs (nothing is saved) ----

    private enum class Scene { QUEUE, WATCH, TOPPING, FEAST }

    /**
     * Folk drawn together for one [scene] in city [city]: gathered round [at] (the ground before a door, a lot's middle, a square),
     * looking at [look], until [until]; [most] at once, kept off [box] (the building itself). A queue lines up out of [door] the way
     * [out] goes; [reach] is how far round [at] the ring stands; [arg] is a Speech argument its lines name (the building topped out).
     */
    private class Gathering(
        val scene: Scene, val city: Int, val at: BlockPos, val look: Vec3, var until: Long, val most: Int, val box: BoundingBox?,
        val door: BlockPos = at, val out: Direction? = null, val arg: String = "", val reach: Double = 2.0, val label: Component? = null,
    ) {
        val members = LinkedHashMap<Townsperson, Aside>()
        val spots = HashMap<Townsperson, BlockPos>()
        var said = Long.MIN_VALUE / 2
        var fx = Long.MIN_VALUE / 2
        var last = Long.MIN_VALUE / 2

        /** Those whose part is over (or who are gone) let go of. */
        fun prune() {
            val gone = members.entries.filter { (p, a) -> !p.isAlive || p.isRemoved || a.over || p.director !== a }.map { it.key }
            for (p in gone) {
                members.remove(p)
                spots.remove(p)
            }
        }
    }

    /** Where a scene happens: [stand] the ground before it, [look] what they look at, its [door] and which way is [out] (if a door was found), its [box] and its name. */
    private class Place(val stand: BlockPos, val look: Vec3, val door: BlockPos, val out: Direction?, val box: BoundingBox?, val label: Component)

    private class Front(val door: BlockPos, val out: Direction)
    private class Looked(val at: Long, val front: Front?)

    /** A site's steps as last seen: the step, since when it has stood there, and when it was last looked at. */
    private class Progress(val step: Int, val since: Long, var seen: Long)

    /** A site held up for want of [mat] (told by the supplies), its barrel if known, and the step it was held at (-1 until seen). */
    private class Waiting(val mat: String, val barrel: BlockPos?, var step: Int = -1)

    private class Building(val who: Townsperson, val aside: Aside)
    private class Rationed(val short: Boolean, val day: Long)

    private val gatherings = HashMap<String, Gathering>()
    private val drawn = WeakHashMap<Townsperson, Long>()
    private val progress = HashMap<Long, Progress>()
    private val waits = HashMap<Long, Waiting>()
    private val builders = HashMap<Long, Building>()
    private val builderRest = HashMap<Long, Long>()
    private val rationed = HashMap<Int, Rationed>()
    private val feasts = HashMap<Int, Long>()
    private val nextAether = HashMap<Int, Long>()
    private val announced = HashMap<String, Long>()
    private val doors = HashMap<String, Looked>()
    private var rotation = 0
    private var warned = false

    // ---- The pass ----

    /** Every server tick (cheap: one tick in [EVERY] does anything): each city a player is in, or near the heart of, comes alive round them. */
    fun tick(server: MinecraftServer) {
        if (server.tickCount % EVERY != PHASE || !Empire.enabled()) return
        val level = server.overworld()
        val store = Empires.peek(level) ?: return
        if (store.cities.isEmpty()) return
        val players = level.players().filter { !it.isSpectator && it.isAlive }
        if (players.isEmpty()) return
        val now = level.gameTime
        expire(now)
        rotation++
        for (city in store.cities) {
            val watching = players.filter { watches(city, it) }
            if (watching.isEmpty()) continue
            // Several players in one city: round them in turn, one a pass
            val player = watching[Math.floorMod(rotation, watching.size)]
            if (!level.isLoaded(player.blockPosition())) continue
            try {
                pass(level, city, player, now)
            } catch (e: RuntimeException) {
                if (!warned) Guildmark.LOGGER.warn("City street life failed in {} (once only)", city.name, e)
                warned = true
            }
        }
    }

    private fun pass(level: ServerLevel, city: CharterCity, player: ServerPlayer, now: Long) {
        val time = dayTime(level)
        val hour = ((time / 1000L + 6L) % 24L).toInt()
        if (hour in QUEUE_FROM until QUEUE_TO && short(level, city)) queue(level, city, player, now)
        if (city.buildSites.isNotEmpty()) works(level, city, player, now)
        // A topping out begun with few about: the late-comers drift over
        for (g in gatherings.values.toList()) {
            if (g.scene != Scene.TOPPING || g.city != city.id || g.members.size >= g.most) continue
            if (level.isLoaded(g.at) && g.at.distSqr(player.blockPosition()) <= NEAR * NEAR) gatherTopping(level, city, g, now, 1)
        }
        aether(level, city, player, now)
        if (time in FEAST_FROM..FEAST_TO && feastHeldToday(level, city.id)) feast(level, city, player, now, time)
    }

    /** Whether [player] is in [city], or near enough its heart, for its streets to come alive. */
    private fun watches(city: CharterCity, player: ServerPlayer): Boolean {
        val pos = player.blockPosition()
        if (city.contains(pos)) return true
        val dx = (pos.x - city.center.x).toDouble()
        val dz = (pos.z - city.center.z).toDouble()
        return dx * dx + dz * dz <= SEEN * SEEN
    }

    /** Gatherings past their time let go (their folk back to their day afresh), and what was looked up long ago forgotten. */
    private fun expire(now: Long) {
        val it = gatherings.entries.iterator()
        while (it.hasNext()) {
            val g = it.next().value
            if (now <= g.until) continue
            it.remove()
            end(g)
        }
        progress.values.removeIf { now - it.seen > DOOR_KEPT }
        builderRest.values.removeIf { now - it > DOOR_KEPT }
        doors.values.removeIf { now - it.at > DOOR_KEPT }
        if (announced.size > 512) announced.clear()
    }

    private fun end(g: Gathering) {
        for ((p, a) in g.members.entries.toList()) if (p.director === a) a.end(p, drop = true)
        g.members.clear()
        g.spots.clear()
    }

    // ---- 1. The bread queue ----

    /**
     * Whether [city] is short of bread or food just now: as it was told today ([reportRationing]); else as its market keeps it (no loaf
     * on the shelves, or some gone without today), where it has one (a held village's, or a capital's under it); else its own larder as
     * the daily accounts count it (the food its plots give against a third of its beds). A city with no plots yet is never short.
     */
    fun short(level: ServerLevel, city: CharterCity): Boolean {
        rationed[city.id]?.let { if (it.day == VillageBoards.day(level)) return it.short }
        market(level, city)?.let { m -> return m.stock(Good.BREAD) < 1.0 || m.today(Tally.SHORT, Good.BREAD) > 0.0 }
        if (city.plots.isEmpty()) return false
        return city.plots.sumOf { it.role.foodScore } * 3 < city.populationCapacity()
    }

    /** The market of [city], if markets are on and it has one open. */
    private fun market(level: ServerLevel, city: CharterCity): Market? = try {
        if (!Markets.enabled()) {
            null
        } else {
            ((if (city.originKey != 0L) Markets.find(level, city.originKey) else null) ?: Markets.find(level, city.center.asLong()))?.market
        }
    } catch (e: RuntimeException) {
        null
    }

    private fun queue(level: ServerLevel, city: CharterCity, player: ServerPlayer, now: Long) {
        val place = foodPlace(level, city, player) ?: return
        val key = "queue:${city.id}:${place.door.asLong()}"
        val g = gatherings.getOrPut(key) {
            val most = QUEUE_LEAST + level.random.nextInt(QUEUE_MOST - QUEUE_LEAST + 1)
            Gathering(Scene.QUEUE, city.id, place.stand, place.look, now + QUEUE_WINDOW, most, place.box, place.door, place.out, label = place.label)
        }
        // Still short: the line keeps a while longer; the bread back, it melts away once this runs out
        g.until = maxOf(g.until, now + LINGER)
        g.prune()
        if (g.members.size >= g.most) return
        val bare = market(level, city)?.let { it.stock(Good.BREAD) < 1.0 } == true
        val want = if (g.members.isEmpty()) 2 else 1
        var n = 0
        for (p in candidates(level, city, g.at, QUEUE_PULL, now) { it.role.adult }) {
            if (n >= want || g.members.size >= g.most) break
            val spot = queueSpot(level, g, p) ?: break
            if (!enlist(g, p, queueMoves(city, g, p, spot, bare), 1200, now)) continue
            g.spots[p] = spot
            n++
        }
        if (g.members.size >= 2) {
            announce(level, "queue:${city.id}", g.at, Component.translatable("message.guildmark.empire.street.queue", city.name, place.label), ChatFormatting.YELLOW)
        }
    }

    /** Where the hungry go: the nearest bakery to [player], else granary, else market stall, else the city's heart. */
    private fun foodPlace(level: ServerLevel, city: CharterCity, player: ServerPlayer): Place? {
        for (role in listOf(PlotRole.BAKERY, PlotRole.GRANARY, PlotRole.MARKET_STALL)) {
            val plot = nearestPlot(city, player, role) ?: continue
            place(level, city, plot)?.let { return it }
        }
        return square(level, city, player)
    }

    /** The next place in [g]'s line: out from the door, a step to one side or the other now and then; round the heart if there's no door. */
    private fun queueSpot(level: ServerLevel, g: Gathering, p: Townsperson): BlockPos? {
        val taken = g.spots.values
        val out = g.out ?: return ring(level, g.at, g.reach, Math.PI * 2, p, taken, g.box)
        val side = out.clockWise
        for (k in 0 until 10) {
            val across = when (k % 3) {
                0 -> 0
                1 -> 1
                else -> -1
            }
            ground(level, g.door.relative(out, 2 + k / 3).relative(side, across), g.box, taken)?.let { return it }
        }
        return null
    }

    /** Stood in the line looking at the door: waiting, wringing hands or looking about, a grumble (and a word), a sigh or a shrug. */
    private fun queueMoves(city: CharterCity, g: Gathering, p: Townsperson, spot: BlockPos, bare: Boolean): List<Move> {
        val door = { g.look }
        val r = p.random
        val families = if (bare) listOf("market.no_bread", "streets.queue") else listOf("streets.queue", "market.short")
        val family = families[r.nextInt(families.size)]
        val detail = Speech.of("talk.detail.empire.living.queue", name(city))
        return listOf(
            Wait({ _, _ -> false }, 1 + r.nextInt(30)),
            GoTo({ spot }, Jobs.STROLL, near = 0.8, most = 500),
            Turn(door),
            Play(Activity.QUEUE, 100 + r.nextInt(80), door),
            Play(if (r.nextBoolean()) Activity.WRING_HANDS else Activity.LOOK_ABOUT, 60, door),
            Play(Activity.GRUMBLE, at = door, first = { who -> chatter(g, who, family, detail, "in a chartered city's bread queue") }),
            Play(Activity.QUEUE, 160 + r.nextInt(120), door),
            Play(if (r.nextInt(3) == 0) Activity.SIGH else Activity.SHRUG, at = door),
            Play(Activity.QUEUE, 120 + r.nextInt(80), door),
        )
    }

    // ---- 2. The foreman and onlookers ----

    private fun works(level: ServerLevel, city: CharterCity, player: ServerPlayer, now: Long) {
        for (site in city.buildSites) {
            if (!level.isLoaded(site.origin) || site.origin.distSqr(player.blockPosition()) > NEAR * NEAR) continue
            val key = siteKey(city.id, site.id)
            val box = siteBox(site)
            val held = held(key, site, now)
            val g = gatherings.getOrPut("works:${city.id}:${site.id}") {
                Gathering(Scene.WATCH, city.id, box.center, workFace(box, site), now + LINGER, WATCHERS, box)
            }
            g.until = now + LINGER
            foreman(level, city, site, key, box, held, g, now)
            onlookers(level, city, site, key, box, held, g, now)
            // Told what it waits on: the founder hears of it once a day
            if (held != null && waits.containsKey(key)) {
                val message = Component.translatable("message.guildmark.empire.street.works_waiting", site.template.label, matWord(held))
                announce(level, "works:${city.id}:${site.id}", site.origin, message, ChatFormatting.YELLOW)
            }
        }
    }

    /**
     * What the site under [key] is held up for: the material the supplies said ([reportSupplyWait]) while its steps stand where they
     * were then, or "" when its steps have stood still [STALLED] ticks with nobody saying why; null while it goes up.
     */
    private fun held(key: Long, site: BuildSite, now: Long): String? {
        val was = progress[key]
        if (was != null && was.step == site.stepIndex && now - was.seen <= EVERY * 3L) {
            was.seen = now
        } else {
            // A new step, or looked at again after a while away (it doesn't go up unseen): from now
            progress[key] = Progress(site.stepIndex, now, now)
        }
        waits[key]?.let { w ->
            if (w.step < 0) w.step = site.stepIndex
            if (site.stepIndex <= w.step) return w.mat
            waits.remove(key)
        }
        val p = progress.getValue(key)
        return if (site.stepIndex < site.totalSteps && now - p.since >= STALLED) "" else null
    }

    private fun foreman(level: ServerLevel, city: CharterCity, site: BuildSite, key: Long, box: BoundingBox, held: String?, g: Gathering, now: Long) {
        val b = builders[key]
        if (b != null) {
            if (!b.aside.over && b.who.isAlive && b.who.director === b.aside) return
            builders.remove(key)
        }
        if (now - (builderRest[key] ?: Long.MIN_VALUE / 2) < BUILDER_REST) return
        val who = builder(level, city, site, box) ?: return
        val moves = (if (held == null) buildingMoves(level, site, box, who, g) else waitingMoves(level, city, site, key, box, who, held, g)) ?: return
        val aside = Aside(moves, most = 720, fresh = true)
        // Taken at their post too (the foreman stands at the lot): they set it down, and their day picks up afresh after
        if (!Aside.take(who, aside, station = true)) return
        builders[key] = Building(who, aside)
        aside.onEnd = {
            builders.remove(key)
            builderRest[key] = who.level().gameTime
        }
    }

    /** The site's builder: the one the commission summoned (their work is the site's corner), else a hand of the city's right by the lot. */
    private fun builder(level: ServerLevel, city: CharterCity, site: BuildSite, box: BoundingBox): Townsperson? {
        val c = Vec3.atCenterOf(box.center)
        val near = level.getEntitiesOfClass(Townsperson::class.java, AABB.of(box).inflate(24.0, 8.0, 24.0)) { it.isAlive && !it.isRemoved }
        near.filter { it.work == site.origin }.minByOrNull { it.distanceToSqr(c) }?.let { return it }
        return near.filter { it.home == city.center && it.role.adult && it.role != TownRole.GUARD && it.distanceToSqr(c) < 14.0 * 14.0 }
            .minByOrNull { it.distanceToSqr(c) }
    }

    /** At the lot's edge facing the work: bouts of nailing, hammering and sawing (sparks, the thunk of wood), a word, a mop of the brow. */
    private fun buildingMoves(level: ServerLevel, site: BuildSite, box: BoundingBox, who: Townsperson, g: Gathering): List<Move>? {
        val spot = ring(level, BlockPos(box.center.x, box.minY() + 1, box.center.z), half(box) + 1.5, Math.PI * 0.8, who, emptyList(), box) ?: return null
        val face = { workFace(box, site) }
        val r = who.random
        val detail = Speech.of("talk.detail.empire.living.foreman_building", "empire.guildmark.template.${site.template.id}")
        val moves = ArrayList<Move>()
        moves += Stage.Rise()
        moves += GoTo({ spot }, Jobs.WALK, near = 1.0, most = 400)
        moves += Turn(face)
        val bouts = 3 + r.nextInt(2)
        for (i in 0 until bouts) {
            val clip = CLIPS[(i + r.nextInt(CLIPS.size)) % CLIPS.size]
            moves += Stage.Beat(clip, 60 + r.nextInt(40), face) { p, t -> if (t % 8 == 4) hammer(p, face()) }
            if (i == 0) moves += Now { p -> chatter(g, p, "works.building", detail, "a chartered city's builder at work") }
        }
        moves += Play(Activity.MOP_BROW, at = face)
        return moves
    }

    /** At the supply barrel: a think, a look down the road for the wagon, a beckon (and a word), arms folded, a wave, a sigh. */
    private fun waitingMoves(
        level: ServerLevel, city: CharterCity, site: BuildSite, key: Long, box: BoundingBox, who: Townsperson, mat: String, g: Gathering,
    ): List<Move>? {
        // The barrel the supplies named, else the corner the commission summoned the foreman to
        val barrel = waits[key]?.barrel ?: site.origin.offset(-1, 0, -1)
        val spot = ring(level, barrel, 1.5, Math.PI, who, emptyList(), box) ?: ground(level, barrel, box) ?: return null
        val at = Vec3(barrel.x + 0.5, barrel.y + 0.8, barrel.z + 0.5)
        val look = { at }
        val road = { Vec3(city.center.x + 0.5, barrel.y + 1.6, city.center.z + 0.5) }
        val detail = Speech.of("talk.detail.empire.living.foreman_waiting", matKey(mat))
        return listOf(
            Stage.Rise(),
            GoTo({ spot }, Jobs.WALK, near = 1.0, most = 400),
            Turn(look),
            Play(Activity.THINK, at = look),
            Play(Activity.LOOK_ABOUT, at = road),
            Play(Activity.BECKON, at = road, first = { p -> chatter(g, p, "works.late", detail, "a chartered city's builder waiting on supplies") }),
            Play(Activity.ARMS_FOLDED, 160, look),
            Play(Activity.WAVE, at = road),
            Play(Activity.SIGH, at = look),
            Play(Activity.ARMS_FOLDED, 140, look),
        )
    }

    /** A passer-by stops a few blocks off the lot: a long look, a point (and a word), arms folded; a shrug if it's held up. */
    private fun onlookers(level: ServerLevel, city: CharterCity, site: BuildSite, key: Long, box: BoundingBox, held: String?, g: Gathering, now: Long) {
        g.prune()
        if (g.members.size >= WATCHERS || now - g.last < WATCH_EVERY) return
        val foreman = builders[key]?.who
        val p = candidates(level, city, box.center, WORKS_PULL + half(box), now) {
            it.role.adult && it !== foreman && !box.isInside(it.blockPosition())
        }.firstOrNull() ?: return
        val spot = ring(level, BlockPos(box.center.x, box.minY() + 1, box.center.z), half(box) + 5.0, 0.9, p, g.spots.values, box) ?: return
        val aim = { workFace(box, site) }
        val template = "empire.guildmark.template.${site.template.id}"
        val family = if (held == null) "works.building" else "works.late"
        val detail = if (held == null) {
            Speech.of("talk.detail.empire.living.works_building", template)
        } else {
            Speech.of("talk.detail.empire.living.works_waiting", template, matKey(held))
        }
        val other = g.members.keys.firstOrNull()
        val r = p.random
        val moves = ArrayList<Move>()
        moves += GoTo({ spot }, Jobs.STROLL, near = 1.0, most = 400)
        moves += Turn(aim)
        moves += Play(Activity.GAZE, 80 + r.nextInt(60), aim)
        moves += Play(Activity.POINT, at = aim, first = { who -> chatter(g, who, family, detail, "watching a chartered city's works") })
        if (other != null) moves += Play(Activity.NOD, at = { other.eyePosition })
        moves += Play(Activity.ARMS_FOLDED, 160 + r.nextInt(80), aim)
        if (held != null) moves += Play(Activity.SHRUG, at = aim)
        if (enlist(g, p, moves, 1000, now)) g.spots[p] = spot
    }

    /** Sparks where the blow lands (a third of the way from the hands to the work) and, every other blow, the thunk of wood. */
    private fun hammer(p: Townsperson, at: Vec3) {
        val level = p.level() as? ServerLevel ?: return
        val hands = p.position().add(0.0, 1.1, 0.0)
        val hit = Vec3(hands.x + (at.x - hands.x) * 0.3, hands.y + (at.y - hands.y) * 0.3, hands.z + (at.z - hands.z) * 0.3)
        Stage.Fx.send(level, ParticleTypes.CRIT, hit, 4, 0.15, 0.1, 0.15, 0.2)
        if (level.random.nextInt(2) == 0) {
            level.playSound(null, p.blockPosition(), SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 0.5f, 0.85f + level.random.nextFloat() * 0.3f)
        }
    }

    /** The site's footprint, as the builder lays it: from a course under its origin to the roof, turned the way it faces. */
    private fun siteBox(site: BuildSite): BoundingBox {
        val o = site.origin
        return BoundingBox(o.x, o.y - 1, o.z, o.x + site.spanX - 1, o.y + site.template.height, o.z + site.spanZ - 1)
    }

    /** Where the work's going on: over the lot's middle, as high as it has got. */
    private fun workFace(box: BoundingBox, site: BuildSite): Vec3 {
        val got = site.progressPercent / 100.0
        return Vec3((box.minX() + box.maxX() + 1) / 2.0, box.minY() + 1.0 + (box.getYSpan() - 1) * got * 0.9, (box.minZ() + box.maxZ() + 1) / 2.0)
    }

    private fun siteKey(city: Int, site: Int): Long = (city.toLong() shl 32) or (site.toLong() and 0xFFFFFFFFL)

    // ---- 3. The topping out ----

    /**
     * A building in [city] is finished at [pos] (its middle, as [CivicBuilder] gives it), called [buildingName]: the bell, a chime and
     * the crowd's cheer at its door, petals and green over the new roof, and up to five folk about gather round the door to gaze up,
     * wave and cheer (more drifting over for a while). Nothing at all with no player near enough to see it.
     */
    fun triggerToppingOut(level: ServerLevel, city: CharterCity, pos: BlockPos, buildingName: Component) {
        if (!Empire.enabled() || level.dimension() != Level.OVERWORLD || !level.isLoaded(pos)) return
        if (level.getNearestPlayer(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, SEEN, false) == null) return
        val now = level.gameTime
        val plot = city.plots.lastOrNull { it.contains(pos) }
        val box = plot?.let { box(it) } ?: BoundingBox(pos.x - 3, pos.y - 2, pos.z - 3, pos.x + 3, pos.y + 6, pos.z + 3)
        val front = front(level, if (plot != null) "plot:${city.id}:${plot.id}" else "pos:${pos.asLong()}", box)
        val doorway = front?.door ?: pos
        val before = front?.let { ground(level, it.door.relative(it.out, 2), box) } ?: outside(level, box, city.center)
        val stand = before ?: pos
        val roof = roof(level, pos)
        val key = "topping:${city.id}:${pos.asLong()}"
        gatherings.remove(key)?.let { end(it) }
        val g = Gathering(
            Scene.TOPPING, city.id, stand, roof, now + TOPPING_WINDOW, TOPPING_MOST, box, doorway, front?.out,
            nameArg(buildingName), if (before == null) half(box) + 2.0 else 2.0,
        )
        gatherings[key] = g
        celebrate(level, doorway, roof)
        gatherTopping(level, city, g, now, TOPPING_MOST)
        tell(level, stand, Component.translatable("message.guildmark.empire.street.topping_out", city.name, buildingName), ChatFormatting.GOLD)
    }

    private fun gatherTopping(level: ServerLevel, city: CharterCity, g: Gathering, now: Long, want: Int) {
        g.prune()
        var n = 0
        for (p in candidates(level, city, g.at, TOPPING_PULL, now) { g.box?.isInside(it.blockPosition()) != true }) {
            if (n >= want || g.members.size >= g.most) break
            val spot = ring(level, g.at, g.reach, Math.PI * 1.2, p, g.spots.values, g.box) ?: continue
            if (!enlist(g, p, toppingMoves(g, p, spot), (TOPPING_WINDOW + 300L).toInt(), now)) continue
            g.spots[p] = spot
            n++
        }
    }

    /** Round the door gazing up at the roof: a wave, a cheer (and a word), claps, more gazing; the children jump about. */
    private fun toppingMoves(g: Gathering, p: Townsperson, spot: BlockPos): List<Move> {
        val roof = { g.look }
        val r = p.random
        val child = p.role == TownRole.CHILD
        val family = if (child) "reply.wonder" else "village.build.done"
        val detail = Speech.of("talk.detail.empire.living.topped", g.arg)
        return listOf(
            Wait({ _, _ -> false }, 1 + r.nextInt(30)),
            GoTo({ spot }, Jobs.WALK, near = 1.2, most = 500),
            Turn(roof),
            Play(Activity.GAZE, 60 + r.nextInt(40), roof),
            Stage.Beat(Activity.WAVE, at = roof) { who, t -> if (t == 8) cheered(who) },
            Play(if (child) Activity.JUMP else Activity.CHEER, at = roof, first = { who -> chatter(g, who, family, detail, "a chartered city's topping out") }),
            Play(Activity.CLAP, at = roof),
            Play(Activity.GAZE, 80 + r.nextInt(60), roof),
            Stage.Beat(if (child) Activity.JUMP else if (r.nextBoolean()) Activity.CHEER else Activity.WAVE, at = roof) { who, t -> if (t == 6) cheered(who) },
            Play(if (child) Activity.PLAY else Activity.ARMS_FOLDED, 100, roof),
        )
    }

    /** The bell, the last thunk of wood, a rising chime and the crowd's cheer at the door; petals and the villagers' green over the roof. */
    private fun celebrate(level: ServerLevel, door: BlockPos, roof: Vec3) {
        level.playSound(null, door, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.7f, 0.9f)
        level.playSound(null, door, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 0.9f, 0.75f)
        val x = door.x + 0.5
        val y = door.y + 1.5
        val z = door.z + 0.5
        for ((i, note) in intArrayOf(6, 10, 13, 18).withIndex()) {
            level.playSound(null, x, y, z, SoundEvents.NOTE_BLOCK_CHIME, SoundSource.BLOCKS, 0.5f - i * 0.06f, pitch(note))
        }
        level.playSound(null, x, y, z, CHEER, SoundSource.NEUTRAL, 0.8f, 1.0f)
        Stage.Fx.play(level, Stage.Fx.Kind.PETALS, roof)
        Stage.Fx.send(level, ParticleTypes.HAPPY_VILLAGER, roof, 14, 1.6, 0.5, 1.6, 0.0)
    }

    private fun cheered(p: Townsperson) {
        val level = p.level() as? ServerLevel ?: return
        Stage.Fx.play(level, Stage.Fx.Kind.HAPPY, p.position().add(0.0, 2.1, 0.0))
    }

    /** The top of the roof over [pos]: the highest block in the dozen above it, else four up (a roof whose ridge is open). */
    private fun roof(level: ServerLevel, pos: BlockPos): Vec3 {
        var top = pos.y + 4
        var found = false
        for (dy in 1..12) {
            val at = pos.above(dy)
            if (!level.isLoaded(at)) break
            if (!level.getBlockState(at).isAir) {
                top = at.y
                found = true
            }
        }
        return Vec3(pos.x + 0.5, top + if (found) 1.0 else 0.5, pos.z + 0.5)
    }

    // ---- 4. The Aether unrest ----

    private fun aether(level: ServerLevel, city: CharterCity, player: ServerPlayer, now: Long) {
        val here = player.blockPosition()
        val strain = AetherData.strainAt(level, here)
        if (strain < STRAIN) return
        val fractured = strain >= AetherTier.FRACTURED.minStrain
        val foundry = foundry(city, here)
        // The haze about the folk near, every pass, and an uneasy glance at where it comes from
        val folk = level.getEntitiesOfClass(Townsperson::class.java, player.boundingBox.inflate(AETHER_PULL, 6.0, AETHER_PULL)) {
            it.isAlive && !it.isSleeping && city.contains(it.blockPosition())
        }
        for (p in folk.take(4)) {
            haze(level, p, fractured)
            if (p.director == null && p.random.nextInt(4) == 0) p.glance(foundry ?: p.eyePosition.add(0.0, 6.0, 0.0), 40)
        }
        if (now < (nextAether[city.id] ?: Long.MIN_VALUE)) return
        val p = candidates(level, city, here, AETHER_PULL, now) { it.role.adult && AetherData.strainAt(level, it.blockPosition()) >= STRAIN }.firstOrNull() ?: return
        val up = p.eyePosition.add(0.0, 5.0, 0.0)
        val look = { foundry ?: up }
        val tierKey = "aether.guildmark.tier.${AetherTier.of(strain).id}"
        val detail = Speech.of("talk.detail.empire.living.aether", tierKey)
        val drift: (Townsperson, Int) -> Unit = { who, t -> if (t % 8 == 0) haze(level, who, fractured) }
        val moves = ArrayList<Move>()
        moves += Stage.Beat(Activity.LOOK_ABOUT, at = look, on = drift)
        if (foundry != null) {
            moves += Turn(look)
            moves += Play(Activity.POINT, at = look)
        }
        moves += Play(Activity.GRUMBLE, at = look, first = { who -> speak(who, "fortune.worse", detail, "the Aether haze in a chartered city") })
        moves += Stage.Beat(if (fractured) Activity.COWER else Activity.WRING_HANDS, 60, look, drift)
        moves += Play(Activity.SIGH, at = look)
        if (!Aside.take(p, Aside(moves, most = 600))) return
        drawn[p] = now
        nextAether[city.id] = now + AETHER_EVERY + level.random.nextInt(400)
        val message = Component.translatable("message.guildmark.empire.street.aether", city.name, Component.translatable(tierKey))
        announce(level, "aether:${city.id}", here, message, ChatFormatting.LIGHT_PURPLE)
    }

    /** Ash, a wisp of smoke and the violet of the strain about [p]'s head (more violet where it's fractured). */
    private fun haze(level: ServerLevel, p: Townsperson, fractured: Boolean) {
        val at = p.position().add(0.0, 1.6, 0.0)
        Stage.Fx.send(level, ParticleTypes.ASH, at, 3, 0.5, 0.4, 0.5, 0.01)
        Stage.Fx.send(level, ParticleTypes.SMOKE, at.add(0.0, 0.4, 0.0), 1, 0.3, 0.2, 0.3, 0.005)
        Stage.Fx.send(level, ParticleTypes.WITCH, at, if (fractured) 3 else 1, 0.4, 0.3, 0.4, 0.02)
    }

    /** The heart of [city]'s nearest foundry or arcane district to [from], a little over head height; null with none zoned. */
    private fun foundry(city: CharterCity, from: BlockPos): Vec3? = city.districts
        .filter { it.kind == DistrictKind.FOUNDRY || it.kind == DistrictKind.ARCANE }
        .minByOrNull { d ->
            val dx = ((d.minX + d.maxX) / 2 - from.x).toLong()
            val dz = ((d.minZ + d.maxZ) / 2 - from.z).toLong()
            dx * dx + dz * dz
        }
        ?.let { Vec3((it.minX + it.maxX + 1) / 2.0, from.y + 2.5, (it.minZ + it.maxZ + 1) / 2.0) }

    // ---- 5. The feast evening ----

    private fun feast(level: ServerLevel, city: CharterCity, player: ServerPlayer, now: Long, time: Long) {
        val key = "feast:${city.id}"
        // The first place a feast evening gathers is where it stays, wherever the player wanders
        val g = gatherings[key] ?: run {
            val tavern = nearestPlot(city, player, PlotRole.TAVERN)?.let { place(level, city, it) }
            val place = tavern ?: square(level, city, player) ?: return
            val heart = Vec3(place.stand.x + 0.5, place.stand.y + 1.0, place.stand.z + 0.5)
            Gathering(
                Scene.FEAST, city.id, place.stand, heart, now + (FEAST_TO - time) + 200L, FEAST_MOST, place.box,
                arg = if (tavern != null) "tavern" else "square", reach = 3.0, label = place.label,
            ).also { gatherings[key] = it }
        }
        if (!level.isLoaded(g.at) || g.at.distSqr(player.blockPosition()) > NEAR * NEAR) return
        g.prune()
        val heart = Vec3.atCenterOf(g.at)
        val come = g.members.keys.count { it.distanceToSqr(heart) < 36.0 }
        // The music, once there are folk to hear it
        if (come >= 2 && now - g.fx >= 100L) {
            g.fx = now
            chord(level, g.at)
        }
        if (g.members.size < g.most) {
            var n = 0
            for (p in candidates(level, city, g.at, FEAST_PULL, now) { true }) {
                if (n >= 2 || g.members.size >= g.most) break
                val spot = ring(level, g.at, g.reach, Math.PI * 2, p, g.spots.values, g.box) ?: continue
                // A lantern lent for the evening, only to one who has none, and taken back as their part ends
                val lit = time >= DUSK && p.role.adult && !p.lantern
                if (!enlist(g, p, feastMoves(level, city, g, p, spot, lit), 1500, now) { if (lit) p.lantern = false }) continue
                g.spots[p] = spot
                n++
            }
        }
        if (come >= 2) {
            val where = g.label ?: Component.translatable("message.guildmark.empire.street.place.square")
            announce(level, key, g.at, Component.translatable("message.guildmark.empire.street.feast", city.name, where), ChatFormatting.GOLD)
        }
    }

    /** Round the tavern or the heart: clapping along (notes rising), a cheer (and a word), a lantern raised after dark, a long look. */
    private fun feastMoves(level: ServerLevel, city: CharterCity, g: Gathering, p: Townsperson, spot: BlockPos, lit: Boolean): List<Move> {
        val heart = { g.look }
        val r = p.random
        val child = p.role == TownRole.CHILD
        val family = when {
            child -> "child.festival"
            g.arg == "tavern" && r.nextBoolean() -> "doing.tavern"
            else -> "town.festival_today"
        }
        val detail = Speech.of("talk.detail.empire.living.feast", name(city))
        val clap: (Townsperson, Int) -> Unit = { who, t -> if (t % 20 == 0) note(level, who) }
        val moves = ArrayList<Move>()
        moves += Wait({ _, _ -> false }, 1 + r.nextInt(40))
        moves += GoTo({ spot }, Jobs.WALK, near = 1.2, most = 500)
        moves += Turn(heart)
        if (lit) moves += Now { who -> who.lantern = true }
        moves += Stage.Beat(Activity.CLAP_ALONG, 100 + r.nextInt(60), heart, clap)
        moves += Play(if (child) Activity.JUMP else Activity.CHEER, at = heart, first = { who -> chatter(g, who, family, detail, "a chartered city's feast evening") })
        moves += Stage.Beat(Activity.CLAP_ALONG, 120, heart, clap)
        moves += Play(if (lit) Activity.LANTERN_RAISE else if (child) Activity.JUMP else Activity.WAVE, at = heart)
        moves += Play(Activity.GAZE, 100, heart)
        moves += Stage.Beat(Activity.CLAP_ALONG, 100 + r.nextInt(60), heart, clap)
        moves += Play(if (child) Activity.JUMP else Activity.CHEER, at = heart)
        return moves
    }

    /** A warm major chord (guitar root, harp third, flute fifth) over the gathering, with notes and the villagers' green. */
    private fun chord(level: ServerLevel, at: BlockPos) {
        val x = at.x + 0.5
        val y = at.y + 1.5
        val z = at.z + 0.5
        val root = ROOTS[level.random.nextInt(ROOTS.size)]
        level.playSound(null, x, y, z, SoundEvents.NOTE_BLOCK_GUITAR, SoundSource.RECORDS, 0.55f, pitch(root))
        level.playSound(null, x, y, z, SoundEvents.NOTE_BLOCK_HARP, SoundSource.RECORDS, 0.45f, pitch(root + 4))
        level.playSound(null, x, y, z, SoundEvents.NOTE_BLOCK_FLUTE, SoundSource.RECORDS, 0.35f, pitch(root + 7))
        Stage.Fx.send(level, ParticleTypes.NOTE, Vec3(x, y + 1.0, z), 0, root / 24.0, 0.0, 0.0, 1.0)
        Stage.Fx.send(level, ParticleTypes.HAPPY_VILLAGER, Vec3(x, y, z), 6, 1.5, 0.6, 1.5, 0.0)
    }

    /** A note rising over [p]'s head, its colour at random. */
    private fun note(level: ServerLevel, p: Townsperson) =
        Stage.Fx.send(level, ParticleTypes.NOTE, p.position().add(0.0, 2.3, 0.0), 0, level.random.nextInt(25) / 24.0, 0.0, 0.0, 1.0)

    /** The pitch of note-block note [note] (0 to 24; 12 plays at 1). */
    private fun pitch(note: Int): Float = 2.0.pow((note - 12) / 12.0).toFloat()

    /** Feast Days held in city [cityId] on town day [day] ([VillageBoards.day]): its evening gathers by the tavern. */
    fun markFeastHeld(cityId: Int, day: Long) {
        feasts[cityId] = day
    }

    /** Whether a feast was held in city [cityId] today, as [markFeastHeld] was told. */
    fun feastHeldToday(level: ServerLevel, cityId: Int): Boolean = feasts[cityId] == VillageBoards.day(level)

    // ---- 6. The morning walk-up ----

    /**
     * [player] wakes in [city]: the nearest one or two folk within [MORNING_PULL] blocks who are free walk over to a couple of steps from
     * them, turn, wave (and give a morning word; the founder of a Free City or more is greeted as a hero) and nod or tip their hat.
     */
    fun triggerMorningGreeting(level: ServerLevel, player: ServerPlayer, city: CharterCity) {
        if (!Empire.enabled() || level.dimension() != Level.OVERWORLD || player.isSpectator) return
        val now = level.gameTime
        val founder = city.founder == player.uuid
        val folk = level.getEntitiesOfClass(Townsperson::class.java, player.boundingBox.inflate(MORNING_PULL, 6.0, MORNING_PULL)) {
            it.role != TownRole.GUARD && now - (drawn[it] ?: Long.MIN_VALUE / 2) >= MORNING_AGAIN && Aside.free(it)
        }.sortedBy { it.distanceToSqr(player) }
        var n = 0
        for (p in folk) {
            if (n >= MORNING_MOST) break
            if (!Aside.take(p, Aside(greetMoves(level, city, player, p, founder, n), most = 500))) continue
            drawn[p] = now
            n++
        }
    }

    private fun greetMoves(level: ServerLevel, city: CharterCity, player: ServerPlayer, p: Townsperson, founder: Boolean, n: Int): List<Move> {
        val eyes = { player.eyePosition }
        val r = p.random
        // The second stops a step further off, so they don't crowd in
        val stop = 2.5 + n
        val moves = ArrayList<Move>()
        moves += Wait({ _, _ -> false }, 1 + n * 15 + r.nextInt(10))
        if (p.distanceToSqr(player) > (stop + 1.5) * (stop + 1.5)) moves += GoTo({ approach(level, p, player, stop) }, Jobs.WALK, near = 1.0, most = 240)
        moves += Turn(eyes)
        moves += Play(Activity.WAVE, at = eyes, first = { who -> greet(who, city, founder) })
        moves += Play(if (r.nextBoolean()) Activity.NOD else Activity.TIP_HAT, at = eyes)
        moves += Wait({ _, _ -> false }, 40, at = eyes)
        return moves
    }

    /** The ground [stop] blocks from [player] on [p]'s side of them. */
    private fun approach(level: ServerLevel, p: Townsperson, player: ServerPlayer, stop: Double): BlockPos? {
        val dx = p.x - player.x
        val dz = p.z - player.z
        val len = sqrt(dx * dx + dz * dz)
        if (len < 0.5) return null
        return ground(level, BlockPos(floor(player.x + dx / len * stop).toInt(), player.blockY, floor(player.z + dz / len * stop).toInt()))
    }

    private fun greet(p: Townsperson, city: CharterCity, founder: Boolean) {
        val family = when {
            p.role == TownRole.CHILD -> "child.greet"
            founder && city.tier >= CityTier.FREE_CITY -> "greet.hero"
            else -> "greet.morning"
        }
        val detail = if (founder) {
            Speech.of("talk.detail.empire.living.morning_founder", name(city))
        } else {
            Speech.of("talk.detail.empire.living.morning", name(city))
        }
        speak(p, family, detail, "the morning in a chartered city")
    }

    // ---- What sibling systems may tell it ----

    /** City [cityId] is (or is not) rationing food on town day [day] ([VillageBoards.day]): it stands for the bread queue that day. */
    fun reportRationing(cityId: Int, rationing: Boolean, day: Long) {
        rationed[cityId] = Rationed(rationing, day)
    }

    /**
     * Build site [siteId] of city [cityId] waits on [missingMatId] (an item id, "minecraft:oak_log", or a word, "timber"), its supply
     * barrel at [barrel] if there is one; null or blank: it waits on nothing now. Held until its steps move on.
     */
    fun reportSupplyWait(cityId: Int, siteId: Int, missingMatId: String?, barrel: BlockPos?) {
        val key = siteKey(cityId, siteId)
        if (missingMatId.isNullOrBlank()) waits.remove(key) else waits[key] = Waiting(missingMatId, barrel)
    }

    /** What city [cityId]'s works wait on, as [reportSupplyWait] said ("" for nothing): for [offerLivingTopics]' missingMatId. */
    fun waitingFor(cityId: Int): String = waits.entries.firstOrNull { (it.key ushr 32).toInt() == cityId }?.value?.mat.orEmpty()

    /** Everything forgotten (the server stopped): nothing is kept from one world to the next. */
    fun clearRuntime() {
        gatherings.clear()
        drawn.clear()
        progress.clear()
        waits.clear()
        builders.clear()
        builderRest.clear()
        rationed.clear()
        feasts.clear()
        nextAether.clear()
        announced.clear()
        doors.clear()
        rotation = 0
        warned = false
    }

    // ---- The street's talk of it (from EmpireTalk.offer) ----

    /**
     * What a townsperson of [city] might say of how it really stands, for [EmpireTalk.offer] to add in one line: food [rationing], the
     * regional [aetherStrain] (0 to 100) where they stand, the material its works wait on ([missingMatId], "" for none), a feast held
     * today ([feastToday]), and its [residents] against its [beds] (0 beds: not counted). Each a voiced take with the facts in grey after
     * it (only the grey words, unvoiced, where no take fits).
     */
    fun offerLivingTopics(
        ask: Ask, city: CharterCity, rationing: Boolean, aetherStrain: Int, missingMatId: String, feastToday: Boolean, residents: Int, beds: Int,
        out: MutableList<Topic>,
    ) {
        if (!Empire.enabled()) return
        val day = Say.day(ask.level)
        val who = name(city)
        val child = ask.speaker.role == TownRole.CHILD
        if (rationing) {
            Say.line(ask, if (child) "child.hungry" else "market.short", Speech.of("talk.detail.empire.living.rationing", who))?.let {
                out.add(Topic(id = "empire.living.rationing.${city.id}.$day", kind = Kind.MARKET, weight = 0.72, say = it, tone = -1))
            }
        }
        if (aetherStrain >= STRAIN) {
            val tier = AetherTier.of(aetherStrain.toDouble())
            val toward = foundry(city, ask.speaker.blockPosition())?.let { BlockPos.containing(it) }
            Say.line(ask, "fortune.worse", Speech.of("talk.detail.empire.living.aether", "aether.guildmark.tier.${tier.id}"))?.let {
                out.add(
                    Topic(
                        id = "empire.living.aether.${city.id}.${tier.id}.$day", kind = Kind.FORTUNE,
                        weight = (0.6 + (aetherStrain - STRAIN) / 100.0).coerceIn(0.6, 0.9), say = it, tone = -1,
                        gesture = if (toward != null) Activity.POINT else null, toward = toward,
                    ),
                )
            }
        }
        if (missingMatId.isNotBlank()) {
            val site = city.buildSites.firstOrNull()
            val detail = if (site != null) {
                Speech.of("talk.detail.empire.living.works_waiting", "empire.guildmark.arch.${site.template.id}", matKey(missingMatId))
            } else {
                Speech.of("talk.detail.empire.living.waiting", matKey(missingMatId))
            }
            val toward = site?.let { waits[siteKey(city.id, it.id)]?.barrel ?: siteBox(it).center }
            Say.line(ask, "works.late", detail)?.let {
                out.add(
                    Topic(
                        id = "empire.living.waiting.${city.id}.${site?.id ?: 0}.$day", kind = Kind.WORKS, weight = 0.58, say = it, tone = -1,
                        gesture = if (toward != null) Activity.POINT else null, toward = toward,
                    ),
                )
            }
        }
        if (feastToday) {
            Say.line(ask, if (child) "child.festival" else "town.festival_today", Speech.of("talk.detail.empire.living.feast", who))?.let {
                out.add(Topic(id = "empire.living.feast.${city.id}.$day", kind = Kind.FESTIVAL, weight = 0.8, say = it, tone = 1, gesture = Activity.CHEER))
            }
        }
        if (beds > 0 && residents > beds) {
            // Grey words alone: no take's "I" would be true of whoever says it
            val detail = Speech.of("talk.detail.empire.living.overcrowded", who, residents, beds)
            out.add(Topic(id = "empire.living.crowded.${city.id}.$day", kind = Kind.HOUSEHOLD, weight = 0.5, say = Utterance.of("", detail), tone = -1))
        }
    }

    // ---- Shared ----

    /** Draws [p] into [g] with [moves] (most [most] ticks); true if they came. [onEnd] hears their part end, however it ends. */
    private fun enlist(g: Gathering, p: Townsperson, moves: List<Move>, most: Int, now: Long, onEnd: (() -> Unit)? = null): Boolean {
        val aside = Aside(moves, most = most, fresh = true)
        if (!Aside.take(p, aside)) return false
        g.members[p] = aside
        g.last = now
        drawn[p] = now
        aside.onEnd = {
            g.members.remove(p)
            g.spots.remove(p)
            onEnd?.invoke()
        }
        return true
    }

    /** Folk of [city] within [r] of [at] who are free, not on guard, not drawn in lately, and [fits]: the nearest first. */
    private fun candidates(level: ServerLevel, city: CharterCity, at: BlockPos, r: Double, now: Long, fits: (Townsperson) -> Boolean): List<Townsperson> {
        val c = Vec3.atCenterOf(at)
        return level.getEntitiesOfClass(Townsperson::class.java, AABB(at).inflate(r, 6.0, r)) {
            it.role != TownRole.GUARD && city.contains(it.blockPosition()) && now - (drawn[it] ?: Long.MIN_VALUE / 2) >= AGAIN && fits(it) && Aside.free(it)
        }.sortedBy { it.distanceToSqr(c) }
    }

    /**
     * [p] says a take of [family] with [detail] in grey after it, overheard by whoever is near, as the scenes' words are said (street talk
     * on, a player in hearing, nobody near talking already); with no take to give (none recorded, or all heard lately), the grey words
     * alone, unvoiced. True if anything was said.
     */
    private fun speak(p: Townsperson, family: String, detail: String, why: String): Boolean {
        if (!Words.on() || Words.hearer(p) == null) return false
        if (p.speech.isNotEmpty() || Street.hushed(p) || Words.over(p)) return false
        if (Words.sayWith(p, family, detail = detail, why = why) != null) return true
        return p.say(detail, force = true, ticks = MURMUR)
    }

    /** [speak], at most one line a gathering in [TALK_EVERY] ticks. */
    private fun chatter(g: Gathering, p: Townsperson, family: String, detail: String, why: String) {
        val now = p.level().gameTime
        if (now - g.said < TALK_EVERY) return
        if (speak(p, family, detail, why)) g.said = now
    }

    /** [message] in the action bar of every player within [NEAR] of [at], once a town day for each [key]. */
    private fun announce(level: ServerLevel, key: String, at: BlockPos, message: Component, style: ChatFormatting) {
        val day = VillageBoards.day(level)
        if (announced[key] == day) return
        announced[key] = day
        tell(level, at, message, style)
    }

    private fun tell(level: ServerLevel, at: BlockPos, message: Component, style: ChatFormatting) {
        val c = Vec3.atCenterOf(at)
        for (player in level.players()) {
            if (player.isSpectator || player.distanceToSqr(c) > NEAR * NEAR) continue
            player.sendOverlayMessage(message.copy().withStyle(style))
        }
    }

    /** [city]'s plot of [role] nearest [player], within [NEAR] of them. */
    private fun nearestPlot(city: CharterCity, player: ServerPlayer, role: PlotRole): RecognizedPlot? {
        val here = player.blockPosition()
        return city.plots.filter { it.role == role && it.anchor.distSqr(here) <= NEAR * NEAR }.minByOrNull { it.anchor.distSqr(here) }
    }

    private fun box(plot: RecognizedPlot): BoundingBox = BoundingBox(
        minOf(plot.minPos.x, plot.maxPos.x), minOf(plot.minPos.y, plot.maxPos.y), minOf(plot.minPos.z, plot.maxPos.z),
        maxOf(plot.minPos.x, plot.maxPos.x), maxOf(plot.minPos.y, plot.maxPos.y), maxOf(plot.minPos.z, plot.maxPos.z),
    )

    /** [plot] as a place to gather: the ground two steps out from its door (or by its wall on the heart's side, with no door found). */
    private fun place(level: ServerLevel, city: CharterCity, plot: RecognizedPlot): Place? {
        if (!level.isLoaded(plot.anchor)) return null
        val box = box(plot)
        val front = front(level, "plot:${city.id}:${plot.id}", box)
        if (front != null) {
            val stand = ground(level, front.door.relative(front.out, 2), box) ?: ground(level, front.door.relative(front.out), box) ?: return null
            return Place(stand, Vec3(front.door.x + 0.5, front.door.y + 1.4, front.door.z + 0.5), front.door, front.out, box, plot.role.label)
        }
        val stand = outside(level, box, city.center) ?: return null
        val wall = Vec3((box.minX() + box.maxX() + 1) / 2.0, box.minY() + 2.0, (box.minZ() + box.maxZ() + 1) / 2.0)
        return Place(stand, wall, stand, null, box, plot.role.label)
    }

    /** [city]'s heart (its square: there's no bell to stand by) as a place to gather, if it's within [NEAR] of [player] and loaded. */
    private fun square(level: ServerLevel, city: CharterCity, player: ServerPlayer): Place? {
        val c = city.center
        if (c.distSqr(player.blockPosition()) > NEAR * NEAR || !level.isLoaded(c)) return null
        val top = BlockPos(c.x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.x, c.z), c.z)
        val stand = ground(level, top) ?: ground(level, c) ?: return null
        val label = Component.translatable("message.guildmark.empire.street.place.square")
        return Place(stand, Vec3(stand.x + 0.5, stand.y + 1.2, stand.z + 0.5), stand, null, null, label)
    }

    /** The door of the building in [box] (its lower half, on the outer wall, in the bottom courses) and which way is out; kept a while. */
    private fun front(level: ServerLevel, key: String, box: BoundingBox): Front? {
        val now = level.gameTime
        doors[key]?.let { if (now - it.at < DOOR_KEPT) return it.front }
        val found = findDoor(level, box)
        doors[key] = Looked(now, found)
        return found
    }

    private fun findDoor(level: ServerLevel, box: BoundingBox): Front? {
        // A huge plot is not walked round block by block
        if (box.getXSpan() > 48 || box.getZSpan() > 48) return null
        for (y in box.minY()..minOf(box.maxY(), box.minY() + 4)) {
            for (x in box.minX()..box.maxX()) {
                door(level, BlockPos(x, y, box.minZ()), Direction.NORTH)?.let { return it }
                door(level, BlockPos(x, y, box.maxZ()), Direction.SOUTH)?.let { return it }
            }
            for (z in box.minZ() + 1 until box.maxZ()) {
                door(level, BlockPos(box.minX(), y, z), Direction.WEST)?.let { return it }
                door(level, BlockPos(box.maxX(), y, z), Direction.EAST)?.let { return it }
            }
        }
        return null
    }

    private fun door(level: ServerLevel, pos: BlockPos, out: Direction): Front? {
        if (!level.isLoaded(pos)) return null
        val state = level.getBlockState(pos)
        if (state.block !is DoorBlock || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) return null
        return Front(pos, out)
    }

    /** The ground two blocks out from [box]'s wall on the side facing [toward]. */
    private fun outside(level: ServerLevel, box: BoundingBox, toward: BlockPos): BlockPos? {
        val c = box.center
        val dx = toward.x - c.x
        val dz = toward.z - c.z
        val edge = if (abs(dx) > abs(dz)) {
            BlockPos(if (dx >= 0) box.maxX() + 2 else box.minX() - 2, box.minY() + 1, c.z)
        } else {
            BlockPos(c.x, box.minY() + 1, if (dz >= 0) box.maxZ() + 2 else box.minZ() - 2)
        }
        return ground(level, edge, box)
    }

    /** A place to stand at [at], or a few steps up or down: loaded, off [avoid], clear of [taken] (and its neighbours). */
    private fun ground(level: ServerLevel, at: BlockPos, avoid: BoundingBox? = null, taken: Collection<BlockPos> = emptyList()): BlockPos? {
        for (dy in DY) {
            val pos = at.above(dy)
            if (!level.isLoaded(pos)) return null
            if (avoid != null && avoid.isInside(pos)) continue
            if (taken.any { it.distManhattan(pos) <= 1 }) continue
            if (Places.standable(level, pos)) return pos
        }
        return null
    }

    /** A place in a ring [reach] or a little more round [around], on [p]'s side of it (within [spread] radians), off [avoid] and [taken]. */
    private fun ring(level: ServerLevel, around: BlockPos, reach: Double, spread: Double, p: Townsperson, taken: Collection<BlockPos>, avoid: BoundingBox?): BlockPos? {
        val cx = around.x + 0.5
        val cz = around.z + 0.5
        val base = atan2(p.z - cz, p.x - cx)
        repeat(6) {
            val a = base + (p.random.nextDouble() - 0.5) * spread
            val d = reach + p.random.nextDouble() * 1.5
            ground(level, BlockPos(floor(cx + cos(a) * d).toInt(), around.y, floor(cz + sin(a) * d).toInt()), avoid, taken)?.let { return it }
        }
        return null
    }

    private fun half(box: BoundingBox): Double = maxOf(box.getXSpan(), box.getZSpan()) / 2.0

    private fun dayTime(level: ServerLevel): Long = Math.floorMod(level.overworldClockTime, 24000L)

    /** The Speech argument for [city]'s name, written as it is. */
    private fun name(city: CharterCity): String = "=" + clean(city.name)

    /** The Speech argument for [name]: its lang key if it's a plain translatable one, else its words as they are. */
    private fun nameArg(name: Component): String =
        (name.contents as? TranslatableContents)?.takeIf { it.args.isEmpty() }?.key ?: ("=" + clean(name.string))

    /** [s] fit to go in a Speech line (whose "|" and "~" mean something). */
    private fun clean(s: String): String = s.replace('|', '/').replace('~', '-').ifBlank { "?" }

    /**
     * The Speech argument naming material [id]: a namespaced id by its block's or item's own name ("block.minecraft.oak_log"), a word by
     * ours (timber, stone, glass, iron, light, cloth: every [MaterialKind] the Supply Barrels deal in), anything else as written;
     * nothing at all is "supplies".
     */
    private fun matKey(id: String): String {
        val raw = id.trim().lowercase()
        if (raw.isEmpty()) return "message.guildmark.empire.street.mat.supplies"
        if (':' in raw) {
            val ns = raw.substringBefore(':')
            val path = raw.substringAfter(':')
            val language = Language.getInstance()
            for (key in listOf("block.$ns.$path", "item.$ns.$path")) if (language.has(key)) return key
            return "=" + clean(path.replace('_', ' '))
        }
        return when (raw) {
            "timber", "wood", "planks", "log", "logs", "lumber" -> "message.guildmark.empire.street.mat.timber"
            "stone", "cobble", "cobblestone", "brick", "bricks", "masonry" -> "message.guildmark.empire.street.mat.stone"
            "glass" -> "message.guildmark.empire.street.mat.glass"
            "iron", "nails", "ironwork" -> "message.guildmark.empire.street.mat.iron"
            "light", "lamps", "lanterns", "torches", "candles" -> "message.guildmark.empire.street.mat.light"
            "cloth", "wool", "hay" -> "message.guildmark.empire.street.mat.cloth"
            "supplies" -> "message.guildmark.empire.street.mat.supplies"
            else -> "=" + clean(raw.replace('_', ' '))
        }
    }

    /** [matKey] as words for a message. */
    private fun matWord(id: String): Component = matKey(id).let { if (it.startsWith("=")) Component.literal(it.substring(1)) else Component.translatable(it) }
}
