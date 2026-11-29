package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.aether.AetherSim
import io.github.vaspyyy.guildmark.war.DiplomacySim
import io.github.vaspyyy.guildmark.war.WarPayloads
import io.github.vaspyyy.guildmark.war.WarSim
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent

/** Entry point for Slices 2–4: Era II–III Industry, Ley-Lines, Continental Rail, Diplomacy & Hybrid War-Table. */
object Industry {
    fun register(modBus: IEventBus) {
        IndustryRegistry.register(modBus)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, WarPayloads::register)
        AetherSim.register()
        RailSim.register()
        DiplomacySim.register()
        WarSim.register()
    }
}
