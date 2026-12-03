package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.abyss.AbyssData
import io.github.vaspyyy.guildmark.abyss.AbyssLayer
import io.github.vaspyyy.guildmark.abyss.AbyssSim
import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.aether.LeyLines
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.industry.FoundryCoreBlockEntity
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.industry.SkyNetworkData
import io.github.vaspyyy.guildmark.industry.SkyPortRec
import io.github.vaspyyy.guildmark.industry.SkySim
import io.github.vaspyyy.guildmark.industry.SpellCoreItem
import io.github.vaspyyy.guildmark.mill.Mills
import io.github.vaspyyy.guildmark.progression.Skill
import io.github.vaspyyy.guildmark.progression.Skills
import io.github.vaspyyy.guildmark.wonder.RiftGateRec
import io.github.vaspyyy.guildmark.wonder.WonderData
import io.github.vaspyyy.guildmark.wonder.WonderKind
import io.github.vaspyyy.guildmark.wonder.WonderSim
import io.netty.handler.codec.DecoderException
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.Heightmap
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext
import java.util.UUID
import kotlin.math.sqrt

/*
 * Networking for the four Era II–V machine consoles (Blast Foundry, Abyss Lift, Sky-Dock, Wonder Plinth).
 *
 * Server-safe: nothing here touches net.minecraft.client. The client binds the open*Hook callbacks in
 * MachineGuiClient.register(); on a dedicated server they stay null and the S2C payloads are never received.
 *
 * Every S2C snapshot carries `refreshOnly`: answers to a button press or the screen's auto-refresh only update
 * a console that is still open for the same block, so a late answer never pops a closed screen back up.
 */

private fun RegistryFriendlyByteBuf.writeComponent(c: Component) = ComponentSerialization.STREAM_CODEC.encode(this, c)
private fun RegistryFriendlyByteBuf.readComponent(): Component = ComponentSerialization.STREAM_CODEC.decode(this)

private fun RegistryFriendlyByteBuf.readCount(max: Int): Int {
    val n = readVarInt()
    if (n < 0 || n > max) throw DecoderException("Guildmark machine payload list size $n exceeds $max")
    return n
}

private fun machineType(path: String): Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, path)

// ─────────────────────────────── Civic Blast Foundry ───────────────────────────────

/** Server → client: live snapshot of one Civic Blast Foundry core. */
data class FoundrySnapPayload(
    val pos: BlockPos,
    val refreshOnly: Boolean,
    val casing: Int,
    val formed: Boolean,
    val torque: Boolean,
    val iron: Int,
    val fuel: Int,
    val shards: Int,
    val progress: Int,
    val outSteel: Int,
    val outWard: Int,
    val outStarforged: Int,
    val totalForged: Int,
    /** Socketed [io.github.vaspyyy.guildmark.magic.Spell] id, or "" for an empty socket. */
    val spellId: String,
    /** The socketed spell's school id ("sorcery" / "prayer"), or "". */
    val schoolId: String,
    val strain: Int,
    val tierId: String,
    val feedback: Component,
) : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<FoundrySnapPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<FoundrySnapPayload> = CustomPacketPayload.Type(machineType("machine_foundry_snap"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, FoundrySnapPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBlockPos(p.pos)
                buf.writeBoolean(p.refreshOnly)
                buf.writeVarInt(p.casing)
                buf.writeBoolean(p.formed)
                buf.writeBoolean(p.torque)
                buf.writeVarInt(p.iron)
                buf.writeVarInt(p.fuel)
                buf.writeVarInt(p.shards)
                buf.writeVarInt(p.progress)
                buf.writeVarInt(p.outSteel)
                buf.writeVarInt(p.outWard)
                buf.writeVarInt(p.outStarforged)
                buf.writeVarInt(p.totalForged)
                buf.writeUtf(p.spellId)
                buf.writeUtf(p.schoolId)
                buf.writeVarInt(p.strain)
                buf.writeUtf(p.tierId)
                buf.writeComponent(p.feedback)
            },
            { buf ->
                FoundrySnapPayload(
                    pos = buf.readBlockPos(),
                    refreshOnly = buf.readBoolean(),
                    casing = buf.readVarInt(),
                    formed = buf.readBoolean(),
                    torque = buf.readBoolean(),
                    iron = buf.readVarInt(),
                    fuel = buf.readVarInt(),
                    shards = buf.readVarInt(),
                    progress = buf.readVarInt(),
                    outSteel = buf.readVarInt(),
                    outWard = buf.readVarInt(),
                    outStarforged = buf.readVarInt(),
                    totalForged = buf.readVarInt(),
                    spellId = buf.readUtf(64),
                    schoolId = buf.readUtf(64),
                    strain = buf.readVarInt(),
                    tierId = buf.readUtf(64),
                    feedback = buf.readComponent(),
                )
            },
        )

        fun handle(payload: FoundrySnapPayload, context: IPayloadContext) {
            MachinePayloads.openFoundryHook?.invoke(payload)
        }
    }
}

/** Client → server: a button pressed on the Foundry console (`refresh`, `feed_iron`, `feed_coal`, `feed_shard`, `collect`, `eject`). */
data class FoundryActionPayload(val pos: BlockPos, val action: String, val arg: String = "") : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<FoundryActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<FoundryActionPayload> = CustomPacketPayload.Type(machineType("machine_foundry_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, FoundryActionPayload> = StreamCodec.of(
            { buf, p -> buf.writeBlockPos(p.pos); buf.writeUtf(p.action, 32); buf.writeUtf(p.arg, 64) },
            { buf -> FoundryActionPayload(buf.readBlockPos(), buf.readUtf(32), buf.readUtf(64)) },
        )

        fun handle(payload: FoundryActionPayload, context: IPayloadContext) {
            val player = context.player() as? ServerPlayer ?: return
            MachinePayloads.handleFoundry(player, payload.pos, payload.action, payload.arg)
        }
    }
}

// ─────────────────────────────── Abyssal Lift-Shaft ───────────────────────────────

/** Server → client: the Stratified Abyss depth chart as seen from one Abyss Lift. */
data class AbyssSnapPayload(
    val pos: BlockPos,
    val refreshOnly: Boolean,
    /** The lift stands inside an Abyss vault (y < -20): only Ascend works there. */
    val underground: Boolean,
    val unlockedLayer: Int,
    val layers: List<LayerRow>,
    /** NPC Expedition Companies this player still has out in the Abyss. */
    val activeCompanies: Int,
    val hasCity: Boolean,
    val cityName: String,
    val treasury: Int,
    /** Founder of the city the treasury actions would charge (or creative). */
    val mayCommand: Boolean,
    val creative: Boolean,
    val feedback: Component,
) : CustomPacketPayload {

    data class LayerRow(
        val depth: Int,
        val id: String,
        val hasFob: Boolean,
        val fobCost: Int,
        val storedDeepIron: Int,
        val storedVoidstone: Int,
        val dailyDeepIron: Int,
        val dailyVoidstone: Int,
        val companyCost: Int,
        val companiesOut: Int,
        val guardians: Int,
    )

    override fun type(): CustomPacketPayload.Type<AbyssSnapPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<AbyssSnapPayload> = CustomPacketPayload.Type(machineType("machine_abyss_snap"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, AbyssSnapPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBlockPos(p.pos)
                buf.writeBoolean(p.refreshOnly)
                buf.writeBoolean(p.underground)
                buf.writeVarInt(p.unlockedLayer)
                buf.writeVarInt(p.layers.size)
                for (l in p.layers) {
                    buf.writeVarInt(l.depth)
                    buf.writeUtf(l.id)
                    buf.writeBoolean(l.hasFob)
                    buf.writeVarInt(l.fobCost)
                    buf.writeVarInt(l.storedDeepIron)
                    buf.writeVarInt(l.storedVoidstone)
                    buf.writeVarInt(l.dailyDeepIron)
                    buf.writeVarInt(l.dailyVoidstone)
                    buf.writeVarInt(l.companyCost)
                    buf.writeVarInt(l.companiesOut)
                    buf.writeVarInt(l.guardians)
                }
                buf.writeVarInt(p.activeCompanies)
                buf.writeBoolean(p.hasCity)
                buf.writeUtf(p.cityName)
                buf.writeVarInt(p.treasury)
                buf.writeBoolean(p.mayCommand)
                buf.writeBoolean(p.creative)
                buf.writeComponent(p.feedback)
            },
            { buf ->
                val pos = buf.readBlockPos()
                val refreshOnly = buf.readBoolean()
                val underground = buf.readBoolean()
                val unlocked = buf.readVarInt()
                val layers = List(buf.readCount(8)) {
                    LayerRow(
                        depth = buf.readVarInt(),
                        id = buf.readUtf(64),
                        hasFob = buf.readBoolean(),
                        fobCost = buf.readVarInt(),
                        storedDeepIron = buf.readVarInt(),
                        storedVoidstone = buf.readVarInt(),
                        dailyDeepIron = buf.readVarInt(),
                        dailyVoidstone = buf.readVarInt(),
                        companyCost = buf.readVarInt(),
                        companiesOut = buf.readVarInt(),
                        guardians = buf.readVarInt(),
                    )
                }
                AbyssSnapPayload(
                    pos, refreshOnly, underground, unlocked, layers,
                    activeCompanies = buf.readVarInt(),
                    hasCity = buf.readBoolean(),
                    cityName = buf.readUtf(),
                    treasury = buf.readVarInt(),
                    mayCommand = buf.readBoolean(),
                    creative = buf.readBoolean(),
                    feedback = buf.readComponent(),
                )
            },
        )

        fun handle(payload: AbyssSnapPayload, context: IPayloadContext) {
            MachinePayloads.openAbyssHook?.invoke(payload)
        }
    }
}

/** Client → server: `refresh`, `delve`/`fob`/`company` (arg = layer 1..5), `collect`, `ascend`. */
data class AbyssActionPayload(val pos: BlockPos, val action: String, val arg: String = "") : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<AbyssActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<AbyssActionPayload> = CustomPacketPayload.Type(machineType("machine_abyss_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, AbyssActionPayload> = StreamCodec.of(
            { buf, p -> buf.writeBlockPos(p.pos); buf.writeUtf(p.action, 32); buf.writeUtf(p.arg, 64) },
            { buf -> AbyssActionPayload(buf.readBlockPos(), buf.readUtf(32), buf.readUtf(64)) },
        )

        fun handle(payload: AbyssActionPayload, context: IPayloadContext) {
            val player = context.player() as? ServerPlayer ?: return
            MachinePayloads.handleAbyss(player, payload.pos, payload.action, payload.arg)
        }
    }
}

// ─────────────────────────────── Imperial Sky-Dock ───────────────────────────────

/** Server → client: the Sky-Dock terminal (routes, frontier fleet, treasury). */
data class SkyDockSnapPayload(
    val pos: BlockPos,
    val refreshOnly: Boolean,
    val originId: Int,
    val originName: String,
    val originHighAlt: Boolean,
    /** Every other registered Sky-Dock, nearest first. */
    val ports: List<PortRow>,
    /** This player's Outer-Sea Frontier expeditions still aloft. */
    val expeditions: List<ExpeditionRow>,
    val hasCity: Boolean,
    val cityName: String,
    val treasury: Int,
    val mayCommand: Boolean,
    val creative: Boolean,
    /** True once a server-side [MachinePayloads.launchAirshipHook] is bound. */
    val canLaunchAirship: Boolean,
    val feedback: Component,
) : CustomPacketPayload {

    data class PortRow(val id: Int, val name: String, val x: Int, val y: Int, val z: Int, val distance: Int, val highAlt: Boolean)
    data class ExpeditionRow(val id: Int, val tier: Int, val daysLeft: Int)

    override fun type(): CustomPacketPayload.Type<SkyDockSnapPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SkyDockSnapPayload> = CustomPacketPayload.Type(machineType("machine_skydock_snap"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SkyDockSnapPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBlockPos(p.pos)
                buf.writeBoolean(p.refreshOnly)
                buf.writeVarInt(p.originId)
                buf.writeUtf(p.originName)
                buf.writeBoolean(p.originHighAlt)
                buf.writeVarInt(p.ports.size)
                for (r in p.ports) {
                    buf.writeVarInt(r.id); buf.writeUtf(r.name)
                    buf.writeVarInt(r.x); buf.writeVarInt(r.y); buf.writeVarInt(r.z)
                    buf.writeVarInt(r.distance); buf.writeBoolean(r.highAlt)
                }
                buf.writeVarInt(p.expeditions.size)
                for (e in p.expeditions) {
                    buf.writeVarInt(e.id); buf.writeVarInt(e.tier); buf.writeVarInt(e.daysLeft)
                }
                buf.writeBoolean(p.hasCity)
                buf.writeUtf(p.cityName)
                buf.writeVarInt(p.treasury)
                buf.writeBoolean(p.mayCommand)
                buf.writeBoolean(p.creative)
                buf.writeBoolean(p.canLaunchAirship)
                buf.writeComponent(p.feedback)
            },
            { buf ->
                val pos = buf.readBlockPos()
                val refreshOnly = buf.readBoolean()
                val originId = buf.readVarInt()
                val originName = buf.readUtf()
                val originHigh = buf.readBoolean()
                val ports = List(buf.readCount(MachinePayloads.MAX_LIST)) {
                    PortRow(
                        buf.readVarInt(), buf.readUtf(),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readBoolean(),
                    )
                }
                val exps = List(buf.readCount(MachinePayloads.MAX_LIST)) {
                    ExpeditionRow(buf.readVarInt(), buf.readVarInt(), buf.readVarInt())
                }
                SkyDockSnapPayload(
                    pos, refreshOnly, originId, originName, originHigh, ports, exps,
                    hasCity = buf.readBoolean(),
                    cityName = buf.readUtf(),
                    treasury = buf.readVarInt(),
                    mayCommand = buf.readBoolean(),
                    creative = buf.readBoolean(),
                    canLaunchAirship = buf.readBoolean(),
                    feedback = buf.readComponent(),
                )
            },
        )

        fun handle(payload: SkyDockSnapPayload, context: IPayloadContext) {
            MachinePayloads.openSkyDockHook?.invoke(payload)
        }
    }
}

/** Client → server: `refresh`, `board` (arg = destination port id), `expedition` (arg = tier 1..3), `launch`. */
data class SkyDockActionPayload(val pos: BlockPos, val action: String, val arg: String = "") : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<SkyDockActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<SkyDockActionPayload> = CustomPacketPayload.Type(machineType("machine_skydock_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, SkyDockActionPayload> = StreamCodec.of(
            { buf, p -> buf.writeBlockPos(p.pos); buf.writeUtf(p.action, 32); buf.writeUtf(p.arg, 64) },
            { buf -> SkyDockActionPayload(buf.readBlockPos(), buf.readUtf(32), buf.readUtf(64)) },
        )

        fun handle(payload: SkyDockActionPayload, context: IPayloadContext) {
            val player = context.player() as? ServerPlayer ?: return
            MachinePayloads.handleSkyDock(player, payload.pos, payload.action, payload.arg)
        }
    }
}

// ─────────────────────────────── Era V Wonder Plinth ───────────────────────────────

/** Server → client: the Era V Sovereign Console (Wonders, Continental Grid & Rift-Gates, Convergence Crisis). */
data class WonderSnapPayload(
    val pos: BlockPos,
    val refreshOnly: Boolean,
    val hasCity: Boolean,
    val cityName: String,
    val treasury: Int,
    val mayCommand: Boolean,
    val creative: Boolean,
    /** The [WonderKind] id anchored on this very plinth, or "". */
    val plinthKindId: String,
    val plinthPercent: Int,
    val plinthCompleted: Boolean,
    val wonders: List<WonderRow>,
    val gridMW: Int,
    val reactors: Int,
    val completedWonders: Int,
    val leyStrength: Int,
    val gates: List<GateRow>,
    /** The Rift-Gate nearest the player within 32 blocks (the one Link and Jump use), or -1. */
    val localGateId: Int,
    val crisisActive: Boolean,
    val crisisPhase: Int,
    val crisisCity: String,
    val crisisProgress: Int,
    val crisisVictories: Int,
    val feedback: Component,
) : CustomPacketPayload {

    data class WonderRow(
        val id: String,
        val cost: Int,
        val gridMW: Int,
        val dividend: Int,
        val strainScrub: Double,
        val warPower: Int,
        /** One of this kind is rising somewhere in the empire right now. */
        val building: Boolean,
        val builtCount: Int,
        val percent: Int,
        /** Anchor of the rising (or latest completed) wonder of this kind, if any. */
        val anchor: BlockPos?,
        val anchorCity: String,
    )

    data class GateRow(val id: Int, val name: String, val x: Int, val y: Int, val z: Int, val linkedId: Int, val linkedName: String)

    override fun type(): CustomPacketPayload.Type<WonderSnapPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<WonderSnapPayload> = CustomPacketPayload.Type(machineType("machine_wonder_snap"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, WonderSnapPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBlockPos(p.pos)
                buf.writeBoolean(p.refreshOnly)
                buf.writeBoolean(p.hasCity)
                buf.writeUtf(p.cityName)
                buf.writeVarInt(p.treasury)
                buf.writeBoolean(p.mayCommand)
                buf.writeBoolean(p.creative)
                buf.writeUtf(p.plinthKindId)
                buf.writeVarInt(p.plinthPercent)
                buf.writeBoolean(p.plinthCompleted)
                buf.writeVarInt(p.wonders.size)
                for (w in p.wonders) {
                    buf.writeUtf(w.id)
                    buf.writeVarInt(w.cost); buf.writeVarInt(w.gridMW); buf.writeVarInt(w.dividend)
                    buf.writeDouble(w.strainScrub); buf.writeVarInt(w.warPower)
                    buf.writeBoolean(w.building); buf.writeVarInt(w.builtCount); buf.writeVarInt(w.percent)
                    buf.writeBoolean(w.anchor != null)
                    if (w.anchor != null) buf.writeBlockPos(w.anchor)
                    buf.writeUtf(w.anchorCity)
                }
                buf.writeVarInt(p.gridMW)
                buf.writeVarInt(p.reactors)
                buf.writeVarInt(p.completedWonders)
                buf.writeVarInt(p.leyStrength)
                buf.writeVarInt(p.gates.size)
                for (g in p.gates) {
                    buf.writeVarInt(g.id); buf.writeUtf(g.name)
                    buf.writeVarInt(g.x); buf.writeVarInt(g.y); buf.writeVarInt(g.z)
                    buf.writeVarInt(g.linkedId); buf.writeUtf(g.linkedName)
                }
                buf.writeVarInt(p.localGateId)
                buf.writeBoolean(p.crisisActive)
                buf.writeVarInt(p.crisisPhase)
                buf.writeUtf(p.crisisCity)
                buf.writeVarInt(p.crisisProgress)
                buf.writeVarInt(p.crisisVictories)
                buf.writeComponent(p.feedback)
            },
            { buf ->
                val pos = buf.readBlockPos()
                val refreshOnly = buf.readBoolean()
                val hasCity = buf.readBoolean()
                val cityName = buf.readUtf()
                val treasury = buf.readVarInt()
                val mayCommand = buf.readBoolean()
                val creative = buf.readBoolean()
                val plinthKind = buf.readUtf(64)
                val plinthPct = buf.readVarInt()
                val plinthDone = buf.readBoolean()
                val wonders = List(buf.readCount(16)) {
                    WonderRow(
                        id = buf.readUtf(64),
                        cost = buf.readVarInt(),
                        gridMW = buf.readVarInt(),
                        dividend = buf.readVarInt(),
                        strainScrub = buf.readDouble(),
                        warPower = buf.readVarInt(),
                        building = buf.readBoolean(),
                        builtCount = buf.readVarInt(),
                        percent = buf.readVarInt(),
                        anchor = if (buf.readBoolean()) buf.readBlockPos() else null,
                        anchorCity = buf.readUtf(),
                    )
                }
                val gridMW = buf.readVarInt()
                val reactors = buf.readVarInt()
                val completed = buf.readVarInt()
                val ley = buf.readVarInt()
                val gates = List(buf.readCount(MachinePayloads.MAX_LIST)) {
                    GateRow(
                        buf.readVarInt(), buf.readUtf(),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readUtf(),
                    )
                }
                WonderSnapPayload(
                    pos, refreshOnly, hasCity, cityName, treasury, mayCommand, creative,
                    plinthKind, plinthPct, plinthDone, wonders, gridMW, reactors, completed, ley, gates,
                    localGateId = buf.readVarInt(),
                    crisisActive = buf.readBoolean(),
                    crisisPhase = buf.readVarInt(),
                    crisisCity = buf.readUtf(),
                    crisisProgress = buf.readVarInt(),
                    crisisVictories = buf.readVarInt(),
                    feedback = buf.readComponent(),
                )
            },
        )

        fun handle(payload: WonderSnapPayload, context: IPayloadContext) {
            MachinePayloads.openWonderHook?.invoke(payload)
        }
    }
}

/**
 * Client → server: `refresh`, `commission` (arg = [WonderKind] id), `link` / `jump` (arg = Rift-Gate id),
 * `crisis_trigger`, `rally`.
 */
data class WonderActionPayload(val pos: BlockPos, val action: String, val arg: String = "") : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<WonderActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<WonderActionPayload> = CustomPacketPayload.Type(machineType("machine_wonder_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, WonderActionPayload> = StreamCodec.of(
            { buf, p -> buf.writeBlockPos(p.pos); buf.writeUtf(p.action, 32); buf.writeUtf(p.arg, 64) },
            { buf -> WonderActionPayload(buf.readBlockPos(), buf.readUtf(32), buf.readUtf(64)) },
        )

        fun handle(payload: WonderActionPayload, context: IPayloadContext) {
            val player = context.player() as? ServerPlayer ?: return
            MachinePayloads.handleWonder(player, payload.pos, payload.action, payload.arg)
        }
    }
}

// ─────────────────────────────── Server logic ───────────────────────────────

object MachinePayloads {
    /** How far (in blocks) a player may stand from the machine to use its console. */
    const val REACH = 12

    /** Casing blocks a Foundry needs around its core to form (FoundryCoreBlockEntity.validateCasing). */
    const val FOUNDRY_CASING_NEEDED = 10

    /** Highest stock the Foundry crucible holds per input (FoundryCoreBlockEntity.feed). */
    const val FOUNDRY_STOCK_CAP = 64

    /** Outer-Sea Frontier expedition costs for tiers 1..3, as charged by [SkySim.dispatchFrontier]. */
    val FRONTIER_COSTS: List<Int> = listOf(90, 180, 320)

    /** Treasury Marks a returning Frontier expedition of tier t pays: 80 * t (SkySim.deliverFrontierSpoils). */
    const val FRONTIER_MARKS_PER_TIER = 80

    /** An NPC Abyss Company costs 100 Marks per layer depth ([AbyssSim.dispatchCompany]). */
    const val COMPANY_COST_PER_LAYER = 100

    /** Rift-Gates within this many blocks of the player count as "the gate here" (WonderSim.linkGate). */
    const val RIFT_LOCAL_RANGE = 32

    /** Seconds between two Ward-Golem rallies from the console, per player. */
    const val RALLY_COOLDOWN_SECONDS = 30

    /** Upper bound on the port / gate / expedition lists in one snapshot. */
    const val MAX_LIST = 128

    // Client hooks: bound by MachineGuiClient.register() on the physical client only.
    var openFoundryHook: ((FoundrySnapPayload) -> Unit)? = null
    var openAbyssHook: ((AbyssSnapPayload) -> Unit)? = null
    var openSkyDockHook: ((SkyDockSnapPayload) -> Unit)? = null
    var openWonderHook: ((WonderSnapPayload) -> Unit)? = null

    /**
     * Server hook for the Sky-Dock's "Launch Rideable Airship" button. Unbound (null) until an airship entity
     * exists; the button stays disabled with an explanatory tooltip while it is null.
     */
    var launchAirshipHook: ((ServerLevel, ServerPlayer, BlockPos) -> Unit)? = null

    private val FOUNDRY_CASING: Set<Block> = setOf(
        Blocks.STONE_BRICKS, Blocks.CRACKED_STONE_BRICKS, Blocks.CHISELED_STONE_BRICKS,
        Blocks.DEEPSLATE_BRICKS, Blocks.DEEPSLATE_TILES, Blocks.BRICKS,
        Blocks.IRON_BLOCK, Blocks.COBBLESTONE, Blocks.POLISHED_BLACKSTONE_BRICKS,
    )

    private val lastAction = HashMap<UUID, Long>()
    private val lastRefresh = HashMap<UUID, Long>()

    fun register(event: RegisterPayloadHandlersEvent) {
        event.registrar("1")
            .playToClient(FoundrySnapPayload.TYPE, FoundrySnapPayload.STREAM_CODEC, FoundrySnapPayload::handle)
            .playToServer(FoundryActionPayload.TYPE, FoundryActionPayload.STREAM_CODEC, FoundryActionPayload::handle)
            .playToClient(AbyssSnapPayload.TYPE, AbyssSnapPayload.STREAM_CODEC, AbyssSnapPayload::handle)
            .playToServer(AbyssActionPayload.TYPE, AbyssActionPayload.STREAM_CODEC, AbyssActionPayload::handle)
            .playToClient(SkyDockSnapPayload.TYPE, SkyDockSnapPayload.STREAM_CODEC, SkyDockSnapPayload::handle)
            .playToServer(SkyDockActionPayload.TYPE, SkyDockActionPayload.STREAM_CODEC, SkyDockActionPayload::handle)
            .playToClient(WonderSnapPayload.TYPE, WonderSnapPayload.STREAM_CODEC, WonderSnapPayload::handle)
            .playToServer(WonderActionPayload.TYPE, WonderActionPayload.STREAM_CODEC, WonderActionPayload::handle)
    }

    // ───────────── shared guards ─────────────

    private fun inReach(player: ServerPlayer, pos: BlockPos): Boolean =
        player.isAlive && player.level().isLoaded(pos) && player.blockPosition().distSqr(pos) <= (REACH * REACH).toDouble()

    /** Drops spam: one refresh per 10 ticks and one real action per 4 ticks per player. */
    private fun throttle(player: ServerPlayer, action: String): Boolean {
        val now = player.level().gameTime
        val map = if (action == "refresh") lastRefresh else lastAction
        val gap = if (action == "refresh") 10L else 4L
        val last = map[player.uuid]
        if (last != null && now - last in 0L until gap) return false
        map[player.uuid] = now
        return true
    }

    /** The city whose treasury a machine action charges, resolved exactly like AbyssSim / SkySim / WonderSim do. */
    private fun cityFor(level: ServerLevel, player: ServerPlayer, at: BlockPos = player.blockPosition()): CharterCity? {
        val empires = Empires.peek(level) ?: return null
        return empires.at(at) ?: empires.ownedBy(player.uuid).firstOrNull()
    }

    private fun mayCommand(player: ServerPlayer, city: CharterCity?): Boolean =
        city != null && (city.founder == player.uuid || player.isCreative)

    /** Null when [player] may spend [city]'s treasury, otherwise the refusal to show. */
    private fun founderRefusal(player: ServerPlayer, city: CharterCity?): Component? = when {
        city == null -> bad(Component.translatable("message.guildmark.empire.not_in_city"))
        !mayCommand(player, city) -> bad(Component.translatable("message.guildmark.empire.not_founder", city.name))
        else -> null
    }

    private fun good(c: Component): Component = c.copy().withStyle(ChatFormatting.DARK_GREEN)
    private fun bad(c: Component): Component = c.copy().withStyle(ChatFormatting.DARK_RED)
    private fun verdict(v: CivicLegitimacy.Verdict): Component = if (v.ok) good(v.message) else bad(v.message)

    private fun give(player: ServerPlayer, item: Item, amount: Int) {
        var left = amount
        while (left > 0) {
            val n = left.coerceAtMost(64)
            player.inventory.placeItemBackInInventory(ItemStack(item, n), Prediction.SERVER_ONLY)
            left -= n
        }
    }

    // ───────────── Foundry ─────────────

    /** Opens (or, with [refreshOnly], refreshes) the Blast Foundry console at [pos] for [player]. */
    fun openFoundry(player: ServerPlayer, pos: BlockPos, feedback: Component = Component.empty(), refreshOnly: Boolean = false) {
        val level = player.level()
        val be = level.getBlockEntity(pos) as? FoundryCoreBlockEntity ?: return
        val casing = foundryCasing(level, pos)
        val spell = be.socketedSpell
        val strain = AetherData.strainAt(level, pos)
        PacketDistributor.sendToPlayer(
            player,
            FoundrySnapPayload(
                pos = pos,
                refreshOnly = refreshOnly,
                casing = casing,
                formed = casing >= FOUNDRY_CASING_NEEDED,
                torque = foundryTorque(level, pos),
                iron = be.ironStock,
                fuel = be.fuelStock,
                shards = be.aetherStock,
                progress = be.progress.toInt().coerceIn(0, 100),
                outSteel = be.outSteel,
                outWard = be.outWard,
                outStarforged = be.outStarforged,
                totalForged = be.totalForged,
                spellId = spell?.id ?: "",
                schoolId = spell?.school?.id ?: "",
                strain = strain.toInt().coerceIn(0, 100),
                tierId = AetherTier.of(strain).id,
                feedback = feedback,
            ),
        )
    }

    fun handleFoundry(player: ServerPlayer, pos: BlockPos, action: String, arg: String) {
        if (!throttle(player, action) || !inReach(player, pos)) return
        val level = player.level()
        val be = level.getBlockEntity(pos) as? FoundryCoreBlockEntity ?: return
        val feedback: Component = when (action) {
            "refresh" -> Component.empty()
            "feed_iron" -> feedFoundry(level, player, be, pos, "iron") { it.`is`(Items.IRON_INGOT) || it.`is`(Items.RAW_IRON) }
            "feed_coal" -> feedFoundry(level, player, be, pos, "coal") { it.`is`(Items.COAL) || it.`is`(Items.CHARCOAL) }
            "feed_shard" -> feedFoundry(level, player, be, pos, "shard") { it.`is`(IndustryRegistry.AETHER_SHARD.get()) }
            "collect" -> {
                val collected = be.collectOutputs(player)
                if (collected > 0) {
                    Skills.gain(player, Skill.SMITHING, collected * 6.0)
                    level.playSound(null, pos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.5f, 1.2f)
                    Component.translatable("message.guildmark.industry.collected", collected).withStyle(ChatFormatting.GOLD)
                } else {
                    bad(Component.translatable("gui.guildmark.machine.foundry.nothing_forged"))
                }
            }
            "eject" -> {
                val removed = be.socketedSpell
                if (removed == null) {
                    bad(Component.translatable("gui.guildmark.machine.foundry.socket_empty"))
                } else {
                    be.socketedSpell = null
                    be.setChanged()
                    player.inventory.placeItemBackInInventory(SpellCoreItem.of(removed), Prediction.SERVER_ONLY)
                    level.playSound(null, pos, SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 0.7f, 1.0f)
                    Component.translatable("message.guildmark.industry.unsocketed", removed.title).withStyle(ChatFormatting.GOLD)
                }
            }
            else -> return
        }
        openFoundry(player, pos, feedback, refreshOnly = true)
    }

    /** Pours every matching stack from the player's pack into the crucible through the core's own [FoundryCoreBlockEntity.feed]. */
    private fun feedFoundry(
        level: ServerLevel,
        player: ServerPlayer,
        be: FoundryCoreBlockEntity,
        pos: BlockPos,
        what: String,
        accepts: (ItemStack) -> Boolean,
    ): Component {
        val stock = when (what) {
            "iron" -> be.ironStock
            "coal" -> be.fuelStock
            else -> be.aetherStock
        }
        if (stock >= FOUNDRY_STOCK_CAP) return bad(Component.translatable("gui.guildmark.machine.foundry.full"))
        val inv = player.inventory
        var loaded = 0
        for (slot in 0 until inv.containerSize) {
            val stack = inv.getItem(slot)
            if (stack.isEmpty || !accepts(stack)) continue
            val took = be.feed(stack, true, player.isCreative)
            if (took <= 0) break
            loaded += took
        }
        if (loaded <= 0) return bad(Component.translatable("gui.guildmark.machine.foundry.none_$what"))
        inv.setChanged()
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.6f, 0.9f)
        return good(Component.translatable("message.guildmark.industry.loaded", be.ironStock, be.fuelStock, be.aetherStock))
    }

    /** Live casing count around the core; mirrors the private FoundryCoreBlockEntity.validateCasing / isCasing. */
    private fun foundryCasing(level: ServerLevel, center: BlockPos): Int {
        var casing = 0
        val m = BlockPos.MutableBlockPos()
        for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
            if (dx == 0 && dy == 0 && dz == 0) continue
            m.set(center.x + dx, center.y + dy, center.z + dz)
            if (level.getBlockState(m).block in FOUNDRY_CASING) casing++
        }
        return casing
    }

    /** Mechanical torque; mirrors the private FoundryCoreBlockEntity.checkTorque. */
    private fun foundryTorque(level: ServerLevel, center: BlockPos): Boolean {
        if (Mills.near(level, center) != null) return true
        for (dir in Direction.entries) {
            val adj = center.relative(dir)
            val st = level.getBlockState(adj)
            if (st.`is`(IndustryRegistry.LEY_TAP.get())) return true
            if (st.`is`(IndustryRegistry.POWER_AXLE.get())) {
                if (adj.y >= 88) return true
                for (wDir in Direction.Plane.HORIZONTAL) {
                    if (level.getFluidState(adj.relative(wDir)).isSource || level.getFluidState(adj.below().relative(wDir)).isSource) {
                        return true
                    }
                }
            }
        }
        return false
    }

    // ───────────── Abyss Lift ─────────────

    /** Opens (or refreshes) the Abyssal depth chart for the lift at [pos]. */
    fun openAbyss(player: ServerPlayer, pos: BlockPos, feedback: Component = Component.empty(), refreshOnly: Boolean = false) {
        val level = player.level()
        if (!level.getBlockState(pos).`is`(IndustryRegistry.ABYSS_LIFT.get())) return
        val data = AbyssData.peek(level)
        val unlocked = data?.unlockedLayer ?: 1
        val rows = AbyssLayer.entries.map { layer ->
            val fob = data?.fobFor(layer.depth)
            AbyssSnapPayload.LayerRow(
                depth = layer.depth,
                id = layer.id,
                hasFob = fob != null,
                fobCost = layer.fobCostMarks,
                storedDeepIron = fob?.storedDeepIron ?: 0,
                storedVoidstone = fob?.storedVoidstone ?: 0,
                dailyDeepIron = layer.dailyDeepIron,
                dailyVoidstone = layer.dailyVoidstone,
                companyCost = COMPANY_COST_PER_LAYER * layer.depth,
                companiesOut = data?.companies?.count { it.layer == layer.depth && it.owner == player.uuid } ?: 0,
                guardians = layer.guardianCount,
            )
        }
        val city = cityFor(level, player)
        PacketDistributor.sendToPlayer(
            player,
            AbyssSnapPayload(
                pos = pos,
                refreshOnly = refreshOnly,
                underground = pos.y < -20,
                unlockedLayer = unlocked,
                layers = rows,
                activeCompanies = data?.companies?.count { it.owner == player.uuid } ?: 0,
                hasCity = city != null,
                cityName = city?.name ?: "",
                treasury = city?.treasury ?: 0,
                mayCommand = mayCommand(player, city),
                creative = player.isCreative,
                feedback = feedback,
            ),
        )
    }

    fun handleAbyss(player: ServerPlayer, pos: BlockPos, action: String, arg: String) {
        if (!throttle(player, action) || !inReach(player, pos)) return
        val level = player.level()
        if (!level.getBlockState(pos).`is`(IndustryRegistry.ABYSS_LIFT.get())) return
        val underground = pos.y < -20
        val layer = arg.toIntOrNull()?.takeIf { it in 1..5 }
        val feedback: Component = when (action) {
            "refresh" -> Component.empty()
            "delve" -> {
                // The client closes its console on Delve; a refusal reopens it with the reason.
                val refusal = if (underground) {
                    bad(Component.translatable("gui.guildmark.machine.abyss.surface_only"))
                } else if (layer == null) {
                    bad(Component.translatable("message.guildmark.abyss.bad_layer"))
                } else {
                    val v = AbyssSim.delve(level, player, pos, layer)
                    if (v.ok) {
                        player.sendSystemMessage(v.message.copy().withStyle(ChatFormatting.LIGHT_PURPLE))
                        return
                    }
                    bad(v.message)
                }
                openAbyss(player, pos, refusal, refreshOnly = false)
                return
            }
            "ascend" -> {
                // The client closes its console on Ascend; a refusal reopens it with the reason.
                if (!underground) {
                    openAbyss(player, pos, bad(Component.translatable("gui.guildmark.machine.abyss.underground_only")), refreshOnly = false)
                    return
                }
                if (!AbyssSim.ascend(level, player)) {
                    // The surface anchor is only remembered until a restart: climb straight up instead of stranding the player.
                    val x = player.blockX
                    val z = player.blockZ
                    val top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
                    player.teleportTo(level, x + 0.5, top.toDouble(), z + 0.5, emptySet(), player.yRot, player.xRot, false)
                    level.playSound(null, BlockPos(x, top, z), SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.9f, 0.9f)
                    player.sendOverlayMessage(
                        Component.translatable("gui.guildmark.machine.abyss.ascend_fallback").withStyle(ChatFormatting.GOLD),
                    )
                }
                return
            }
            "fob" -> {
                val data = AbyssData.get(level)
                val city = cityFor(level, player)
                when {
                    underground -> bad(Component.translatable("gui.guildmark.machine.abyss.surface_only"))
                    layer == null -> bad(Component.translatable("message.guildmark.abyss.bad_layer"))
                    data.fobFor(layer) != null -> bad(Component.translatable("gui.guildmark.machine.abyss.fob_exists", layer))
                    else -> founderRefusal(player, city) ?: verdict(AbyssSim.establishFob(level, player, layer, pos))
                }
            }
            "company" -> {
                val data = AbyssData.get(level)
                val city = cityFor(level, player)
                when {
                    underground -> bad(Component.translatable("gui.guildmark.machine.abyss.surface_only"))
                    layer == null -> bad(Component.translatable("message.guildmark.abyss.bad_layer"))
                    layer > data.unlockedLayer && !player.isCreative ->
                        bad(Component.translatable("message.guildmark.abyss.locked", layer, data.unlockedLayer))
                    else -> founderRefusal(player, city) ?: verdict(AbyssSim.dispatchCompany(level, player, layer))
                }
            }
            "collect" -> if (underground) bad(Component.translatable("gui.guildmark.machine.abyss.surface_only")) else collectHoist(level, player)
            else -> return
        }
        openAbyss(player, pos, feedback, refreshOnly = true)
    }

    /**
     * Hands over all Deep-Iron & Voidstone the FOBs have hoisted, in full stacks. Mirrors AbyssSim.collectHoist,
     * which clamps each payout to 64 while emptying every FOB (more than 64 across FOBs would be lost).
     */
    private fun collectHoist(level: ServerLevel, player: ServerPlayer): Component {
        val data = AbyssData.peek(level) ?: return bad(Component.translatable("gui.guildmark.machine.abyss.hoist_empty"))
        var iron = 0
        var voidstone = 0
        for (fob in data.fobs) {
            iron += fob.storedDeepIron
            voidstone += fob.storedVoidstone
            fob.storedDeepIron = 0
            fob.storedVoidstone = 0
        }
        if (iron + voidstone == 0) return bad(Component.translatable("gui.guildmark.machine.abyss.hoist_empty"))
        data.changed()
        give(player, IndustryRegistry.DEEP_IRON.get(), iron)
        give(player, IndustryRegistry.VOIDSTONE.get(), voidstone)
        level.playSound(null, player.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 0.9f, 1.1f)
        return Component.translatable("message.guildmark.abyss.hoist_collected", iron, voidstone).withStyle(ChatFormatting.DARK_PURPLE)
    }

    // ───────────── Sky-Dock ─────────────

    /** Opens (or refreshes) the Sky-Dock terminal at [pos], registering the port the same way the block does. */
    fun openSkyDock(player: ServerPlayer, pos: BlockPos, feedback: Component = Component.empty(), refreshOnly: Boolean = false) {
        val level = player.level()
        if (!level.getBlockState(pos).`is`(IndustryRegistry.SKY_DOCK.get())) return
        val sky = SkyNetworkData.get(level)
        val origin = sky.portAt(pos) ?: sky.addPort("SkyPort-${sky.nextPortId}", Empires.cityAt(level, pos)?.id ?: -1, pos)
        val today = VillageBoards.day(level)
        val ports = sky.ports.asSequence()
            .filter { it.id != origin.id }
            .map {
                SkyDockSnapPayload.PortRow(
                    it.id, it.name, it.pos.x, it.pos.y, it.pos.z,
                    sqrt(it.pos.distSqr(origin.pos)).toInt(), it.highAltitude,
                )
            }
            .sortedBy { it.distance }
            .take(MAX_LIST)
            .toList()
        val exps = sky.expeditions.asSequence()
            .filter { it.owner == player.uuid }
            .map { SkyDockSnapPayload.ExpeditionRow(it.id, it.tier, (it.returnDay - today).coerceIn(0L, 99L).toInt()) }
            .sortedBy { it.daysLeft }
            .take(MAX_LIST)
            .toList()
        val city = cityFor(level, player)
        PacketDistributor.sendToPlayer(
            player,
            SkyDockSnapPayload(
                pos = pos,
                refreshOnly = refreshOnly,
                originId = origin.id,
                originName = origin.name,
                originHighAlt = origin.highAltitude,
                ports = ports,
                expeditions = exps,
                hasCity = city != null,
                cityName = city?.name ?: "",
                treasury = city?.treasury ?: 0,
                mayCommand = mayCommand(player, city),
                creative = player.isCreative,
                canLaunchAirship = launchAirshipHook != null,
                feedback = feedback,
            ),
        )
    }

    fun handleSkyDock(player: ServerPlayer, pos: BlockPos, action: String, arg: String) {
        if (!throttle(player, action) || !inReach(player, pos)) return
        val level = player.level()
        if (!level.getBlockState(pos).`is`(IndustryRegistry.SKY_DOCK.get())) return
        val feedback: Component = when (action) {
            "refresh" -> Component.empty()
            "board" -> {
                // The client closes its console on boarding; a refusal reopens it with the reason.
                val sky = SkyNetworkData.peek(level)
                val origin = sky?.portAt(pos)
                val dest = sky?.ports?.firstOrNull { it.id == arg.toIntOrNull() }
                if (origin == null || dest == null || dest.id == origin.id) {
                    openSkyDock(player, pos, bad(Component.translatable("gui.guildmark.machine.sky.route_gone")), refreshOnly = false)
                } else {
                    flyAirship(level, player, origin, dest)
                }
                return
            }
            "expedition" -> {
                val tier = arg.toIntOrNull()
                if (tier == null || tier !in 1..3) return
                founderRefusal(player, cityFor(level, player)) ?: verdict(SkySim.dispatchFrontier(level, player, tier))
            }
            "launch" -> {
                // The client closes its console on launch; without a bound hook it reopens with the reason.
                val hook = launchAirshipHook
                if (hook == null) {
                    openSkyDock(player, pos, bad(Component.translatable("gui.guildmark.machine.sky.launch_unavailable")), refreshOnly = false)
                } else {
                    hook(level, player, pos)
                }
                return
            }
            else -> return
        }
        openSkyDock(player, pos, feedback, refreshOnly = true)
    }

    /** Airship Express to a chosen port: the same departure, landing, sounds and message as SkySim.boardAirship. */
    private fun flyAirship(level: ServerLevel, player: ServerPlayer, origin: SkyPortRec, dest: SkyPortRec) {
        level.sendParticles(ParticleTypes.CLOUD, origin.pos.x + 0.5, origin.pos.y + 1.5, origin.pos.z + 0.5, 24, 1.2, 0.6, 1.2, 0.05)
        level.playSound(null, origin.pos, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.BLOCKS, 0.8f, 0.9f)
        val landing = dest.pos.above()
        player.teleportTo(level, landing.x + 0.5, landing.y.toDouble(), landing.z + 0.5, emptySet(), player.yRot, player.xRot, false)
        level.sendParticles(ParticleTypes.CLOUD, landing.x + 0.5, landing.y + 0.5, landing.z + 0.5, 20, 1.0, 0.4, 1.0, 0.04)
        level.playSound(null, landing, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.8f, 1.25f)
        player.sendOverlayMessage(Component.translatable("message.guildmark.industry.sky.arrived", dest.name).withStyle(ChatFormatting.AQUA))
    }

    // ───────────── Wonder Plinth ─────────────

    /** The Rift-Gate nearest [player] within [RIFT_LOCAL_RANGE] blocks: the one WonderSim.linkGate and the console use. */
    private fun localGate(data: WonderData?, player: ServerPlayer): RiftGateRec? {
        val here = data?.gates?.minByOrNull { it.pos.distSqr(player.blockPosition()) } ?: return null
        return if (here.pos.distSqr(player.blockPosition()) <= (RIFT_LOCAL_RANGE * RIFT_LOCAL_RANGE).toDouble()) here else null
    }

    /** Opens (or refreshes) the Era V Sovereign Console at the Wonder Plinth [pos]. */
    fun openWonder(player: ServerPlayer, pos: BlockPos, feedback: Component = Component.empty(), refreshOnly: Boolean = false) {
        val level = player.level()
        if (!level.getBlockState(pos).`is`(IndustryRegistry.WONDER_PLINTH.get())) return
        val data = WonderData.peek(level)
        val here = data?.wonderAt(pos)
        val rows = WonderKind.entries.map { kind ->
            val recs = data?.wonders?.filter { it.kind == kind } ?: emptyList()
            val rising = recs.firstOrNull { !it.completed }
            val shown = rising ?: recs.lastOrNull { it.completed }
            WonderSnapPayload.WonderRow(
                id = kind.id,
                cost = kind.costMarks,
                gridMW = kind.gridPower,
                dividend = kind.dailyDividend,
                strainScrub = kind.strainScrub,
                warPower = kind.warPower,
                building = rising != null,
                builtCount = recs.count { it.completed },
                percent = shown?.percent ?: 0,
                anchor = shown?.anchor,
                anchorCity = shown?.cityName ?: "",
            )
        }
        val gates = if (data == null) {
            emptyList()
        } else {
            data.gates.asSequence()
                .sortedBy { it.id }
                .take(MAX_LIST)
                .map { g ->
                    WonderSnapPayload.GateRow(
                        g.id, g.name, g.pos.x, g.pos.y, g.pos.z,
                        g.linkedGateId, data.gateById(g.linkedGateId)?.name ?: "",
                    )
                }
                .toList()
        }
        val crisis = data?.crisis
        // commissionWonder charges the city at the plinth (or the player's own), so the console shows that one.
        val city = cityFor(level, player, pos)
        PacketDistributor.sendToPlayer(
            player,
            WonderSnapPayload(
                pos = pos,
                refreshOnly = refreshOnly,
                hasCity = city != null,
                cityName = city?.name ?: "",
                treasury = city?.treasury ?: 0,
                mayCommand = mayCommand(player, city),
                creative = player.isCreative,
                plinthKindId = here?.kind?.id ?: "",
                plinthPercent = here?.percent ?: 0,
                plinthCompleted = here?.completed ?: false,
                wonders = rows,
                gridMW = data?.totalGridPower() ?: 0,
                reactors = data?.reactors?.size ?: 0,
                completedWonders = data?.wonders?.count { it.completed } ?: 0,
                leyStrength = LeyLines.strength(level, pos),
                gates = gates,
                localGateId = localGate(data, player)?.id ?: -1,
                crisisActive = crisis?.active ?: false,
                crisisPhase = crisis?.phase ?: 0,
                crisisCity = crisis?.targetCityName ?: "",
                crisisProgress = crisis?.progress ?: 0,
                crisisVictories = crisis?.victories ?: 0,
                feedback = feedback,
            ),
        )
    }

    fun handleWonder(player: ServerPlayer, pos: BlockPos, action: String, arg: String) {
        if (!throttle(player, action) || !inReach(player, pos)) return
        val level = player.level()
        if (!level.getBlockState(pos).`is`(IndustryRegistry.WONDER_PLINTH.get())) return
        val feedback: Component = when (action) {
            "refresh" -> Component.empty()
            "commission" -> {
                val kind = WonderKind.tryById(arg) ?: return
                // commissionWonder checks founder/creative, plinth occupancy, duplicates and the treasury itself.
                verdict(WonderSim.commissionWonder(level, player, pos, kind))
            }
            "link" -> {
                val data = WonderData.peek(level)
                val target = data?.gateById(arg.toIntOrNull() ?: -1)
                val here = localGate(data, player)
                when {
                    data == null || target == null -> bad(Component.translatable("message.guildmark.wonder.rift.none"))
                    here == null -> bad(Component.translatable("message.guildmark.wonder.rift.too_far"))
                    data.gates.count { it.name.equals(target.name, ignoreCase = true) } == 1 ->
                        verdict(WonderSim.linkGate(level, player, target.name))
                    target.id == here.id -> bad(Component.translatable("message.guildmark.wonder.rift.self"))
                    else -> {
                        // Two gates share this name (two gates in one city), so linkGate's name lookup could pick the
                        // wrong one: link by id with exactly linkGate's effect and message.
                        here.linkedGateId = target.id
                        target.linkedGateId = here.id
                        data.changed()
                        good(Component.translatable("message.guildmark.wonder.rift.linked", here.name, target.name))
                    }
                }
            }
            "jump" -> {
                // The client closes its console on a jump; a refusal reopens it with the reason.
                val data = WonderData.peek(level)
                val target = data?.gateById(arg.toIntOrNull() ?: -1)
                val here = localGate(data, player)
                val refusal = when {
                    data == null || target == null -> bad(Component.translatable("message.guildmark.wonder.rift.none"))
                    here == null -> bad(Component.translatable("gui.guildmark.machine.wonder.jump_too_far"))
                    target.id == here.id -> bad(Component.translatable("message.guildmark.wonder.rift.self"))
                    else -> null
                }
                if (refusal != null || here == null || target == null) {
                    openWonder(player, pos, refusal ?: Component.empty(), refreshOnly = false)
                } else {
                    riftJump(level, player, here, target)
                }
                return
            }
            "crisis_trigger" -> founderRefusal(player, cityFor(level, player)) ?: verdict(WonderSim.triggerCrisis(level, player))
            // rallyDefenders keeps the 30-second per-player cooldown itself (shared with /empire crisis rally)
            "rally" -> verdict(WonderSim.rallyDefenders(level, player))
            else -> return
        }
        openWonder(player, pos, feedback, refreshOnly = true)
    }

    /** Sovereign Rift-Jump with the same particles, sounds and message as stepping through a RiftGateBlock. */
    private fun riftJump(level: ServerLevel, player: ServerPlayer, from: RiftGateRec, target: RiftGateRec) {
        val dest = target.pos.above()
        level.sendParticles(ParticleTypes.PORTAL, from.pos.x + 0.5, from.pos.y + 1.0, from.pos.z + 0.5, 30, 0.6, 0.8, 0.6, 0.1)
        player.teleportTo(level, dest.x + 0.5, dest.y.toDouble(), dest.z + 0.5, emptySet(), player.yRot, player.xRot, false)
        level.playSound(null, dest, SoundEvents.PORTAL_TRAVEL, SoundSource.BLOCKS, 0.7f, 1.1f)
        level.sendParticles(ParticleTypes.END_ROD, dest.x + 0.5, dest.y + 1.0, dest.z + 0.5, 24, 0.6, 0.8, 0.6, 0.05)
        player.sendOverlayMessage(Component.translatable("message.guildmark.wonder.rift.jumped", target.name).withStyle(ChatFormatting.LIGHT_PURPLE))
    }
}
