package io.github.vaspyyy.guildmark.war

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CivicLaw
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.EmpireRegistry
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.empire.Era
import io.github.vaspyyy.guildmark.guild.TownControl
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.industry.RailNetworkData
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.tick.ServerTickEvent

/**
 * Abstract geopolitical simulation & diplomatic actions for the 4 Asymmetric Rival Powers (Slice 3).
 *
 * Each power evolves alongside the player's highest Era (so Era I players aren't steamrolled by
 * Era V empires), reacts to player policies (Aether-Strain, Prayer Wards, Rail lines, Laws), and
 * supports Trade Pacts, Alliances, Embargoes, Tributes, and Specialty Alloy Imports.
 */
object DiplomacySim {
    fun register() {
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
    }

    private fun tick(server: MinecraftServer) {
        if (server.tickCount % 60 != 29 || !Empire.enabled()) return
        val level = server.overworld()
        val empires = Empires.peek(level) ?: return
        if (empires.cities.isEmpty()) return
        val dip = DiplomacyData.get(level)
        val today = VillageBoards.day(level)

        val playerMaxEra = empires.cities.maxOfOrNull { it.era.ordinal } ?: 0
        val railCount = RailNetworkData.peek(level)?.lines?.size ?: 0
        val sampleCity = empires.cities.first()
        val strain = AetherData.strainAt(level, sampleCity.center)

        var dirty = false
        for (power in dip.powers) {
            if (power.lastTickDay >= today) continue
            power.lastTickDay = today

            // Asymmetric daily growth
            when (power.doctrine) {
                RivalDoctrine.IRON_HOUNDS -> {
                    power.militaryPower += 2
                    power.treasury += 18
                }
                RivalDoctrine.SCARLET_LEDGER -> {
                    power.treasury += 35
                    power.militaryPower += 1
                    if (railCount > 0 || CivicLaw.OPEN_MARKETS in sampleCity.activeLaws) {
                        power.relation = (power.relation + 1).coerceAtMost(100)
                    }
                }
                RivalDoctrine.GILDED_STAG -> {
                    power.treasury += 24
                    power.militaryPower += 1
                    if (strain >= 50.0) power.relation = (power.relation - 2).coerceAtLeast(-100)
                    else if (sampleCity.morale >= 70) power.relation = (power.relation + 1).coerceAtMost(100)
                }
                RivalDoctrine.ASHEN_CROWS -> {
                    power.treasury += 22
                    power.militaryPower += 1
                    if (strain >= 45.0) power.relation = (power.relation + 2).coerceAtMost(100)
                }
            }

            // Expand provinces gradually when wealthy
            if (power.treasury >= 600 && power.provinces < 14) {
                power.treasury -= 350
                power.provinces++
            }

            // Keep pace with player's Era ceiling (never jumping more than 1 era ahead)
            val targetEraOrd = (playerMaxEra + if (power.doctrine == RivalDoctrine.ASHEN_CROWS && power.treasury > 500) 1 else 0)
                .coerceAtMost(Era.entries.lastIndex)
            if (power.era.ordinal < targetEraOrd && power.treasury >= 400) {
                power.treasury -= 250
                power.era = Era.entries[power.era.ordinal + 1]
            }

            // Active Trade Pacts & Alliances pay mutual daily dividends into the player's capital
            if (power.stance == DiplomaticStance.TRADE_PACT || power.stance == DiplomaticStance.ALLIED) {
                val dividend = if (power.stance == DiplomaticStance.ALLIED) 16 else 9
                sampleCity.treasury += dividend
                empires.changed()
            }

            dirty = true
        }
        if (dirty) dip.changed()
    }

    fun signTradePact(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val dip = DiplomacyData.get(level)
        val p = dip.of(doctrine)
        if (p.stance == DiplomaticStance.AT_WAR) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.at_war", p.displayName))
        }
        if (p.relation < 10) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.need_relation", p.displayName, 10, p.relation))
        }
        p.stance = DiplomaticStance.TRADE_PACT
        p.relation = (p.relation + 8).coerceAtMost(100)
        dip.changed()
        level.playSound(null, player.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.9f, 1.0f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.pact_signed", p.displayName))
    }

    fun formAlliance(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val dip = DiplomacyData.get(level)
        val p = dip.of(doctrine)
        if (p.relation < 55) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.need_relation", p.displayName, 55, p.relation))
        }
        p.stance = DiplomaticStance.ALLIED
        p.relation = (p.relation + 12).coerceAtMost(100)
        dip.changed()
        level.playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.9f, 1.0f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.allied", p.displayName))
    }

    fun sendTribute(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine, marks: Int): CivicLegitimacy.Verdict {
        val held = TownControl.marks(player)
        if (!player.isCreative && held < marks) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.need_marks", marks, held))
        }
        if (!player.isCreative) TownControl.pay(player, marks)
        val dip = DiplomacyData.get(level)
        val p = dip.of(doctrine)
        val gain = (marks / 5).coerceIn(2, 35)
        p.relation = (p.relation + gain).coerceAtMost(100)
        p.treasury += marks
        if (p.stance == DiplomaticStance.EMBARGOED && p.relation >= 0) p.stance = DiplomaticStance.NEUTRAL
        dip.changed()
        level.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.7f, 1.2f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.tribute_sent", marks, p.displayName, p.relation))
    }

    fun declareEmbargo(level: ServerLevel, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val dip = DiplomacyData.get(level)
        val p = dip.of(doctrine)
        p.stance = DiplomaticStance.EMBARGOED
        p.relation = (p.relation - 25).coerceAtLeast(-100)
        p.treasury = (p.treasury - 60).coerceAtLeast(0)
        dip.changed()
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.embargoed", p.displayName))
    }

    /**
     * Imports a shipment of [doctrine]'s signature specialty goods using Guild Marks from your
     * city treasury — enabling non-combat or peaceful players to source rare magitech alloys via diplomacy!
     */
    fun importSpecialty(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val dip = DiplomacyData.get(level)
        val p = dip.of(doctrine)
        if (p.stance != DiplomaticStance.TRADE_PACT && p.stance != DiplomaticStance.ALLIED) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.need_pact", p.displayName))
        }
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        val cost = doctrine.importCostMarks
        if (!player.isCreative && city.treasury < cost) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) city.treasury -= cost
        empires?.changed()

        val shipment: ItemStack = when (doctrine) {
            RivalDoctrine.IRON_HOUNDS -> ItemStack(IndustryRegistry.TEMPERED_STEEL.get(), 4)
            RivalDoctrine.SCARLET_LEDGER -> ItemStack(Items.RAIL, 32).also {
                player.inventory.placeItemBackInInventory(ItemStack(EmpireRegistry.RICH_MULCH.get(), 8), Prediction.SERVER_ONLY)
            }
            RivalDoctrine.GILDED_STAG -> ItemStack(IndustryRegistry.WARD_ALLOY.get(), 4)
            RivalDoctrine.ASHEN_CROWS -> ItemStack(IndustryRegistry.AETHER_SHARD.get(), 4).also {
                if (p.stance == DiplomaticStance.ALLIED) {
                    player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.STARFORGED_INGOT.get(), 2), Prediction.SERVER_ONLY)
                }
            }
        }
        player.inventory.placeItemBackInInventory(shipment, Prediction.SERVER_ONLY)
        level.playSound(null, player.blockPosition(), SoundEvents.VILLAGER_TRADE, SoundSource.PLAYERS, 0.8f, 1.0f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.imported", p.displayName, cost))
    }
}
