package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.abyss.AbyssSim
import io.github.vaspyyy.guildmark.aether.AetherSim
import io.github.vaspyyy.guildmark.war.DiplomacySim
import io.github.vaspyyy.guildmark.war.WarPayloads
import io.github.vaspyyy.guildmark.war.WarSim
import io.github.vaspyyy.guildmark.wonder.WonderSim
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent

/** Entry point for Slices 2–6: Industry, Ley-Lines, Rail, Sky-Docks, Diplomacy, War-Table, Abyss & Era V Wonders. */
object Industry {
    fun register(modBus: IEventBus) {
        IndustryRegistry.register(modBus)
        io.github.vaspyyy.guildmark.vehicle.EmpireVehicles.register(modBus)
        io.github.vaspyyy.guildmark.entity.EmpireEntities.register(modBus)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, WarPayloads::register)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, io.github.vaspyyy.guildmark.empire.MachinePayloads::register)
        modBus.addListener(RegisterPayloadHandlersEvent::class.java, io.github.vaspyyy.guildmark.empire.EmpireHudSync::registerPayloads)
        io.github.vaspyyy.guildmark.empire.EmpireHudSync.registerTicks()
        AetherSim.register()
        RailSim.register()
        SkySim.register()
        DiplomacySim.register()
        WarSim.register()
        AbyssSim.register()
        WonderSim.register()
    }
}
