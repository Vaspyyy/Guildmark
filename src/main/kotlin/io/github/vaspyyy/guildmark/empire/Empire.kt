package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.GuildmarkConfig
import io.github.vaspyyy.guildmark.townsfolk.talk.Topics
import net.minecraft.server.level.ServerPlayer
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent

/**
 * Entry point for Guildmark's Living Empire spine (docs/empire-vision.md, Slice 1A).
 * Registers civic simulation, morning awakenings, plot protection, street recognition talk,
 * and the `/empire` + `/guildmark empire` commands.
 */
object Empire {
    fun enabled(): Boolean = try {
        GuildmarkConfig.EMPIRES.get()
    } catch (e: IllegalStateException) {
        true
    }

    fun register() {
        Topics.register(EmpireTalk)
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { EmpireSim.tick(it.server) }
        bus.addListener(PlayerTickEvent.Post::class.java) { (it.entity as? ServerPlayer)?.let(EmpireSim::tickPlayer) }
        bus.addListener(ExplosionEvent.Detonate::class.java, EmpireSim::onExplode)
        bus.addListener(EntityMobGriefingEvent::class.java, EmpireSim::onGrief)
        bus.addListener(ServerStoppedEvent::class.java) { _ -> EmpireSim.reset() }
        bus.addListener(RegisterCommandsEvent::class.java) { EmpireCommand.register(it.dispatcher) }
    }
}
