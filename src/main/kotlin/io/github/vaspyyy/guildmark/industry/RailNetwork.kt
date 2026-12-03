package io.github.vaspyyy.guildmark.industry

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CharterCity
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Mirror
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import net.minecraft.world.phys.BlockHitResult
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.ServerTickEvent
import java.util.function.Supplier
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A registered Rail Terminus station belonging to a chartered city or outpost. */
data class RailStation(
    val id: Int,
    val name: String,
    val cityId: Int, // -1 if standalone outpost
    val pos: BlockPos,
) {
    companion object {
        val CODEC: Codec<RailStation> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(RailStation::id),
                Codec.STRING.fieldOf("name").forGetter(RailStation::name),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(RailStation::cityId),
                BlockPos.CODEC.fieldOf("pos").forGetter(RailStation::pos),
            ).apply(i, ::RailStation)
        }
    }
}

/** An active Continental Freight & Express rail line between two [RailStation]s. */
data class RailLine(
    val id: Int,
    val fromStationId: Int,
    val toStationId: Int,
    var dailyFreightMarks: Int = 12,
    var totalRuns: Int = 0,
    var lastRunDay: Long = -1L,
) {
    companion object {
        val CODEC: Codec<RailLine> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(RailLine::id),
                Codec.INT.fieldOf("from_id").forGetter(RailLine::fromStationId),
                Codec.INT.fieldOf("to_id").forGetter(RailLine::toStationId),
                Codec.INT.optionalFieldOf("daily_marks", 12).forGetter(RailLine::dailyFreightMarks),
                Codec.INT.optionalFieldOf("total_runs", 0).forGetter(RailLine::totalRuns),
                Codec.LONG.optionalFieldOf("last_run_day", -1L).forGetter(RailLine::lastRunDay),
            ).apply(i, ::RailLine)
        }
    }
}

/** Overworld saved data for the Era III Continental Rail Network (`guildmark:rail_network`). */
class RailNetworkData(
    val stations: MutableList<RailStation> = ArrayList(),
    val lines: MutableList<RailLine> = ArrayList(),
    var nextStationId: Int = 1,
    var nextLineId: Int = 1,
) : SavedData() {

    fun stationAt(pos: BlockPos): RailStation? = stations.firstOrNull { it.pos == pos }
    fun stationById(id: Int): RailStation? = stations.firstOrNull { it.id == id }
    fun stationByName(name: String): RailStation? = stations.firstOrNull { it.name.equals(name, ignoreCase = true) }
    fun linesOf(stationId: Int): List<RailLine> = lines.filter { it.fromStationId == stationId || it.toStationId == stationId }

    fun addStation(name: String, cityId: Int, pos: BlockPos): RailStation {
        stations.removeIf { it.pos == pos }
        val st = RailStation(nextStationId++, name, cityId, pos)
        stations.add(st)
        setDirty()
        return st
    }

    fun removeStationAt(pos: BlockPos) {
        val st = stationAt(pos) ?: return
        stations.remove(st)
        lines.removeIf { it.fromStationId == st.id || it.toStationId == st.id }
        setDirty()
    }

    fun link(a: RailStation, b: RailStation, dailyMarks: Int): RailLine {
        val existing = lines.firstOrNull {
            (it.fromStationId == a.id && it.toStationId == b.id) || (it.fromStationId == b.id && it.toStationId == a.id)
        }
        if (existing != null) return existing
        val line = RailLine(nextLineId++, a.id, b.id, dailyMarks)
        lines.add(line)
        setDirty()
        return line
    }

    fun changed() = setDirty()

    companion object {
        private val CODEC: Codec<RailNetworkData> = RecordCodecBuilder.create { i ->
            i.group(
                keptList(RailStation.CODEC).keptField("stations") { listOf() }.forGetter { it.stations },
                keptList(RailLine.CODEC).keptField("lines") { listOf() }.forGetter { it.lines },
                Codec.INT.optionalFieldOf("next_station", 1).forGetter(RailNetworkData::nextStationId),
                Codec.INT.optionalFieldOf("next_line", 1).forGetter(RailNetworkData::nextLineId),
            ).apply(i) { stations, lines, ns, nl ->
                RailNetworkData(
                    ArrayList(stations), ArrayList(lines),
                    maxOf(ns, (stations.maxOfOrNull { it.id } ?: 0) + 1),
                    maxOf(nl, (lines.maxOfOrNull { it.id } ?: 0) + 1),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "rail_network"),
            Supplier { RailNetworkData() },
            CODEC,
        )

        fun get(level: ServerLevel): RailNetworkData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): RailNetworkData? = level.server.overworld().dataStorage.get(TYPE)
    }
}

/** Abstract daily freight runner + express boarding logic for the Continental Rail Network. */
object RailSim {
    fun register() {
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
    }

    private fun tick(server: MinecraftServer) {
        if (server.tickCount % 40 != 11 || !Empire.enabled()) return
        val level = server.overworld()
        val rail = RailNetworkData.peek(level) ?: return
        if (rail.lines.isEmpty()) return
        val empires = Empires.peek(level) ?: return
        val today = VillageBoards.day(level)

        var dirty = false
        for (line in rail.lines) {
            if (line.lastRunDay >= today) continue
            val a = rail.stationById(line.fromStationId) ?: continue
            val b = rail.stationById(line.toStationId) ?: continue
            val boostA = if (level.isLoaded(a.pos) && isLeyBoosted(level, a.pos)) 1.5 else 1.0
            val boostB = if (level.isLoaded(b.pos) && isLeyBoosted(level, b.pos)) 1.5 else 1.0
            val payout = (line.dailyFreightMarks * maxOf(boostA, boostB)).roundToInt()

            // Each city on the route is paid once: a line with both termini in one city pays that city a single fare
            empires.byId(a.cityId)?.let { it.treasury += payout }
            if (b.cityId != a.cityId) empires.byId(b.cityId)?.let { it.treasury += payout }
            line.totalRuns++
            line.lastRunDay = today
            dirty = true
        }
        if (dirty) {
            rail.changed()
            empires.changed()
        }
    }

    fun isLeyBoosted(level: ServerLevel, pos: BlockPos): Boolean {
        for (dir in Direction.entries) {
            val s = level.getBlockState(pos.relative(dir))
            if (s.`is`(IndustryRegistry.LEY_TAP.get()) || s.`is`(IndustryRegistry.FOUNDRY_CORE.get())) return true
        }
        return false
    }

    /** Links the station nearest to [player] to another station named [targetName]. */
    fun linkCommand(level: ServerLevel, player: ServerPlayer, targetName: String): CivicLegitimacy.Verdict {
        val rail = RailNetworkData.peek(level)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.industry.rail.none"))
        val here = rail.stations.minByOrNull { it.pos.distSqr(player.blockPosition()) }
            ?.takeIf { it.pos.distSqr(player.blockPosition()) <= 48.0 * 48.0 }
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.industry.rail.stand_near"))
        val dest = rail.stationByName(targetName)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.industry.rail.unknown", targetName))
        if (dest.id == here.id) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.industry.rail.same"))
        }
        // Only the founder of the city this terminus stands in (or a creative player) may lay its freight lines
        val city = Empires.peek(level)?.byId(here.cityId)
        if (city != null && city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        val duplicate = rail.lines.any {
            (it.fromStationId == here.id && it.toStationId == dest.id) || (it.fromStationId == dest.id && it.toStationId == here.id)
        }
        if (duplicate) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.industry.rail.already_linked", here.name, dest.name))
        }
        val dist = hypot((here.pos.x - dest.pos.x).toDouble(), (here.pos.z - dest.pos.z).toDouble()).roundToInt()
        val dailyMarks = (10 + dist / 45).coerceIn(10, 60)
        rail.link(here, dest, dailyMarks)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.industry.rail.linked", here.name, dest.name, dist, dailyMarks),
        )
    }

    /** Boards the Steam-Ley Express from [origin] to its first linked destination. */
    fun boardExpress(level: ServerLevel, player: ServerPlayer, origin: RailStation) {
        val rail = RailNetworkData.peek(level) ?: return
        val lines = rail.linesOf(origin.id)
        if (lines.isEmpty()) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.industry.rail.unlinked", origin.name).withStyle(ChatFormatting.GOLD),
            )
            return
        }
        val line = lines.first()
        val destId = if (line.fromStationId == origin.id) line.toStationId else line.fromStationId
        val dest = rail.stationById(destId) ?: return

        level.playSound(null, origin.pos, SoundEvents.MINECART_RIDING, SoundSource.BLOCKS, 0.9f, 0.8f)
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, origin.pos.x + 0.5, origin.pos.y + 1.5, origin.pos.z + 0.5, 16, 0.8, 0.5, 0.8, 0.04)

        val target = dest.pos.above()
        player.teleportTo(level, target.x + 0.5, target.y.toDouble(), target.z + 0.5, emptySet(), player.yRot, player.xRot, false)
        level.playSound(null, target, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.8f, 1.15f)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.industry.rail.arrived", dest.name, line.dailyFreightMarks)
                .withStyle(ChatFormatting.GOLD),
        )
    }
}

/**
 * Era III **Imperial Rail Terminus**: place one in each chartered city or frontier outpost to
 * register a station, link freight routes with `/empire rail link <station>`, and right-click
 * to ride the Steam-Ley Express between connected stations!
 */
class RailTerminusBlock(properties: Properties) : Block(properties) {
    init {
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(FACING)
    }

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState =
        defaultBlockState().setValue(FACING, context.horizontalDirection.opposite)

    override fun rotate(state: BlockState, rotation: Rotation): BlockState =
        state.setValue(FACING, rotation.rotate(state.getValue(FACING)))

    override fun mirror(state: BlockState, mirror: Mirror): BlockState =
        state.rotate(mirror.getRotation(state.getValue(FACING)))

    override fun onPlace(state: BlockState, level: Level, pos: BlockPos, oldState: BlockState, moved: Boolean) {
        super.onPlace(state, level, pos, oldState, moved)
        if (level is ServerLevel && !oldState.`is`(this)) {
            val city: CharterCity? = Empires.cityAt(level, pos)
            val data = RailNetworkData.get(level)
            val baseName = city?.name ?: "Outpost-${data.nextStationId}"
            val uniqueName = if (data.stationByName(baseName) == null) baseName else "$baseName-${data.nextStationId}"
            data.addStation(uniqueName, city?.id ?: -1, pos)
        }
    }

    override fun affectNeighborsAfterRemoval(state: BlockState, level: ServerLevel, pos: BlockPos, moved: Boolean) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved)
        RailNetworkData.peek(level)?.removeStationAt(pos)
    }

    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        val data = RailNetworkData.get(level)
        val station = data.stationAt(pos) ?: run {
            val city = Empires.cityAt(level, pos)
            data.addStation(city?.name ?: "Outpost-${data.nextStationId}", city?.id ?: -1, pos)
        }
        if (player.isShiftKeyDown) {
            val links = data.linesOf(station.id).size
            val boosted = RailSim.isLeyBoosted(level, pos)
            player.sendSystemMessage(
                Component.translatable(
                    "message.guildmark.industry.rail.status",
                    station.name, links, if (boosted) "1.5x Ley-Steam" else "1.0x Steam",
                ).withStyle(ChatFormatting.GOLD),
            )
            return InteractionResult.SUCCESS
        }
        RailSim.boardExpress(level, player, station)
        return InteractionResult.SUCCESS
    }

    companion object {
        val FACING: EnumProperty<Direction> = BlockStateProperties.HORIZONTAL_FACING
    }
}
