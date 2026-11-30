package io.github.vaspyyy.guildmark.wonder

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.function.Supplier

/**
 * Era V Distant Horizons–visible World-Wonders (Slice 6).
 * Each constructs block-by-block into a towering landmark visible across continents.
 */
enum class WonderKind(
    val id: String,
    val costMarks: Int,
    val gridPower: Int,
    val dailyDividend: Int,
    val strainScrub: Double,
    val warPower: Int,
) {
    CELESTIAL_HARVESTER("celestial_harvester", 650, 350, 85, 12.0, 20),
    FLOATING_CITADEL("floating_citadel", 800, 140, 60, 6.0, 75),
    RIFT_ENGINE("rift_engine", 950, 220, 120, 4.0, 45),
    ;

    val label: Component get() = Component.translatable("wonder.guildmark.kind.$id")
    val summary: Component get() = Component.translatable("wonder.guildmark.desc.$id")

    companion object {
        val CODEC: Codec<WonderKind> = Codec.STRING.xmap(::byId, WonderKind::id)
        fun byId(id: String): WonderKind = entries.firstOrNull { it.id == id.lowercase() } ?: CELESTIAL_HARVESTER
        fun tryById(id: String): WonderKind? = entries.firstOrNull { it.id == id.lowercase() }
    }
}

/** A commissioned or completed Era V World-Wonder anchored to a Wonder Plinth. */
data class WonderRec(
    val id: Int,
    val kind: WonderKind,
    val cityId: Int,
    val cityName: String,
    val anchor: BlockPos,
    var cursor: Int = 0,
    var totalBlocks: Int = 1,
    var completed: Boolean = false,
    val builtDay: Long = 0L,
    var lastMilestone: Int = 0,
) {
    val percent: Int get() = if (completed || totalBlocks <= 0) 100 else ((cursor * 100) / totalBlocks).coerceIn(0, 99)

    companion object {
        val CODEC: Codec<WonderRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(WonderRec::id),
                WonderKind.CODEC.fieldOf("kind").forGetter(WonderRec::kind),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(WonderRec::cityId),
                Codec.STRING.optionalFieldOf("city_name", "Empire").forGetter(WonderRec::cityName),
                BlockPos.CODEC.fieldOf("anchor").forGetter(WonderRec::anchor),
                Codec.INT.optionalFieldOf("cursor", 0).forGetter(WonderRec::cursor),
                Codec.INT.optionalFieldOf("total", 1).forGetter(WonderRec::totalBlocks),
                Codec.BOOL.optionalFieldOf("completed", false).forGetter(WonderRec::completed),
                Codec.LONG.optionalFieldOf("built_day", 0L).forGetter(WonderRec::builtDay),
                Codec.INT.optionalFieldOf("milestone", 0).forGetter(WonderRec::lastMilestone),
            ).apply(i, ::WonderRec)
        }
    }
}

/** An Era V Continental Rift-Freight Gate node. */
data class RiftGateRec(
    val id: Int,
    val name: String,
    val cityId: Int,
    val pos: BlockPos,
    var linkedGateId: Int = -1,
) {
    companion object {
        val CODEC: Codec<RiftGateRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(RiftGateRec::id),
                Codec.STRING.fieldOf("name").forGetter(RiftGateRec::name),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(RiftGateRec::cityId),
                BlockPos.CODEC.fieldOf("pos").forGetter(RiftGateRec::pos),
                Codec.INT.optionalFieldOf("linked_id", -1).forGetter(RiftGateRec::linkedGateId),
            ).apply(i, ::RiftGateRec)
        }
    }
}

/** A Harmonized Aether Reactor feeding the Continental Power Grid. */
data class ReactorRec(
    val id: Int,
    val cityId: Int,
    val pos: BlockPos,
    var leyStrength: Int = 25,
    var harmonized: Boolean = true,
) {
    val megawatts: Int get() = (60 + leyStrength * 2) * if (harmonized) 2 else 1

    companion object {
        val CODEC: Codec<ReactorRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(ReactorRec::id),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(ReactorRec::cityId),
                BlockPos.CODEC.fieldOf("pos").forGetter(ReactorRec::pos),
                Codec.INT.optionalFieldOf("ley", 25).forGetter(ReactorRec::leyStrength),
                Codec.BOOL.optionalFieldOf("harmonized", true).forGetter(ReactorRec::harmonized),
            ).apply(i, ::ReactorRec)
        }
    }
}

/** Persistent state for the Endgame Continental / Abyssal Convergence Crisis. */
data class CrisisRec(
    var active: Boolean = false,
    var phase: Int = 0, // 1 = Storm, 2 = Rift Incursion, 3 = Archon of the Fractured Rift
    var targetCityId: Int = -1,
    var targetCityName: String = "",
    var targetPos: BlockPos = BlockPos.ZERO,
    var progress: Int = 0, // 0..100
    var startedDay: Long = 0L,
    var victories: Int = 0,
) {
    companion object {
        val CODEC: Codec<CrisisRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.BOOL.optionalFieldOf("active", false).forGetter(CrisisRec::active),
                Codec.INT.optionalFieldOf("phase", 0).forGetter(CrisisRec::phase),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(CrisisRec::targetCityId),
                Codec.STRING.optionalFieldOf("city_name", "").forGetter(CrisisRec::targetCityName),
                BlockPos.CODEC.optionalFieldOf("pos", BlockPos.ZERO).forGetter(CrisisRec::targetPos),
                Codec.INT.optionalFieldOf("progress", 0).forGetter(CrisisRec::progress),
                Codec.LONG.optionalFieldOf("started_day", 0L).forGetter(CrisisRec::startedDay),
                Codec.INT.optionalFieldOf("victories", 0).forGetter(CrisisRec::victories),
            ).apply(i, ::CrisisRec)
        }
    }
}

/** Overworld SavedData for Era V World-Wonders, Continental Aether Grid, Rift-Gates & Endgame Crises (`guildmark:wonders`). */
class WonderData(
    val wonders: MutableList<WonderRec> = ArrayList(),
    val gates: MutableList<RiftGateRec> = ArrayList(),
    val reactors: MutableList<ReactorRec> = ArrayList(),
    var crisis: CrisisRec = CrisisRec(),
    var lastGridDay: Long = -1L,
    var nextWonderId: Int = 1,
    var nextGateId: Int = 1,
    var nextReactorId: Int = 1,
) : SavedData() {

    fun totalGridPower(): Int =
        reactors.sumOf { it.megawatts } + wonders.filter { it.completed }.sumOf { it.kind.gridPower }

    fun hasCompleted(kind: WonderKind): Boolean = wonders.any { it.completed && it.kind == kind }

    fun wonderAt(pos: BlockPos): WonderRec? = wonders.firstOrNull { it.anchor == pos }

    fun addWonder(kind: WonderKind, cityId: Int, cityName: String, anchor: BlockPos, total: Int, day: Long): WonderRec {
        val rec = WonderRec(nextWonderId++, kind, cityId, cityName, anchor, 0, total, false, day, 0)
        wonders.add(rec)
        setDirty()
        return rec
    }

    fun gateAt(pos: BlockPos): RiftGateRec? = gates.firstOrNull { it.pos == pos }
    fun gateById(id: Int): RiftGateRec? = gates.firstOrNull { it.id == id }
    fun gateByName(name: String): RiftGateRec? = gates.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun addGate(name: String, cityId: Int, pos: BlockPos): RiftGateRec {
        gates.removeIf { it.pos == pos }
        val other = gates.lastOrNull()
        val rec = RiftGateRec(nextGateId++, name, cityId, pos, other?.id ?: -1)
        if (other != null && other.linkedGateId == -1) other.linkedGateId = rec.id
        gates.add(rec)
        setDirty()
        return rec
    }

    fun removeGateAt(pos: BlockPos) {
        val removed = gates.firstOrNull { it.pos == pos } ?: return
        gates.remove(removed)
        for (g in gates) if (g.linkedGateId == removed.id) g.linkedGateId = -1
        setDirty()
    }

    fun reactorAt(pos: BlockPos): ReactorRec? = reactors.firstOrNull { it.pos == pos }

    fun addReactor(cityId: Int, pos: BlockPos, ley: Int, harmonized: Boolean): ReactorRec {
        reactors.removeIf { it.pos == pos }
        val rec = ReactorRec(nextReactorId++, cityId, pos, ley, harmonized)
        reactors.add(rec)
        setDirty()
        return rec
    }

    fun removeReactorAt(pos: BlockPos) {
        if (reactors.removeIf { it.pos == pos }) setDirty()
    }

    fun changed() = setDirty()

    companion object {
        private val CODEC: Codec<WonderData> = RecordCodecBuilder.create { i ->
            i.group(
                keptList(WonderRec.CODEC).keptField("wonders") { listOf() }.forGetter { it.wonders },
                keptList(RiftGateRec.CODEC).keptField("gates") { listOf() }.forGetter { it.gates },
                keptList(ReactorRec.CODEC).keptField("reactors") { listOf() }.forGetter { it.reactors },
                CrisisRec.CODEC.optionalFieldOf("crisis", CrisisRec()).forGetter(WonderData::crisis),
                Codec.LONG.optionalFieldOf("last_grid_day", -1L).forGetter(WonderData::lastGridDay),
                Codec.INT.optionalFieldOf("next_wonder", 1).forGetter(WonderData::nextWonderId),
                Codec.INT.optionalFieldOf("next_gate", 1).forGetter(WonderData::nextGateId),
                Codec.INT.optionalFieldOf("next_reactor", 1).forGetter(WonderData::nextReactorId),
            ).apply(i) { wonders, gates, reactors, crisis, day, nw, ng, nr ->
                WonderData(
                    ArrayList(wonders),
                    ArrayList(gates),
                    ArrayList(reactors),
                    crisis,
                    day,
                    maxOf(nw, (wonders.maxOfOrNull { it.id } ?: 0) + 1),
                    maxOf(ng, (gates.maxOfOrNull { it.id } ?: 0) + 1),
                    maxOf(nr, (reactors.maxOfOrNull { it.id } ?: 0) + 1),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "wonders"),
            Supplier { WonderData() },
            CODEC,
        )

        fun get(level: ServerLevel): WonderData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): WonderData? = level.server.overworld().dataStorage.get(TYPE)
    }
}
