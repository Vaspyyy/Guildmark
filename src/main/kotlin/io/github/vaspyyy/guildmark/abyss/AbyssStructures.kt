package io.github.vaspyyy.guildmark.abyss

import io.github.vaspyyy.guildmark.empire.EmpireRegistry
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.registry.ModItems
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity

/**
 * The Stratified Abyss strongholds: a landing hall, a narrow bridge, a pillared arena and two side vaults per layer,
 * carved once (a hidden reinforced-deepslate marker in the roof says so) at Y=-48 under the lift that delved them.
 */
object AbyssStructures {
    /** Blocks between two layers' strongholds along +x (the hall is 29 blocks wide, so neighbours never touch). */
    const val VAULT_STRIDE = 56

    /** Where the return lift stands relative to the stronghold's centre: set into the landing hall's floor. */
    val ENTRY_LIFT_OFFSET: BlockPos = BlockPos(0, 0, -14)

    /** Where the Layer Warden waits relative to the centre: the middle of the arena, one block above its floor. */
    val BOSS_SPAWN_OFFSET: BlockPos = BlockPos(0, 1, 8)

    fun carveStronghold(level: ServerLevel, center: BlockPos, layer: AbyssLayer) {
        // Hidden marker in the roof; never use a chest as the marker because players can break it.
        val marker = center.offset(0, 10, -17)
        if (level.getBlockState(marker).`is`(Blocks.REINFORCED_DEEPSLATE)) return
        // Preserve legacy Slice-5 17x8x17 vaults (return lift sat at z = -7) without overwriting player storage.
        if (level.getBlockState(center.offset(0, 0, -7)).`is`(IndustryRegistry.ABYSS_LIFT.get())) {
            level.setBlock(marker, Blocks.REINFORCED_DEEPSLATE.defaultBlockState(), Block.UPDATE_CLIENTS)
            return
        }
        val empires = Empires.peek(level)
        fun isProtected(pos: BlockPos): Boolean {
            if (empires?.at(pos)?.protectedPlotAt(pos) != null) return true
            val existing = level.getBlockState(pos)
            if (existing.`is`(Blocks.BEDROCK) || existing.`is`(IndustryRegistry.ABYSS_LIFT.get())) return true
            return level.getBlockEntity(pos) != null
        }
        fun put(x: Int, y: Int, z: Int, block: Block) {
            val target = center.offset(x, y, z)
            if (isProtected(target)) return
            level.setBlock(target, block.defaultBlockState(), Block.UPDATE_CLIENTS)
        }
        val floor = when (layer.depth) {
            1 -> Blocks.DEEPSLATE_TILES
            2 -> Blocks.POLISHED_BLACKSTONE_BRICKS
            3 -> Blocks.MOSSY_STONE_BRICKS
            4 -> Blocks.CRYING_OBSIDIAN
            else -> Blocks.END_STONE_BRICKS
        }
        val column = when (layer.depth) {
            1 -> Blocks.COBBLED_DEEPSLATE
            2 -> Blocks.BASALT
            3 -> Blocks.TUFF_BRICKS
            4 -> Blocks.BLUE_ICE
            else -> Blocks.PURPUR_BLOCK
        }
        // Connected rooms: landing, narrow bridge, arena, and two side vaults.
        for (x in -14..14) for (z in -18..17) for (y in 0..10) {
            val room = (x in -6..6 && z in -17..-10) ||
                (x in -6..6 && z in -9..-5) ||
                (x in -8..8 && z in -4..15) ||
                (kotlin.math.abs(x) in 8..13 && z in -2..4)
            if (!room) continue
            val edge = x == -14 || x == 14 || z == -18 || z == 17
            put(x, y, z, if (y == 0) floor else if (y == 10 || edge) Blocks.DEEPSLATE_BRICKS else Blocks.AIR)
        }
        for (x in listOf(-5, 5)) for (z in listOf(-16, -10)) for (y in 1..7) put(x, y, z, Blocks.REINFORCED_DEEPSLATE)
        for (x in -5..5) put(x, 7, -10, Blocks.REINFORCED_DEEPSLATE)
        for (y in 5..9) put(0, y, -14, Blocks.IRON_CHAIN)
        for (x in listOf(-4, 4)) { put(x, 1, -16, Blocks.BARREL); put(x, 3, -16, Blocks.LANTERN) }
        // Recesses have a solid bottom and a protected walkway down the middle.
        for (x in listOf(-5, -4, 4, 5)) for (z in -9..-5) {
            put(x, -1, z, Blocks.DEEPSLATE_BRICKS)
            put(x, 0, z, when (layer.depth) {
                2 -> Blocks.MAGMA_BLOCK
                3 -> Blocks.WATER
                4 -> Blocks.PACKED_ICE
                5 -> Blocks.AMETHYST_BLOCK
                else -> Blocks.COBBLED_DEEPSLATE
            })
        }
        for (z in listOf(-3, 2, 7, 12)) for (x in listOf(-7, 7)) {
            for (y in 1..8) put(x, y, z, column)
            put(x, 3, z + 1, if (layer.depth == 4) Blocks.SOUL_LANTERN else Blocks.LANTERN)
        }
        for (z in listOf(-3, 2, 7, 12)) for (x in -7..7) if (kotlin.math.abs(x) >= 4) put(x, 9, z, column)
        when (layer.depth) {
            1 -> for (z in listOf(0, 6, 12)) { for (x in listOf(-5, 5)) for (y in 1..5) put(x, y, z, Blocks.DARK_OAK_LOG); for (x in -5..5) put(x, 6, z, Blocks.DARK_OAK_LOG) }
            2 -> for (z in 0..13 step 3) { put(-8, 1, z, Blocks.MAGMA_BLOCK); put(8, 1, z, Blocks.MAGMA_BLOCK); put(-8, 2, z, Blocks.IRON_BARS); put(8, 2, z, Blocks.IRON_BARS) }
            3 -> for (x in listOf(-5, 5)) for (z in 4..10) { put(x, 0, z, Blocks.WATER); put(x, 1, z + 0, Blocks.AIR) }
            4 -> for (x in listOf(-4, 4)) for (z in listOf(2, 7, 12)) { put(x, 1, z, Blocks.CHISELED_DEEPSLATE); put(x, 2, z, Blocks.CALCITE) }
            else -> { for (z in -4..15) for (x in -2..2) if ((x + z) % 2 == 0) put(x, 0, z, Blocks.BLACKSTONE); for (x in -2..2) for (z in 12..14) put(x, 1, z, Blocks.CRYING_OBSIDIAN); put(0, 2, 13, Blocks.SEA_LANTERN) }
        }
        val ore = when (layer.depth) { 1 -> Blocks.DEEPSLATE_IRON_ORE; 2 -> Blocks.DEEPSLATE_GOLD_ORE; 3 -> Blocks.DEEPSLATE_REDSTONE_ORE; 4 -> Blocks.DEEPSLATE_DIAMOND_ORE; else -> Blocks.AMETHYST_BLOCK }
        for (side in listOf(-1, 1)) {
            for (z in 0..3) for (y in 2..4) if ((z + y) % 2 == 0) put(side * 13, y, z, ore)
            val pos = center.offset(side * 11, 1, 2)
            if (isProtected(pos)) continue
            level.setBlock(pos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL)
            val chest = level.getBlockEntity(pos) as? ChestBlockEntity
            if (chest != null) {
                val loot = mutableListOf(ItemStack(ModItems.GUILD_MARK.get(), 8 * layer.depth), ItemStack(Items.TORCH, 12), ItemStack(IndustryRegistry.DEEP_IRON.get(), layer.depth * 2), ItemStack(EmpireRegistry.RICH_MULCH.get(), 2), ItemStack(Items.GOLDEN_APPLE, 1))
                if (layer.depth >= 2) loot.add(ItemStack(IndustryRegistry.TEMPERED_STEEL.get(), 2))
                if (layer.depth >= 3) loot.add(ItemStack(IndustryRegistry.AETHER_SHARD.get(), 2))
                if (layer.depth >= 4) { loot.add(ItemStack(IndustryRegistry.WARD_ALLOY.get(), 1)); loot.add(ItemStack(IndustryRegistry.VOIDSTONE.get(), 2)) }
                if (layer.depth == 5) { loot.add(ItemStack(IndustryRegistry.STARFORGED_INGOT.get(), 1)); if (side == 1) loot.add(ItemStack(IndustryRegistry.ABYSSAL_CORE.get(), 1)) }
                loot.forEachIndexed { index, stack -> chest.setItem(index, stack) }
                chest.setChanged()
            }
        }
        level.setBlock(marker, Blocks.REINFORCED_DEEPSLATE.defaultBlockState(), Block.UPDATE_CLIENTS)
    }

    fun buildFobCamp(level: ServerLevel, center: BlockPos, layer: AbyssLayer) {
        fun put(x: Int, y: Int, z: Int, block: Block) = level.setBlock(center.offset(x, y, z), block.defaultBlockState(), Block.UPDATE_ALL)
        for (x in -5..5) if (kotlin.math.abs(x) >= 2) for (y in 1..3) put(x, y, -10, Blocks.IRON_BARS)
        put(-3, 1, -13, Blocks.CAMPFIRE)
        put(3, 1, -13, Blocks.ANVIL)
        put(4, 1, -13, Blocks.CRAFTING_TABLE)
        put(-4, 1, -15, Blocks.BARREL)
        put(4, 1, -15, Blocks.BARREL)
        put(5, 1, -16, Blocks.GILDED_BLACKSTONE)
        put(5, 2, -16, Blocks.SEA_LANTERN)
        put(5, 3, -16, Blocks.GILDED_BLACKSTONE)
    }
}
