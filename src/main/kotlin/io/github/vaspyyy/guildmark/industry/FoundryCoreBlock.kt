package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.empire.MachinePayloads
import io.github.vaspyyy.guildmark.magic.School
import io.github.vaspyyy.guildmark.magic.Spell
import io.github.vaspyyy.guildmark.magic.SpellScrollItem
import io.github.vaspyyy.guildmark.mill.Mills
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.world.Container
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.block.Mirror
import net.minecraft.world.level.block.Rotation
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityTicker
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.state.properties.EnumProperty
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.BlockHitResult

/**
 * Heart of the Era II **Civic Blast Foundry** multiblock (docs/empire-vision.md, Slice 2).
 *
 * Surround with at least 10 stone-brick / deepslate-brick / brick / iron casing blocks in its 3x3x3
 * shell, connect an optional [IndustryRegistry.POWER_AXLE] (or place near a turning Guildmark Mill)
 * for +50% mechanical torque, feed Iron + Coal/Charcoal (+ optional Aether Shards), and socket any
 * of Guildmark's 12 real [Spell]s via a [SpellCoreItem] or [SpellScrollItem] to unlock Magitech alloys!
 */
class FoundryCoreBlock(properties: Properties) : Block(properties), EntityBlock {
    init {
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH))
    }

    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) {
        builder.add(FACING)
    }

    override fun getStateForPlacement(context: BlockPlaceContext): BlockState =
        defaultBlockState().setValue(FACING, context.horizontalDirection.opposite)

    override fun rotate(state: BlockState, rotation: Rotation): BlockState =
        state.setValue(FACING, rotation.rotate(state.getValue(FACING)))

    override fun mirror(state: BlockState, mirror: Mirror): BlockState =
        state.rotate(mirror.getRotation(state.getValue(FACING)))

    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = FoundryCoreBlockEntity(pos, state)

    override fun <T : BlockEntity> getTicker(
        level: Level,
        state: BlockState,
        type: BlockEntityType<T>,
    ): BlockEntityTicker<T>? {
        if (level.isClientSide || type != IndustryRegistry.FOUNDRY_CORE_ENTITY.get()) return null
        @Suppress("UNCHECKED_CAST")
        return BlockEntityTicker<FoundryCoreBlockEntity> { lvl, pos, _, be ->
            if (lvl is ServerLevel) be.serverTick(lvl, pos)
        } as BlockEntityTicker<T>
    }

    override fun useItemOn(
        stack: ItemStack,
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hand: InteractionHand,
        hit: BlockHitResult,
    ): InteractionResult {
        val be = level.getBlockEntity(pos) as? FoundryCoreBlockEntity ?: return InteractionResult.PASS
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS

        // 1. Socket a Spell-Core or Spell Scroll
        val spell = SpellCoreItem.spellOf(stack)
        if (spell != null && (stack.item is SpellCoreItem || stack.item is SpellScrollItem)) {
            val prev = be.socketedSpell
            be.socketedSpell = spell
            be.setChanged()
            if (!player.isCreative) stack.shrink(1)
            if (prev != null) {
                player.inventory.placeItemBackInInventory(SpellCoreItem.of(prev), Prediction.SERVER_ONLY)
            }
            val color = if (spell.school == School.SORCERY) ChatFormatting.LIGHT_PURPLE else ChatFormatting.GOLD
            player.sendOverlayMessage(
                Component.translatable("message.guildmark.industry.socketed", spell.title).withStyle(color),
            )
            level.playSound(null, pos, SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.BLOCKS, 0.8f, 1.2f)
            return InteractionResult.SUCCESS
        }

        // 2. Feed iron, fuel, or Aether Shards directly into the crucible
        val loaded = be.feed(stack, player.isShiftKeyDown, player.isCreative)
        if (loaded > 0) {
            level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.6f, 0.9f)
            player.sendOverlayMessage(
                Component.translatable("message.guildmark.industry.loaded", be.ironStock, be.fuelStock, be.aetherStock)
                    .withStyle(ChatFormatting.GRAY),
            )
            return InteractionResult.SUCCESS
        }

        return InteractionResult.TRY_WITH_EMPTY_HAND
    }

    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        val be = level.getBlockEntity(pos) as? FoundryCoreBlockEntity ?: return InteractionResult.SUCCESS

        // Sneak + empty hand pops the socketed Spell-Core back out
        if (player.isShiftKeyDown && be.socketedSpell != null) {
            val removed = be.socketedSpell!!
            be.socketedSpell = null
            be.setChanged()
            player.inventory.placeItemBackInInventory(SpellCoreItem.of(removed), Prediction.SERVER_ONLY)
            player.sendOverlayMessage(
                Component.translatable("message.guildmark.industry.unsocketed", removed.title).withStyle(ChatFormatting.YELLOW),
            )
            level.playSound(null, pos, SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 0.7f, 1.0f)
            return InteractionResult.SUCCESS
        }

        // Otherwise open the parchment Blast Foundry console (feed, collect, eject and the live multiblock diagnostic)
        MachinePayloads.openFoundry(player, pos)
        return InteractionResult.SUCCESS
    }

    companion object {
        val FACING: EnumProperty<Direction> = BlockStateProperties.HORIZONTAL_FACING
    }
}

class FoundryCoreBlockEntity(pos: BlockPos, state: BlockState) : BlockEntity(IndustryRegistry.FOUNDRY_CORE_ENTITY.get(), pos, state) {
    var socketedSpell: Spell? = null
    var ironStock: Int = 0
    var fuelStock: Int = 0
    var aetherStock: Int = 0
    var outSteel: Int = 0
    var outWard: Int = 0
    var outStarforged: Int = 0
    var progress: Double = 0.0
    var totalForged: Int = 0

    private var ticks = 0
    private var multiblockValid = false
    private var hasTorque = false

    fun feed(stack: ItemStack, wholeStack: Boolean, creative: Boolean): Int {
        val count = if (wholeStack) stack.count else 1
        val added = when {
            stack.`is`(Items.IRON_INGOT) || stack.`is`(Items.RAW_IRON) -> {
                val room = (64 - ironStock).coerceAtLeast(0)
                val take = count.coerceAtMost(room)
                ironStock += take
                take
            }
            stack.`is`(Items.COAL) || stack.`is`(Items.CHARCOAL) -> {
                val room = (64 - fuelStock).coerceAtLeast(0)
                val take = count.coerceAtMost(room)
                fuelStock += take
                take
            }
            stack.`is`(IndustryRegistry.AETHER_SHARD.get()) -> {
                val room = (64 - aetherStock).coerceAtLeast(0)
                val take = count.coerceAtMost(room)
                aetherStock += take
                take
            }
            else -> 0
        }
        if (added > 0) {
            if (!creative) stack.shrink(added)
            setChanged()
        }
        return added
    }

    fun collectOutputs(player: ServerPlayer): Int {
        var total = 0
        fun give(item: Item, amount: Int) {
            if (amount <= 0) return
            total += amount
            var left = amount
            while (left > 0) {
                val n = left.coerceAtMost(64)
                player.inventory.placeItemBackInInventory(ItemStack(item, n), Prediction.SERVER_ONLY)
                left -= n
            }
        }
        give(IndustryRegistry.TEMPERED_STEEL.get(), outSteel)
        give(IndustryRegistry.WARD_ALLOY.get(), outWard)
        give(IndustryRegistry.STARFORGED_INGOT.get(), outStarforged)
        if (total > 0) {
            outSteel = 0
            outWard = 0
            outStarforged = 0
            setChanged()
        }
        return total
    }

    fun serverTick(level: ServerLevel, pos: BlockPos) {
        ticks++
        if (ticks % 40 == 1) {
            multiblockValid = validateCasing(level, pos)
            hasTorque = checkTorque(level, pos)
        }
        if (ticks % 10 != 0) return
        if (!multiblockValid || ironStock <= 0 || fuelStock <= 0) return

        val profile = SpellMachineProfile.of(socketedSpell)
        val torqueMult = if (hasTorque) 1.5 else 1.0
        val step = 12.5 * profile.speedMultiplier * torqueMult
        progress += step

        // Visual feedback while forging
        val flameParticle = when (socketedSpell?.school) {
            School.SORCERY -> ParticleTypes.WITCH
            School.PRAYER -> ParticleTypes.END_ROD
            null -> ParticleTypes.FLAME
        }
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, pos.x + 0.5, pos.y + 1.6, pos.z + 0.5, 2, 0.15, 0.25, 0.15, 0.02)
        level.sendParticles(flameParticle, pos.x + 0.5, pos.y + 0.6, pos.z + 0.5, 2, 0.35, 0.2, 0.35, 0.01)

        if (progress >= 100.0) {
            progress -= 100.0
            completeCycle(level, pos, profile)
        }
        setChanged()
    }

    private fun completeCycle(level: ServerLevel, pos: BlockPos, profile: SpellMachineProfile) {
        ironStock--
        fuelStock--
        val produced = (1 + profile.yieldBonus).coerceAtLeast(1)
        val outputItem: Item = when {
            profile.outputMode == SpellMachineProfile.OutputMode.STARFORGED && aetherStock > 0 -> {
                aetherStock--
                outStarforged += produced
                IndustryRegistry.STARFORGED_INGOT.get()
            }
            profile.outputMode == SpellMachineProfile.OutputMode.WARD_ALLOY -> {
                outWard += produced
                IndustryRegistry.WARD_ALLOY.get()
            }
            else -> {
                outSteel += produced
                IndustryRegistry.TEMPERED_STEEL.get()
            }
        }
        totalForged += produced

        // Dual-Axis Magitech: Sorcery raises Aether-Strain, Prayer calms/scrubs it
        if (profile.strainDelta != 0.0) {
            AetherData.get(level).addStrain(pos, profile.strainDelta)
        }

        // FLICKER Spell-Core automatically relays forged ingots into an adjacent chest/barrel
        if (profile.autoExport) {
            autoExportOutput(level, pos, outputItem)
        }

        // Inside a CharterCity, active Foundry cycles contribute real industrial revenue
        val city = Empires.cityAt(level, pos)
        if (city != null) {
            city.treasury += 2
            Empires.get(level).changed()
        }

        level.playSound(null, pos, SoundEvents.BLASTFURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 0.7f, 1.0f)
    }

    /**
     * Moves the stored [item] output into adjacent containers, filling partial stacks and empty slots up to each stack's
     * limit; only what was really inserted leaves the crucible's output, so nothing is lost when the chest fills up.
     */
    private fun autoExportOutput(level: ServerLevel, pos: BlockPos, item: Item) {
        for (dir in Direction.entries) {
            if (outputOf(item) <= 0) return
            val container = level.getBlockEntity(pos.relative(dir)) as? Container ?: continue
            var moved = 0
            for (slot in 0 until container.containerSize) {
                val left = outputOf(item) - moved
                if (left <= 0) break
                val cur = container.getItem(slot)
                if (cur.isEmpty) {
                    val stack = ItemStack(item)
                    val n = left.coerceAtMost(stack.maxStackSize.coerceAtMost(container.maxStackSize))
                    if (n <= 0 || !container.canPlaceItem(slot, stack)) continue
                    stack.count = n
                    container.setItem(slot, stack)
                    moved += n
                } else if (cur.`is`(item)) {
                    val n = left.coerceAtMost(cur.maxStackSize.coerceAtMost(container.maxStackSize) - cur.count)
                    if (n <= 0) continue
                    cur.grow(n)
                    moved += n
                }
            }
            if (moved > 0) {
                container.setChanged()
                takeOutput(item, moved)
            }
        }
    }

    private fun outputOf(item: Item): Int = when (item) {
        IndustryRegistry.TEMPERED_STEEL.get() -> outSteel
        IndustryRegistry.WARD_ALLOY.get() -> outWard
        IndustryRegistry.STARFORGED_INGOT.get() -> outStarforged
        else -> 0
    }

    private fun takeOutput(item: Item, amount: Int) {
        when (item) {
            IndustryRegistry.TEMPERED_STEEL.get() -> outSteel = (outSteel - amount).coerceAtLeast(0)
            IndustryRegistry.WARD_ALLOY.get() -> outWard = (outWard - amount).coerceAtLeast(0)
            IndustryRegistry.STARFORGED_INGOT.get() -> outStarforged = (outStarforged - amount).coerceAtLeast(0)
        }
        setChanged()
    }

    /** Valid 3x3x3 Civic Blast Foundry requires >= 10 stone/iron casing blocks around the core. */
    private fun validateCasing(level: ServerLevel, center: BlockPos): Boolean {
        var casing = 0
        val m = BlockPos.MutableBlockPos()
        for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
            if (dx == 0 && dy == 0 && dz == 0) continue
            m.set(center.x + dx, center.y + dy, center.z + dz)
            if (isCasing(level.getBlockState(m))) casing++
        }
        return casing >= 10
    }

    private fun isCasing(state: BlockState): Boolean =
        state.`is`(Blocks.STONE_BRICKS) || state.`is`(Blocks.CRACKED_STONE_BRICKS) || state.`is`(Blocks.CHISELED_STONE_BRICKS) ||
            state.`is`(Blocks.DEEPSLATE_BRICKS) || state.`is`(Blocks.DEEPSLATE_TILES) || state.`is`(Blocks.BRICKS) ||
            state.`is`(Blocks.IRON_BLOCK) || state.`is`(Blocks.COBBLESTONE) || state.`is`(Blocks.POLISHED_BLACKSTONE_BRICKS)

    /** Checks for mechanical torque from an adjacent Power Axle, Ley-Line Tap, or a turning Guildmark Mill. */
    private fun checkTorque(level: ServerLevel, center: BlockPos): Boolean {
        if (Mills.near(level, center) != null) return true
        for (dir in Direction.entries) {
            val adj = center.relative(dir)
            val st = level.getBlockState(adj)
            if (st.`is`(IndustryRegistry.LEY_TAP.get())) return true
            if (st.`is`(IndustryRegistry.POWER_AXLE.get())) {
                if (adj.y >= 88) return true
                for (wDir in Direction.Plane.HORIZONTAL) {
                    if (level.getFluidState(adj.relative(wDir)).isSource || level.getFluidState(adj.below().relative(wDir)).isSource) {
                        return true
                    }
                }
            }
        }
        return false
    }

    fun sendStatus(level: ServerLevel, player: ServerPlayer) {
        multiblockValid = validateCasing(level, blockPos)
        hasTorque = checkTorque(level, blockPos)
        val spellLabel = socketedSpell?.title ?: Component.translatable("industry.guildmark.socket.empty")
        val strain = AetherData.strainAt(level, blockPos)
        val tier = AetherTier.of(strain)
        player.sendSystemMessage(
            Component.translatable(
                "message.guildmark.industry.foundry_header",
                if (multiblockValid) Component.translatable("industry.guildmark.valid") else Component.translatable("industry.guildmark.incomplete"),
                if (hasTorque) Component.translatable("industry.guildmark.torque.on") else Component.translatable("industry.guildmark.torque.off"),
            ).withStyle(if (multiblockValid) ChatFormatting.GOLD else ChatFormatting.RED),
        )
        player.sendSystemMessage(
            Component.translatable(
                "message.guildmark.industry.foundry_stats",
                spellLabel, ironStock, fuelStock, aetherStock, progress.toInt(), totalForged, tier.label, strain.toInt(),
            ).withStyle(ChatFormatting.GRAY),
        )
    }

    override fun saveAdditional(output: ValueOutput) {
        super.saveAdditional(output)
        output.putString("spell", socketedSpell?.id ?: "")
        output.putInt("iron", ironStock)
        output.putInt("fuel", fuelStock)
        output.putInt("aether", aetherStock)
        output.putInt("out_steel", outSteel)
        output.putInt("out_ward", outWard)
        output.putInt("out_starforged", outStarforged)
        output.putDouble("progress", progress)
        output.putInt("total_forged", totalForged)
    }

    override fun loadAdditional(input: ValueInput) {
        super.loadAdditional(input)
        socketedSpell = Spell.byId(input.getStringOr("spell", ""))
        ironStock = input.getIntOr("iron", 0)
        fuelStock = input.getIntOr("fuel", 0)
        aetherStock = input.getIntOr("aether", 0)
        outSteel = input.getIntOr("out_steel", 0)
        outWard = input.getIntOr("out_ward", 0)
        outStarforged = input.getIntOr("out_starforged", 0)
        progress = input.getDoubleOr("progress", 0.0)
        totalForged = input.getIntOr("total_forged", 0)
    }
}
