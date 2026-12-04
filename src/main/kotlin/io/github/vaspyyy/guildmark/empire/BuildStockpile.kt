package io.github.vaspyyy.guildmark.empire

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.tags.ItemTags
import net.minecraft.world.Container
import net.minecraft.world.Containers
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseTorchBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.level.block.FlowerPotBlock
import net.minecraft.world.level.block.LanternBlock
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import java.util.Random
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The real Survival materials a commission is built of, in abstract units. Any natural variant counts ([unitsOf]): every wood's logs,
 * planks, slabs and stairs; cobble, stone, bricks and every common stone of the overworld; iron and copper ingots, iron bars and
 * Tempered Steel; torches, lanterns, candles, glass and glowstone dust; wool, carpets, hay, wheat and string. [FREE] is what a
 * builder never charges for (air, earth, plants, trivial props). Enchanted, renamed and damageable items and food other than raw
 * wheat are never taken, so a relic or a tool can sit in a Supply Barrel safely.
 */
enum class MaterialKind(val id: String, val paid: Boolean = true) {
    TIMBER("timber"),
    STONE("stone"),
    IRON("iron"),
    LIGHT("light"),
    CLOTH("cloth"),
    FREE("free", false);

    val label: Component get() = Component.translatable("empire.guildmark.mat.$id")

    /** What a player may bring for it: "Logs (4 each), planks, wooden slabs or stairs". */
    val hint: Component get() = Component.translatable("empire.guildmark.mat.$id.hint")

    companion object {
        /** The kinds that are paid for, in the order bills and ledgers list them. */
        val PAID: List<MaterialKind> = listOf(TIMBER, STONE, IRON, LIGHT, CLOTH)

        fun byId(id: String): MaterialKind? = entries.firstOrNull { it.id == id }

        /** The overworld's common stones, one unit each (stone bricks and terracotta of every kind count by their tags). */
        private val STONES: Set<Item> by lazy {
            setOf(
                Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.STONE, Items.STONE_BRICKS, Items.DEEPSLATE_BRICKS, Items.DEEPSLATE_TILES,
                Items.BRICKS, Items.SANDSTONE, Items.ANDESITE, Items.DIORITE, Items.GRANITE, Items.TUFF, Items.CALCITE, Items.BLACKSTONE,
                Items.MOSSY_COBBLESTONE, Items.SMOOTH_STONE, Items.POLISHED_ANDESITE, Items.POLISHED_DIORITE, Items.POLISHED_GRANITE,
                Items.POLISHED_DEEPSLATE, Items.POLISHED_TUFF, Items.TUFF_BRICKS, Items.CUT_SANDSTONE, Items.SMOOTH_SANDSTONE,
                Items.RED_SANDSTONE, Items.CUT_RED_SANDSTONE, Items.MUD_BRICKS, Items.PACKED_MUD, Items.POLISHED_BLACKSTONE_BRICKS,
            )
        }

        /** Light and glazing: a lantern is worth two torches. */
        private val LIGHTS: Map<Item, Int> by lazy {
            mapOf(
                Items.TORCH to 1, Items.LANTERN to 2, Items.SOUL_LANTERN to 2, Items.CANDLE to 1, Items.GLASS to 1,
                Items.GLASS_PANE to 1, Items.GLOWSTONE_DUST to 1,
            )
        }

        /**
         * What [stack] counts as, and how many units each of its items is worth, or null if builders won't take it (never a
         * relic, a renamed or enchanted item, a tool, weapon or armour piece, nor food other than raw wheat; sticks are left for
         * torches and iron nuggets for the smith).
         */
        fun unitsOf(stack: ItemStack): Pair<MaterialKind, Int>? {
            if (stack.isEmpty || stack.isEnchanted || stack.isDamageableItem) return null
            if (stack.has(DataComponents.CUSTOM_NAME) || stack.has(DataComponents.FOOD)) return null
            return when {
                stack.`is`(ItemTags.LOGS) -> TIMBER to 4
                stack.`is`(ItemTags.PLANKS) || stack.`is`(ItemTags.WOODEN_SLABS) || stack.`is`(ItemTags.WOODEN_STAIRS) -> TIMBER to 1
                stack.item in STONES || stack.`is`(ItemTags.STONE_BRICKS) || stack.`is`(ItemTags.TERRACOTTA) -> STONE to 1
                stack.`is`(IndustryRegistry.TEMPERED_STEEL.get()) -> IRON to 2
                stack.`is`(Items.IRON_INGOT) || stack.`is`(Items.COPPER_INGOT) || stack.`is`(Items.IRON_BARS) -> IRON to 1
                LIGHTS.containsKey(stack.item) -> LIGHT to (LIGHTS[stack.item] ?: 1)
                stack.`is`(ItemTags.CANDLES) -> LIGHT to 1
                stack.`is`(ItemTags.WOOL) || stack.`is`(Items.HAY_BLOCK) -> CLOTH to 2
                stack.`is`(ItemTags.WOOL_CARPETS) || stack.`is`(Items.WHEAT) || stack.`is`(Items.STRING) -> CLOTH to 1
                else -> null
            }
        }

        /** Iron in a building: bars and chains, anvils, cauldrons, the blast furnace and smithing table, bells, a gold altar. */
        private val IRONS: Set<Block> by lazy {
            setOf(
                Blocks.IRON_BARS, Blocks.IRON_CHAIN, Blocks.BLAST_FURNACE, Blocks.SMITHING_TABLE, Blocks.BELL, Blocks.HOPPER,
                Blocks.IRON_DOOR, Blocks.IRON_TRAPDOOR, Blocks.GOLD_BLOCK, Blocks.BREWING_STAND,
            )
        }

        /** Glass and glowing blocks count as light, as the bill has it. */
        private val GLASSES: Set<Block> by lazy {
            HashSet<Block>().apply {
                add(Blocks.GLASS)
                add(Blocks.GLASS_PANE)
                add(Blocks.GLOWSTONE)
                add(Blocks.SEA_LANTERN)
                addAll(Blocks.STAINED_GLASS_PANE.asList())
                addAll(Blocks.STAINED_GLASS.asList())
            }
        }

        /** What a placed block draws from the site's materials (a builder's step costs its kind; [FREE] costs nothing). */
        fun of(state: BlockState): MaterialKind {
            val block = state.block
            if (state.isAir || block is LiquidBlock) return FREE
            return when {
                state.`is`(BlockTags.LEAVES) || state.`is`(BlockTags.FLOWERS) || state.`is`(BlockTags.DIRT) || state.`is`(BlockTags.SAND) ||
                    state.`is`(BlockTags.CROPS) || state.`is`(BlockTags.REPLACEABLE) || state.`is`(BlockTags.SAPLINGS) || block is FlowerPotBlock ||
                    block === Blocks.FARMLAND || block === Blocks.GRAVEL || block === Blocks.DIRT_PATH -> FREE
                state.`is`(BlockTags.CANDLES) || block is LanternBlock || block is BaseTorchBlock || block is CampfireBlock || block in GLASSES -> LIGHT
                state.`is`(BlockTags.WOOL) || state.`is`(BlockTags.WOOL_CARPETS) || state.`is`(BlockTags.BEDS) || state.`is`(BlockTags.BANNERS) ||
                    block === Blocks.HAY_BLOCK -> CLOTH
                block in IRONS || state.`is`(BlockTags.ANVIL) || state.`is`(BlockTags.CAULDRONS) -> IRON
                state.`is`(BlockTags.LOGS) || state.`is`(BlockTags.PLANKS) || state.`is`(BlockTags.WOODEN_SLABS) || state.`is`(BlockTags.WOODEN_STAIRS) ||
                    state.`is`(BlockTags.WOODEN_FENCES) || state.`is`(BlockTags.FENCE_GATES) || state.`is`(BlockTags.WOODEN_DOORS) ||
                    state.`is`(BlockTags.WOODEN_TRAPDOORS) || state.`is`(BlockTags.MINEABLE_WITH_AXE) -> TIMBER
                state.`is`(BlockTags.MINEABLE_WITH_PICKAXE) -> STONE
                else -> FREE
            }
        }
    }
}

/**
 * What one construction site has been brought and still needs: kept apart from `BuildSite` (in [BuildStockpilesData]) so the city's
 * own record stays inside its field budget. [delivered] and [required] are in [MaterialKind.PAID] order. [pausedMissing] is the id of
 * the [MaterialKind] the builders are waiting for ("" while they work). [freeCreative] sites need nothing.
 */
class SiteLedger(
    val cityId: Int,
    val siteId: Int,
    val templateId: String,
    val origin: BlockPos,
    val facing: Direction,
    var barrelPos: BlockPos,
    val stakePositions: MutableList<BlockPos>,
    val delivered: IntArray,
    val required: IntArray,
    var freeCreative: Boolean = false,
    var pausedMissing: String = "",
    var lastHintTick: Long = 0L,
) {
    val key: Long get() = keyOf(cityId, siteId)
    val template: ArchTemplate? get() = ArchTemplate.byId(templateId)

    fun delivered(kind: MaterialKind): Int = if (kind.paid) delivered[kind.ordinal] else 0
    fun required(kind: MaterialKind): Int = if (kind.paid) required[kind.ordinal] else 0

    /** Units of [kind] still to be brought. */
    fun need(kind: MaterialKind): Int = if (!kind.paid || freeCreative) 0 else (required[kind.ordinal] - delivered[kind.ordinal]).coerceAtLeast(0)

    /** Everything has been brought (or nothing was ever needed). */
    val complete: Boolean get() = freeCreative || MaterialKind.PAID.all { need(it) == 0 }

    /** The material the builders are waiting for, if any. */
    val waitingFor: MaterialKind? get() = MaterialKind.byId(pausedMissing)

    /** Where builders must never lay a block: the Supply Barrel and the stakes with their torch caps. */
    val keepOut: List<BlockPos> get() = listOf(barrelPos) + stakePositions + stakePositions.map { it.above() }

    companion object {
        fun keyOf(cityId: Int, siteId: Int): Long = (cityId.toLong() shl 32) or (siteId.toLong() and 0xFFFFFFFFL)

        private class Place(val origin: BlockPos, val facing: Int, val barrel: BlockPos, val stakes: List<BlockPos>)

        private val PLACE_CODEC: Codec<Place> = RecordCodecBuilder.create { i ->
            i.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(Place::origin),
                Codec.INT.optionalFieldOf("facing", Direction.SOUTH.get2DDataValue()).forGetter(Place::facing),
                BlockPos.CODEC.fieldOf("barrel").forGetter(Place::barrel),
                BlockPos.CODEC.listOf().optionalFieldOf("stakes", listOf()).forGetter(Place::stakes),
            ).apply(i, ::Place)
        }

        /** Five non-negative units, written as a plain list. */
        private val UNITS: Codec<IntArray> = Codec.INT.listOf().xmap(
            { list: List<Int> -> IntArray(MaterialKind.PAID.size) { list.getOrElse(it) { 0 }.coerceAtLeast(0) } },
            { units: IntArray -> units.toList() },
        )

        val CODEC: Codec<SiteLedger> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("city").forGetter(SiteLedger::cityId),
                Codec.INT.fieldOf("site").forGetter(SiteLedger::siteId),
                Codec.STRING.optionalFieldOf("template", "cottage").forGetter(SiteLedger::templateId),
                PLACE_CODEC.fieldOf("place").forGetter { Place(it.origin, it.facing.get2DDataValue(), it.barrelPos, it.stakePositions.toList()) },
                UNITS.keptField("delivered") { IntArray(MaterialKind.PAID.size) }.forGetter { it.delivered },
                UNITS.keptField("required") { IntArray(MaterialKind.PAID.size) }.forGetter { it.required },
                Codec.BOOL.optionalFieldOf("free_creative", false).forGetter(SiteLedger::freeCreative),
                Codec.STRING.optionalFieldOf("paused_missing", "").forGetter(SiteLedger::pausedMissing),
                Codec.LONG.optionalFieldOf("last_hint_tick", 0L).forGetter(SiteLedger::lastHintTick),
            ).apply(i) { city, site, template, place, delivered, required, free, paused, hint ->
                SiteLedger(
                    city, site, template, place.origin, Direction.from2DDataValue(place.facing), place.barrel,
                    ArrayList(place.stakes), delivered, required, free, paused, hint,
                )
            }
        }
    }
}

/** Every construction site's [SiteLedger], saved with the overworld as "build_stockpiles". */
class BuildStockpilesData(val ledgers: MutableMap<Long, SiteLedger> = LinkedHashMap()) : SavedData() {
    fun get(cityId: Int, siteId: Int): SiteLedger? = ledgers[SiteLedger.keyOf(cityId, siteId)]

    fun put(ledger: SiteLedger) {
        ledgers[ledger.key] = ledger
        setDirty()
    }

    fun remove(key: Long): SiteLedger? = ledgers.remove(key)?.also { setDirty() }

    fun forCity(cityId: Int): List<SiteLedger> = ledgers.values.filter { it.cityId == cityId }

    fun atBarrel(pos: BlockPos): SiteLedger? = ledgers.values.firstOrNull { it.barrelPos == pos }

    fun changed() = setDirty()

    companion object {
        const val SCHEMA_VERSION = 1

        private val CODEC: Codec<BuildStockpilesData> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.optionalFieldOf("schema_version", SCHEMA_VERSION).forGetter { SCHEMA_VERSION },
                keptList(SiteLedger.CODEC).keptField("ledgers") { listOf() }.forGetter { it.ledgers.values.toList() },
            ).apply(i) { _, list ->
                val map = LinkedHashMap<Long, SiteLedger>()
                for (l in list) map[l.key] = l
                BuildStockpilesData(map)
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "build_stockpiles"),
            Supplier { BuildStockpilesData() },
            CODEC,
        )

        fun get(level: ServerLevel): BuildStockpilesData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)

        /** The store if it exists, without making one (read-only lookups). */
        fun peek(level: ServerLevel): BuildStockpilesData? = level.server.overworld().dataStorage.get(TYPE)
    }
}

/**
 * The Works Supply Barrel at every construction site and what goes through it. The founder (or a hopper, or anyone) drops real
 * building materials into the barrel; the builders draw them in as they need them ([absorbFromBarrel]), lay each kind in proportion
 * as it arrives ([consumeForStep]) and wait, with a clear word to the founder, when something runs short. Nothing a player owns is
 * ever deleted: what the builders don't need stays in the barrel, unused deliveries go back into it ([refundUnused]), and the barrel
 * stays standing after the work while it still holds anything ([cleanupWorksite]).
 */
object BuildStockpile {
    /** How often (ticks) the founder is reminded of what the builders wait for. */
    const val HINT_EVERY = 2400L

    /** How often (ticks) a site draws from its barrel: when short of something, and anyway. */
    private const val ABSORB_SHORT = 20L
    private const val ABSORB_ANYWAY = 200L

    /** How far (blocks, up or down) a barrel or a stake may stand from the site's standing height. */
    private const val SPOT_RISE = 3

    /** What unused deliveries go back as: the plainest item of each kind, so a refund is never worth more than what came in. */
    private val REFUND: Map<MaterialKind, Item> by lazy {
        mapOf(
            MaterialKind.TIMBER to Items.OAK_PLANKS, MaterialKind.STONE to Items.COBBLESTONE, MaterialKind.IRON to Items.IRON_BARS,
            MaterialKind.LIGHT to Items.TORCH, MaterialKind.CLOTH to Items.WHEAT,
        )
    }

    /** When each site last drew from its barrel (not saved: a restart only means one early draw). */
    private val lastAbsorb = HashMap<Long, Long>()

    fun ledger(level: ServerLevel, cityId: Int, siteId: Int): SiteLedger? = BuildStockpilesData.peek(level)?.get(cityId, siteId)

    /** The site whose Supply Barrel stands at [pos], if any (for a barrel's sneak-use and inspect hooks). */
    fun ledgerAtBarrel(level: ServerLevel, pos: BlockPos): SiteLedger? = BuildStockpilesData.peek(level)?.atBarrel(pos)

    /** [cityId]'s site nearest [from] (by its barrel, else its corner) that still wants materials, within [reach] blocks; null if none. */
    fun openNear(level: ServerLevel, cityId: Int, from: BlockPos, reach: Double = Double.MAX_VALUE): SiteLedger? {
        fun at(l: SiteLedger) = if (hasBarrel(level, l)) l.barrelPos else l.origin
        return BuildStockpilesData.peek(level)?.forCity(cityId)
            ?.filter { !it.complete && at(it).distSqr(from) <= reach * reach }
            ?.minByOrNull { at(it).distSqr(from) }
    }

    private fun touch(level: ServerLevel) = BuildStockpilesData.get(level).changed()

    // ---- Setting up and clearing away ----

    /**
     * Marks out [template]'s worksite for [city]'s site [siteId] on [origin] (the lot's north-west corner at standing height), its
     * front toward [facing]: the Works Supply Barrel at the lot's corner (`origin.offset(-1, 0, -1)`, or the nearest open ground
     * within two blocks of it, clear of the lot and of [avoid]), oak-fence stakes with torch caps two blocks out from each corner,
     * and the site's ledger. [width] and [depth] are the template's (across the front, front to back). A [creative] site needs no
     * materials. Calling it again for the same site replaces its ledger and keeps what was delivered.
     */
    fun setupWorksite(
        level: ServerLevel,
        city: CharterCity,
        siteId: Int,
        template: ArchTemplate,
        origin: BlockPos,
        facing: Direction,
        width: Int,
        depth: Int,
        creative: Boolean,
        avoid: Collection<BlockPos> = listOf(),
    ): SiteLedger {
        val data = BuildStockpilesData.get(level)
        val sx = if (facing.axis == Direction.Axis.X) depth else width
        val sz = if (facing.axis == Direction.Axis.X) width else depth
        val avoidSet = avoid as? Set<BlockPos> ?: avoid.toHashSet()
        fun inLot(x: Int, z: Int) = x in origin.x until origin.x + sx && z in origin.z until origin.z + sz

        // The barrel: the corner first, then the nearest open ground within two blocks (four, if two has none). It only ever goes on
        // open ground, so a chest or barrel already standing there is never taken for the site's own
        val corner = BlockPos(origin.x - 1, origin.y, origin.z - 1)
        fun nearestSpot(reach: Int): BlockPos? {
            var found: BlockPos? = null
            var best = Int.MAX_VALUE
            for (dx in -reach..reach) for (dz in -reach..reach) {
                val x = corner.x + dx
                val z = corner.z + dz
                if (inLot(x, z)) continue
                val spot = groundSpot(level, x, z, origin.y) ?: continue
                if (spot in avoidSet || spot.above() in avoidSet) continue
                val d = dx * dx + dz * dz
                if (d < best) {
                    best = d
                    found = spot
                }
            }
            return found
        }
        val existing = data.get(city.id, siteId)
        val reused = existing?.barrelPos?.takeIf { level.isLoaded(it) && level.getBlockState(it).`is`(Blocks.BARREL) }
        val spot = reused ?: nearestSpot(2) ?: nearestSpot(4)
        // No open ground at all: the site has no barrel (deliveries go by hand, depositFromPlayer), marked by a place under the world
        val barrelPos = spot ?: BlockPos(origin.x, level.minY - 16, origin.z)
        if (spot != null && reused == null) {
            level.setBlock(spot, Blocks.BARREL.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP), Block.UPDATE_ALL)
        }

        // The stakes, two out from each corner so the eaves never reach them
        val stakes = ArrayList<BlockPos>()
        for (x in listOf(origin.x - 2, origin.x + sx + 1)) for (z in listOf(origin.z - 2, origin.z + sz + 1)) {
            val post = groundSpot(level, x, z, origin.y) ?: continue
            if (post == barrelPos || post in avoidSet || post.above() in avoidSet) continue
            val above = level.getBlockState(post.above())
            if (!(above.isAir || above.canBeReplaced())) continue
            level.setBlock(post, Blocks.OAK_FENCE.defaultBlockState(), Block.UPDATE_ALL)
            level.setBlock(post.above(), Blocks.TORCH.defaultBlockState(), Block.UPDATE_ALL)
            stakes.add(post)
            level.sendParticles(ParticleTypes.CLOUD, post.x + 0.5, post.y + 1.0, post.z + 0.5, 4, 0.2, 0.4, 0.2, 0.01)
        }

        val required = if (creative) IntArray(MaterialKind.PAID.size) else template.materialBill.toArray()
        val delivered = existing?.delivered?.copyOf() ?: IntArray(MaterialKind.PAID.size)
        for (k in delivered.indices) delivered[k] = delivered[k].coerceIn(0, required[k])
        val ledger = SiteLedger(
            city.id, siteId, template.id, origin.immutable(), facing, barrelPos.immutable(), stakes, delivered, required, creative,
        )
        data.put(ledger)
        if (spot != null) {
            level.playSound(null, spot, SoundEvents.BARREL_CLOSE, SoundSource.BLOCKS, 0.9f, 0.9f)
            level.playSound(null, spot, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1.0f, 0.8f)
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, spot.x + 0.5, spot.y + 1.2, spot.z + 0.5, 10, 0.4, 0.3, 0.4, 0.0)
        }
        return ledger
    }

    /** Whether [ledger]'s Supply Barrel stands where it should (loaded, and still a barrel). */
    fun hasBarrel(level: ServerLevel, ledger: SiteLedger): Boolean {
        val pos = ledger.barrelPos
        return !level.isOutsideBuildHeight(pos) && level.isLoaded(pos) && level.getBlockState(pos).`is`(Blocks.BARREL)
    }

    /** The site's barrel as a container, only while it really is the site's barrel (a chest put there later is never drained). */
    private fun barrelOf(level: ServerLevel, ledger: SiteLedger): Container? =
        if (hasBarrel(level, ledger)) level.getBlockEntity(ledger.barrelPos) as? Container else null

    /** The first open block over the land in column [x], [z] if it stands on something solid within [SPOT_RISE] of [y]. */
    private fun groundSpot(level: ServerLevel, x: Int, z: Int, y: Int): BlockPos? {
        if (!level.isLoaded(BlockPos(x, y, z))) return null
        val h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
        if (abs(h - y) > SPOT_RISE) return null
        val spot = BlockPos(x, h, z)
        val here = level.getBlockState(spot)
        if (!(here.isAir || here.canBeReplaced()) || !here.fluidState.isEmpty) return null
        val below = spot.below()
        val ground = level.getBlockState(below)
        if (!ground.isFaceSturdy(level, below, Direction.UP) || !ground.fluidState.isEmpty || ground.hasBlockEntity()) return null
        return spot
    }

    /**
     * Takes the worksite down when the work is over (or called off): the stakes and their torches, the green bough if [toppingPos]
     * still carries one, and the Supply Barrel if it is empty. A barrel that still holds anything stays where it is, with a word
     * to the founder, so nothing is ever deleted. Unused deliveries are refunded into the barrel first when the work stopped at
     * [progress] short of the end. Returns whether the barrel was kept.
     */
    fun cleanupWorksite(level: ServerLevel, ledger: SiteLedger, progress: Double = 1.0, toppingPos: BlockPos? = null): Boolean {
        if (progress < 1.0) refundUnused(level, ledger, progress)
        for (stake in ledger.stakePositions) {
            if (!level.isLoaded(stake)) continue
            if (level.getBlockState(stake.above()).`is`(Blocks.TORCH)) level.setBlock(stake.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
            val post = level.getBlockState(stake)
            if (post.`is`(BlockTags.WOODEN_FENCES)) {
                level.levelEvent(2001, stake, Block.getId(post))
                level.setBlock(stake, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
            }
        }
        if (toppingPos != null && level.isLoaded(toppingPos)) {
            if (level.getBlockState(toppingPos.above()).`is`(BlockTags.BANNERS)) level.setBlock(toppingPos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
            if (level.getBlockState(toppingPos).`is`(BlockTags.LEAVES)) level.setBlock(toppingPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
        }
        var kept = false
        val pos = ledger.barrelPos
        if (hasBarrel(level, ledger)) {
            val box = barrelOf(level, ledger)
            if (box == null || box.isEmpty) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
            } else {
                kept = true
                founderOf(level, ledger)?.sendSystemMessage(
                    Component.translatable("message.guildmark.empire.stockpile.barrel_kept", pos.x, pos.y, pos.z).withStyle(ChatFormatting.GRAY),
                )
            }
        }
        lastAbsorb.remove(ledger.key)
        BuildStockpilesData.get(level).remove(ledger.key)
        return kept
    }

    /**
     * Puts what was delivered but not yet built in (by [progress], 0..1, of the work) back into the Supply Barrel, as the plainest
     * item of each kind (or drops it beside the barrel if there is no room). Returns the units refunded.
     */
    fun refundUnused(level: ServerLevel, ledger: SiteLedger, progress: Double): Int {
        if (ledger.freeCreative) return 0
        val p = progress.coerceIn(0.0, 1.0)
        var total = 0
        val box = barrelOf(level, ledger)
        // With no barrel, what comes back is set down at the lot's corner instead
        val drop = if (box != null) ledger.barrelPos else ledger.origin
        for (kind in MaterialKind.PAID) {
            val k = kind.ordinal
            val used = kotlin.math.ceil(ledger.required[k] * p).toInt()
            val spare = (ledger.delivered[k] - used).coerceAtLeast(0)
            if (spare <= 0) continue
            val item = REFUND[kind] ?: continue
            var left = spare
            while (left > 0) {
                val stack = ItemStack(item, min(left, ItemStack(item).maxStackSize.coerceAtLeast(1)))
                left -= stack.count
                val rest = if (box != null) insert(box, stack) else stack
                if (!rest.isEmpty) Containers.dropItemStack(level, drop.x + 0.5, drop.y + 1.0, drop.z + 0.5, rest)
            }
            ledger.delivered[k] -= spare
            total += spare
        }
        if (total > 0) {
            touch(level)
            founderOf(level, ledger)?.sendSystemMessage(Component.translatable("message.guildmark.empire.stockpile.refunded").withStyle(ChatFormatting.GRAY))
        }
        return total
    }

    /** Puts [stack] into [box], filling like stacks first; what doesn't fit comes back. */
    private fun insert(box: Container, stack: ItemStack): ItemStack {
        val left = stack.copy()
        for (i in 0 until box.containerSize) {
            if (left.isEmpty) break
            val here = box.getItem(i)
            if (here.isEmpty || !ItemStack.isSameItemSameComponents(here, left)) continue
            val n = min(left.count, here.maxStackSize - here.count)
            if (n <= 0) continue
            here.grow(n)
            left.shrink(n)
        }
        for (i in 0 until box.containerSize) {
            if (left.isEmpty) break
            if (!box.getItem(i).isEmpty) continue
            val n = min(left.count, left.maxStackSize)
            box.setItem(i, left.copyWithCount(n))
            left.shrink(n)
        }
        box.setChanged()
        return left
    }

    // ---- Deliveries ----

    /**
     * Draws the building materials the site still needs out of its Supply Barrel, whoever put them there (a player, a hopper),
     * up to what is required; everything else stays in the barrel. Returns the units taken.
     */
    fun absorbFromBarrel(level: ServerLevel, ledger: SiteLedger): Int {
        lastAbsorb[ledger.key] = level.gameTime
        if (ledger.freeCreative || ledger.complete) return 0
        val pos = ledger.barrelPos
        val box = barrelOf(level, ledger) ?: return 0
        var units = 0
        for (i in 0 until box.containerSize) {
            val stack = box.getItem(i)
            val (kind, each) = MaterialKind.unitsOf(stack) ?: continue
            val need = ledger.need(kind)
            if (need <= 0) continue
            val take = min(stack.count, (need + each - 1) / each)
            if (take <= 0) continue
            val taken = box.removeItem(i, take)
            val got = taken.count * each
            val k = kind.ordinal
            ledger.delivered[k] = min(ledger.required[k], ledger.delivered[k] + got)
            units += got
        }
        if (units > 0) {
            box.setChanged()
            touch(level)
            level.playSound(null, pos, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 0.7f, 0.9f + level.random.nextFloat() * 0.2f)
            level.playSound(null, pos, SoundEvents.BARREL_CLOSE, SoundSource.BLOCKS, 0.5f, 1.1f)
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.x + 0.5, pos.y + 1.1, pos.z + 0.5, 6, 0.35, 0.25, 0.35, 0.0)
        }
        return units
    }

    /**
     * Whether step [stepIndex] may go up: null if every kind has been delivered up to its share of the bill so far, each kind drawn
     * as the blueprint actually lays blocks of it ([MaterialCurve]); else the first kind that falls short, so the builder pauses with
     * an accurate reason. Draws from the barrel when short, keeps [SiteLedger.pausedMissing] and tells the founder (now and then)
     * what is wanted, and that the work goes on once it arrives.
     */
    fun consumeForStep(level: ServerLevel, ledger: SiteLedger, curve: MaterialCurve, stepIndex: Int): MaterialKind? =
        gate(level, ledger) { kind -> curve.need(kind, stepIndex, ledger.required(kind)) }

    private fun gate(level: ServerLevel, ledger: SiteLedger, share: (MaterialKind) -> Int): MaterialKind? {
        if (ledger.freeCreative) {
            setPaused(level, ledger, null, share)
            return null
        }
        fun firstShort(): MaterialKind? = MaterialKind.PAID.firstOrNull { ledger.delivered(it) < share(it) }
        var missing = firstShort()
        val since = level.gameTime - (lastAbsorb[ledger.key] ?: Long.MIN_VALUE / 2)
        if ((missing != null && since >= ABSORB_SHORT) || since >= ABSORB_ANYWAY) {
            absorbFromBarrel(level, ledger)
            missing = firstShort()
        }
        setPaused(level, ledger, missing, share)
        return missing
    }

    private fun setPaused(level: ServerLevel, ledger: SiteLedger, missing: MaterialKind?, share: (MaterialKind) -> Int) {
        val now = missing?.id ?: ""
        val was = ledger.pausedMissing
        val label = ledger.template?.label ?: Component.literal(ledger.templateId)
        if (now != was) {
            ledger.pausedMissing = now
            touch(level)
            if (now.isEmpty() && was.isNotEmpty()) {
                val kind = MaterialKind.byId(was)
                founderOf(level, ledger)?.sendSystemMessage(
                    Component.translatable("message.guildmark.empire.stockpile.resumed", kind?.label ?: Component.literal(was), label)
                        .withStyle(ChatFormatting.DARK_GREEN),
                )
            }
        }
        if (missing != null && level.gameTime - ledger.lastHintTick >= HINT_EVERY) {
            ledger.lastHintTick = level.gameTime
            touch(level)
            val short = (share(missing) - ledger.delivered(missing)).coerceAtLeast(1)
            val p = ledger.barrelPos
            founderOf(level, ledger)?.sendSystemMessage(
                Component.translatable(
                    "message.guildmark.empire.stockpile.waiting", label, missing.label, short, ledger.need(missing), p.x, p.y, p.z,
                ).withStyle(ChatFormatting.GOLD),
            )
        }
    }

    /**
     * Hands over what [player] carries that the site still needs, straight from their inventory (a sneak-use on the Supply Barrel,
     * or the Charter Desk's "Deliver Supplies" button), and says what was taken and what is still wanted.
     */
    fun depositFromPlayer(level: ServerLevel, player: ServerPlayer, ledger: SiteLedger): Component {
        if (ledger.freeCreative) return Component.translatable("message.guildmark.empire.stockpile.free_creative").withStyle(ChatFormatting.AQUA)
        val gave = IntArray(MaterialKind.PAID.size)
        for (stack in player.inventory.nonEquipmentItems) {
            val (kind, each) = MaterialKind.unitsOf(stack) ?: continue
            val need = ledger.need(kind)
            if (need <= 0) continue
            val take = min(stack.count, (need + each - 1) / each)
            if (take <= 0) continue
            stack.shrink(take)
            val k = kind.ordinal
            val got = take * each
            ledger.delivered[k] = min(ledger.required[k], ledger.delivered[k] + got)
            gave[k] += got
        }
        if (gave.sum() == 0) {
            return Component.translatable("message.guildmark.empire.stockpile.deposit_nothing", describeNeeds(ledger)).withStyle(ChatFormatting.GRAY)
        }
        player.inventory.setChanged()
        lastAbsorb[ledger.key] = level.gameTime
        touch(level)
        val at = if (hasBarrel(level, ledger)) ledger.barrelPos else player.blockPosition()
        level.playSound(null, at, SoundEvents.BARREL_CLOSE, SoundSource.BLOCKS, 0.8f, 1.0f)
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, at.x + 0.5, at.y + 1.1, at.z + 0.5, 8, 0.4, 0.3, 0.4, 0.0)
        return Component.translatable("message.guildmark.empire.stockpile.deposited", unitsLine(gave), describeNeeds(ledger))
            .withStyle(ChatFormatting.DARK_GREEN)
    }

    /**
     * Someone uses a Works Supply Barrel. Sneaking, they hand over what they carry that the site still needs ([depositFromPlayer]),
     * and the barrel stays shut (nor is a block they hold set down beside it). Plainly, they are told what the site still wants and
     * the barrel opens as any barrel does: to fill by hand, look in, or set a hopper's work going.
     */
    fun onUseBlock(event: PlayerInteractEvent.RightClickBlock) {
        val player = event.entity as? ServerPlayer ?: return
        if (player.isSpectator || !Empire.enabled()) return
        val level = player.level()
        if (level.dimension() != Level.OVERWORLD) return
        val ledger = ledgerAtBarrel(level, event.pos) ?: return
        if (!hasBarrel(level, ledger)) return
        if (player.isShiftKeyDown) {
            event.isCanceled = true
            event.cancellationResult = InteractionResult.SUCCESS
            if (event.hand == InteractionHand.MAIN_HAND) player.sendSystemMessage(depositFromPlayer(level, player, ledger))
        } else if (event.hand == InteractionHand.MAIN_HAND) {
            player.sendOverlayMessage(describeNeeds(ledger))
        }
    }

    // ---- Telling people ----

    /** "Cottage needs: Timber 12/36, Stone 24/24, Light 0/4, Cloth 2/2", each kind green once it is all in. */
    fun describeNeeds(ledger: SiteLedger): Component {
        val label = ledger.template?.label ?: Component.literal(ledger.templateId)
        if (ledger.freeCreative) return Component.translatable("message.guildmark.empire.stockpile.free_creative")
        if (ledger.complete) return Component.translatable("message.guildmark.empire.stockpile.needs_done", label)
        val parts: MutableComponent = Component.empty()
        var first = true
        for (kind in MaterialKind.PAID) {
            val req = ledger.required(kind)
            if (req <= 0) continue
            if (!first) parts.append(", ")
            first = false
            val done = ledger.delivered(kind) >= req
            parts.append(
                Component.translatable("empire.guildmark.mat.entry", kind.label, ledger.delivered(kind), req)
                    .withStyle(if (done) ChatFormatting.GREEN else ChatFormatting.GOLD),
            )
        }
        return Component.translatable("message.guildmark.empire.stockpile.needs", label, parts)
    }

    /** "12 timber, 4 stone" for [units] in [MaterialKind.PAID] order. */
    fun unitsLine(units: IntArray): Component {
        val out: MutableComponent = Component.empty()
        var first = true
        for (kind in MaterialKind.PAID) {
            val n = units.getOrElse(kind.ordinal) { 0 }
            if (n <= 0) continue
            if (!first) out.append(", ")
            first = false
            out.append(Component.translatable("empire.guildmark.mat.amount", n, kind.label))
        }
        return out
    }

    /**
     * What [cityId]'s sites still wait for, as one plain line for the Charter Desk and the Morning Herald ("" when nothing is
     * wanted): "Cottage #4: 12 timber, 4 light; Smithy #5: 6 iron".
     */
    fun missingSummary(level: ServerLevel, cityId: Int): String {
        val open = BuildStockpilesData.peek(level)?.forCity(cityId)?.filter { !it.complete } ?: return ""
        if (open.isEmpty()) return ""
        return open.sortedBy { it.siteId }.joinToString("; ") { l ->
            val name = l.template?.label?.string ?: l.templateId
            val wants = MaterialKind.PAID.filter { l.need(it) > 0 }.joinToString(", ") { "${l.need(it)} ${it.label.string.lowercase()}" }
            "$name #${l.siteId}: $wants"
        }
    }

    private fun founderOf(level: ServerLevel, ledger: SiteLedger): ServerPlayer? {
        val city = Empires.peek(level)?.byId(ledger.cityId) ?: return null
        return level.server.playerList.getPlayer(city.founder)
    }
}

/** What a thriving city's housing calls for ([OrganicGrowth.checkOrganicDemand]). */
enum class GrowthAction {
    /** Nothing: there are homes enough, or the town is too hungry to grow. */
    NONE,
    /** Families want homes: tell the founder at dawn. */
    NOTIFY_FOUNDER,
    /** The town stakes a community cottage itself (Free Charters, money in the treasury, food to spare). */
    AUTO_STAKE,
}

data class GrowthVerdict(val action: GrowthAction, val message: Component)

/**
 * A thriving city grows on its own: when every bed is taken and there is food to spare, families want more homes. Under the Free
 * Charters law, with Marks in the treasury, the townsfolk stake out a community Cottage themselves on flat open ground near the
 * town's other buildings (its Supply Barrel waiting for the founder's or anyone's timber and stone); otherwise the founder hears at
 * dawn that families are waiting.
 */
object OrganicGrowth {
    /** The nearest and the furthest (from the city's edge) a community cottage stands from the town's middle. */
    const val RING_INNER = 12
    const val RING_MARGIN = 12

    /** The treasury a town needs before it stakes a cottage itself (the labour fee comes out of it). */
    const val AUTO_TREASURY = 60

    /** The most a community cottage's lot may climb: it should sit on the land, not into it. */
    const val MAX_SLOPE = 2

    /** Building sites a city keeps at once. */
    const val MAX_SITES = 3

    private const val MAX_TRIES = 64

    /**
     * Flat, open, dry ground for a community Cottage in [city]: on the ring from [RING_INNER] blocks round its middle out to
     * [RING_MARGIN] short of its edge, near its existing plots so the town clusters as a village does, the lot no steeper than
     * [MAX_SLOPE], not in water or lava, and clear of every plot, site, container and plinth ([CivicArchitecture.checkSiteFootprint]).
     * The cottage faces the town's middle. Only loaded ground is considered.
     */
    fun findAutoCottageSpot(level: ServerLevel, city: CharterCity): Pair<BlockPos, Direction>? {
        val template = ArchTemplate.COTTAGE
        val inner = RING_INNER
        val outer = city.radius - RING_MARGIN
        if (outer < inner) return null
        val c = city.center
        val rnd = Random(city.id * 9_973L + VillageBoards.day(level))
        val anchors = city.plots.map { it.anchor }.ifEmpty { listOf(c) }

        val spots = ArrayList<Pair<Int, Int>>()
        for (a in anchors) for (k in 0 until 8) {
            val angle = k * PI / 4 + rnd.nextDouble() * 0.5
            val dist = 10 + rnd.nextInt(7)
            spots.add((a.x + (cos(angle) * dist).roundToInt()) to (a.z + (sin(angle) * dist).roundToInt()))
        }
        var r = inner
        while (r <= outer) {
            val n = max(8, r / 3)
            for (k in 0 until n) {
                val angle = 2 * PI * k / n + rnd.nextDouble() * 0.3
                spots.add((c.x + (cos(angle) * r).roundToInt()) to (c.z + (sin(angle) * r).roundToInt()))
            }
            r += 8
        }
        // Nearest the town's buildings first, with a little chance in it (the keys are worked out once, so the sort is sound)
        val ranked = spots.distinct()
            .filter { (x, z) -> hypot((x - c.x).toDouble(), (z - c.z).toDouble()).let { it >= inner && it <= outer } }
            .map { (x, z) -> Triple(x, z, anchors.minOf { hypot((x - it.x).toDouble(), (z - it.z).toDouble()) } + rnd.nextDouble() * 3.0) }
            .sortedBy { it.third }

        for ((tried, spot) in ranked.withIndex()) {
            if (tried >= MAX_TRIES) break
            val (x, z) = spot
            val facing = toward(x, z, c)
            val sx = template.spanX(facing)
            val sz = template.spanZ(facing)
            val x0 = x - (sx - 1) / 2
            val z0 = z - (sz - 1) / 2
            val y = flatHeight(level, x0, z0, sx, sz, c.y) ?: continue
            val origin = BlockPos(x0, y, z0)
            if (!CivicArchitecture.checkSiteFootprint(level, city, origin, template, facing).ok) continue
            return origin to facing
        }
        return null
    }

    /** The standing height of a lot whose columns are all loaded, dry and within [MAX_SLOPE] of each other, else null. */
    private fun flatHeight(level: ServerLevel, x0: Int, z0: Int, sx: Int, sz: Int, y: Int): Int? {
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        for (x in x0 until x0 + sx) for (z in z0 until z0 + sz) {
            if (!level.isLoaded(BlockPos(x, y, z))) return null
            val h = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
            val ground = level.getBlockState(BlockPos(x, h - 1, z))
            if (!ground.fluidState.isEmpty || ground.`is`(BlockTags.LOGS)) return null
            lo = min(lo, h)
            hi = max(hi, h)
            if (hi - lo > MAX_SLOPE) return null
        }
        return if (hi == Int.MIN_VALUE) null else hi
    }

    /** The way a building at [x], [z] faces to look at [center]. */
    private fun toward(x: Int, z: Int, center: BlockPos): Direction {
        val dx = center.x - x
        val dz = center.z - z
        return if (abs(dx) >= abs(dz)) (if (dx >= 0) Direction.EAST else Direction.WEST) else (if (dz >= 0) Direction.SOUTH else Direction.NORTH)
    }

    /**
     * Whether families in [city] are waiting for homes: every one of its [realBeds] taken by its [livingResidents] and food to
     * spare ([foodAbundant]). Then, with the Free Charters law ([freeChartersActive], or the city's own laws), at least
     * [AUTO_TREASURY] Marks in the treasury and no cottage already going up, the town stakes one itself ([GrowthAction.AUTO_STAKE]:
     * find the spot with [findAutoCottageSpot] and commission it at the treasury's cost); otherwise the founder is told at dawn.
     */
    fun checkOrganicDemand(
        city: CharterCity,
        livingResidents: Int,
        realBeds: Int,
        foodAbundant: Boolean,
        freeChartersActive: Boolean,
    ): GrowthVerdict {
        val crowded = livingResidents > 0 && livingResidents >= realBeds
        if (!crowded) {
            return GrowthVerdict(GrowthAction.NONE, Component.translatable("message.guildmark.empire.stockpile.growth.housed", city.name))
        }
        val waiting = max(1, livingResidents - realBeds)
        if (!foodAbundant) {
            return GrowthVerdict(GrowthAction.NONE, Component.translatable("message.guildmark.empire.stockpile.growth.hungry", city.name))
        }
        val free = freeChartersActive || CivicLaw.FREE_CHARTERS in city.activeLaws
        val busy = city.buildSites.size >= MAX_SITES || city.buildSites.any { it.template.id == ArchTemplate.COTTAGE.id }
        val line = Component.translatable("message.guildmark.empire.stockpile.growth.families", city.name, waiting)
        return if (free && city.treasury >= AUTO_TREASURY && !busy) GrowthVerdict(GrowthAction.AUTO_STAKE, line)
        else GrowthVerdict(GrowthAction.NOTIFY_FOUNDER, line)
    }

    /** The dawn line once the town has staked a community cottage at [origin]. */
    fun stakedLine(city: CharterCity, origin: BlockPos): Component =
        Component.translatable("message.guildmark.empire.stockpile.growth.staked", city.name, origin.x, origin.z)

    /** The dawn line when families want homes but no flat ground could be found. */
    fun noSpotLine(city: CharterCity): Component = Component.translatable("message.guildmark.empire.stockpile.growth.no_spot", city.name)
}
