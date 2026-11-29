package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.aether.AetherSim
import net.neoforged.bus.api.IEventBus

/** Entry point for Slice 2: Era II Civic Foundries, Mechanical Power, Spell-Core Sockets & Aether-Strain. */
object Industry {
    fun register(modBus: IEventBus) {
        IndustryRegistry.register(modBus)
        AetherSim.register()
    }
}
