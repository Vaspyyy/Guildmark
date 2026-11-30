package io.github.vaspyyy.guildmark.abyss

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.UUID
import java.util.function.Supplier

/**
 * The five stratified layers of the Abyss beneath the Overworld (docs/empire-vision.md, Slice 5).
 * Each deeper layer holds harsher guardians and rarer exotic alloys required for Era IV–V engineering.
 */
enum class AbyssLayer(
    val depth: Int,
    val id: String,
    val guardianCount: Int,
    val fobCostMarks: Int,
    val dailyDeepIron: Int,
    val dailyVoidstone: Int,
) {
    ASH_VEIN(1, "ash_vein", 4, 120, 4, 0),
    SUNKEN_FOUNDRY(2, "sunken_foundry", 5, 180, 6, 1),
    CRYSTAL_MIRE(3, "crystal_mire", 6, 260, 6, 2),
    SHATTERED_CONDUIT(4, "shattered_conduit", 7, 360, 8, 3),
    HEART_OF_ABYSS(5, "heart_of_abyss", 8, 500, 10, 5);

    val label: Component get() = Component.translatable("abyss.guildmark.layer.$id")

    companion object {
        fun of(depth: Int): AbyssLayer = entries[(depth - 1).coerceIn(0, entries.lastIndex)]
    }
}

/** A garrisoned Forward Operating Base (FOB) inside an Abyss layer, hoisting exotic ore up the lift-shaft daily. */
data class FobRec(
    val layer: Int,
    val liftPos: BlockPos,
    val vaultPos: BlockPos,
    var storedDeepIron: Int = 0,
    var storedVoidstone: Int = 0,
    var lastHoistDay: Long = -1L,
) {
    companion object {
        val CODEC: Codec<FobRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("layer").forGetter(FobRec::layer),
                BlockPos.CODEC.fieldOf("lift_pos").forGetter(FobRec::liftPos),
                BlockPos.CODEC.fieldOf("vault_pos").forGetter(FobRec::vaultPos),
                Codec.INT.optionalFieldOf("deep_iron", 0).forGetter(FobRec::storedDeepIron),
                Codec.INT.optionalFieldOf("voidstone", 0).forGetter(FobRec::storedVoidstone),
                Codec.LONG.optionalFieldOf("last_day", -1L).forGetter(FobRec::lastHoistDay),
            ).apply(i, ::FobRec)
        }
    }
}

/** An NPC Expedition Company dispatched into an Abyss layer for peaceful / builder-focused players. */
data class AbyssCompanyRec(
    val id: Int,
    val owner: UUID,
    val layer: Int,
    val returnDay: Long,
) {
    companion object {
        val CODEC: Codec<AbyssCompanyRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(AbyssCompanyRec::id),
                UUIDUtil.CODEC.fieldOf("owner").forGetter(AbyssCompanyRec::owner),
                Codec.INT.fieldOf("layer").forGetter(AbyssCompanyRec::layer),
                Codec.LONG.fieldOf("return_day").forGetter(AbyssCompanyRec::returnDay),
            ).apply(i, ::AbyssCompanyRec)
        }
    }
}

/** Overworld saved data for Stratified Abyss progress, garrisoned FOBs, and NPC Expedition Companies (`guildmark:abyss`). */
class AbyssData(
    var unlockedLayer: Int = 1,
    val fobs: MutableList<FobRec> = ArrayList(),
    val companies: MutableList<AbyssCompanyRec> = ArrayList(),
    var nextCompanyId: Int = 1,
) : SavedData() {

    fun fobFor(layer: Int): FobRec? = fobs.firstOrNull { it.layer == layer }

    fun unlockUpTo(layer: Int) {
        val clamped = layer.coerceIn(1, 5)
        if (clamped > unlockedLayer) {
            unlockedLayer = clamped
            setDirty()
        }
    }

    fun putFob(rec: FobRec) {
        fobs.removeIf { it.layer == rec.layer }
        fobs.add(rec)
        setDirty()
    }

    fun addCompany(owner: UUID, layer: Int, returnDay: Long): AbyssCompanyRec {
        val rec = AbyssCompanyRec(nextCompanyId++, owner, layer, returnDay)
        companies.add(rec)
        setDirty()
        return rec
    }

    fun changed() = setDirty()

    companion object {
        private val CODEC: Codec<AbyssData> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.optionalFieldOf("unlocked_layer", 1).forGetter(AbyssData::unlockedLayer),
                keptList(FobRec.CODEC).keptField("fobs") { listOf() }.forGetter { it.fobs },
                keptList(AbyssCompanyRec.CODEC).keptField("companies") { listOf() }.forGetter { it.companies },
                Codec.INT.optionalFieldOf("next_company", 1).forGetter(AbyssData::nextCompanyId),
            ).apply(i) { unlocked, fobs, comps, nc ->
                AbyssData(
                    unlocked.coerceIn(1, 5),
                    ArrayList(fobs),
                    ArrayList(comps),
                    maxOf(nc, (comps.maxOfOrNull { it.id } ?: 0) + 1),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "abyss"),
            Supplier { AbyssData() },
            CODEC,
        )

        fun get(level: ServerLevel): AbyssData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): AbyssData? = level.server.overworld().dataStorage.get(TYPE)
    }
}
