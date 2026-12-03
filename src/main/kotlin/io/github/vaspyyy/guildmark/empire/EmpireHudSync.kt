package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.aether.LeyLines
import io.github.vaspyyy.guildmark.wonder.WonderData
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext
import java.util.UUID
import kotlin.math.roundToInt

/**
 * What the Empire's atmospheric HUD (client/empire/EmpireAtmosphereHud) needs to know about where a player stands:
 * the Chartered City they are in (if any), the regional Aether-Strain under them, the Ley strength there, and whether a
 * Convergence Crisis is close. Sent server to client by [EmpireHudSync].
 *
 * [crisisActive] means an active Convergence Crisis within reach of the player (inside its target city, or within
 * [EmpireHudSync.CRISIS_REACH] blocks of its target), not merely one somewhere in the world, so the crimson vignette
 * stays where the danger is. [gridMw] and [completedWonders] are the player's current city's own share (its harmonised
 * reactors and its completed World-Wonders), 0 outside a city.
 */
data class EmpireHudPayload(
    val inCity: Boolean,
    val cityId: Int,
    val cityName: String,
    val tierId: String,
    val eraId: String,
    val founderName: String,
    val isFounder: Boolean,
    val morale: Int,
    val prosperity: Int,
    val treasury: Int,
    val aetherStrain: Int,
    val aetherTierId: String,
    val gridMw: Int,
    val completedWonders: Int,
    val crisisActive: Boolean,
    val crisisPhase: Int,
    val leyStrength: Int,
) : CustomPacketPayload {

    override fun type(): CustomPacketPayload.Type<EmpireHudPayload> = TYPE

    /** Whether this is worth sending on the regular beat ([EmpireHudSync] says so; anything else only clears). */
    fun worthSyncing(): Boolean =
        inCity || aetherStrain >= EmpireHudSync.STRAIN_SYNC || leyStrength >= EmpireHudSync.LEY_SYNC || crisisActive

    companion object {
        val TYPE: CustomPacketPayload.Type<EmpireHudPayload> =
            CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "empire_hud"))

        /** Nothing to show: outside every city, calm air, no crisis. Sent to clear the HUD (another dimension, Empires off). */
        val CLEAR = EmpireHudPayload(
            inCity = false,
            cityId = -1,
            cityName = "",
            tierId = "",
            eraId = "",
            founderName = "",
            isFounder = false,
            morale = 0,
            prosperity = 0,
            treasury = 0,
            aetherStrain = 0,
            aetherTierId = AetherTier.CALM.id,
            gridMw = 0,
            completedWonders = 0,
            crisisActive = false,
            crisisPhase = 0,
            leyStrength = 0,
        )

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, EmpireHudPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBoolean(p.inCity)
                buf.writeVarInt(p.cityId)
                buf.writeUtf(p.cityName)
                buf.writeUtf(p.tierId)
                buf.writeUtf(p.eraId)
                buf.writeUtf(p.founderName)
                buf.writeBoolean(p.isFounder)
                buf.writeVarInt(p.morale)
                buf.writeVarInt(p.prosperity)
                buf.writeVarInt(p.treasury)
                buf.writeVarInt(p.aetherStrain)
                buf.writeUtf(p.aetherTierId)
                buf.writeVarInt(p.gridMw)
                buf.writeVarInt(p.completedWonders)
                buf.writeBoolean(p.crisisActive)
                buf.writeVarInt(p.crisisPhase)
                buf.writeVarInt(p.leyStrength)
            },
            { buf ->
                EmpireHudPayload(
                    inCity = buf.readBoolean(),
                    cityId = buf.readVarInt(),
                    cityName = buf.readUtf(),
                    tierId = buf.readUtf(),
                    eraId = buf.readUtf(),
                    founderName = buf.readUtf(),
                    isFounder = buf.readBoolean(),
                    morale = buf.readVarInt(),
                    prosperity = buf.readVarInt(),
                    treasury = buf.readVarInt(),
                    aetherStrain = buf.readVarInt().coerceIn(0, 100),
                    aetherTierId = buf.readUtf(),
                    gridMw = buf.readVarInt(),
                    completedWonders = buf.readVarInt(),
                    crisisActive = buf.readBoolean(),
                    crisisPhase = buf.readVarInt(),
                    leyStrength = buf.readVarInt().coerceIn(0, 100),
                )
            },
        )

        /** Client side: hands the snapshot to whoever the client bound ([EmpireHudSync.onHudSync]); on the main thread. */
        fun handle(payload: EmpireHudPayload, context: IPayloadContext) {
            EmpireHudSync.onHudSync?.invoke(payload)
        }
    }
}

/**
 * Keeps each Overworld player's atmospheric Empire HUD fed (server side; nothing here touches client classes, the client
 * binds [onHudSync]).
 *
 * Every [INTERVAL] ticks each Overworld player is sent an [EmpireHudPayload] only while there is something to show:
 * inside a Chartered City, Aether-Strain at least [STRAIN_SYNC], Ley strength at least [LEY_SYNC], or a Convergence Crisis
 * within reach. When that stops (walking out of a city, the air calming, leaving the Overworld, Empires switched off) one
 * last payload clears the HUD and the player is sent nothing more until there is again.
 *
 * Call [sendImmediate] (or [sendImmediateCity]) right after a city's Era or its World-Wonders change, so the Era fanfare
 * plays at once rather than up to two seconds later.
 *
 * The same tick also drives [EmpireSoundCues]' delayed layers, so [registerTicks] covers both.
 */
object EmpireHudSync {
    /** Ticks between regular syncs (two seconds). */
    const val INTERVAL = 40
    /** Offset within [INTERVAL], away from the other Empire systems' beats. */
    private const val PHASE = 29
    /** Aether-Strain from which a player outside any city is kept in sync. */
    const val STRAIN_SYNC = 15
    /** Ley strength from which a player is kept in sync (on a Ley vein or near a Nexus). */
    const val LEY_SYNC = 55
    /** How near (blocks) a Convergence Crisis' target counts as "within reach". */
    const val CRISIS_REACH = 256

    /**
     * Bound by the client (EmpireAtmosphereHud.register) to receive each snapshot, on the client's main thread. Left
     * null on a dedicated server, where the payload never arrives anyway.
     */
    @JvmStatic
    var onHudSync: ((EmpireHudPayload) -> Unit)? = null

    /** Players whose HUD was last sent something worth showing, so leaving it is answered with one clearing payload. */
    private val active = HashSet<UUID>()

    private var ticksRegistered = false

    /** Whether [registerTicks] has run (EmpireSoundCues plays every layer at once if it hasn't). */
    fun ticking(): Boolean = ticksRegistered

    fun registerPayloads(event: RegisterPayloadHandlersEvent) {
        event.registrar("1")
            .playToClient(EmpireHudPayload.TYPE, EmpireHudPayload.STREAM_CODEC, EmpireHudPayload::handle)
    }

    fun registerTicks() {
        if (ticksRegistered) return
        ticksRegistered = true
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent::class.java) { clearPlayer(it.entity.uuid) }
        bus.addListener(ServerStoppedEvent::class.java) { _ ->
            active.clear()
            EmpireSoundCues.reset()
        }
    }

    /** Forgets [uuid] (logged out): the next time they come, they start from a clean HUD. */
    fun clearPlayer(uuid: UUID) {
        active.remove(uuid)
    }

    private fun tick(server: MinecraftServer) {
        EmpireSoundCues.tick(server)
        if (server.tickCount % INTERVAL != PHASE) return
        val enabled = Empire.enabled()
        for (player in server.playerList.players) {
            if (enabled) sync(player) else if (active.remove(player.uuid)) send(player, EmpireHudPayload.CLEAR)
        }
    }

    /** Sends [player] their HUD snapshot now (e.g. right after their city's Era or World-Wonders changed). */
    fun sendImmediate(player: ServerPlayer) {
        if (!Empire.enabled()) {
            if (active.remove(player.uuid)) send(player, EmpireHudPayload.CLEAR)
            return
        }
        sync(player)
    }

    /** [sendImmediate] for every Overworld player standing inside the city [cityId] (a Wonder completing has no player). */
    fun sendImmediateCity(level: ServerLevel, cityId: Int) {
        val overworld = level.server.overworld()
        val city = Empires.peek(overworld)?.byId(cityId) ?: return
        for (player in overworld.players()) {
            if (city.contains(player.blockPosition())) sendImmediate(player)
        }
    }

    private fun sync(player: ServerPlayer) {
        val snapshot = snapshot(player)
        if (snapshot != null && snapshot.worthSyncing()) {
            active.add(player.uuid)
            send(player, snapshot)
        } else if (active.remove(player.uuid)) {
            // Walked out of the city, the air calmed, or left the Overworld: one last payload clears the HUD
            send(player, snapshot ?: EmpireHudPayload.CLEAR)
        }
    }

    private fun send(player: ServerPlayer, payload: EmpireHudPayload) {
        PacketDistributor.sendToPlayer(player, payload)
    }

    /** What [player]'s HUD should show where they stand, or null outside the Overworld. */
    fun snapshot(player: ServerPlayer): EmpireHudPayload? {
        val level = player.level()
        if (level.dimension() != Level.OVERWORLD) return null
        val pos = player.blockPosition()
        val city = Empires.peek(level)?.at(pos)
        val strainRaw = AetherData.strainAt(level, pos)
        val strain = strainRaw.roundToInt().coerceIn(0, 100)
        val aetherTier = AetherTier.of(strainRaw)
        val ley = LeyLines.strength(level, pos)

        val wonders = WonderData.peek(level)
        val crisis = wonders?.crisis
        val crisisNear = crisis != null && crisis.active && (
            (city != null && crisis.targetCityId != -1 && city.id == crisis.targetCityId) ||
                pos.distSqr(crisis.targetPos) <= CRISIS_REACH.toDouble() * CRISIS_REACH
            )
        val gridMw = if (city == null || wonders == null) 0 else
            wonders.reactors.filter { it.cityId == city.id }.sumOf { it.megawatts } +
                wonders.wonders.filter { it.completed && it.cityId == city.id }.sumOf { it.kind.gridPower }
        val completedWonders = if (city == null || wonders == null) 0 else
            wonders.wonders.count { it.completed && it.cityId == city.id }

        return EmpireHudPayload(
            inCity = city != null,
            cityId = city?.id ?: -1,
            cityName = city?.name ?: "",
            tierId = city?.tier?.id ?: "",
            eraId = city?.era?.id ?: "",
            founderName = city?.founderName ?: "",
            isFounder = city != null && city.founder == player.uuid,
            morale = city?.morale ?: 0,
            prosperity = city?.prosperity ?: 0,
            treasury = city?.treasury ?: 0,
            aetherStrain = strain,
            aetherTierId = aetherTier.id,
            gridMw = gridMw,
            completedWonders = completedWonders,
            crisisActive = crisisNear,
            crisisPhase = if (crisis != null && crisisNear) crisis.phase else 0,
            leyStrength = ley,
        )
    }
}
