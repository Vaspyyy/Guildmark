package io.github.vaspyyy.guildmark.empire

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.townsfolk.Towns
import io.github.vaspyyy.guildmark.townsfolk.Townsfolk
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.block.state.properties.Half
import net.minecraft.world.level.levelgen.Heightmap

/**
 * Handcrafted, Guildmark-style civic building templates that a founder can commission from
 * the Charter Desk (or `/empire build <template>`). Buildings go up physically block-by-block
 * with hammer sounds, dust, and a builder foreman, and automatically register as protected
 * [RecognizedPlot]s staffed with living townsfolk upon completion.
 */
enum class CivicTemplate(
    val id: String,
    val role: PlotRole,
    val treasuryCost: Int,
    val width: Int,
    val depth: Int,
    val height: Int,
) {
    TOWNHOUSE("townhouse", PlotRole.HOME, 65, 7, 7, 6),
    MARKET_STALL("market_stall", PlotRole.MARKET_STALL, 55, 5, 5, 4),
    BAKERY("bakery", PlotRole.BAKERY, 95, 7, 7, 6),
    SMITHY("smithy", PlotRole.SMITHY, 110, 7, 7, 6),
    GRANARY("granary", PlotRole.GRANARY, 90, 7, 7, 6),
    WATCHTOWER("watchtower", PlotRole.KEEP, 140, 5, 5, 9);

    val label: Component get() = Component.translatable("empire.guildmark.template.$id")

    companion object {
        fun byId(id: String): CivicTemplate? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** A commissioned building currently under construction inside a [CharterCity]. */
data class BuildSite(
    val id: Int,
    val template: CivicTemplate,
    val origin: BlockPos,
    val facing: Direction,
    var stepIndex: Int = 0,
    val totalSteps: Int = 0,
    val startedDay: Long = 0L,
) {
    val progressPercent: Int get() = if (totalSteps <= 0) 100 else ((stepIndex * 100) / totalSteps).coerceIn(0, 100)

    companion object {
        val CODEC: Codec<BuildSite> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(BuildSite::id),
                Codec.STRING.optionalFieldOf("template", "townhouse").forGetter { it.template.id },
                BlockPos.CODEC.fieldOf("origin").forGetter(BuildSite::origin),
                Codec.INT.optionalFieldOf("facing", Direction.SOUTH.get2DDataValue()).forGetter { it.facing.get2DDataValue() },
                Codec.INT.optionalFieldOf("step", 0).forGetter(BuildSite::stepIndex),
                Codec.INT.optionalFieldOf("total", 0).forGetter(BuildSite::totalSteps),
                Codec.LONG.optionalFieldOf("started_day", 0L).forGetter(BuildSite::startedDay),
            ).apply(i) { id, tmpl, origin, facing, step, total, day ->
                BuildSite(
                    id, CivicTemplate.byId(tmpl) ?: CivicTemplate.TOWNHOUSE, origin,
                    Direction.from2DDataValue(facing), step.coerceAtLeast(0), total.coerceAtLeast(0), day,
                )
            }
        }
    }
}

/** Block-by-block civic construction engine for [CharterCity] commissions. */
object CivicBuilder {
    private const val TICK_EVERY = 5
    private const val BLOCKS_PER_PULSE = 2

    private data class Step(val dx: Int, val dy: Int, val dz: Int, val state: BlockState)

    private val cachedBlueprints = HashMap<CivicTemplate, List<Step>>()

    /** Commissions a [template] building in front of [player] inside their [CharterCity]. */
    fun commission(level: ServerLevel, player: ServerPlayer, template: CivicTemplate): CivicLegitimacy.Verdict {
        val pos = player.blockPosition()
        val store = Empires.peek(level)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        val city = store.at(pos)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        if (city.buildSites.size >= 3) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.build.queue_full"))
        }
        if (!player.isCreative && city.treasury < template.treasuryCost) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.empire.build.need_treasury", template.label, template.treasuryCost, city.treasury),
            )
        }

        val facing = player.direction
        val front = pos.relative(facing, 3)
        val groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, front.x, front.z)
        val origin = BlockPos(front.x - template.width / 2, groundY, front.z - template.depth / 2)
        if (!city.contains(origin)) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.build.outside_bounds", city.name))
        }

        val steps = blueprint(template)
        if (!player.isCreative) city.treasury -= template.treasuryCost
        val site = BuildSite(
            id = city.nextBuildId++,
            template = template,
            origin = origin,
            facing = facing,
            stepIndex = 0,
            totalSteps = steps.size,
            startedDay = VillageBoards.day(level),
        )
        city.buildSites.add(site)
        store.changed()

        // Summon a builder foreman at the worksite
        val town = Towns.at(level, city.center)
        Townsfolk.spawn(level, origin.offset(-1, 0, -1), TownRole.SMITH, work = origin, home = city.center, town = town)
        level.playSound(null, origin, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1.0f, 0.9f)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.empire.build.started", template.label, city.name, template.treasuryCost),
        )
    }

    /** Server tick: advances loaded construction sites block-by-block with sound & particles. */
    fun tick(server: MinecraftServer) {
        if (server.tickCount % TICK_EVERY != 2 || !Empire.enabled()) return
        val level = server.overworld()
        val store = Empires.peek(level) ?: return
        var dirty = false

        for (city in store.cities) {
            if (city.buildSites.isEmpty()) continue
            val finished = ArrayList<BuildSite>()
            for (site in city.buildSites) {
                if (!level.isLoaded(site.origin)) continue
                val steps = blueprint(site.template)
                repeat(BLOCKS_PER_PULSE) {
                    if (site.stepIndex < steps.size) {
                        val step = steps[site.stepIndex++]
                        val at = site.origin.offset(step.dx, step.dy, step.dz)
                        if (level.isLoaded(at)) {
                            placeStep(level, at, step.state)
                        }
                        dirty = true
                    }
                }
                if (site.stepIndex >= steps.size) {
                    finished.add(site)
                }
            }
            for (done in finished) {
                city.buildSites.remove(done)
                completeSite(level, city, done)
                dirty = true
            }
        }
        if (dirty) store.changed()
    }

    private fun placeStep(level: ServerLevel, at: BlockPos, state: BlockState) {
        // Place double doors cleanly in one atomic pair
        if (state.block is DoorBlock) {
            level.setBlock(at, state.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), Block.UPDATE_ALL)
            level.setBlock(at.above(), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL)
        } else {
            level.setBlock(at, state, Block.UPDATE_ALL)
        }
        level.playSound(null, at, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 0.45f, 0.9f + level.random.nextFloat() * 0.25f)
        level.sendParticles(ParticleTypes.CLOUD, at.x + 0.5, at.y + 0.6, at.z + 0.5, 2, 0.2, 0.2, 0.2, 0.01)
    }

    private fun completeSite(level: ServerLevel, city: CharterCity, site: BuildSite) {
        val t = site.template
        val minPos = site.origin.offset(0, -1, 0)
        val maxPos = site.origin.offset(t.width - 1, t.height, t.depth - 1)
        val centerPos = site.origin.offset(t.width / 2, 1, t.depth / 2)
        val plotName = "${city.name} ${t.label.string} #${city.nextPlotId}"
        val plot = RecognizedPlot(
            id = city.nextPlotId++,
            name = plotName,
            role = t.role,
            minPos = minPos,
            maxPos = maxPos,
            anchor = centerPos,
            surveyedDay = VillageBoards.day(level),
            protectedPlot = true,
        )
        val town = Towns.at(level, city.center)
        val worker = Townsfolk.spawn(level, centerPos, t.role.workerRole, work = centerPos, home = centerPos, town = town)
        plot.workerUuid = worker?.uuid
        city.plots.add(plot)

        level.playSound(null, centerPos, SoundEvents.VILLAGER_CELEBRATE, SoundSource.BLOCKS, 0.9f, 1.0f)
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, centerPos.x + 0.5, centerPos.y + 2.0, centerPos.z + 0.5, 20, 2.0, 1.0, 2.0, 0.05)
        level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
            Component.translatable("message.guildmark.empire.build.finished", t.label, city.name).withStyle(ChatFormatting.GOLD),
        )
    }

    /** Generates and caches bottom-up block-by-block blueprints for each [CivicTemplate]. */
    private fun blueprint(template: CivicTemplate): List<Step> = cachedBlueprints.getOrPut(template) {
        when (template) {
            CivicTemplate.MARKET_STALL -> buildMarketStall()
            CivicTemplate.WATCHTOWER -> buildWatchtower()
            else -> buildTimberHouse(template)
        }
    }

    private fun buildTimberHouse(template: CivicTemplate): List<Step> {
        val steps = ArrayList<Step>()
        val w = template.width
        val d = template.depth
        val wallH = 4
        val doorX = w / 2

        // Layer 0: Cobble foundation & oak plank floor
        for (x in 0 until w) for (z in 0 until d) {
            val edge = x == 0 || x == w - 1 || z == 0 || z == d - 1
            val block = if (edge) Blocks.COBBLESTONE.defaultBlockState() else Blocks.OAK_PLANKS.defaultBlockState()
            steps.add(Step(x, 0, z, block))
        }

        // Layers 1..wallH-1: Timber-framed stone/plaster walls, door, glazed windows
        for (y in 1 until wallH) {
            for (x in 0 until w) for (z in 0 until d) {
                val edge = x == 0 || x == w - 1 || z == 0 || z == d - 1
                if (!edge) continue
                val corner = (x == 0 || x == w - 1) && (z == 0 || z == d - 1)
                if (z == 0 && x == doorX) {
                    if (y == 1) steps.add(Step(x, y, z, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH)))
                    continue
                }
                val isWindow = y == 2 && !corner && (x == w / 2 || z == d / 2)
                val state = when {
                    corner -> Blocks.OAK_LOG.defaultBlockState()
                    isWindow -> Blocks.GLASS_PANE.defaultBlockState()
                    y == 1 -> Blocks.STONE_BRICKS.defaultBlockState()
                    else -> Blocks.CALCITE.defaultBlockState()
                }
                steps.add(Step(x, y, z, state))
            }
        }

        // Pitched spruce stair roof + gables
        val roofY = wallH
        for (layer in 0..2) {
            val minX = layer
            val maxX = w - 1 - layer
            if (minX > maxX) break
            for (z in 0 until d) {
                for (x in minX..maxX) {
                    val state = when {
                        minX == maxX -> Blocks.SPRUCE_SLAB.defaultBlockState()
                        x == minX -> Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.BOTTOM)
                        x == maxX -> Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST).setValue(StairBlock.HALF, Half.BOTTOM)
                        z == 0 || z == d - 1 -> Blocks.OAK_PLANKS.defaultBlockState()
                        else -> continue
                    }
                    steps.add(Step(x, roofY + layer, z, state))
                }
            }
        }

        // Interior lighting & role-specific furnishings
        steps.add(Step(doorX, wallH - 1, 1, Blocks.LANTERN.defaultBlockState()))
        steps.add(Step(doorX, wallH - 1, d - 2, Blocks.LANTERN.defaultBlockState()))
        when (template) {
            CivicTemplate.TOWNHOUSE -> {
                steps.add(Step(1, 1, d - 2, Blocks.CRAFTING_TABLE.defaultBlockState()))
                steps.add(Step(w - 2, 1, d - 2, Blocks.BARREL.defaultBlockState()))
                steps.add(Step(w - 2, 1, 2, Blocks.CHEST.defaultBlockState()))
            }
            CivicTemplate.BAKERY -> {
                steps.add(Step(1, 1, d - 2, Blocks.SMOKER.defaultBlockState()))
                steps.add(Step(2, 1, d - 2, Blocks.FURNACE.defaultBlockState()))
                steps.add(Step(w - 2, 1, d - 2, Blocks.BARREL.defaultBlockState()))
                steps.add(Step(w - 2, 1, 2, Blocks.HAY_BLOCK.defaultBlockState()))
            }
            CivicTemplate.SMITHY -> {
                steps.add(Step(1, 1, d - 2, Blocks.BLAST_FURNACE.defaultBlockState()))
                steps.add(Step(2, 1, d - 2, Blocks.ANVIL.defaultBlockState()))
                steps.add(Step(3, 1, d - 2, Blocks.GRINDSTONE.defaultBlockState()))
                steps.add(Step(w - 2, 1, d - 2, Blocks.BARREL.defaultBlockState()))
            }
            CivicTemplate.GRANARY -> {
                steps.add(Step(1, 1, d - 2, Blocks.HAY_BLOCK.defaultBlockState()))
                steps.add(Step(2, 1, d - 2, Blocks.HAY_BLOCK.defaultBlockState()))
                steps.add(Step(1, 2, d - 2, Blocks.HAY_BLOCK.defaultBlockState()))
                steps.add(Step(w - 2, 1, d - 2, Blocks.BARREL.defaultBlockState()))
                steps.add(Step(w - 2, 1, d - 3, Blocks.BARREL.defaultBlockState()))
                steps.add(Step(w - 2, 1, 2, Blocks.COMPOSTER.defaultBlockState()))
            }
            else -> {}
        }
        return steps
    }

    private fun buildMarketStall(): List<Step> {
        val steps = ArrayList<Step>()
        for (x in 0 until 5) for (z in 0 until 5) {
            steps.add(Step(x, 0, z, Blocks.COBBLESTONE.defaultBlockState()))
        }
        // Corner posts
        for (y in 1..3) {
            for ((x, z) in listOf(0 to 0, 4 to 0, 0 to 4, 4 to 4)) {
                steps.add(Step(x, y, z, Blocks.OAK_FENCE.defaultBlockState()))
            }
        }
        // Counter & barrels
        for (x in 1..3) steps.add(Step(x, 1, 1, Blocks.OAK_SLAB.defaultBlockState()))
        steps.add(Step(1, 1, 3, Blocks.BARREL.defaultBlockState()))
        steps.add(Step(2, 1, 3, Blocks.CHEST.defaultBlockState()))
        steps.add(Step(3, 1, 3, Blocks.BARREL.defaultBlockState()))
        // Striped crimson-and-white awning roof
        for (x in 0 until 5) for (z in 0 until 5) {
            val wool = Blocks.WOOL.pick(if (x % 2 == 0) DyeColor.RED else DyeColor.WHITE)
            steps.add(Step(x, 4, z, wool.defaultBlockState()))
        }
        steps.add(Step(2, 3, 2, Blocks.LANTERN.defaultBlockState()))
        return steps
    }

    private fun buildWatchtower(): List<Step> {
        val steps = ArrayList<Step>()
        for (x in 0 until 5) for (z in 0 until 5) {
            steps.add(Step(x, 0, z, Blocks.STONE_BRICKS.defaultBlockState()))
        }
        for (y in 1..6) {
            for (x in 0 until 5) for (z in 0 until 5) {
                val edge = x == 0 || x == 4 || z == 0 || z == 4
                if (!edge) continue
                if (z == 0 && x == 2 && (y == 1 || y == 2)) {
                    if (y == 1) steps.add(Step(x, y, z, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH)))
                    continue
                }
                val corner = (x == 0 || x == 4) && (z == 0 || z == 4)
                val state = if (corner) Blocks.CHISELED_STONE_BRICKS.defaultBlockState() else Blocks.STONE_BRICKS.defaultBlockState()
                steps.add(Step(x, y, z, state))
            }
        }
        // Battlement deck & crenellations
        for (x in 0 until 5) for (z in 0 until 5) {
            steps.add(Step(x, 7, z, Blocks.SPRUCE_PLANKS.defaultBlockState()))
        }
        for (x in 0 until 5) for (z in 0 until 5) {
            val edge = x == 0 || x == 4 || z == 0 || z == 4
            if (edge && (x + z) % 2 == 0) {
                steps.add(Step(x, 8, z, Blocks.STONE_BRICK_WALL.defaultBlockState()))
            }
        }
        steps.add(Step(2, 8, 2, Blocks.LANTERN.defaultBlockState()))
        steps.add(Step(1, 1, 3, Blocks.BARREL.defaultBlockState()))
        steps.add(Step(3, 1, 3, Blocks.CAMPFIRE.defaultBlockState()))
        return steps
    }
}
