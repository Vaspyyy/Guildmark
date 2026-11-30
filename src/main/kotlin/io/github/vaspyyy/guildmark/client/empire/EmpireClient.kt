package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.empire.EmpireRegistry
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.EntityRenderersEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent

/**
 * Client-side survival discoverability & visual spectacle registration for the Empire Expansion:
 * - Registers custom 3D BlockEntityRenderers (Ward Pylon crystal, Ley-Tap sky-beam, Foundry ember glow)
 * - Adds Era badge & plain-English survival usage tooltips to all Empire/Industry/War/Abyss/Wonder items
 */
object EmpireClient {
    private data class Tip(val eraKey: String, val eraColor: ChatFormatting, val tipKey: String)

    private val tips: Map<Item, Tip> by lazy {
        mapOf(
            // Era I — Charter
            EmpireRegistry.CHARTER_DESK_ITEM.get() to Tip("era1", ChatFormatting.GOLD, "charter_desk"),
            EmpireRegistry.SURVEY_STAKE.get() to Tip("era1", ChatFormatting.GOLD, "survey_stake"),
            EmpireRegistry.RICH_MULCH.get() to Tip("era1", ChatFormatting.GOLD, "rich_mulch"),
            // Era II — Foundry
            IndustryRegistry.FOUNDRY_CORE_ITEM.get() to Tip("era2", ChatFormatting.YELLOW, "foundry_core"),
            IndustryRegistry.POWER_AXLE_ITEM.get() to Tip("era2", ChatFormatting.YELLOW, "power_axle"),
            IndustryRegistry.WARD_PYLON_ITEM.get() to Tip("era2", ChatFormatting.YELLOW, "ward_pylon"),
            IndustryRegistry.SPELL_CORE.get() to Tip("era2", ChatFormatting.YELLOW, "spell_core"),
            IndustryRegistry.TEMPERED_STEEL.get() to Tip("era2", ChatFormatting.YELLOW, "tempered_steel"),
            IndustryRegistry.WARD_ALLOY.get() to Tip("era2", ChatFormatting.YELLOW, "ward_alloy"),
            IndustryRegistry.STARFORGED_INGOT.get() to Tip("era2", ChatFormatting.YELLOW, "starforged_ingot"),
            IndustryRegistry.AETHER_SHARD.get() to Tip("era2", ChatFormatting.YELLOW, "aether_shard"),
            IndustryRegistry.MUTANT_ESSENCE.get() to Tip("era2", ChatFormatting.YELLOW, "mutant_essence"),
            // Era III — Steam-Ley & Diplomacy
            IndustryRegistry.LEY_COMPASS.get() to Tip("era3", ChatFormatting.AQUA, "ley_compass"),
            IndustryRegistry.LEY_TAP_ITEM.get() to Tip("era3", ChatFormatting.AQUA, "ley_tap"),
            IndustryRegistry.RAIL_TERMINUS_ITEM.get() to Tip("era3", ChatFormatting.AQUA, "rail_terminus"),
            IndustryRegistry.WAR_TABLE_ITEM.get() to Tip("era3", ChatFormatting.AQUA, "war_table"),
            IndustryRegistry.WAR_HORN.get() to Tip("era3", ChatFormatting.AQUA, "war_horn"),
            // Era IV — High Arcana, Sky & Abyss
            IndustryRegistry.SKY_DOCK_ITEM.get() to Tip("era4", ChatFormatting.LIGHT_PURPLE, "sky_dock"),
            IndustryRegistry.GOLEM_ASSEMBLER_ITEM.get() to Tip("era4", ChatFormatting.LIGHT_PURPLE, "golem_assembler"),
            IndustryRegistry.ABYSS_LIFT_ITEM.get() to Tip("era4", ChatFormatting.LIGHT_PURPLE, "abyss_lift"),
            IndustryRegistry.DEEP_IRON.get() to Tip("era4", ChatFormatting.LIGHT_PURPLE, "deep_iron"),
            IndustryRegistry.VOIDSTONE.get() to Tip("era4", ChatFormatting.LIGHT_PURPLE, "voidstone"),
            IndustryRegistry.ABYSSAL_CORE.get() to Tip("era4", ChatFormatting.LIGHT_PURPLE, "abyssal_core"),
            // Era V — Transcendent Engineering & World-Wonders
            IndustryRegistry.TRANSCENDENT_CAPACITOR.get() to Tip("era5", ChatFormatting.GOLD, "transcendent_capacitor"),
            IndustryRegistry.AETHER_REACTOR_ITEM.get() to Tip("era5", ChatFormatting.GOLD, "aether_reactor"),
            IndustryRegistry.RIFT_GATE_ITEM.get() to Tip("era5", ChatFormatting.GOLD, "rift_gate"),
            IndustryRegistry.WONDER_PLINTH_ITEM.get() to Tip("era5", ChatFormatting.GOLD, "wonder_plinth"),
            IndustryRegistry.SOVEREIGN_CROWN.get() to Tip("era5", ChatFormatting.GOLD, "sovereign_crown"),
        )
    }

    fun register(modBus: IEventBus) {
        modBus.addListener(EntityRenderersEvent.RegisterRenderers::class.java) { event ->
            event.registerBlockEntityRenderer(IndustryRegistry.WARD_PYLON_ENTITY.get(), ::WardPylonRenderer)
            event.registerBlockEntityRenderer(IndustryRegistry.LEY_TAP_ENTITY.get(), ::LeyTapRenderer)
            event.registerBlockEntityRenderer(IndustryRegistry.FOUNDRY_CORE_ENTITY.get(), ::FoundryCoreRenderer)
        }
        NeoForge.EVENT_BUS.addListener(ItemTooltipEvent::class.java, ::onTooltip)
    }

    private fun onTooltip(event: ItemTooltipEvent) {
        val info = tips[event.itemStack.item] ?: return
        event.toolTip.add(
            Component.translatable("tooltip.guildmark.empire.${info.eraKey}").withStyle(info.eraColor),
        )
        event.toolTip.add(
            Component.translatable("tooltip.guildmark.empire.${info.tipKey}").withStyle(ChatFormatting.GRAY),
        )
    }
}
