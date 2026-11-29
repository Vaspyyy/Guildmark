package io.github.vaspyyy.guildmark.war

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.client.ClientHooks
import io.github.vaspyyy.guildmark.empire.Empires
import net.minecraft.ChatFormatting
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext

/** Server-to-client snapshot for the Imperial War Table screen. */
data class OpenWarTablePayload(
    val hasCity: Boolean,
    val cityName: String,
    val eraOrdinal: Int,
    val treasury: Int,
    val armyPower: Int,
    val supplyRating: Int,
    val regimentCounts: IntArray, // [infantry, ward_knights, arcano_artillery]
    val repairCount: Int,
    val powers: List<PowerSnap>,
    val campaigns: List<CampaignSnap>,
    val feedback: Component,
) : CustomPacketPayload {

    data class PowerSnap(
        val id: String,
        val name: String,
        val stanceId: String,
        val relation: Int,
        val provinces: Int,
        val military: Int,
        val eraId: String,
    )

    data class CampaignSnap(
        val targetId: String,
        val targetName: String,
        val progress: Int,
        val live: Boolean,
    )

    override fun type(): CustomPacketPayload.Type<OpenWarTablePayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<OpenWarTablePayload> =
            CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "open_war_table"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenWarTablePayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBoolean(p.hasCity)
                buf.writeUtf(p.cityName)
                buf.writeVarInt(p.eraOrdinal)
                buf.writeVarInt(p.treasury)
                buf.writeVarInt(p.armyPower)
                buf.writeVarInt(p.supplyRating)
                buf.writeVarInt(p.regimentCounts.size)
                for (c in p.regimentCounts) buf.writeVarInt(c)
                buf.writeVarInt(p.repairCount)
                buf.writeVarInt(p.powers.size)
                for (pw in p.powers) {
                    buf.writeUtf(pw.id); buf.writeUtf(pw.name); buf.writeUtf(pw.stanceId)
                    buf.writeVarInt(pw.relation); buf.writeVarInt(pw.provinces); buf.writeVarInt(pw.military); buf.writeUtf(pw.eraId)
                }
                buf.writeVarInt(p.campaigns.size)
                for (c in p.campaigns) {
                    buf.writeUtf(c.targetId); buf.writeUtf(c.targetName); buf.writeVarInt(c.progress); buf.writeBoolean(c.live)
                }
                ComponentSerialization.STREAM_CODEC.encode(buf, p.feedback)
            },
            { buf ->
                val hasCity = buf.readBoolean()
                val cityName = buf.readUtf()
                val eraOrd = buf.readVarInt()
                val treasury = buf.readVarInt()
                val power = buf.readVarInt()
                val supply = buf.readVarInt()
                val regs = IntArray(buf.readVarInt().coerceIn(0, 8)) { buf.readVarInt() }
                val repairs = buf.readVarInt()
                val powers = List(buf.readVarInt().coerceIn(0, 16)) {
                    PowerSnap(buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf())
                }
                val camps = List(buf.readVarInt().coerceIn(0, 16)) {
                    CampaignSnap(buf.readUtf(), buf.readUtf(), buf.readVarInt(), buf.readBoolean())
                }
                val fb = ComponentSerialization.STREAM_CODEC.decode(buf)
                OpenWarTablePayload(hasCity, cityName, eraOrd, treasury, power, supply, regs, repairs, powers, camps, fb)
            },
        )

        fun handle(payload: OpenWarTablePayload, context: IPayloadContext) {
            ClientHooks.openWarTable(payload)
        }
    }
}

data class WarActionPayload(val action: String, val arg: String = "") : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<WarActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<WarActionPayload> =
            CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "war_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, WarActionPayload> = StreamCodec.of(
            { buf, p -> buf.writeUtf(p.action); buf.writeUtf(p.arg) },
            { buf -> WarActionPayload(buf.readUtf(), buf.readUtf()) },
        )

        fun handle(payload: WarActionPayload, context: IPayloadContext) {
            val player = context.player() as? ServerPlayer ?: return
            WarPayloads.handleAction(player, payload.action, payload.arg)
        }
    }
}

object WarPayloads {
    fun register(event: RegisterPayloadHandlersEvent) {
        event.registrar("1")
            .playToClient(OpenWarTablePayload.TYPE, OpenWarTablePayload.STREAM_CODEC, OpenWarTablePayload::handle)
            .playToServer(WarActionPayload.TYPE, WarActionPayload.STREAM_CODEC, WarActionPayload::handle)
    }

    fun openWarTable(player: ServerPlayer, feedback: Component = Component.empty()) {
        val level = player.level()
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
        val dip = DiplomacyData.get(level)
        val war = WarData.peek(level)

        val regCounts = IntArray(RegimentKind.entries.size)
        if (city != null && war != null) {
            for (r in war.regimentsOf(city.id)) regCounts[r.kind.ordinal]++
        }

        val payload = OpenWarTablePayload(
            hasCity = city != null,
            cityName = city?.name ?: "",
            eraOrdinal = city?.era?.ordinal ?: 0,
            treasury = city?.treasury ?: 0,
            armyPower = if (city != null && war != null) war.totalPower(city.id) else 0,
            supplyRating = if (city != null) WarSim.supplyRating(level, city) else 70,
            regimentCounts = regCounts,
            repairCount = if (city != null && war != null) war.repairsFor(city.id) else 0,
            powers = dip.powers.map {
                OpenWarTablePayload.PowerSnap(it.doctrine.id, it.displayName, it.stance.id, it.relation, it.provinces, it.militaryPower, it.era.id)
            },
            campaigns = war?.campaigns?.map {
                OpenWarTablePayload.CampaignSnap(it.target.id, it.target.guild.displayName, it.progress, it.liveWaveActive)
            } ?: listOf(),
            feedback = feedback,
        )
        PacketDistributor.sendToPlayer(player, payload)
    }

    fun handleAction(player: ServerPlayer, action: String, arg: String) {
        val level = player.level()
        val feedback: Component = when (action) {
            "declare_war" -> {
                val d = RivalDoctrine.byId(arg)
                if (d == null) Component.empty() else {
                    val v = WarSim.declareWar(level, player, d)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_RED else ChatFormatting.GRAY)
                }
            }
            "peace" -> {
                val d = RivalDoctrine.byId(arg)
                if (d == null) Component.empty() else {
                    val v = WarSim.offerPeace(level, player, d)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            "treaty" -> {
                val d = RivalDoctrine.byId(arg)
                if (d == null) Component.empty() else {
                    val v = DiplomacySim.signTradePact(level, player, d)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            "raise" -> {
                val k = RegimentKind.byId(arg)
                if (k == null) Component.empty() else {
                    val v = WarSim.raiseRegiment(level, player, k)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            "assault" -> {
                val d = RivalDoctrine.byId(arg)
                if (d == null) Component.empty() else {
                    val v = WarSim.materializeBattle(level, player, d)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.GOLD else ChatFormatting.DARK_RED)
                }
            }
            "repair" -> {
                val empires = Empires.peek(level)
                val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
                if (city == null) Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                else {
                    val v = WarSim.startRepair(level, city)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            else -> Component.empty()
        }
        openWarTable(player, feedback)
    }
}
