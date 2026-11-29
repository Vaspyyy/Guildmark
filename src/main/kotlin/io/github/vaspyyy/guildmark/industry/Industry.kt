package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.aether.AetherSim
import io.github.vaspyyy.guildmark.war.DiplomacySim
import net.neoforged.bus.api.IEventBus

/** Entry point for Slices 2 & 3: Era II–III Industry, Ley-Lines, Continental Rail & Asymmetric Diplomacy. */
object Industry {
    fun register(modBus: IEventBus) {
        IndustryRegistry.register(modBus)
        AetherSim.register()
        RailSim.register()
        DiplomacySim.register()
    }
}
