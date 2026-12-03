package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.abyss.AbyssLiftBlock
import io.github.vaspyyy.guildmark.aether.LeyCompassItem
import io.github.vaspyyy.guildmark.aether.LeyTapBlock
import io.github.vaspyyy.guildmark.aether.LeyTapBlockEntity
import io.github.vaspyyy.guildmark.aether.WardPylonBlock
import io.github.vaspyyy.guildmark.aether.WardPylonBlockEntity
import io.github.vaspyyy.guildmark.war.WarHornItem
import io.github.vaspyyy.guildmark.war.WarTableBlock
import io.github.vaspyyy.guildmark.wonder.AetherReactorBlock
import io.github.vaspyyy.guildmark.wonder.RiftGateBlock
import io.github.vaspyyy.guildmark.wonder.SovereignCrownItem
import io.github.vaspyyy.guildmark.wonder.WonderPlinthBlock
import io.github.vaspyyy.guildmark.registry.ModCreativeTabs
import net.minecraft.core.registries.Registries
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.Rarity
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.material.MapColor
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredBlock
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredItem
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.function.UnaryOperator

/** Blocks, block entities, and magitech alloys for Era II+ Industry & Aether Containment (Slice 2). */
object IndustryRegistry {
    val BLOCKS: DeferredRegister.Blocks = DeferredRegister.createBlocks(Guildmark.MOD_ID)
    val ITEMS: DeferredRegister.Items = DeferredRegister.createItems(Guildmark.MOD_ID)
    val BLOCK_ENTITIES: DeferredRegister<BlockEntityType<*>> = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Guildmark.MOD_ID)

    // ---- Civic Multiblock & Power Blocks ----

    val FOUNDRY_CORE: DeferredBlock<FoundryCoreBlock> = BLOCKS.registerBlock(
        "foundry_core",
        ::FoundryCoreBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.METAL).strength(4.0f, 8.0f).sound(SoundType.METAL).lightLevel { 10 }.noOcclusion()
        },
    )
    val FOUNDRY_CORE_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("foundry_core", FOUNDRY_CORE)

    val POWER_AXLE: DeferredBlock<Block> = BLOCKS.registerBlock(
        "power_axle",
        ::Block,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD).noOcclusion()
        },
    )
    val POWER_AXLE_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("power_axle", POWER_AXLE)

    val WARD_PYLON: DeferredBlock<WardPylonBlock> = BLOCKS.registerBlock(
        "ward_pylon",
        ::WardPylonBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.STONE).strength(3.5f, 8.0f).sound(SoundType.STONE).lightLevel { 12 }.noOcclusion()
        },
    )
    val WARD_PYLON_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("ward_pylon", WARD_PYLON)

    val LEY_TAP: DeferredBlock<LeyTapBlock> = BLOCKS.registerBlock(
        "ley_tap",
        ::LeyTapBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.COLOR_PURPLE).strength(4.0f, 9.0f).sound(SoundType.AMETHYST).lightLevel { 11 }.noOcclusion()
        },
    )
    val LEY_TAP_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("ley_tap", LEY_TAP)

    val RAIL_TERMINUS: DeferredBlock<RailTerminusBlock> = BLOCKS.registerBlock(
        "rail_terminus",
        ::RailTerminusBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.METAL).strength(3.5f, 7.0f).sound(SoundType.METAL).lightLevel { 7 }
        },
    )
    val RAIL_TERMINUS_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("rail_terminus", RAIL_TERMINUS)

    val WAR_TABLE: DeferredBlock<WarTableBlock> = BLOCKS.registerBlock(
        "war_table",
        ::WarTableBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.WOOD).strength(3.0f, 6.0f).sound(SoundType.WOOD).noOcclusion()
        },
    )
    val WAR_TABLE_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("war_table", WAR_TABLE)

    val SKY_DOCK: DeferredBlock<SkyDockBlock> = BLOCKS.registerBlock(
        "sky_dock",
        ::SkyDockBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.METAL).strength(4.0f, 9.0f).sound(SoundType.METAL).lightLevel { 12 }.noOcclusion()
        },
    )
    val SKY_DOCK_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("sky_dock", SKY_DOCK)

    val GOLEM_ASSEMBLER: DeferredBlock<GolemAssemblerBlock> = BLOCKS.registerBlock(
        "golem_assembler",
        ::GolemAssemblerBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.METAL).strength(4.5f, 10.0f).sound(SoundType.ANVIL).lightLevel { 9 }.noOcclusion()
        },
    )
    val GOLEM_ASSEMBLER_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("golem_assembler", GOLEM_ASSEMBLER)

    val ABYSS_LIFT: DeferredBlock<AbyssLiftBlock> = BLOCKS.registerBlock(
        "abyss_lift",
        ::AbyssLiftBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.DEEPSLATE).strength(5.0f, 12.0f).sound(SoundType.DEEPSLATE).lightLevel { 10 }.noOcclusion()
        },
    )
    val ABYSS_LIFT_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("abyss_lift", ABYSS_LIFT)

    val AETHER_REACTOR: DeferredBlock<AetherReactorBlock> = BLOCKS.registerBlock(
        "aether_reactor",
        ::AetherReactorBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.GOLD).strength(5.0f, 14.0f).sound(SoundType.AMETHYST).lightLevel { 15 }.noOcclusion()
        },
    )
    val AETHER_REACTOR_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("aether_reactor", AETHER_REACTOR)

    val RIFT_GATE: DeferredBlock<RiftGateBlock> = BLOCKS.registerBlock(
        "rift_gate",
        ::RiftGateBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.COLOR_PURPLE).strength(6.0f, 16.0f).sound(SoundType.AMETHYST).lightLevel { 14 }.noOcclusion()
        },
    )
    val RIFT_GATE_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("rift_gate", RIFT_GATE)

    val WONDER_PLINTH: DeferredBlock<WonderPlinthBlock> = BLOCKS.registerBlock(
        "wonder_plinth",
        ::WonderPlinthBlock,
        UnaryOperator<BlockBehaviour.Properties> {
            it.mapColor(MapColor.GOLD).strength(6.0f, 20.0f).sound(SoundType.STONE).lightLevel { 15 }.noOcclusion()
        },
    )
    val WONDER_PLINTH_ITEM: DeferredItem<BlockItem> = ITEMS.registerSimpleBlockItem("wonder_plinth", WONDER_PLINTH)

    // ---- Era II Magitech Alloys & Spell-Core Items ----

    val TEMPERED_STEEL: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "tempered_steel",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.UNCOMMON) },
    )
    val WARD_ALLOY: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "ward_alloy",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.UNCOMMON) },
    )
    val STARFORGED_INGOT: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "starforged_ingot",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.RARE).fireResistant() },
    )
    val AETHER_SHARD: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "aether_shard",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.UNCOMMON) },
    )
    val MUTANT_ESSENCE: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "mutant_essence",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.UNCOMMON) },
    )
    val SPELL_CORE: DeferredItem<SpellCoreItem> = ITEMS.registerItem(
        "spell_core",
        ::SpellCoreItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.RARE) },
    )
    val LEY_COMPASS: DeferredItem<LeyCompassItem> = ITEMS.registerItem(
        "ley_compass",
        ::LeyCompassItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.UNCOMMON) },
    )
    val WAR_HORN: DeferredItem<WarHornItem> = ITEMS.registerItem(
        "war_horn",
        ::WarHornItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.RARE) },
    )
    val DEEP_IRON: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "deep_iron",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.RARE).fireResistant() },
    )
    val VOIDSTONE: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "voidstone",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.RARE).fireResistant() },
    )
    val ABYSSAL_CORE: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "abyssal_core",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.EPIC).fireResistant() },
    )
    val TRANSCENDENT_CAPACITOR: DeferredItem<Item> = ITEMS.registerSimpleItem(
        "transcendent_capacitor",
        UnaryOperator<Item.Properties> { it.rarity(Rarity.EPIC).fireResistant() },
    )
    val SOVEREIGN_CROWN: DeferredItem<SovereignCrownItem> = ITEMS.registerItem(
        "sovereign_crown",
        ::SovereignCrownItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.EPIC).fireResistant() },
    )

    // ---- Block Entities ----

    val FOUNDRY_CORE_ENTITY: DeferredHolder<BlockEntityType<*>, BlockEntityType<FoundryCoreBlockEntity>> =
        BLOCK_ENTITIES.register("foundry_core") { ->
            BlockEntityType(BlockEntityType.BlockEntitySupplier(::FoundryCoreBlockEntity), FOUNDRY_CORE.get())
        }

    val WARD_PYLON_ENTITY: DeferredHolder<BlockEntityType<*>, BlockEntityType<WardPylonBlockEntity>> =
        BLOCK_ENTITIES.register("ward_pylon") { ->
            BlockEntityType(BlockEntityType.BlockEntitySupplier(::WardPylonBlockEntity), WARD_PYLON.get())
        }

    val LEY_TAP_ENTITY: DeferredHolder<BlockEntityType<*>, BlockEntityType<LeyTapBlockEntity>> =
        BLOCK_ENTITIES.register("ley_tap") { ->
            BlockEntityType(BlockEntityType.BlockEntitySupplier(::LeyTapBlockEntity), LEY_TAP.get())
        }

    fun register(modBus: IEventBus) {
        BLOCKS.register(modBus)
        ITEMS.register(modBus)
        BLOCK_ENTITIES.register(modBus)
        modBus.addListener(BuildCreativeModeTabContentsEvent::class.java) { event ->
            if (event.tabKey != ModCreativeTabs.MAIN.key) return@addListener
            event.accept(FOUNDRY_CORE_ITEM.get())
            event.accept(POWER_AXLE_ITEM.get())
            event.accept(WARD_PYLON_ITEM.get())
            event.accept(LEY_TAP_ITEM.get())
            event.accept(RAIL_TERMINUS_ITEM.get())
            event.accept(WAR_TABLE_ITEM.get())
            event.accept(SKY_DOCK_ITEM.get())
            event.accept(GOLEM_ASSEMBLER_ITEM.get())
            event.accept(ABYSS_LIFT_ITEM.get())
            event.accept(AETHER_REACTOR_ITEM.get())
            event.accept(RIFT_GATE_ITEM.get())
            event.accept(WONDER_PLINTH_ITEM.get())
            event.accept(SPELL_CORE.get())
            event.accept(LEY_COMPASS.get())
            event.accept(WAR_HORN.get())
            event.accept(SOVEREIGN_CROWN.get())
            event.accept(TEMPERED_STEEL.get())
            event.accept(WARD_ALLOY.get())
            event.accept(STARFORGED_INGOT.get())
            event.accept(DEEP_IRON.get())
            event.accept(VOIDSTONE.get())
            event.accept(ABYSSAL_CORE.get())
            event.accept(TRANSCENDENT_CAPACITOR.get())
            event.accept(AETHER_SHARD.get())
            event.accept(MUTANT_ESSENCE.get())
        }
    }
}
