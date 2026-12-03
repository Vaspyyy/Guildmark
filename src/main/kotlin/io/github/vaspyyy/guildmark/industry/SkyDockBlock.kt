package io.github.vaspyyy.guildmark.industry

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.empire.MachinePayloads
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import net.minecraft.world.phys.BlockHitResult
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.ServerTickEvent
import java.util.UUID
import java.util.function.Supplier

/** A registered Era IV Sky-Dock airship port. */
data class SkyPortRec(
    val id: Int,
    val name: String,
    val cityId: Int,
    val pos: BlockPos,
    val highAltitude: Boolean,
) {
    companion object {
        val CODEC: Codec<SkyPortRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(SkyPortRec::id),
                Codec.STRING.fieldOf("name").forGetter(SkyPortRec::name),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(SkyPortRec::cityId),
                BlockPos.CODEC.fieldOf("pos").forGetter(SkyPortRec::pos),
                Codec.BOOL.optionalFieldOf("high_alt", false).forGetter(SkyPortRec::highAltitude),
            ).apply(i, ::SkyPortRec)
        }
    }
}

/** An Outer-Sea Frontier Airship Expedition out over uncharted continents. */
data class FrontierExpRec(
    val id: Int,
    val owner: UUID,
    val cityId: Int,
    val tier: Int, // 1 = Outer Isles, 2 = Distant Spire Continent, 3 = Storm-Crown Rim
    val returnDay: Long,
) {
    companion object {
        val CODEC: Codec<FrontierExpRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(FrontierExpRec::id),
                net.minecraft.core.UUIDUtil.CODEC.fieldOf("owner").forGetter(FrontierExpRec::owner),
                Codec.INT.optionalFieldOf("city_id", -1).forGetter(FrontierExpRec::cityId),
                Codec.INT.optionalFieldOf("tier", 1).forGetter(FrontierExpRec::tier),
                Codec.LONG.optionalFieldOf("return_day", 1L).forGetter(FrontierExpRec::returnDay),
            ).apply(i, ::FrontierExpRec)
        }
    }
}

/** Overworld saved data for Era IV Sky-Docks, Airship Cargo, and Outer-Sea Frontier Expeditions (`guildmark:sky_network`). */
class SkyNetworkData(
    val ports: MutableList<SkyPortRec> = ArrayList(),
    val expeditions: MutableList<FrontierExpRec> = ArrayList(),
    var lastFreightDay: Long = -1L,
    var nextPortId: Int = 1,
    var nextExpId: Int = 1,
) : SavedData() {

    fun portAt(pos: BlockPos): SkyPortRec? = ports.firstOrNull { it.pos == pos }

    fun addPort(name: String, cityId: Int, pos: BlockPos): SkyPortRec {
        ports.removeIf { it.pos == pos }
        val rec = SkyPortRec(nextPortId++, name, cityId, pos, pos.y >= 80)
        ports.add(rec)
        setDirty()
        return rec
    }

    fun removePortAt(pos: BlockPos) {
        if (ports.removeIf { it.pos == pos }) setDirty()
    }

    fun addExpedition(owner: UUID, cityId: Int, tier: Int, returnDay: Long): FrontierExpRec {
        val rec = FrontierExpRec(nextExpId++, owner, cityId, tier.coerceIn(1, 3), returnDay)
        expeditions.add(rec)
        setDirty()
        return rec
    }

    fun changed() = setDirty()

    companion object {
        private val CODEC: Codec<SkyNetworkData> = RecordCodecBuilder.create { i ->
            i.group(
                keptList(SkyPortRec.CODEC).keptField("ports") { listOf() }.forGetter { it.ports },
                keptList(FrontierExpRec.CODEC).keptField("expeditions") { listOf() }.forGetter { it.expeditions },
                Codec.LONG.optionalFieldOf("last_freight_day", -1L).forGetter(SkyNetworkData::lastFreightDay),
                Codec.INT.optionalFieldOf("next_port", 1).forGetter(SkyNetworkData::nextPortId),
                Codec.INT.optionalFieldOf("next_exp", 1).forGetter(SkyNetworkData::nextExpId),
            ).apply(i) { ports, exps, day, np, ne ->
                SkyNetworkData(
                    ArrayList(ports), ArrayList(exps), day,
                    maxOf(np, (ports.maxOfOrNull { it.id } ?: 0) + 1),
                    maxOf(ne, (exps.maxOfOrNull { it.id } ?: 0) + 1),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "sky_network"),
            Supplier { SkyNetworkData() },
            CODEC,
        )

        fun get(level: ServerLevel): SkyNetworkData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
        fun peek(level: ServerLevel): SkyNetworkData? = level.server.overworld().dataStorage.get(TYPE)
    }
}

/** Daily Sky-Freight cargo simulation & Outer-Sea Frontier airship expedition returns. */
object SkySim {
    fun register() {
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
    }

    private fun tick(server: MinecraftServer) {
        if (server.tickCount % 60 != 37 || !Empire.enabled()) return
        val level = server.overworld()
        val sky = SkyNetworkData.peek(level) ?: return
        val today = VillageBoards.day(level)
        var dirty = false

        // 1. Daily Airship Sky-Freight revenue across registered Sky-Docks
        if (sky.ports.size >= 2 && sky.lastFreightDay < today) {
            sky.lastFreightDay = today
            val empires = Empires.peek(level)
            for (port in sky.ports) {
                val city = empires?.byId(port.cityId) ?: continue
                val payout = (24 + (sky.ports.size - 1) * 10 + if (port.highAltitude) 14 else 0).coerceAtMost(85)
                city.treasury += payout
            }
            empires?.changed()
            dirty = true
        }

        // 2. Returning Outer-Sea Frontier Airship Expeditions. One stays moored until its owner is online, so a player
        // who is away never loses the spoils; the treasury payout is made once, together with the delivery.
        val returned = sky.expeditions.filter { today >= it.returnDay }.toList()
        for (exp in returned) {
            val owner = level.server.playerList.getPlayer(exp.owner) ?: continue
            sky.expeditions.remove(exp)
            dirty = true
            deliverFrontierSpoils(level, exp, owner)
        }

        if (dirty) sky.changed()
    }

    /** Launches an Outer-Sea Frontier Airship Expedition (tier 1..3) from your Sky-Dock or command. */
    fun dispatchFrontier(level: ServerLevel, player: ServerPlayer, tier: Int = 1): CivicLegitimacy.Verdict {
        val clamped = tier.coerceIn(1, 3)
        val cost = when (clamped) {
            1 -> 90
            2 -> 180
            else -> 320
        }
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        if (!player.isCreative && city.treasury < cost) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) city.treasury -= cost
        empires?.changed()

        val sky = SkyNetworkData.get(level)
        val returnDay = VillageBoards.day(level) + clamped.toLong()
        sky.addExpedition(player.uuid, city.id, clamped, returnDay)
        level.playSound(null, player.blockPosition(), SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.7f, 1.2f)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.industry.sky.expedition_launched", clamped, cost, clamped),
        )
    }

    private fun deliverFrontierSpoils(level: ServerLevel, exp: FrontierExpRec, player: ServerPlayer) {
        val empires = Empires.peek(level)
        val marksGain = 80 * exp.tier
        empires?.byId(exp.cityId)?.let {
            it.treasury += marksGain
            empires.changed()
        }
        player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.DEEP_IRON.get(), 2 * exp.tier), Prediction.SERVER_ONLY)
        if (exp.tier >= 2) {
            player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.VOIDSTONE.get(), exp.tier), Prediction.SERVER_ONLY)
        }
        if (exp.tier >= 3) {
            player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.ABYSSAL_CORE.get(), 1), Prediction.SERVER_ONLY)
        }
        player.sendSystemMessage(
            Component.translatable("message.guildmark.industry.sky.expedition_returned", exp.tier, marksGain)
                .withStyle(ChatFormatting.AQUA),
        )
        level.playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.8f, 1.15f)
    }

    /** Boards an Airship Express to the next Sky-Dock in the continental network. */
    fun boardAirship(level: ServerLevel, player: ServerPlayer, origin: SkyPortRec) {
        val sky = SkyNetworkData.peek(level) ?: return
        val others = sky.ports.filter { it.id != origin.id }
        if (others.isEmpty()) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.industry.sky.single_port", origin.name).withStyle(ChatFormatting.AQUA),
            )
            return
        }
        val dest = others.first()
        level.sendParticles(ParticleTypes.CLOUD, origin.pos.x + 0.5, origin.pos.y + 1.5, origin.pos.z + 0.5, 24, 1.2, 0.6, 1.2, 0.05)
        level.playSound(null, origin.pos, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.BLOCKS, 0.8f, 0.9f)

        val landing = dest.pos.above()
        player.teleportTo(level, landing.x + 0.5, landing.y.toDouble(), landing.z + 0.5, emptySet(), player.yRot, player.xRot, false)
        level.sendParticles(ParticleTypes.CLOUD, landing.x + 0.5, landing.y + 0.5, landing.z + 0.5, 20, 1.0, 0.4, 1.0, 0.04)
        level.playSound(null, landing, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.8f, 1.25f)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.industry.sky.arrived", dest.name).withStyle(ChatFormatting.AQUA),
        )
    }
}

/** Era IV **Imperial Sky-Dock Mooring Beacon**: airship express travel & Outer-Sea Frontier fleet dispatch. */
class SkyDockBlock(properties: Properties) : Block(properties) {
    override fun onPlace(state: BlockState, level: Level, pos: BlockPos, oldState: BlockState, moved: Boolean) {
        super.onPlace(state, level, pos, oldState, moved)
        if (level is ServerLevel && !oldState.`is`(this)) {
            val city = Empires.cityAt(level, pos)
            val sky = SkyNetworkData.get(level)
            val base = city?.name ?: "SkyPort-${sky.nextPortId}"
            val name = if (sky.ports.none { it.name.equals(base, ignoreCase = true) }) base else "$base-${sky.nextPortId}"
            sky.addPort(name, city?.id ?: -1, pos)
        }
    }

    override fun affectNeighborsAfterRemoval(state: BlockState, level: ServerLevel, pos: BlockPos, moved: Boolean) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved)
        SkyNetworkData.peek(level)?.removePortAt(pos)
    }

    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        // The Sky-Dock terminal (registers this port if needed): routes, Frontier expeditions and airship launch
        MachinePayloads.openSkyDock(player, pos)
        return InteractionResult.SUCCESS
    }

    override fun animateTick(state: BlockState, level: Level, pos: BlockPos, random: net.minecraft.util.RandomSource) {
        if (random.nextInt(5) == 0) {
            level.addParticle(
                ParticleTypes.CLOUD,
                pos.x + 0.5 + (random.nextDouble() - 0.5) * 0.7,
                pos.y + 1.15,
                pos.z + 0.5 + (random.nextDouble() - 0.5) * 0.7,
                0.0, 0.03, 0.0,
            )
        }
    }
}
