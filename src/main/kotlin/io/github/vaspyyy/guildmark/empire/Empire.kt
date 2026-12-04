package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.GuildmarkConfig
import io.github.vaspyyy.guildmark.townsfolk.talk.Topics
import net.minecraft.server.level.ServerPlayer
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent

/**
 * Entry point for Guildmark's Living Empire spine (docs/empire-vision.md, Slices 1A & 1B).
 * Registers blocks/items, ledger payloads, civic simulation, block-by-block construction,
 * deepened farming, morning awakenings, plot protection, street recognition talk, and commands.
 */
object Empire {
    fun enabled(): Boolean = try {
        GuildmarkConfig.EMPIRES.get()
    } catch (e: IllegalStateException) {
        true
    }

    fun register(modBus: IEventBus) {
        EmpireRegistry.register(modBus)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, EmpirePayloads::register)
        Topics.register(EmpireTalk)
        DeepFarming.register()
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) {
            EmpireSim.tick(it.server)
            CivicBuilder.tick(it.server)
            CityStreetLife.tick(it.server)
        }
        bus.addListener(PlayerTickEvent.Post::class.java) { (it.entity as? ServerPlayer)?.let(EmpireSim::tickPlayer) }
        bus.addListener(PlayerInteractEvent.RightClickBlock::class.java, BuildStockpile::onUseBlock)
        bus.addListener(ExplosionEvent.Detonate::class.java, EmpireSim::onExplode)
        bus.addListener(EntityMobGriefingEvent::class.java, EmpireSim::onGrief)
        bus.addListener(ServerStoppedEvent::class.java) { _ ->
            EmpireSim.reset()
            CityStreetLife.clearRuntime()
        }
        bus.addListener(RegisterCommandsEvent::class.java) { EmpireCommand.register(it.dispatcher) }
    }
}
