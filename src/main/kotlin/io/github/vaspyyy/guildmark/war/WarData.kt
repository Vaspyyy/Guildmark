package io.github.vaspyyy.guildmark.war

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.empire.Era
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.function.Supplier

/** Recruitable provincial army regiments scaling across Eras I–III. */
enum class RegimentKind(
    val id: String,
    val costMarks: Int,
    val power: Int,
    val minEra: Era,
) {
    INFANTRY("infantry", 80, 22, Era.CHARTER),
    WARD_KNIGHTS("ward_knights", 140, 42, Era.FOUNDRY),
    ARCANO_ARTILLERY("arcano_artillery", 200, 68, Era.STEAM_LEY);

    val label: Component get() = Component.translatable("war.guildmark.regiment.$id")

    companion object {
        fun byId(id: String): RegimentKind? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** One standing imperial regiment assigned to a chartered city. */
data class RegimentRec(
    val id: Int,
    val cityId: Int,
    val kind: RegimentKind,
    var readiness: Int = 100, // 0..100
) {
    val effectivePower: Int get() = (kind.power * (readiness / 100.0)).toInt().coerceAtLeast(4)

    companion object {
        val CODEC: Codec<RegimentRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(RegimentRec::id),
                Codec.INT.fieldOf("city_id").forGetter(RegimentRec::cityId),
                Codec.STRING.optionalFieldOf("kind", "infantry").forGetter { it.kind.id },
                Codec.INT.optionalFieldOf("readiness", 100).forGetter(RegimentRec::readiness),
            ).apply(i) { id, cityId, kind, ready ->
                RegimentRec(id, cityId, RegimentKind.byId(kind) ?: RegimentKind.INFANTRY, ready.coerceIn(0, 100))
            }
        }
    }
}

/** An active war front / campaign against one of the four rival powers. */
data class CampaignRec(
    val id: Int,
    val cityId: Int,
    val target: RivalDoctrine,
    var progress: Int = 0, // -100 (enemy siege) .. +100 (province captured)
    var startedDay: Long = 0L,
    var lastTickDay: Long = -1L,
    var liveWaveActive: Boolean = false,
) {
    companion object {
        val CODEC: Codec<CampaignRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(CampaignRec::id),
                Codec.INT.fieldOf("city_id").forGetter(CampaignRec::cityId),
                Codec.STRING.fieldOf("target").forGetter { it.target.id },
                Codec.INT.optionalFieldOf("progress", 0).forGetter(CampaignRec::progress),
                Codec.LONG.optionalFieldOf("started_day", 0L).forGetter(CampaignRec::startedDay),
                Codec.LONG.optionalFieldOf("last_day", -1L).forGetter(CampaignRec::lastTickDay),
                Codec.BOOL.optionalFieldOf("live", false).forGetter(CampaignRec::liveWaveActive),
            ).apply(i) { id, cityId, target, prog, start, last, live ->
                CampaignRec(
                    id, cityId, RivalDoctrine.byId(target) ?: RivalDoctrine.IRON_HOUNDS,
                    prog.coerceIn(-100, 100), start, last, live,
                )
            }
        }
    }
}

/** A damaged city block queued for block-by-block restoration by BuilderCrews (Blueprint Ruin & Repair). */
data class RepairBlockRec(
    val cityId: Int,
    val pos: BlockPos,
    val state: BlockState,
) {
    companion object {
        val CODEC: Codec<RepairBlockRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("city_id").forGetter(RepairBlockRec::cityId),
                BlockPos.CODEC.fieldOf("pos").forGetter(RepairBlockRec::pos),
                BlockState.CODEC.fieldOf("state").forGetter(RepairBlockRec::state),
            ).apply(i, ::RepairBlockRec)
        }
    }
}

/** Overworld saved data for regiments, campaigns, and blueprint repair queues (`guildmark:war`). */
class WarData(
    val regiments: MutableList<RegimentRec> = ArrayList(),
    val campaigns: MutableList<CampaignRec> = ArrayList(),
    val repairQueue: MutableList<RepairBlockRec> = ArrayList(),
    var repairing: Boolean = false,
    var nextRegimentId: Int = 1,
    var nextCampaignId: Int = 1,
) : SavedData() {

    fun regimentsOf(cityId: Int): List<RegimentRec> = regiments.filter { it.cityId == cityId }
    fun totalPower(cityId: Int): Int = regimentsOf(cityId).sumOf { it.effectivePower }
    fun campaignAgainst(doctrine: RivalDoctrine): CampaignRec? = campaigns.firstOrNull { it.target == doctrine }
    fun repairsFor(cityId: Int): Int = repairQueue.count { it.cityId == cityId }

    fun addRegiment(cityId: Int, kind: RegimentKind): RegimentRec {
        val rec = RegimentRec(nextRegimentId++, cityId, kind, 100)
        regiments.add(rec)
        setDirty()
        return rec
    }

    fun addCampaign(cityId: Int, target: RivalDoctrine, day: Long): CampaignRec {
        val rec = CampaignRec(nextCampaignId++, cityId, target, 0, day, day)
        campaigns.add(rec)
        setDirty()
        return rec
    }

    fun recordDamage(cityId: Int, pos: BlockPos, state: BlockState) {
        if (repairQueue.size >= 512) return
        if (repairQueue.any { it.pos == pos }) return
        repairQueue.add(RepairBlockRec(cityId, pos.immutable(), state))
        setDirty()
    }

    fun changed() = setDirty()

    companion object {
        private val CODEC: Codec<WarData> = RecordCodecBuilder.create { i ->
            i.group(
                keptList(RegimentRec.CODEC).keptField("regiments") { listOf() }.forGetter { it.regiments },
                keptList(CampaignRec.CODEC).keptField("campaigns") { listOf() }.forGetter { it.campaigns },
                keptList(RepairBlockRec.CODEC).keptField("repairs") { listOf() }.forGetter { it.repairQueue },
                Codec.BOOL.optionalFieldOf("repairing", false).forGetter(WarData::repairing),
                Codec.INT.optionalFieldOf("next_regiment", 1).forGetter(WarData::nextRegimentId),
                Codec.INT.optionalFieldOf("next_campaign", 1).forGetter(WarData::nextCampaignId),
            ).apply(i) { regs, camps, reps, repairing, nr, nc ->
                WarData(
                    ArrayList(regs), ArrayList(camps), ArrayList(reps), repairing,
                    maxOf(nr, (regs.maxOfOrNull { it.id } ?: 0) + 1),
                    maxOf(nc, (camps.maxOfOrNull { it.id } ?: 0) + 1),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "war"),
            Supplier { WarData() },
            CODEC,
        )

        fun get(level: ServerLevel): WarData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): WarData? = level.server.overworld().dataStorage.get(TYPE)
    }
}
