package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.city.CityStyle
import io.github.vaspyyy.guildmark.city.plan.At
import io.github.vaspyyy.guildmark.city.plan.Axis
import io.github.vaspyyy.guildmark.city.plan.B
import io.github.vaspyyy.guildmark.city.plan.Building
import io.github.vaspyyy.guildmark.city.plan.Buildings
import io.github.vaspyyy.guildmark.city.plan.Canvas
import io.github.vaspyyy.guildmark.city.plan.Dir
import io.github.vaspyyy.guildmark.city.plan.Dye
import io.github.vaspyyy.guildmark.city.plan.FarmBuilding
import io.github.vaspyyy.guildmark.city.plan.FarmBuildings
import io.github.vaspyyy.guildmark.city.plan.FarmKind
import io.github.vaspyyy.guildmark.city.plan.Folk
import io.github.vaspyyy.guildmark.city.plan.Frame
import io.github.vaspyyy.guildmark.city.plan.GreatBuildings
import io.github.vaspyyy.guildmark.city.plan.Kind
import io.github.vaspyyy.guildmark.city.plan.Layout
import io.github.vaspyyy.guildmark.city.plan.Loot
import io.github.vaspyyy.guildmark.city.plan.M
import io.github.vaspyyy.guildmark.city.plan.Rect
import io.github.vaspyyy.guildmark.city.plan.Spawn
import io.github.vaspyyy.guildmark.city.plan.Wares
import io.github.vaspyyy.guildmark.economy.WaresRegistry
import io.github.vaspyyy.guildmark.homestead.plan.PieceInfo
import io.github.vaspyyy.guildmark.homestead.plan.PieceKind
import io.github.vaspyyy.guildmark.homestead.plan.Stage
import io.github.vaspyyy.guildmark.homestead.plan.Staging
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.wonder.WonderData
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.BannerBlock
import net.minecraft.world.level.block.BaseTorchBlock
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CarpetBlock
import net.minecraft.world.level.block.ChainBlock
import net.minecraft.world.level.block.CrossCollisionBlock
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.FenceGateBlock
import net.minecraft.world.level.block.FlowerPotBlock
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.WallBannerBlock
import net.minecraft.world.level.block.WallBlock
import net.minecraft.world.level.block.WallTorchBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.RotationSegment
import net.minecraft.world.level.levelgen.Heightmap
import java.util.Random
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * The courses a commissioned Guildmark building goes up in, in order. [STAKE] is the worksite being marked out (the Supply
 * Barrel and the corner stakes, see [BuildStockpile.setupWorksite]); every step of a [Blueprint] falls in one of the others.
 * The green bough goes on the ridge the moment the roof is closed ([TOPPING]) and comes down again at the very end ([FINISH]).
 */
enum class ArchStage(val id: String) {
    STAKE("stake"),
    /** Clearing the ground inside the lot (top down), footings down to the land, the plinth course and the ground floor. */
    FOUNDATION("foundation"),
    /** Corner posts, timber framing, beams and stone pillars. */
    FRAME("frame"),
    /** The infill between the frame, upper floors and ceilings, course by course. */
    WALLS("walls"),
    /** Gables, roof courses from the eaves to the ridge, chimney stacks and an awning's cloth. */
    ROOF("roof"),
    /** The green bough and banner set on the ridge: the topping-out. */
    TOPPING("topping"),
    /** Doors, windows, shutters, wall torches, wall banners and the lamps hung from beams. */
    OPENINGS("openings"),
    /** Beds, tables, hearths, chests, shelves, carpets, candles and wares, each after whatever it stands on. */
    INTERIOR("interior"),
    /** The bough taken down again: the building is done. */
    FINISH("finish");

    val label: Component get() = Component.translatable("empire.guildmark.arch.stage.$id")
}

/** What one step of a [Blueprint] does. */
enum class ArchStepKind {
    /** Whatever stands at the step's place is cleared away (the land's growth quietly, anything else as a dropped item). */
    CLEAR,
    /** A footing: from the step's place down to the land, every open block filled with the style's foundation stone (8 at most). */
    FOOTING,
    /** A block of the building set (with [BuildStep.pairState] at [BuildStep.pairPos] for a door's upper half or a bed's head). */
    BLOCK,
    /** The green bough (the style's leaves) at the step's place and a green banner over it. */
    TOPPING,
    /** The bough and its banner taken down again. */
    UNTOP,
}

/** What happened when one step was tried ([CivicArchitecture.placeStep]). */
enum class PlaceResult {
    /** The world changed. */
    PLACED,
    /** Nothing needed doing (already there, already clear): costs no builder time. */
    ALREADY,
    /** Something that must never be destroyed stands there (a container, a Charter Desk, the Supply Barrel): skipped, never touched. */
    BLOCKED,
    /** The chunk isn't loaded: try the same step again later. */
    UNLOADED,
}

/**
 * The real Survival materials a commission needs, in abstract units (see [MaterialKind] for what each item counts as). A bill is
 * deliberately far smaller than the building's block count: the town's crews quarry, saw and glaze the rest; the founder brings
 * enough real stuff that a building means something without a ten-thousand-block grind. The builder draws each kind in proportion
 * to the blocks of that kind it actually lays ([MaterialCurve]).
 */
data class MaterialBill(val timber: Int, val stone: Int, val iron: Int, val light: Int, val cloth: Int) {
    /** The bill in [MaterialKind.PAID] order. */
    fun toArray(): IntArray = intArrayOf(timber, stone, iron, light, cloth)

    /** "Timber 36, Stone 24, Iron 0, Light 4, Cloth 2". */
    val line: Component get() = Component.translatable("empire.guildmark.arch.bill", timber, stone, iron, light, cloth)
}

/** How a template is drawn: by one of the capital's own drawers, or by one of the three written here in the same vocabulary. */
internal enum class ArchDrawer { FARM, GREAT, TOWNHOUSE, STALL, WATCHTOWER }

/**
 * The buildings a founder can commission, each one of Guildmark's own drawings (the country's cottages, farmhouses and barns from
 * [FarmBuildings], the capital's great buildings from [GreatBuildings], and a townhouse, a covered stall and a watchtower drawn
 * here in the same vocabulary), styled for the land they stand in ([CityStyle.forBiome]).
 *
 * [width] runs across the front and [depth] from the front wall to the back, as the drawings have them; the lot's real extent in
 * x and z follows from which way it faces ([spanX], [spanZ]). [labourFee] is what the builders charge the treasury in Marks; the
 * founder brings the [materialBill]. [height] is a generous bound over the standing height (a [Blueprint] knows the exact one).
 * [byId] still reads every old `CivicTemplate` id, so sites saved before it keep their building.
 */
enum class ArchTemplate(
    val id: String,
    val role: PlotRole,
    val width: Int,
    val depth: Int,
    val height: Int,
    val labourFee: Int,
    val minEra: Era,
    val materialBill: MaterialBill,
    internal val drawer: ArchDrawer,
    internal val farmKind: FarmKind? = null,
    internal val greatKind: Kind? = null,
) {
    /** A one-room country cottage under thatch: a hearth, a real bed, a table by the fire and a bench by the door. */
    COTTAGE("cottage", PlotRole.HOME, 7, 7, 11, 15, Era.CHARTER, MaterialBill(36, 24, 0, 4, 2), ArchDrawer.FARM, farmKind = FarmKind.COTTAGE),

    /** Stone below, timber and plaster above, a steep gable to the street: two beds, a study upstairs and a chimney. */
    TOWNHOUSE("townhouse", PlotRole.HOME, 7, 8, 13, 25, Era.CHARTER, MaterialBill(56, 40, 2, 6, 4), ArchDrawer.TOWNHOUSE),

    /** A hall and a loft under a long roof: beds, barrels, a long table by the fire and a porch over the door. */
    FARMHOUSE("farmhouse", PlotRole.FARMHOUSE, 9, 8, 13, 25, Era.CHARTER, MaterialBill(52, 32, 1, 6, 4), ArchDrawer.FARM, farmKind = FarmKind.FARMHOUSE),

    /** The great barn: board walls between dark timbers, a hay bay to the loft, stalls and storage barrels. */
    BARN("barn", PlotRole.GRANARY, 13, 7, 13, 20, Era.CHARTER, MaterialBill(64, 24, 2, 4, 8), ArchDrawer.FARM, farmKind = FarmKind.BARN),

    /** A covered market stall: a striped awning on four posts, a counter with wares, a chest and hanging lanterns. */
    MARKET_STALL("market_stall", PlotRole.MARKET_STALL, 5, 5, 5, 12, Era.CHARTER, MaterialBill(16, 8, 0, 3, 6), ArchDrawer.STALL),

    /** A timbered bakehouse round a great oven: the smoker and bake oven, a counter of bread, the baker's room upstairs. */
    BAKERY("bakery", PlotRole.BAKERY, 12, 12, 16, 35, Era.CHARTER, MaterialBill(48, 48, 4, 6, 2), ArchDrawer.GREAT, greatKind = Kind.BAKERY),

    /** The forge open to the street: blast furnace and chimney, anvil, grindstone, quench, the smith's shop and bed behind. */
    SMITHY("smithy", PlotRole.SMITHY, 12, 14, 16, 40, Era.CHARTER, MaterialBill(44, 56, 10, 4, 1), ArchDrawer.GREAT, greatKind = Kind.SMITHY),

    /** A big timbered inn three floors high: the taproom, bar and hearth below, guest rooms with beds above. */
    TAVERN("tavern", PlotRole.TAVERN, 13, 15, 20, 55, Era.CHARTER, MaterialBill(72, 64, 6, 10, 4), ArchDrawer.GREAT, greatKind = Kind.TAVERN),

    /** An open arcade on stone piers with the merchants' timber hall above: produce stalls and wares underneath. */
    MARKET_HALL("market_hall", PlotRole.MARKET_STALL, 12, 12, 16, 60, Era.FOUNDRY, MaterialBill(80, 72, 6, 10, 6), ArchDrawer.GREAT, greatKind = Kind.MARKET_HALL),

    /** A pale stone temple: stained glass down the nave, pews, candles on the altar and a steeple with a slate spire. */
    TEMPLE("temple", PlotRole.TEMPLE, 12, 17, 32, 80, Era.STEAM_LEY, MaterialBill(64, 128, 8, 16, 4), ArchDrawer.GREAT, greatKind = Kind.TEMPLE),

    /** A tall stone civic hall: long tables under chandeliers, the guild's banners and its counter before the shelves. */
    GUILD_HALL("guild_hall", PlotRole.WORKSHOP, 12, 15, 17, 90, Era.FOUNDRY, MaterialBill(96, 96, 12, 12, 6), ArchDrawer.GREAT, greatKind = Kind.GUILD_HALL),

    /** A fortified stone watchtower: arrow slits, a guard's bed and armoury, a ladder to a crenellated deck under its banner. */
    WATCHTOWER("watchtower", PlotRole.KEEP, 7, 7, 14, 40, Era.CHARTER, MaterialBill(28, 72, 6, 6, 1), ArchDrawer.WATCHTOWER);

    val label: Component get() = Component.translatable("empire.guildmark.arch.$id")
    val description: Component get() = Component.translatable("empire.guildmark.arch.$id.desc")

    /** The lot's extent along x and z for a building whose front faces [facing]. */
    fun spanX(facing: Direction): Int = if (facing.axis == Direction.Axis.X) depth else width
    fun spanZ(facing: Direction): Int = if (facing.axis == Direction.Axis.X) width else depth

    /** Draws this building facing [front] on [lot] (in the canvas' frame, standing height 0), its variants from [seed]. */
    internal fun draw(canvas: Canvas, lot: Rect, front: Dir, seed: Long) {
        val f = Frame(canvas, lot, front)
        val r = Random(seed)
        when (drawer) {
            ArchDrawer.FARM -> FarmBuildings(f, FarmBuilding(farmKind ?: FarmKind.COTTAGE, lot, front, 0, seed), r).draw()
            ArchDrawer.GREAT -> GreatBuildings(f, Building(0, greatKind ?: Kind.BAKERY, lot, front, seed), r, Layout.VERSION, null).draw()
            ArchDrawer.TOWNHOUSE -> TownhouseDrawer(f, r).draw()
            ArchDrawer.STALL -> StallDrawer(f, r).draw()
            ArchDrawer.WATCHTOWER -> WatchtowerDrawer(f, r).draw()
        }
    }

    companion object {
        /** The old `CivicTemplate` ids and a few spoken names, so old saves, commands and buttons keep working. */
        private val ALIASES: Map<String, ArchTemplate> by lazy {
            mapOf(
                "granary" to BARN,
                "keep" to WATCHTOWER,
                "tower" to WATCHTOWER,
                "stall" to MARKET_STALL,
                "inn" to TAVERN,
                "chapel" to TEMPLE,
                "hall" to GUILD_HALL,
                "house" to TOWNHOUSE,
                "home" to COTTAGE,
                "market" to MARKET_HALL,
                "forge" to SMITHY,
            )
        }

        /** The template named [id] (case ignored), including the old `CivicTemplate` ids (`granary` is now the [BARN]). */
        fun byId(id: String): ArchTemplate? {
            val key = id.trim().lowercase()
            return entries.firstOrNull { it.id == key } ?: ALIASES[key]
        }
    }
}

/**
 * One step of a commission, in the world: [state] at [pos] in [stage], drawing on [material]. A door's upper half and a bed's head go
 * up in the same step as their lower half and foot ([pairPos], [pairState]), so neither ever stands alone and pops off.
 */
data class BuildStep(
    val pos: BlockPos,
    val state: BlockState,
    val stage: ArchStage,
    val material: MaterialKind,
    val kind: ArchStepKind = ArchStepKind.BLOCK,
    val pairPos: BlockPos? = null,
    val pairState: BlockState? = null,
)

/** One of the townsfolk the drawing houses: who they are, where they stand, where they work and where they sleep. */
data class ResidentSpot(
    val folk: Folk,
    val role: TownRole,
    val at: BlockPos,
    val work: BlockPos?,
    val post: BlockPos?,
    val facing: Direction?,
    val home: BlockPos?,
)

/** Where a commission stands: the lot's north-west corner at standing height, and the way its front faces. */
data class Placement(val origin: BlockPos, val facing: Direction)

/** Whether a site may be built on, and why not. [conflict] is the block that is in the way, if one is. */
data class FootprintVerdict(val ok: Boolean, val message: Component, val conflict: BlockPos? = null)

/** What [CivicArchitecture.advance] got done. */
class AdvanceResult(
    /** The next step to try. */
    val next: Int,
    /** Blocks that really went up (or came down). */
    val placed: Int,
    /** The last step skipped because something unbreakable stood there, if any. */
    val blocked: BlockPos?,
    /** The step the materials gate stopped at (-1: it never did). */
    val waitingAt: Int,
    /** Where the green bough went up, if it went up during this call: time for [CivicArchitecture.celebrateTopping]. */
    val toppedAt: BlockPos?,
) {
    val waiting: Boolean get() = waitingAt >= 0
}

/**
 * How much of each paid material a site must have delivered before each step goes up: the bill drawn in proportion to the blocks
 * of each kind laid so far (a kind the blueprint never lays is drawn evenly over the whole build), so a founder can start with
 * timber and stone and bring the lanterns and glass later.
 */
class MaterialCurve(steps: List<BuildStep>) {
    val size: Int = steps.size
    private val prefix: Array<IntArray> = Array(MaterialKind.PAID.size) { IntArray(steps.size + 1) }

    init {
        for (i in steps.indices) {
            for (k in prefix.indices) prefix[k][i + 1] = prefix[k][i]
            val m = steps[i].material
            if (m.paid) prefix[m.ordinal][i + 1]++
        }
    }

    /** The units of [kind] that must be delivered (out of [required]) before step [stepIndex] may go up. */
    fun need(kind: MaterialKind, stepIndex: Int, required: Int): Int {
        if (!kind.paid || required <= 0 || size == 0) return 0
        val i = stepIndex.coerceIn(0, size - 1)
        val total = prefix[kind.ordinal][size]
        val num = if (total > 0) required.toLong() * prefix[kind.ordinal][i + 1] else required.toLong() * (i + 1)
        val den = if (total > 0) total.toLong() else size.toLong()
        return ((num + den - 1) / den).toInt().coerceAtMost(required)
    }
}

/**
 * Everything one commission lays, in order, and what it houses. Recorded once from the drawing ([CivicArchitecture.blueprint]); the
 * same template, lot, facing, seed and biome always give the same steps, so a site's saved step index stays good across restarts.
 */
class Blueprint(
    val template: ArchTemplate,
    val origin: BlockPos,
    val facing: Direction,
    val style: CityStyle,
    val steps: List<BuildStep>,
    /** The corners of everything the building lays (footings included), for its recognized plot. */
    val minPos: BlockPos,
    val maxPos: BlockPos,
    val residents: List<ResidentSpot>,
    /** The beasts the drawing keeps (a bakery's cat, a barn's cows), let out when it is done ([CivicArchitecture.releaseAnimals]). */
    val spawns: List<Pair<Spawn, BlockPos>>,
    /** Where the green bough goes, if the building has a ridge to carry it. */
    val toppingPos: BlockPos?,
    /** Every place a step lays a block (pairs and footing tops included): the Supply Barrel and stakes keep clear of these. */
    val occupied: Set<BlockPos>,
) {
    val size: Int get() = steps.size
    val curve: MaterialCurve by lazy { MaterialCurve(steps) }

    /** The stage step [i] is in ([ArchStage.FINISH] once everything is done). */
    fun stageOf(i: Int): ArchStage = if (i < 0) ArchStage.STAKE else steps.getOrNull(i)?.stage ?: ArchStage.FINISH
}

/**
 * Records, stages and lays Guildmark's own buildings for [CivicBuilder]'s commissions, and checks the ground they go on. Nothing
 * here keeps state but a small cache of blueprints.
 */
object CivicArchitecture {
    /** How far past the lot a drawing may reach (eaves, porches, shutters, a spire's overhang). */
    private const val CLIP_MARGIN = 3

    /** The deepest a footing goes to reach the land. */
    const val MAX_FOOTING = 8

    /** The most a player-commissioned lot may climb from its lowest column to its highest. */
    const val MAX_SLOPE = 6

    /** How far (in blocks, any direction across the ground) a site keeps from a World-Wonder's plinth. */
    const val WONDER_CLEARANCE = 18

    /** Steps that need no work ([PlaceResult.ALREADY]) [advance] passes over in one call, beside its budget. */
    private const val FREE_SKIPS = 96

    /** Cloth this high or higher is an awning or a canopy: it goes up with the roof, so the lamps hung from it come after it. */
    private const val AWNING_Y = 3

    private data class Key(val template: ArchTemplate, val origin: Long, val facing: Direction, val seed: Long, val style: CityStyle)

    private val cache = object : LinkedHashMap<Key, Blueprint>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Blueprint>?): Boolean = size > 24
    }

    /** A stable seed for [siteId]'s drawing in [cityId]: the same building comes back after a restart. */
    fun seedFor(cityId: Int, siteId: Int): Long = cityId * 1_000_003L + siteId * 7_919L + 0x5EEDL

    /** The style a building at [origin] takes from its land. */
    fun styleAt(level: ServerLevel, origin: BlockPos): CityStyle = CityStyle.forBiome(level.getBiome(origin))

    /**
     * The whole [Blueprint] of [template] on [origin] (the lot's north-west corner at standing height), its front toward [facing],
     * recorded once and cached.
     */
    fun blueprint(level: ServerLevel, origin: BlockPos, facing: Direction, template: ArchTemplate, seed: Long): Blueprint {
        val flat = if (facing.axis.isHorizontal) facing else Direction.SOUTH
        val style = styleAt(level, origin)
        val key = Key(template, origin.asLong(), flat, seed, style)
        cache[key]?.let { return it }
        val made = record(style, origin.immutable(), flat, template, seed)
        cache[key] = made
        return made
    }

    /** Forgets every cached blueprint (a data reload, a style change). */
    fun clearCache() = cache.clear()

    // ---- Recording ----

    /** Draws [template] onto a recording, then sorts what it drew into staged world steps. */
    private fun record(style: CityStyle, origin: BlockPos, facing: Direction, template: ArchTemplate, seed: Long): Blueprint {
        val front = dirOf(facing)
        val sx = template.spanX(facing)
        val sz = template.spanZ(facing)
        val lot = Rect(0, 0, sx - 1, sz - 1)
        val canvas = RecordingCanvas(lot.grow(CLIP_MARGIN))
        template.draw(canvas, lot, front, seed)
        val blocks = canvas.blocks

        // The roof's lowest course: whatever stands above it goes up with the roof (Staging's rule)
        var roofBase = Int.MAX_VALUE
        for ((at, b) in blocks) if (b.m == M.ROOF || b.m == M.ROOF_STAIRS || b.m == M.ROOF_SLAB) roofBase = min(roofBase, at.y)
        val piece = PieceInfo(PieceKind.HOUSE, lot, 0).also { it.roofBase = roofBase }

        // Each column's highest and lowest block of the building
        val tops = HashMap<Long, Int>()
        val lows = HashMap<Long, Int>()
        for ((at, b) in blocks) {
            if (b.m == M.AIR) continue
            val col = column(at.x, at.z)
            tops.merge(col, at.y) { a, c -> max(a, c) }
            lows.merge(col, at.y) { a, c -> min(a, c) }
        }
        // Inside the lot nothing of the land may stay standing under the building: whatever the drawing left unset there, from
        // standing height up to the column's highest block, is cleared (outside the lot the land is left as it is)
        for (x in lot.x0..lot.x1) for (z in lot.z0..lot.z1) {
            val top = tops[column(x, z)] ?: continue
            for (y in 0 until top) {
                val at = At(x, y, z)
                if (!blocks.containsKey(at)) blocks[at] = B.AIR
            }
        }

        // Doors go up with their upper halves and beds with their heads; a half without its partner is left out
        val partnerOf = HashMap<At, At>()
        val partners = HashSet<At>()
        for ((at, b) in blocks) {
            if (b.part != 0) continue
            val toward = b.dir
            val other = when {
                b.m == M.DOOR -> At(at.x, at.y + 1, at.z)
                b.m == M.BED && toward != null -> At(at.x + toward.dx, at.y, at.z + toward.dz)
                else -> continue
            }
            val ob = blocks[other] ?: continue
            if (ob.m == b.m && ob.part == 1) {
                partnerOf[at] = other
                partners.add(other)
            }
        }

        val clears = ArrayList<BuildStep>()
        val byStage = HashMap<ArchStage, ArrayList<BuildStep>>()
        val occupied = HashSet<BlockPos>()
        var minX = origin.x; var minY = origin.y; var minZ = origin.z
        var maxX = origin.x + sx - 1; var maxY = origin.y; var maxZ = origin.z + sz - 1
        fun grow(p: BlockPos) {
            minX = min(minX, p.x); minY = min(minY, p.y); minZ = min(minZ, p.z)
            maxX = max(maxX, p.x); maxY = max(maxY, p.y); maxZ = max(maxZ, p.z)
        }
        for ((at, b) in blocks) {
            if (at in partners) continue
            val pos = origin.offset(at.x, at.y, at.z)
            if (b.m == M.AIR) {
                clears.add(BuildStep(pos, AIR, ArchStage.FOUNDATION, MaterialKind.FREE, ArchStepKind.CLEAR))
                continue
            }
            // A door or bed half without its partner never goes up alone
            if ((b.m == M.DOOR || b.m == M.BED) && at !in partnerOf) continue
            val state = stateOf(style, b, pos)
            if (state.isAir) continue
            val other = partnerOf[at]
            val pairPos = other?.let { origin.offset(it.x, it.y, it.z) }
            val pairState = other?.let { o -> blocks[o]?.let { stateOf(style, it, pairPos!!) } }
            var stage = stageFor(b, at.y, piece)
            // Standing lamps, banners and candles on something laid inside wait for it there
            if (stage == ArchStage.OPENINGS && b.m != M.DOOR && supportOf(pos, state) == pos.below()) stage = ArchStage.INTERIOR
            byStage.getOrPut(stage) { ArrayList() }.add(BuildStep(pos, state, stage, MaterialKind.of(state), ArchStepKind.BLOCK, pairPos, pairState))
            occupied.add(pos)
            grow(pos)
            if (pairPos != null) {
                occupied.add(pairPos)
                grow(pairPos)
            }
        }

        // Footings: under every column of the lot, and under anything outside it that stands at ground level (porch posts,
        // lamp posts, a menu board), from just under the building's lowest block down to the land
        val footingState = style.state(B(M.FOUNDATION), 0)
        val footings = ArrayList<BuildStep>()
        val footingCols = LinkedHashSet<Long>()
        for (x in lot.x0..lot.x1) for (z in lot.z0..lot.z1) footingCols.add(column(x, z))
        for ((col, low) in lows) if (low <= 0) footingCols.add(col)
        for (col in footingCols) {
            val x = colX(col)
            val z = colZ(col)
            val start = min(lows[col] ?: 0, 0) - 1
            val pos = origin.offset(x, start, z)
            footings.add(BuildStep(pos, footingState, ArchStage.FOUNDATION, MaterialKind.STONE, ArchStepKind.FOOTING))
            occupied.add(pos)
            grow(pos)
        }

        // The green bough: on the highest roof block nearest the middle with open air over it (a roofless building takes its highest
        // solid block instead)
        val cx = (sx - 1) / 2.0
        val cz = (sz - 1) / 2.0
        fun open(at: At): Boolean = blocks[at].let { it == null || it.m == M.AIR }
        fun bough(candidates: List<At>): At? = candidates
            .sortedWith(compareBy<At>({ -it.y }, { (it.x - cx) * (it.x - cx) + (it.z - cz) * (it.z - cz) }))
            .firstOrNull { open(it.up(1)) && open(it.up(2)) }
        val roofs = blocks.entries.filter { it.value.m == M.ROOF || it.value.m == M.ROOF_STAIRS || it.value.m == M.ROOF_SLAB }.map { it.key }
        val ridge = bough(roofs) ?: bough(blocks.entries.filter { it.value.m in SOLID_TOPS }.map { it.key })
        val toppingPos = ridge?.let { origin.offset(it.x, it.y + 1, it.z) }

        // Order: the lot cleared from the top down, footings, then each stage bottom-up and round the building
        fun angle(p: BlockPos): Int = (atan2(p.z - origin.z - cz, p.x - origin.x - cx) * 1000).toInt()
        fun snake(p: BlockPos): Int = if (Math.floorMod(p.z - origin.z, 2) == 0) p.x - origin.x else -(p.x - origin.x)
        val ordered = ArrayList<BuildStep>(blocks.size + footings.size + 4)
        ordered += clears.sortedWith(compareBy<BuildStep>({ -it.pos.y }, { it.pos.z }, { snake(it.pos) }))
        ordered += footings.sortedWith(compareBy<BuildStep>({ it.pos.z }, { snake(it.pos) }))
        ordered += (byStage[ArchStage.FOUNDATION] ?: listOf()).sortedWith(compareBy<BuildStep>({ it.pos.y }, { it.pos.z }, { snake(it.pos) }))
        for (stage in listOf(ArchStage.FRAME, ArchStage.WALLS, ArchStage.ROOF)) {
            ordered += (byStage[stage] ?: listOf()).sortedWith(compareBy<BuildStep>({ it.pos.y }, { angle(it.pos) }))
        }
        if (toppingPos != null) {
            val leaves = style.palette.leaves.defaultBlockState().trySetValue(BlockStateProperties.PERSISTENT, true)
            val banner = Blocks.BANNER.pick(DyeColor.GREEN).defaultBlockState()
                .trySetValue(BlockStateProperties.ROTATION_16, RotationSegment.convertToSegment(facing))
            ordered += BuildStep(toppingPos, leaves, ArchStage.TOPPING, MaterialKind.FREE, ArchStepKind.TOPPING, toppingPos.above(), banner)
            grow(toppingPos.above())
        }
        for (stage in listOf(ArchStage.OPENINGS, ArchStage.INTERIOR)) {
            val here = byStage[stage] ?: continue
            val (hanging, standing) = here.partition { hangs(it.state) }
            val sorted = standing.sortedWith(compareBy<BuildStep>({ it.pos.y }, { angle(it.pos) })) +
                hanging.sortedWith(compareBy<BuildStep>({ -it.pos.y }, { angle(it.pos) }))
            ordered += supportFirst(sorted)
        }
        if (toppingPos != null) {
            ordered += BuildStep(toppingPos, AIR, ArchStage.FINISH, MaterialKind.FREE, ArchStepKind.UNTOP, toppingPos.above(), AIR)
        }

        val residents = canvas.residents.map { r ->
            ResidentSpot(
                r.folk, roleOf(r.folk), world(origin, r.at), r.work?.let { world(origin, it) }, r.post?.let { world(origin, it) },
                r.facing?.let { CityStyle.direction(it) }, r.home?.let { world(origin, it) },
            )
        }
        val spawns = canvas.spawns.map { (what, at) -> what to world(origin, at) }
        return Blueprint(
            template, origin, facing, style, ordered, BlockPos(minX, minY, minZ), BlockPos(maxX, maxY, maxZ),
            residents, spawns, toppingPos, occupied,
        )
    }

    /**
     * The stage a block of the drawing goes up in: Staging's (the homesteads') own sorting, with what hangs, stands on or clings
     * to something moved after everything that could hold it, timber framing ahead of the infill, and an awning with the roof.
     */
    private fun stageFor(b: B, y: Int, piece: PieceInfo): ArchStage {
        when (b.m) {
            M.AIR -> return ArchStage.FOUNDATION
            M.DOOR, M.WINDOW, M.GLASS, M.STAINED, M.SHUTTER, M.TORCH, M.BANNER, M.LANTERN, M.SOUL_LANTERN, M.CHAIN, M.FENCE_GATE,
            M.BELL -> return ArchStage.OPENINGS
            M.WARES, M.STEWPOT, M.HOB, M.BAKE_OVEN, M.SPIT, M.PREP_BOARD, M.PLATE, M.LARDER, M.MENU_BOARD, M.FLOWER, M.FLOWER_POT,
            M.CROP, M.LEAVES, M.WATER, M.PUMPKIN, M.CANDLE, M.CARPET, M.BED, M.LADDER, M.TRAPDOOR -> return ArchStage.INTERIOR
            M.TIMBER, M.LOG, M.FINE_PILLAR, M.WALL_POST, M.FENCE -> return if (y > piece.roofBase) ArchStage.ROOF else ArchStage.FRAME
            M.WOOL -> if (y >= AWNING_Y) return ArchStage.ROOF
            else -> {}
        }
        return when (Staging.stage(b, y, piece)) {
            Stage.STAKES, Stage.GROUNDWORK, Stage.FOOTINGS -> ArchStage.FOUNDATION
            Stage.WALLS, Stage.SCAFFOLD -> ArchStage.WALLS
            Stage.ROOF, Stage.TOPPING, Stage.UNSCAFFOLD -> ArchStage.ROOF
            Stage.OPENINGS -> ArchStage.OPENINGS
            Stage.FITTING, Stage.GROUNDS -> ArchStage.INTERIOR
        }
    }

    /** Whether [state] hangs from what is over it (a hung lantern, a chain, a bell from a beam): those go up top down. */
    private fun hangs(state: BlockState): Boolean =
        (state.hasProperty(BlockStateProperties.HANGING) && state.getValue(BlockStateProperties.HANGING)) || state.block is ChainBlock

    /** The block [state] at [pos] rests on or clings to, if it needs one to stay put. */
    private fun supportOf(pos: BlockPos, state: BlockState): BlockPos? {
        val block = state.block
        return when {
            state.hasProperty(BlockStateProperties.HANGING) -> if (state.getValue(BlockStateProperties.HANGING)) pos.above() else pos.below()
            block is ChainBlock -> pos.above()
            (block is WallTorchBlock || block is WallBannerBlock || block is LadderBlock) && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ->
                pos.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).opposite)
            block is BaseTorchBlock || block is BannerBlock || block is CarpetBlock || block is FlowerPotBlock || block is BedBlock ||
                block is DoorBlock || state.`is`(BlockTags.CANDLES) || state.`is`(BlockTags.FLOWERS) || state.`is`(BlockTags.CROPS) -> pos.below()
            else -> null
        }
    }

    /** [steps] reordered so nothing goes up before the step that lays what it rests on (they come in support order already, mostly). */
    private fun supportFirst(steps: List<BuildStep>): List<BuildStep> {
        val laidBy = HashMap<BlockPos, BuildStep>()
        for (s in steps) {
            laidBy[s.pos] = s
            s.pairPos?.let { laidBy[it] = s }
        }
        val out = ArrayList<BuildStep>(steps.size)
        val done = HashSet<BlockPos>()
        val waiting = HashMap<BlockPos, MutableList<BuildStep>>()
        val queue = ArrayDeque<BuildStep>()
        fun emit(first: BuildStep) {
            queue.addLast(first)
            while (queue.isNotEmpty()) {
                val s = queue.removeFirst()
                if (!done.add(s.pos)) continue
                out.add(s)
                s.pairPos?.let { done.add(it) }
                waiting.remove(s.pos)?.let { queue.addAll(it) }
                s.pairPos?.let { p -> waiting.remove(p)?.let { queue.addAll(it) } }
            }
        }
        for (s in steps) {
            val support = supportOf(s.pos, s.state)
            if (support != null && support !in done) {
                val holder = laidBy[support]
                if (holder != null && holder !== s) {
                    waiting.getOrPut(support) { ArrayList() }.add(s)
                    continue
                }
            }
            emit(s)
        }
        // Whatever still waits (its support was never laid) goes last, in order
        for (s in steps) if (s.pos !in done) emit(s)
        return out
    }

    /** The real block for the drawing's [b] at [pos]: the style's, or sacks and barrels for a display while displays are off. */
    private fun stateOf(style: CityStyle, b: B, pos: BlockPos): BlockState {
        if (b.m == M.WARES && !WaresRegistry.enabled()) {
            return when (Wares.entries[Math.floorMod(b.v, Wares.entries.size)]) {
                Wares.RESERVE_GRAIN, Wares.GRAIN -> Blocks.HAY_BLOCK.defaultBlockState()
                else -> Blocks.BARREL.defaultBlockState()
            }
        }
        return style.state(b, hash(pos))
    }

    // ---- Placing ----

    /**
     * Where [template] goes when commissioned by someone at [anchor] looking [look]: centred a couple of blocks in front of them,
     * its front door toward them, standing at the median height of the land under its lot (so it sits into a slope rather than
     * flattening it: low columns get footings, high ones are cleared only inside the walls).
     */
    fun placementInFront(level: ServerLevel, anchor: BlockPos, look: Direction, template: ArchTemplate, gap: Int = 2): Placement {
        val ahead = if (look.axis.isHorizontal) look else Direction.NORTH
        val facing = ahead.opposite
        val sx = template.spanX(facing)
        val sz = template.spanZ(facing)
        val reach = gap + 1 + template.depth / 2
        val cx = anchor.x + ahead.stepX * reach
        val cz = anchor.z + ahead.stepZ * reach
        val x0 = cx - (sx - 1) / 2
        val z0 = cz - (sz - 1) / 2
        return Placement(BlockPos(x0, standingHeight(level, x0, z0, sx, sz, anchor.y), z0), facing)
    }

    /** The median standing height (first open block over the land) of the lot's loaded columns, or [fallback] with none loaded. */
    fun standingHeight(level: ServerLevel, x0: Int, z0: Int, sx: Int, sz: Int, fallback: Int): Int {
        val heights = ArrayList<Int>(sx * sz)
        for (x in x0 until x0 + sx) for (z in z0 until z0 + sz) {
            if (!level.isLoaded(BlockPos(x, fallback, z))) continue
            heights.add(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z))
        }
        if (heights.isEmpty()) return fallback
        heights.sort()
        return heights[heights.size / 2]
    }

    /** Null when [city] has reached the era [template] needs, else why not. */
    fun checkEra(city: CharterCity, template: ArchTemplate): Component? =
        if (city.era >= template.minEra) null
        else Component.translatable("message.guildmark.empire.stockpile.need_era", template.label, template.minEra.label)

    /**
     * Whether [template] may go up on [origin] in [city]: inside the city's bounds, loaded, clear of every recognized plot, every
     * building site and its Supply Barrel, every World-Wonder plinth, every block entity (chests, barrels, machines, beds, signs)
     * and Charter Desk, not too steep and not under water. Without a [facing] the lot is taken as the square of its longer side.
     */
    fun checkSiteFootprint(level: ServerLevel, city: CharterCity, origin: BlockPos, template: ArchTemplate, facing: Direction? = null): FootprintVerdict {
        val flat = facing?.takeIf { it.axis.isHorizontal }
        val sx = flat?.let { template.spanX(it) } ?: max(template.width, template.depth)
        val sz = flat?.let { template.spanZ(it) } ?: max(template.width, template.depth)
        // The lot and a block round it, for the eaves
        val x0 = origin.x - 1
        val z0 = origin.z - 1
        val x1 = origin.x + sx
        val z1 = origin.z + sz
        fun overlaps(ax0: Int, az0: Int, ax1: Int, az1: Int): Boolean =
            min(ax0, ax1) <= x1 && max(ax0, ax1) >= x0 && min(az0, az1) <= z1 && max(az0, az1) >= z0
        fun fail(key: String, vararg args: Any, at: BlockPos? = null) =
            FootprintVerdict(false, Component.translatable("message.guildmark.empire.stockpile.site.$key", *args), at)

        if (!(city.contains(x0, z0) && city.contains(x1, z1) && city.contains(x0, z1) && city.contains(x1, z0))) {
            return fail("outside", template.label, city.name)
        }
        for (x in listOf(x0, x1)) for (z in listOf(z0, z1)) {
            if (!level.isLoaded(BlockPos(x, origin.y, z))) return fail("unloaded")
        }
        for (plot in city.plots) {
            if (overlaps(plot.minPos.x, plot.minPos.z, plot.maxPos.x, plot.maxPos.z)) return fail("plot", plot.name, at = plot.anchor)
        }
        for (site in city.buildSites) {
            if (overlaps(site.origin.x - 1, site.origin.z - 1, site.origin.x + site.spanX, site.origin.z + site.spanZ)) return fail("building", at = site.origin)
        }
        BuildStockpilesData.peek(level)?.forCity(city.id)?.forEach { ledger ->
            val t = ledger.template
            if (t != null) {
                val lx = ledger.origin.x + t.spanX(ledger.facing) - 1
                val lz = ledger.origin.z + t.spanZ(ledger.facing) - 1
                if (overlaps(ledger.origin.x - 1, ledger.origin.z - 1, lx + 1, lz + 1)) return fail("building", at = ledger.origin)
            }
            for (p in ledger.stakePositions + ledger.barrelPos) if (p.x in x0..x1 && p.z in z0..z1) return fail("building", at = p)
        }
        WonderData.peek(level)?.wonders?.forEach { w ->
            val dx = max(0, max(x0 - w.anchor.x, w.anchor.x - x1))
            val dz = max(0, max(z0 - w.anchor.z, w.anchor.z - z1))
            if (max(dx, dz) <= WONDER_CLEARANCE) return fail("wonder", at = w.anchor)
        }

        // Block entities anywhere from a few blocks under the ground to the roof
        val y0 = origin.y - 3
        val y1 = origin.y + template.height
        for (cx in (x0 shr 4)..(x1 shr 4)) for (cz in (z0 shr 4)..(z1 shr 4)) {
            val corner = BlockPos(cx shl 4, origin.y, cz shl 4)
            // Never load a chunk to look at it: every chunk the lot touches must be loaded already
            if (!level.isLoaded(corner)) return fail("unloaded")
            val chunk = level.getChunkAt(corner)
            // The getter, not the property: ChunkAccess has a protected field of the same name
            for (p in chunk.getBlockEntities().keys) {
                if (p.x in x0..x1 && p.z in z0..z1 && p.y in y0..y1) return fail("container", p.x, p.y, p.z, at = p.immutable())
            }
        }
        val desk = EmpireRegistry.CHARTER_DESK.get()
        val plinth = IndustryRegistry.WONDER_PLINTH.get()
        val cursor = BlockPos.MutableBlockPos()
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        var wet = 0
        for (x in x0..x1) for (z in z0..z1) {
            for (y in origin.y - 2..origin.y + 4) {
                val state = level.getBlockState(cursor.set(x, y, z))
                if (state.`is`(desk)) return fail("desk", x, y, z, at = cursor.immutable())
                if (state.`is`(plinth)) return fail("wonder", at = cursor.immutable())
            }
            val inLot = x in origin.x until origin.x + sx && z in origin.z until origin.z + sz
            if (!inLot) continue
            val h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
            lo = min(lo, h)
            hi = max(hi, h)
            if (!level.getBlockState(cursor.set(x, h - 1, z)).fluidState.isEmpty) wet++
        }
        if (hi - lo > MAX_SLOPE) return fail("steep", template.label, hi - lo)
        if (wet * 4 > sx * sz) return fail("water")
        return FootprintVerdict(true, Component.translatable("message.guildmark.empire.stockpile.site.ok", template.label))
    }

    /**
     * Tries one step. A container, a Charter Desk, the Supply Barrel or a stake ([keepOut]) is never touched ([PlaceResult.BLOCKED]);
     * the land's own growth is cleared quietly; anything else in the way is knocked out as an item, so nothing a player built is
     * ever lost. Doors and beds go up whole; fences, walls, panes and stairs take their joined shape.
     */
    fun placeStep(level: ServerLevel, step: BuildStep, keepOut: Collection<BlockPos> = listOf(), fx: Boolean = true): PlaceResult {
        val pos = step.pos
        if (level.isOutsideBuildHeight(pos)) return PlaceResult.ALREADY
        if (!level.isLoaded(pos)) return PlaceResult.UNLOADED
        if (pos in keepOut || (step.pairPos != null && step.pairPos in keepOut)) return PlaceResult.BLOCKED
        return when (step.kind) {
            ArchStepKind.CLEAR -> clear(level, pos, fx)
            ArchStepKind.FOOTING -> footing(level, pos, step.state, fx)
            ArchStepKind.BLOCK -> block(level, step, fx)
            ArchStepKind.TOPPING -> topping(level, step, fx)
            ArchStepKind.UNTOP -> untop(level, pos, fx)
        }
    }

    /**
     * Works on from step [from]: up to [budget] blocks that really change the world, passing over steps with nothing to do (up to
     * [FREE_SKIPS] of them) and steps something unbreakable stands in ([PlaceResult.BLOCKED], skipped for good). [gate] is asked
     * before each step whether its materials are in (see [BuildStockpile.consumeForStep]); the first no stops the call there.
     */
    fun advance(
        level: ServerLevel,
        blueprint: Blueprint,
        from: Int,
        budget: Int,
        keepOut: Collection<BlockPos> = listOf(),
        fx: Boolean = true,
        gate: (Int) -> Boolean = { true },
    ): AdvanceResult {
        val steps = blueprint.steps
        var i = from.coerceAtLeast(0)
        var placed = 0
        var skipped = 0
        var blocked: BlockPos? = null
        var waitingAt = -1
        var topped: BlockPos? = null
        while (i < steps.size && placed < budget && skipped < FREE_SKIPS) {
            if (!gate(i)) {
                waitingAt = i
                break
            }
            val step = steps[i]
            val result = placeStep(level, step, keepOut, fx)
            if (result == PlaceResult.UNLOADED) break
            when (result) {
                PlaceResult.PLACED -> placed++
                PlaceResult.BLOCKED -> {
                    blocked = step.pos
                    skipped++
                }
                else -> skipped++
            }
            if (step.kind == ArchStepKind.TOPPING && result != PlaceResult.BLOCKED) topped = step.pos
            i++
        }
        return AdvanceResult(i, placed, blocked, waitingAt, topped)
    }

    private fun clear(level: ServerLevel, pos: BlockPos, fx: Boolean): PlaceResult {
        val here = level.getBlockState(pos)
        if (here.isAir) return PlaceResult.ALREADY
        if (here.hasBlockEntity() || unbreakable(level, pos, here)) return PlaceResult.BLOCKED
        if (natural(here) || !here.fluidState.isEmpty) {
            if (fx && here.fluidState.isEmpty) level.levelEvent(2001, pos, Block.getId(here))
            level.setBlock(pos, AIR, Block.UPDATE_ALL)
        } else {
            level.destroyBlock(pos, true)
        }
        return PlaceResult.PLACED
    }

    private fun footing(level: ServerLevel, pos: BlockPos, state: BlockState, fx: Boolean): PlaceResult {
        var placed = 0
        val at = pos.mutable()
        while (placed < MAX_FOOTING && !level.isOutsideBuildHeight(at)) {
            val here = level.getBlockState(at)
            val open = here.isAir || here.canBeReplaced() || !here.fluidState.isEmpty
            if (!open || here.hasBlockEntity()) break
            level.setBlock(at, state, Block.UPDATE_ALL)
            placed++
            at.move(Direction.DOWN)
        }
        if (placed == 0) return PlaceResult.ALREADY
        if (fx) effects(level, pos, state)
        return PlaceResult.PLACED
    }

    private fun block(level: ServerLevel, step: BuildStep, fx: Boolean): PlaceResult {
        val pos = step.pos
        val pairPos = step.pairPos
        val pairState = step.pairState
        val here = level.getBlockState(pos)
        val pairDone = pairPos == null || pairState == null || level.getBlockState(pairPos).block === pairState.block
        if (here.block === step.state.block && (here == step.state || here.hasBlockEntity() || shapes(step.state)) && pairDone) return PlaceResult.ALREADY
        if (here.hasBlockEntity() || unbreakable(level, pos, here)) return PlaceResult.BLOCKED
        if (pairPos != null) {
            val there = level.getBlockState(pairPos)
            if (there.hasBlockEntity() || unbreakable(level, pairPos, there)) return PlaceResult.BLOCKED
            makeRoom(level, pairPos, there)
        }
        makeRoom(level, pos, here)
        if (pairPos != null && pairState != null) {
            // As the game places a door or a bed: the lower half (the foot) quietly, then the other half with its updates
            level.setBlock(pos, step.state, Block.UPDATE_CLIENTS)
            level.setBlock(pairPos, pairState, Block.UPDATE_ALL)
        } else {
            val shaped = if (shapes(step.state)) Block.updateFromNeighbourShapes(step.state, level, pos) else step.state
            level.setBlock(pos, if (shaped.isAir) step.state else shaped, Block.UPDATE_ALL)
        }
        if (fx) effects(level, pos, step.state)
        return PlaceResult.PLACED
    }

    private fun topping(level: ServerLevel, step: BuildStep, fx: Boolean): PlaceResult {
        val pos = step.pos
        var placed = false
        val here = level.getBlockState(pos)
        if ((here.isAir || here.canBeReplaced()) && !here.hasBlockEntity()) {
            level.setBlock(pos, step.state, Block.UPDATE_ALL)
            placed = true
        }
        val top = step.pairPos
        val banner = step.pairState
        if (top != null && banner != null && level.getBlockState(top).let { it.isAir || it.canBeReplaced() } && level.getBlockState(pos).block === step.state.block) {
            level.setBlock(top, banner, Block.UPDATE_ALL)
            placed = true
        }
        if (placed && fx) level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.x + 0.5, pos.y + 0.8, pos.z + 0.5, 12, 0.4, 0.4, 0.4, 0.0)
        return if (placed) PlaceResult.PLACED else PlaceResult.ALREADY
    }

    private fun untop(level: ServerLevel, pos: BlockPos, fx: Boolean): PlaceResult {
        var changed = false
        val top = pos.above()
        val flag = level.getBlockState(top)
        if (flag.`is`(BlockTags.BANNERS)) {
            level.setBlock(top, AIR, Block.UPDATE_ALL)
            changed = true
        }
        val bough = level.getBlockState(pos)
        if (bough.`is`(BlockTags.LEAVES)) {
            if (fx) level.levelEvent(2001, pos, Block.getId(bough))
            level.setBlock(pos, AIR, Block.UPDATE_ALL)
            changed = true
        }
        return if (changed) PlaceResult.PLACED else PlaceResult.ALREADY
    }

    /** Clears [pos] for a block: the land's growth goes quietly, anything a player made drops as an item. */
    private fun makeRoom(level: ServerLevel, pos: BlockPos, here: BlockState) {
        if (here.isAir || here.canBeReplaced() || natural(here)) return
        level.destroyBlock(pos, true)
    }

    /** Fences, walls, panes, bars, stairs and gates take their shape from what stands beside them. */
    private fun shapes(state: BlockState): Boolean {
        val b = state.block
        return b is CrossCollisionBlock || b is WallBlock || b is StairBlock || b is FenceGateBlock
    }

    /** The land's own ground and growth: cleared without leaving items about (logs are not: a felled tree's timber is kept). */
    fun natural(state: BlockState): Boolean =
        state.`is`(BlockTags.DIRT) || state.`is`(BlockTags.SAND) || state.`is`(BlockTags.BASE_STONE_OVERWORLD) || state.`is`(BlockTags.LEAVES) ||
            state.`is`(BlockTags.REPLACEABLE) || state.`is`(BlockTags.REPLACEABLE_BY_TREES) || state.`is`(BlockTags.FLOWERS) ||
            state.`is`(BlockTags.SAPLINGS) || state.`is`(BlockTags.SNOW) || state.`is`(Blocks.GRAVEL) || state.`is`(Blocks.CLAY) ||
            state.`is`(Blocks.ICE) || state.`is`(Blocks.FARMLAND) || state.`is`(Blocks.DIRT_PATH)

    /** Bedrock and the like, a Charter Desk and a Wonder Plinth: never broken by builders. */
    private fun unbreakable(level: ServerLevel, pos: BlockPos, state: BlockState): Boolean =
        state.getDestroySpeed(level, pos) < 0f || state.`is`(EmpireRegistry.CHARTER_DESK.get()) || state.`is`(IndustryRegistry.WONDER_PLINTH.get())

    private fun effects(level: ServerLevel, pos: BlockPos, state: BlockState) {
        val sound = state.soundType
        level.playSound(null, pos, sound.placeSound, SoundSource.BLOCKS, (sound.volume + 1f) / 2f * 0.6f, sound.pitch * (0.85f + level.random.nextFloat() * 0.2f))
        level.sendParticles(ParticleTypes.CLOUD, pos.x + 0.5, pos.y + 0.6, pos.z + 0.5, 2, 0.25, 0.2, 0.25, 0.01)
    }

    // ---- The topping-out and the end of the work ----

    /** The crew's cheer as the green bough goes up at [at]: fireworks, a cheer and a line for the founder and everyone near. */
    fun celebrateTopping(level: ServerLevel, at: BlockPos, template: ArchTemplate, city: CharterCity?) {
        val x = at.x + 0.5
        val z = at.z + 0.5
        level.sendParticles(ParticleTypes.FIREWORK, x, at.y + 1.5, z, 48, 0.6, 1.4, 0.6, 0.08)
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, x, at.y + 0.8, z, 20, 1.2, 0.6, 1.2, 0.0)
        level.playSound(null, at, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.AMBIENT, 1.4f, 1.0f)
        level.playSound(null, at, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.AMBIENT, 1.2f, 1.1f)
        level.playSound(null, at, SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.AMBIENT, 1.0f, 1.0f)
        level.playSound(null, at, SoundEvents.VILLAGER_CELEBRATE, SoundSource.NEUTRAL, 1.0f, 1.0f)
        val line = Component.translatable("message.guildmark.empire.stockpile.topping_out", template.label, city?.name ?: "")
            .withStyle(ChatFormatting.GREEN)
        val told = HashSet<UUID>()
        city?.let { c -> level.server.playerList.getPlayer(c.founder)?.let { it.sendSystemMessage(line); told.add(it.uuid) } }
        for (p in level.players()) {
            if (p.uuid !in told && p.distanceToSqr(x, at.y.toDouble(), z) < 64.0 * 64.0) p.sendSystemMessage(line)
        }
    }

    /**
     * Spawns the townsfolk [blueprint] houses (the baker at the oven, the innkeeper behind the bar) as [city]'s own people: residents
     * of its bell where it rings one ([LivingCityBridge.spawnTownsperson]), at their posts. Their ids; empty if the drawing houses
     * nobody (a barn, a guild hall) or its ground is not loaded.
     */
    fun spawnResidents(level: ServerLevel, blueprint: Blueprint, city: CharterCity): List<UUID> = blueprint.residents.mapNotNull { r ->
        if (!level.isLoaded(r.at)) return@mapNotNull null
        LivingCityBridge.spawnTownsperson(level, city, r.at, r.role, work = r.work, home = r.home ?: r.at, post = r.post, facing = r.facing)?.uuid
    }

    /** Lets out the beasts [blueprint] keeps (a bakery's cat, a barn's cows and hens) once the building stands. How many came out. */
    fun releaseAnimals(level: ServerLevel, blueprint: Blueprint): Int = blueprint.spawns.count { (what, pos) ->
        if (!level.isLoaded(pos)) return@count false
        val type = when (what) {
            Spawn.HORSE -> EntityTypes.HORSE
            Spawn.CAT -> EntityTypes.CAT
            Spawn.COW -> EntityTypes.COW
            Spawn.SHEEP -> EntityTypes.SHEEP
            Spawn.PIG -> EntityTypes.PIG
            Spawn.CHICKEN -> EntityTypes.CHICKEN
            // Never recorded (RecordingCanvas.spawn): the town's people come as residents
            Spawn.VILLAGER, Spawn.RECEPTIONIST, Spawn.GOLEM -> return@count false
        }
        val mob = type.create(level, EntitySpawnReason.STRUCTURE) ?: return@count false
        mob.snapTo(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5, level.random.nextFloat() * 360f, 0f)
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.STRUCTURE, null)
        mob.setPersistenceRequired()
        level.addFreshEntity(mob)
    }

    /** "Bakery: Walls (45%)" for a site [stepIndex] steps into [blueprint]. */
    fun progressLine(blueprint: Blueprint, stepIndex: Int): Component {
        val pct = if (blueprint.size == 0) 100 else (stepIndex * 100 / blueprint.size).coerceIn(0, 100)
        return Component.translatable("empire.guildmark.arch.progress", blueprint.template.label, blueprint.stageOf(stepIndex).label, pct)
    }

    // ---- Small helpers ----

    private val AIR: BlockState get() = Blocks.AIR.defaultBlockState()

    /** What a roofless building's bough may stand on. */
    private val SOLID_TOPS = setOf(M.WALL, M.WALL_TRIM, M.STONE, M.FOUNDATION, M.PLANKS, M.TIMBER, M.ROOF, M.FINE, M.WALL_DARK)

    fun dirOf(facing: Direction): Dir = when (facing) {
        Direction.EAST -> Dir.E
        Direction.SOUTH -> Dir.S
        Direction.WEST -> Dir.W
        else -> Dir.N
    }

    private fun world(origin: BlockPos, at: At): BlockPos = origin.offset(at.x, at.y, at.z)

    private fun column(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
    private fun colX(c: Long): Int = (c shr 32).toInt()
    private fun colZ(c: Long): Int = c.toInt()

    private fun hash(p: BlockPos): Int = (p.x * 73_428_767) xor (p.y * 912_931) xor (p.z * 42_317_861)

    private fun roleOf(folk: Folk): TownRole = when (folk) {
        Folk.CITIZEN -> TownRole.CITIZEN
        Folk.SMITH -> TownRole.SMITH
        Folk.BAKER -> TownRole.BAKER
        Folk.MERCHANT -> TownRole.MERCHANT
        Folk.GUARD -> TownRole.GUARD
        Folk.NOBLE -> TownRole.NOBLE
        Folk.INNKEEPER -> TownRole.INNKEEPER
        Folk.BARD -> TownRole.BARD
        Folk.PRIEST -> TownRole.PRIEST
        Folk.CHILD -> TownRole.CHILD
        Folk.FARMER -> TownRole.FARMER
        Folk.FISHER -> TownRole.FISHER
    }
}

/** One of the townsfolk a drawing houses, in the drawing's frame. */
private class ResidentRec(val folk: Folk, val at: At, val work: At?, val post: At?, val facing: Dir?, val home: At?)

/**
 * What a drawing draws, written down instead of drawn: the last block set at each place (within [clip]), the chests (as plain
 * chests: a commissioned building's are empty), the beasts and the townsfolk. Ground is laid only as its surface course and the land
 * is never levelled round a lot: the building sits on the land as it is, its footings going down to it.
 */
private class RecordingCanvas(override val clip: Rect) : Canvas {
    val blocks = LinkedHashMap<At, B>()
    val chests = HashMap<At, Loot>()
    val spawns = ArrayList<Pair<Spawn, At>>()
    val residents = ArrayList<ResidentRec>()

    override fun set(x: Int, y: Int, z: Int, b: B) {
        if (!clip.contains(x, z)) return
        val at = At(x, y, z)
        blocks[at] = b
        if (b.m != M.CHEST) chests.remove(at)
    }

    override fun ground(x: Int, z: Int, y: Int, surface: B, fill: B) = set(x, y - 1, z, surface)

    override fun clearing(x: Int, z: Int, y: Int) {}

    override fun chest(x: Int, y: Int, z: Int, facing: Dir, loot: Loot) {
        set(x, y, z, B(M.CHEST, facing))
        if (clip.contains(x, z)) chests[At(x, y, z)] = loot
    }

    override fun board(x: Int, y: Int, z: Int, facing: Dir) {}

    override fun spawn(what: Spawn, x: Int, y: Int, z: Int, facing: Dir) {
        if (!clip.contains(x, z) || what == Spawn.VILLAGER || what == Spawn.RECEPTIONIST || what == Spawn.GOLEM) return
        spawns.add(what to At(x, y, z))
    }

    override fun resident(folk: Folk, at: At, work: At?, post: At?, facing: Dir?, home: At?) {
        if (clip.contains(at.x, at.z)) residents.add(ResidentRec(folk, at, work, post, facing, home))
    }

    // Always the display itself, so the steps come out the same whether displays are on or off (see CivicArchitecture.stateOf)
    override fun wares(x: Int, y: Int, z: Int, wares: Wares, facing: Dir, was: B?) = set(x, y, z, B(M.WARES, facing, v = wares.ordinal))
}

// ---- The three buildings drawn here, in the capital's own vocabulary (each facing north in its frame, see Frame) ----

/** The blocks the three drawers share, by what each is for. */
private object ArchVocab {
    val STONE = B(M.STONE)
    val PLASTER = B(M.PLASTER)
    val WINDOW = B(M.WINDOW)
    val TABLE = B(M.PLANK_SLAB, top = true)

    /** A seat looking toward [looks], as the great buildings set their chairs. */
    fun chair(looks: Dir): B = B(M.PLANK_STAIRS, looks.opposite)
}

/**
 * A townhouse of seven by eight: a stone ground storey on a footing course, a storey of timber and plaster (or stone all the way, now
 * and then) with shuttered windows, a steep gable to the street and a chimney. Downstairs two beds at the back where whoever lives
 * here can reach them, the hearth, a bench and a table; upstairs a study with shelves and a chest, reached by a ladder.
 */
private class TownhouseDrawer(private val f: Frame, private val r: Random) {
    private val STONE = ArchVocab.STONE
    private val PLASTER = ArchVocab.PLASTER
    private val WINDOW = ArchVocab.WINDOW
    private val TABLE = ArchVocab.TABLE

    fun draw() {
        val w = f.w
        val d = f.d
        val story = Buildings.STORY
        val top = 2 * story - 1
        val stone = r.nextInt(4) == 0
        val palette = r.nextInt(3)
        val door = w / 2
        val bed1 = Buildings.BED_COLORS[r.nextInt(Buildings.BED_COLORS.size)]
        val bed2 = Buildings.BED_COLORS[r.nextInt(Buildings.BED_COLORS.size)]
        val colors = Dye.entries[r.nextInt(16)]

        // Clear the inside, then the floors
        f.fill(1, 0, 1, w - 2, top - 1, d - 2, B.AIR)
        f.fill(1, -1, 1, w - 2, -1, d - 2, B(M.PLANKS, v = 1))
        f.fill(1, story - 1, 1, w - 2, story - 1, d - 2, B(M.PLANKS))
        f.fill(1, top, 1, w - 2, top, d - 2, B(M.PLANKS))

        // The ground storey in stone on a footing course
        for (u in 0 until w) for (v in 0 until d) {
            if (u != 0 && u != w - 1 && v != 0 && v != d - 1) continue
            f.set(u, 0, v, B(M.FOUNDATION))
            for (y in 1 until story - 1) f.set(u, y, v, STONE)
        }
        // Timber and plaster above, or stone with beams at each floor
        for (u in 0 until w) for (v in 0 until d) {
            val onFront = v == 0 || v == d - 1
            val onSide = u == 0 || u == w - 1
            if (!onFront && !onSide) continue
            val corner = onFront && onSide
            val along = if (onFront) u else v
            val length = if (onFront) w else d
            val post = corner || (length >= 7 && length % 2 == 1 && along == length / 2)
            for (y in story - 1..top) {
                val beam = (y + 1) % story == 0
                f.set(u, y, v, when {
                    corner -> B(M.TIMBER)
                    beam -> B(M.TIMBER, axis = if (onFront) Axis.X else Axis.Z)
                    stone -> STONE
                    post -> B(M.TIMBER)
                    else -> PLASTER
                })
            }
        }

        // The door under a lintel, windows below and shuttered windows above, a torch and the household's banner by the door
        f.door(door, 0, 0)
        f.set(door, 2, 0, B(M.WALL_TRIM))
        for (u in listOf(1, w - 2)) f.set(u, 1, 0, WINDOW)
        for (v in listOf(2, d - 3)) {
            f.set(0, 1, v, WINDOW)
            f.set(w - 1, 1, v, WINDOW)
        }
        f.set(w / 2, 1, d - 1, WINDOW)
        val y1 = story
        for (seg in listOf(1..door - 1, door + 1..w - 2)) {
            for (u in seg) for (h in 0..1) f.set(u, y1 + h, 0, WINDOW)
            for (h in 0..1) {
                f.set(seg.first - 1, y1 + h, -1, B(M.SHUTTER, Dir.N, open = true))
                f.set(seg.last + 1, y1 + h, -1, B(M.SHUTTER, Dir.N, open = true))
            }
        }
        for (v in listOf(2, d - 3)) for (h in 0..1) {
            f.set(0, y1 + h, v, WINDOW)
            f.set(w - 1, y1 + h, v, WINDOW)
        }
        for (h in 0..1) f.set(w / 2, y1 + h, d - 1, WINDOW)
        f.set(door + 1, 2, -1, B(M.TORCH, Dir.N))
        f.set(door - 1, 2, -1, B(M.BANNER, Dir.N, color = colors))

        Buildings.roof(f, w, d, 0, top, palette, true, if (stone) STONE else PLASTER)

        // The hearth and its chimney up past the ridge, the ladder in the far corner
        f.set(1, 0, d - 2, B(M.FURNACE, Dir.E))
        for (y in 1..top + 3) f.set(1, y, d - 2, STONE)
        f.set(1, top + 4, d - 2, B(M.CAMPFIRE))
        for (y in 0..story) f.set(w - 2, y, d - 2, B(M.LADDER, Dir.N))

        // Downstairs: two beds at the back with a barrel and a candle between them, a bench and a chest by the door, a table
        f.bed(2, 0, d - 3, Dir.S, bed1)
        f.bed(w - 3, 0, d - 3, Dir.S, bed2)
        f.set(door, 0, d - 2, B(M.BARREL, Dir.N))
        f.set(door, 1, d - 2, B(M.CANDLE))
        f.set(1, 0, 1, B(M.CRAFTING_TABLE))
        f.chest(w - 2, 0, 1, Dir.W, Loot.HOUSE)
        f.set(w - 2, 0, 3, TABLE)
        f.set(w - 2, 0, 4, ArchVocab.chair(Dir.N))
        f.set(door, story - 2, 3, B(M.LANTERN, top = true))

        // Upstairs: shelves, a chest, a rug and a lamp
        f.set(1, y1, 1, B(M.BOOKSHELF))
        f.set(1, y1, 2, B(M.BOOKSHELF))
        f.chest(w - 2, y1, 1, Dir.W, Loot.HOUSE)
        f.set(door, y1, 3, B(M.CARPET, color = colors))
        f.set(door, top - 1, 3, B(M.LANTERN, top = true))

        f.resident(Folk.CITIZEN, door, 0, 2, work = f.at(1, 0, 1))
        if (r.nextBoolean()) f.resident(Folk.CHILD, door, 0, 4)
    }
}

/**
 * A covered market stall of five by five on a paved pitch: four posts under a striped awning that reaches out over the buyers, a
 * counter across the front with the trade's tools in the middle and its wares either side, a chest and stacked barrels behind,
 * and two lanterns hung from the awning. The stall-keeper stands behind the counter.
 */
private class StallDrawer(private val f: Frame, private val r: Random) {
    fun draw() {
        val w = f.w
        val d = f.d
        val stripe = STRIPES[r.nextInt(STRIPES.size)]
        val trade = TRADES[r.nextInt(TRADES.size)]
        val left = GOODS[r.nextInt(GOODS.size)]
        val right = GOODS[r.nextInt(GOODS.size)]

        f.fill(0, -1, 0, w - 1, -1, d - 1, B(M.PAVE_PLAZA, v = 1))
        f.fill(0, 0, 0, w - 1, 2, d - 1, B.AIR)
        for (u in listOf(0, w - 1)) for (v in listOf(0, d - 1)) for (y in 0..2) f.set(u, y, v, B(M.FENCE))
        for (u in 1..w - 2) f.set(u, 0, 1, if (u == w / 2) B(trade, Dir.N) else ArchVocab.TABLE)
        f.wares(1, 1, 1, left, Dir.N)
        f.wares(w - 2, 1, 1, right, Dir.N)
        f.chest(1, 0, d - 2, Dir.N, Loot.MARKET)
        for (y in 0..1) f.set(w - 2, y, d - 2, B(M.BARREL, Dir.N))
        for (u in 0 until w) for (v in -1 until d) f.set(u, 3, v, B(M.WOOL, color = if (u % 2 == 0) stripe else Dye.WHITE))
        for (u in listOf(1, w - 2)) f.set(u, 2, 2, B(M.LANTERN, top = true))
        f.resident(Folk.MERCHANT, w / 2, 0, 2, facing = Dir.N)
    }

    companion object {
        val STRIPES = listOf(Dye.RED, Dye.BLUE, Dye.GREEN, Dye.YELLOW, Dye.ORANGE, Dye.PURPLE, Dye.CYAN, Dye.LIME)
        val TRADES = listOf(M.SMOKER, M.LOOM, M.FLETCHING_TABLE, M.CARTOGRAPHY_TABLE, M.COMPOSTER, M.STONECUTTER)
        val GOODS = listOf(Wares.GRAIN, Wares.ROOTS, Wares.APPLES, Wares.FISH, Wares.BREAD, Wares.WOOL, Wares.CHANDLERY)
    }
}

/**
 * A watchtower of seven by seven: stone walls on a footing course with trim at the floors, arrow slits, two floors and a fighting
 * deck behind merlons with a lantern on each corner and the town's banner in the middle. The guard sleeps on the ground floor
 * beside the chest and barrel; the armoury is above; a ladder runs up the back wall to the deck.
 */
private class WatchtowerDrawer(private val f: Frame, private val r: Random) {
    fun draw() {
        val w = f.w
        val d = f.d
        val mid = 5
        val deck = 10
        val door = w / 2
        val banner = BANNERS[r.nextInt(BANNERS.size)]

        f.fill(1, 0, 1, w - 2, deck - 1, d - 2, B.AIR)
        f.fill(1, -1, 1, w - 2, -1, d - 2, B(M.PLANKS, v = 1))
        for (u in 0 until w) for (v in 0 until d) {
            if (u != 0 && u != w - 1 && v != 0 && v != d - 1) continue
            val corner = (u == 0 || u == w - 1) && (v == 0 || v == d - 1)
            for (y in 0..deck) {
                f.set(u, y, v, when {
                    y == 0 -> B(M.FOUNDATION)
                    y == mid || y == deck || corner -> B(M.WALL_TRIM)
                    else -> B(M.WALL)
                })
            }
            f.set(u, deck + 1, v, if (corner || (u + v) % 2 == 0) B(M.WALL) else B(M.WALL_SLAB))
            if (corner) f.set(u, deck + 2, v, B(M.LANTERN))
        }
        f.fill(1, mid, 1, w - 2, mid, d - 2, B(M.PLANKS))
        f.fill(1, deck, 1, w - 2, deck, d - 2, B(M.PLANKS, v = 1))

        // The door under a lintel with torches either side and the banner over it; slits on every side
        f.door(door, 0, 0)
        f.set(door, 2, 0, B(M.WALL_TRIM))
        f.set(door, 3, -1, B(M.BANNER, Dir.N, color = banner))
        for (u in listOf(door - 1, door + 1)) f.set(u, 2, -1, B(M.TORCH, Dir.N))
        for (y in listOf(2, 7, 8)) {
            f.set(0, y, d / 2, B(M.BARS))
            f.set(w - 1, y, d / 2, B(M.BARS))
            f.set(w / 2, y, d - 1, B(M.BARS))
        }
        for (y in listOf(7, 8)) f.set(w / 2, y, 0, B(M.BARS))
        for (y in 0..deck) f.set(w - 2, y, d - 2, B(M.LADDER, Dir.N))

        // The guard's room, the armoury above, the banner on the deck
        f.bed(1, 0, d - 3, Dir.S, Dye.RED)
        f.chest(1, 0, 1, Dir.E, Loot.BARRACKS)
        f.set(w - 2, 0, 1, B(M.BARREL, Dir.S))
        f.set(door, mid - 1, d / 2, B(M.LANTERN, top = true))
        f.set(1, mid + 1, 1, B(M.FLETCHING_TABLE))
        f.set(w - 2, mid + 1, 1, B(M.TARGET))
        f.set(1, mid + 1, d - 2, B(M.GRINDSTONE, Dir.E))
        f.set(door, deck - 1, d / 2, B(M.LANTERN, top = true))
        f.set(door, deck + 1, d / 2, B(M.BANNER, color = banner))

        f.resident(Folk.GUARD, door, 0, 1, facing = Dir.N)
    }

    companion object {
        val BANNERS = listOf(Dye.RED, Dye.BLUE, Dye.GREEN, Dye.YELLOW, Dye.WHITE, Dye.BLACK)
    }
}
