package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.registry.ModCreativeTabs
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.Rarity
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.material.MapColor
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredBlock
import net.neoforged.neoforge.registries.DeferredItem
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.function.UnaryOperator

/** Blocks and items for Guildmark's Living Empire spine (Slice 1B). */
object EmpireRegistry {
    val BLOCKS: DeferredRegister.Blocks = DeferredRegister.createBlocks(Guildmark.MOD_ID)
    val ITEMS: DeferredRegister.Items = DeferredRegister.createItems(Guildmark.MOD_ID)

    /** Oak-and-iron Charter Desk: right-click to open the Imperial Charter Ledger screen. */
    val CHARTER_DESK: DeferredBlock<CharterDeskBlock> = BLOCKS.registerBlock(
        "charter_desk",
        ::CharterDeskBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD).ignitedByLava().noOcclusion()
        },
    )

    val CHARTER_DESK_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("charter_desk", CHARTER_DESK)

    /** Surveyor's Stake: right-click inside a hand-built structure to recognize it; sneak-click outdoors to inspect soil & ward. */
    val SURVEY_STAKE: DeferredItem<SurveyStakeItem> = ITEMS.registerItem(
        "survey_stake",
        ::SurveyStakeItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.UNCOMMON) },
    )

    /** Rich Mulch: spreads fertile loam across a farmed chunk to restore soil health and boost harvests. */
    val RICH_MULCH: DeferredItem<RichMulchItem> = ITEMS.registerItem(
        "rich_mulch",
        ::RichMulchItem,
        UnaryOperator<Item.Properties> { it.stacksTo(64) },
    )

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
        ITEMS.register(modBus)
        modBus.addListener(BuildCreativeModeTabContentsEvent::class.java) { event ->
            if (event.tabKey != ModCreativeTabs.MAIN.key) return@addListener
            event.accept(CHARTER_DESK_ITEM.get())
            event.accept(SURVEY_STAKE.get())
            event.accept(RICH_MULCH.get())
        }
    }
}
