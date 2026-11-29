package io.github.vaspyyy.guildmark.aether

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.function.Supplier

/**
 * Visible regional Aether-Strain tiers (docs/empire-vision.md section 3: Playable Hubris).
 * Running Sorcery-heavy industry faster than Prayer containment pushes a 64x64 region upward
 * through these tiers — unlocking mutant alchemical harvests at SCARRED, and waking Rift Storms
 * at FRACTURED.
 */
enum class AetherTier(val id: String, val minStrain: Int, val color: Int) {
    CALM("calm", 0, 0xFF7FD87F.toInt()),
    HUMMING("humming", 25, 0xFFB79CF2.toInt()),
    SCARRED("scarred", 50, 0xFFD96BF0.toInt()),
    FRACTURED("fractured", 80, 0xFFFF5577.toInt());

    val label: Component get() = Component.translatable("aether.guildmark.tier.$id")

    companion object {
        fun of(strain: Double): AetherTier = entries.last { strain >= it.minStrain }
    }
}

/** One 64x64 regional cell's live Aether state. */
data class AetherCell(
    val cellKey: Long,
    var strain: Double = 0.0,
    var lastStormDay: Long = -1L,
    var mutantHarvests: Int = 0,
) {
    val tier: AetherTier get() = AetherTier.of(strain)

    companion object {
        val CODEC: Codec<AetherCell> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.LONG.fieldOf("cell").forGetter(AetherCell::cellKey),
                Codec.DOUBLE.optionalFieldOf("strain", 0.0).forGetter(AetherCell::strain),
                Codec.LONG.optionalFieldOf("last_storm_day", -1L).forGetter(AetherCell::lastStormDay),
                Codec.INT.optionalFieldOf("mutant_harvests", 0).forGetter(AetherCell::mutantHarvests),
            ).apply(i) { key, strain, day, harvests ->
                AetherCell(
                    key,
                    if (strain.isFinite()) strain.coerceIn(0.0, 100.0) else 0.0,
                    day,
                    harvests.coerceAtLeast(0),
                )
            }
        }
    }
}

/**
 * Overworld regional Aether-Strain saved data (`guildmark:aether`).
 * Also stores registered Prayer Ward Pylons so containment continues working even across chunks.
 */
class AetherData(
    val cells: MutableMap<Long, AetherCell> = HashMap(),
    val pylons: MutableMap<Long, Int> = HashMap(), // packed BlockPos -> scrub strength (1..6)
) : SavedData() {

    fun cell(key: Long): AetherCell = cells.getOrPut(key) {
        setDirty()
        AetherCell(key)
    }

    fun peekCell(key: Long): AetherCell? = cells[key]

    fun addStrain(pos: BlockPos, delta: Double): AetherCell {
        val c = cell(cellKey(pos))
        c.strain = (c.strain + delta).coerceIn(0.0, 100.0)
        setDirty()
        return c
    }

    fun setPylon(pos: BlockPos, strength: Int) {
        val key = pos.asLong()
        if (strength <= 0) {
            if (pylons.remove(key) != null) setDirty()
        } else if (pylons.put(key, strength) != strength) {
            setDirty()
        }
    }

    /** Total Prayer containment scrub power covering the cell at [pos]. */
    fun containmentAt(pos: BlockPos): Int {
        val cx = pos.x shr 6
        val cz = pos.z shr 6
        var total = 0
        for ((packed, power) in pylons) {
            val px = BlockPos.getX(packed) shr 6
            val pz = BlockPos.getZ(packed) shr 6
            if (kotlin.math.abs(px - cx) <= 1 && kotlin.math.abs(pz - cz) <= 1) {
                total += power
            }
        }
        return total
    }

    fun changed() = setDirty()

    companion object {
        fun cellKey(pos: BlockPos): Long = cellKey(pos.x shr 6, pos.z shr 6)

        fun cellKey(cx: Int, cz: Int): Long =
            (cx.toLong() and 0xFFFFFFFFL) or ((cz.toLong() and 0xFFFFFFFFL) shl 32)

        private val PYLON_ENTRY: Codec<Pair<Long, Int>> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.LONG.fieldOf("pos").forGetter { it.first },
                Codec.INT.optionalFieldOf("power", 2).forGetter { it.second },
            ).apply(i) { p, power -> p to power.coerceIn(1, 12) }
        }

        private val CODEC: Codec<AetherData> = RecordCodecBuilder.create { i ->
            i.group(
                keptList(AetherCell.CODEC).keptField("cells") { listOf() }.forGetter { it.cells.values.toList() },
                keptList(PYLON_ENTRY).keptField("pylons") { listOf() }.forGetter { d -> d.pylons.entries.map { it.key to it.value } },
            ).apply(i) { cells, pylons ->
                AetherData(
                    cells.associateBy { it.cellKey }.toMutableMap(),
                    pylons.toMap(HashMap()),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "aether"),
            Supplier { AetherData() },
            CODEC,
        )

        fun get(level: ServerLevel): AetherData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): AetherData? = level.server.overworld().dataStorage.get(TYPE)

        fun strainAt(level: ServerLevel, pos: BlockPos): Double {
            if (level.dimension() != Level.OVERWORLD) return 0.0
            return peek(level)?.peekCell(cellKey(pos))?.strain ?: 0.0
        }

        fun tierAt(level: ServerLevel, pos: BlockPos): AetherTier = AetherTier.of(strainAt(level, pos))
    }
}
