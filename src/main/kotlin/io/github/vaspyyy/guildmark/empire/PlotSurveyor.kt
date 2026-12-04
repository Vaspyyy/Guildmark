package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.block.VillageBoards
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap

/**
 * Hand-Built Plot Recognition (docs/empire-vision.md section 2).
 *
 * Inspects a real player-built structure around the player's standing position inside a [CharterCity]:
 * - Verifies enclosure (solid floor, wall blocks, and real roof cover — never recognizing a bare block on grass).
 * - Detects functional stations/furniture and classifies the building into a [PlotRole] (or validates a chosen role).
 * - Registers the plot into [CharterCity.plots] with build protection enabled, and spawns a matching
 *   [io.github.vaspyyy.guildmark.townsfolk.Townsperson] assigned to that building's workstation and town.
 */
object PlotSurveyor {
    /** Half-extents of the bounded structural scan box (21 x 11 x 21 max, O(1) fast). */
    private const val HALF_XZ = 10
    private const val DOWN_Y = 2
    private const val UP_Y = 8

    data class SurveyResult(
        val ok: Boolean,
        val message: Component,
        val plot: RecognizedPlot? = null,
    )

    private class Counts {
        var roofedColumns = 0
        var doors = 0
        var lights = 0
        var beds = 0
        var storage = 0
        var smithStations = 0
        var bakeryStations = 0
        var tavernHearths = 0
        var seating = 0
        var farmStations = 0
        var templeBlocks = 0
        var workshopBlocks = 0
        var banners = 0
        var hayBales = 0
        var anchor: BlockPos? = null
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var minZ = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE
        var maxZ = Int.MIN_VALUE

        fun expand(pos: BlockPos) {
            if (pos.x < minX) minX = pos.x
            if (pos.y < minY) minY = pos.y
            if (pos.z < minZ) minZ = pos.z
            if (pos.x > maxX) maxX = pos.x
            if (pos.y > maxY) maxY = pos.y
            if (pos.z > maxZ) maxZ = pos.z
        }
    }

    /** Surveys the building [player] is standing inside and registers it to the enclosing [CharterCity]. */
    fun survey(
        level: ServerLevel,
        player: ServerPlayer,
        plotName: String,
        requestedRole: PlotRole? = null,
    ): SurveyResult {
        val pos = player.blockPosition()
        val store = Empires.peek(level)
            ?: return SurveyResult(false, Component.translatable("message.guildmark.empire.not_in_city"))
        val city = store.at(pos)
            ?: return SurveyResult(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (city.founder != player.uuid && !player.isCreative && !net.minecraft.commands.Commands.hasPermission<net.minecraft.commands.CommandSourceStack>(net.minecraft.commands.Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack())) {
            return SurveyResult(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        if (city.plots.any { it.contains(pos) }) {
            return SurveyResult(false, Component.translatable("message.guildmark.empire.plot_overlap"))
        }

        val counts = scan(level, pos)
        if (counts.roofedColumns < 9) {
            return SurveyResult(false, Component.translatable("message.guildmark.empire.plot_no_roof", counts.roofedColumns))
        }
        if (counts.doors < 1) {
            return SurveyResult(false, Component.translatable("message.guildmark.empire.plot_no_door"))
        }

        val role = requestedRole?.also { wanted ->
            if (!matchesRole(wanted, counts)) {
                return SurveyResult(false, Component.translatable("message.guildmark.empire.plot_role_unmet", wanted.label))
            }
        } ?: inferRole(counts)
            ?: return SurveyResult(false, Component.translatable("message.guildmark.empire.plot_no_role"))

        val minPos = if (counts.minX <= counts.maxX) BlockPos(counts.minX, counts.minY, counts.minZ) else pos.offset(-4, -1, -4)
        val maxPos = if (counts.minX <= counts.maxX) BlockPos(counts.maxX, counts.maxY, counts.maxZ) else pos.offset(4, 4, 4)
        val anchor = counts.anchor ?: pos
        val today = VillageBoards.day(level)
        val cleanName = plotName.trim().ifEmpty { "${city.name} ${role.id.replace('_', ' ')}" }

        val plot = RecognizedPlot(
            id = city.nextPlotId++,
            name = cleanName,
            role = role,
            minPos = minPos,
            maxPos = maxPos,
            anchor = anchor,
            surveyedDay = today,
            protectedPlot = true,
        )

        // Staff the recognized plot with one of the town's own: a resident of its bell, who keeps its days
        val worker = LivingCityBridge.spawnTownsperson(level, city, pos, role.workerRole, work = anchor, home = pos)
        plot.workerUuid = worker?.uuid
        city.plots.add(plot)
        store.changed()
        // The census counts the town again, so the plot's beds and stations are its people's at once
        LivingCityBridge.triggerRecount(level, city.bellPos, player.uuid)
        LivingCityBridge.noteChronicle(level, city.bellPos, LivingCityBridge.NOTE_BUILT, role.label.string)

        level.playSound(null, pos, SoundEvents.VILLAGER_WORK_CARTOGRAPHER, SoundSource.BLOCKS, 0.9f, 1.1f)
        return SurveyResult(
            true,
            Component.translatable("message.guildmark.empire.plot_recognized", cleanName, role.label, city.name),
            plot,
        )
    }

    private fun scan(level: ServerLevel, origin: BlockPos): Counts {
        val c = Counts()
        val mutable = BlockPos.MutableBlockPos()
        for (dx in -HALF_XZ..HALF_XZ) {
            for (dz in -HALF_XZ..HALF_XZ) {
                val wx = origin.x + dx
                val wz = origin.z + dz
                val topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, wx, wz)
                val hasRoofHere = topY > origin.y + 1
                var columnSolid = false
                for (dy in -DOWN_Y..UP_Y) {
                    val wy = origin.y + dy
                    mutable.set(wx, wy, wz)
                    val state = level.getBlockState(mutable)
                    if (state.isAir) continue
                    val near = kotlin.math.abs(dx) <= 6 && kotlin.math.abs(dz) <= 6
                    if (near && hasRoofHere) columnSolid = true
                    classify(state, mutable.immutable(), c)
                }
                if (columnSolid) {
                    c.roofedColumns++
                    c.expand(BlockPos(wx, origin.y - 1, wz))
                    c.expand(BlockPos(wx, origin.y + 4, wz))
                }
            }
        }
        return c
    }

    private fun classify(state: BlockState, pos: BlockPos, c: Counts) {
        val block = state.block
        when {
            block is DoorBlock -> c.doors++
            block is BedBlock -> {
                c.beds++
                if (c.anchor == null) c.anchor = pos
            }
            state.`is`(BlockTags.BANNERS) -> c.banners++
            state.`is`(BlockTags.ANVIL) || state.`is`(Blocks.BLAST_FURNACE) || state.`is`(Blocks.SMITHING_TABLE) || state.`is`(Blocks.GRINDSTONE) -> {
                c.smithStations++
                c.anchor = pos
            }
            state.`is`(Blocks.SMOKER) || state.`is`(Blocks.FURNACE) -> {
                c.bakeryStations++
                if (c.anchor == null) c.anchor = pos
            }
            state.`is`(Blocks.CAMPFIRE) || state.`is`(Blocks.SOUL_CAMPFIRE) -> {
                c.tavernHearths++
                c.lights++
            }
            state.`is`(Blocks.COMPOSTER) || state.`is`(Blocks.FARMLAND) -> {
                c.farmStations++
                if (c.anchor == null) c.anchor = pos
            }
            state.`is`(Blocks.HAY_BLOCK) -> c.hayBales++
            state.`is`(Blocks.LECTERN) || state.`is`(Blocks.BELL) || state.`is`(Blocks.ENCHANTING_TABLE) || state.`is`(Blocks.BREWING_STAND) -> {
                c.templeBlocks++
                c.anchor = pos
            }
            state.`is`(Blocks.LOOM) || state.`is`(Blocks.STONECUTTER) || state.`is`(Blocks.CARTOGRAPHY_TABLE) ||
                state.`is`(Blocks.FLETCHING_TABLE) || state.`is`(Blocks.CRAFTING_TABLE) -> {
                c.workshopBlocks++
                if (c.anchor == null) c.anchor = pos
            }
            state.`is`(Blocks.BARREL) || state.`is`(Blocks.CHEST) || state.`is`(Blocks.TRAPPED_CHEST) -> {
                c.storage++
                if (c.anchor == null) c.anchor = pos
            }
            state.`is`(BlockTags.STAIRS) || state.`is`(BlockTags.SLABS) -> c.seating++
        }
        if (state.lightEmission >= 8) c.lights++
    }

    private fun matchesRole(role: PlotRole, c: Counts): Boolean = when (role) {
        PlotRole.KEEP -> c.roofedColumns >= 36 && c.banners >= 1 && (c.beds >= 1 || c.tavernHearths >= 1)
        PlotRole.SMITHY -> c.smithStations >= 1 && c.storage >= 1
        PlotRole.BAKERY -> c.bakeryStations >= 1 && c.storage >= 1
        PlotRole.TAVERN -> c.storage >= 1 && (c.tavernHearths >= 1 || c.bakeryStations >= 1) && c.seating >= 3
        PlotRole.TEMPLE -> c.templeBlocks >= 1 && c.lights >= 1
        PlotRole.GRANARY -> c.storage >= 4 || (c.storage >= 2 && c.hayBales >= 3)
        PlotRole.FARMHOUSE -> c.beds >= 1 && c.farmStations >= 1
        PlotRole.MARKET_STALL -> c.storage >= 2 && c.lights >= 1
        PlotRole.WORKSHOP -> c.workshopBlocks >= 1 && c.storage >= 1
        PlotRole.HOME -> c.beds >= 1 && c.lights >= 1
    }

    private fun inferRole(c: Counts): PlotRole? = when {
        matchesRole(PlotRole.KEEP, c) -> PlotRole.KEEP
        matchesRole(PlotRole.SMITHY, c) -> PlotRole.SMITHY
        matchesRole(PlotRole.TEMPLE, c) -> PlotRole.TEMPLE
        matchesRole(PlotRole.BAKERY, c) -> PlotRole.BAKERY
        matchesRole(PlotRole.TAVERN, c) -> PlotRole.TAVERN
        matchesRole(PlotRole.GRANARY, c) -> PlotRole.GRANARY
        matchesRole(PlotRole.FARMHOUSE, c) -> PlotRole.FARMHOUSE
        matchesRole(PlotRole.WORKSHOP, c) -> PlotRole.WORKSHOP
        matchesRole(PlotRole.MARKET_STALL, c) -> PlotRole.MARKET_STALL
        matchesRole(PlotRole.HOME, c) -> PlotRole.HOME
        else -> null
    }
}
