package io.github.vaspyyy.guildmark.war

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.empire.Era
import io.github.vaspyyy.guildmark.guild.RivalGuild
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.function.Supplier

/**
 * Asymmetric geopolitical doctrines for Guildmark's 4 existing [RivalGuild]s as they evolve into
 * sovereign regional powers across Eras I–V (docs/empire-vision.md section 4).
 */
enum class RivalDoctrine(
    val guild: RivalGuild,
    val id: String,
    val importCostMarks: Int,
) {
    IRON_HOUNDS(RivalGuild.IRON_HOUNDS, "iron_hounds", 45),
    SCARLET_LEDGER(RivalGuild.SCARLET_LEDGER, "scarlet_ledger", 35),
    GILDED_STAG(RivalGuild.GILDED_STAG, "gilded_stag", 55),
    ASHEN_CROWS(RivalGuild.ASHEN_CROWS, "ashen_crows", 65);

    val label: Component get() = Component.translatable("war.guildmark.doctrine.$id")
    val specialty: Component get() = Component.translatable("war.guildmark.specialty.$id")

    companion object {
        fun of(guild: RivalGuild): RivalDoctrine = entries.first { it.guild == guild }
        fun byId(id: String): RivalDoctrine? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

enum class DiplomaticStance(val id: String) {
    ALLIED("allied"),
    TRADE_PACT("trade_pact"),
    NEUTRAL("neutral"),
    RIVALRY("rivalry"),
    EMBARGOED("embargoed"),
    AT_WAR("at_war");

    val label: Component get() = Component.translatable("war.guildmark.stance.$id")

    companion object {
        fun byId(id: String): DiplomaticStance = entries.firstOrNull { it.id == id } ?: NEUTRAL
    }
}

/** Persistent grand-strategy state of one sovereign rival power. */
data class RivalPowerRec(
    val doctrine: RivalDoctrine,
    var era: Era = Era.CHARTER,
    var provinces: Int = 2,
    var treasury: Int = 200,
    var militaryPower: Int = 40,
    var relation: Int = 0, // -100..+100
    var stance: DiplomaticStance = DiplomaticStance.NEUTRAL,
    var lastTickDay: Long = -1L,
) {
    val displayName: String get() = doctrine.guild.displayName

    companion object {
        val CODEC: Codec<RivalPowerRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.STRING.fieldOf("doctrine").forGetter { it.doctrine.id },
                Codec.STRING.optionalFieldOf("era", "charter").forGetter { it.era.id },
                Codec.INT.optionalFieldOf("provinces", 2).forGetter(RivalPowerRec::provinces),
                Codec.INT.optionalFieldOf("treasury", 200).forGetter(RivalPowerRec::treasury),
                Codec.INT.optionalFieldOf("military", 40).forGetter(RivalPowerRec::militaryPower),
                Codec.INT.optionalFieldOf("relation", 0).forGetter(RivalPowerRec::relation),
                Codec.STRING.optionalFieldOf("stance", "neutral").forGetter { it.stance.id },
                Codec.LONG.optionalFieldOf("last_day", -1L).forGetter(RivalPowerRec::lastTickDay),
            ).apply(i) { doc, era, prov, treas, mil, rel, stance, day ->
                RivalPowerRec(
                    doctrine = RivalDoctrine.byId(doc) ?: RivalDoctrine.IRON_HOUNDS,
                    era = Era.byId(era),
                    provinces = prov.coerceAtLeast(1),
                    treasury = treas.coerceAtLeast(0),
                    militaryPower = mil.coerceAtLeast(10),
                    relation = rel.coerceIn(-100, 100),
                    stance = DiplomaticStance.byId(stance),
                    lastTickDay = day,
                )
            }
        }
    }
}

/** Overworld saved data for geopolitical relations & the 4 sovereign rival powers (`guildmark:diplomacy`). */
class DiplomacyData(
    val powers: MutableList<RivalPowerRec> = defaultPowers(),
) : SavedData() {

    fun of(doctrine: RivalDoctrine): RivalPowerRec =
        powers.firstOrNull { it.doctrine == doctrine } ?: RivalPowerRec(doctrine).also {
            powers.add(it)
            setDirty()
        }

    fun changed() = setDirty()

    companion object {
        private fun defaultPowers(): MutableList<RivalPowerRec> = mutableListOf(
            RivalPowerRec(RivalDoctrine.IRON_HOUNDS, Era.CHARTER, provinces = 3, treasury = 220, militaryPower = 65, relation = -5),
            RivalPowerRec(RivalDoctrine.SCARLET_LEDGER, Era.CHARTER, provinces = 2, treasury = 380, militaryPower = 40, relation = 10),
            RivalPowerRec(RivalDoctrine.GILDED_STAG, Era.CHARTER, provinces = 3, treasury = 260, militaryPower = 55, relation = 5),
            RivalPowerRec(RivalDoctrine.ASHEN_CROWS, Era.CHARTER, provinces = 2, treasury = 210, militaryPower = 50, relation = -10),
        )

        private val CODEC: Codec<DiplomacyData> = RecordCodecBuilder.create { i ->
            i.group(
                keptList(RivalPowerRec.CODEC).keptField("powers") { defaultPowers() }.forGetter { it.powers },
            ).apply(i) { list ->
                val data = DiplomacyData(ArrayList(list))
                // Ensure all 4 powers exist even on older saves
                for (d in RivalDoctrine.entries) data.of(d)
                data
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "diplomacy"),
            Supplier { DiplomacyData() },
            CODEC,
        )

        fun get(level: ServerLevel): DiplomacyData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): DiplomacyData? = level.server.overworld().dataStorage.get(TYPE)
    }
}
