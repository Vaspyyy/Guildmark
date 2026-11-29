package io.github.vaspyyy.guildmark.aether

import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityTicker
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.BlockHitResult

/**
 * Era III **Ley-Line Tap Spire**: draws ambient arcane energy directly from the world's Ley-Lines,
 * crystallizing [IndustryRegistry.AETHER_SHARD]s over time (much faster on high-strength Ley Nexuses)
 * and supercharging adjacent Foundries & Rail Termini. Generates mild regional Aether-Strain unless
 * paired with a Prayer Ward Pylon.
 */
class LeyTapBlock(properties: Properties) : Block(properties), EntityBlock {
    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = LeyTapBlockEntity(pos, state)

    override fun <T : BlockEntity> getTicker(
        level: Level,
        state: BlockState,
        type: BlockEntityType<T>,
    ): BlockEntityTicker<T>? {
        if (level.isClientSide || type != IndustryRegistry.LEY_TAP_ENTITY.get()) return null
        @Suppress("UNCHECKED_CAST")
        return BlockEntityTicker<LeyTapBlockEntity> { lvl, pos, _, be ->
            if (lvl is ServerLevel) be.serverTick(lvl, pos)
        } as BlockEntityTicker<T>
    }

    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        val be = level.getBlockEntity(pos) as? LeyTapBlockEntity ?: return InteractionResult.SUCCESS
        if (be.storedShards > 0) {
            val amount = be.storedShards
            be.storedShards = 0
            be.setChanged()
            player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.AETHER_SHARD.get(), amount), Prediction.SERVER_ONLY)
            level.playSound(null, pos, SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.BLOCKS, 0.8f, 1.2f)
            player.sendOverlayMessage(
                Component.translatable("message.guildmark.aether.tap_harvest", amount).withStyle(ChatFormatting.LIGHT_PURPLE),
            )
            return InteractionResult.SUCCESS
        }
        val strength = LeyLines.strength(level, pos)
        val strain = AetherData.strainAt(level, pos).toInt()
        player.sendSystemMessage(
            Component.translatable("message.guildmark.aether.tap_status", strength, be.charge.toInt(), be.storedShards, strain)
                .withStyle(ChatFormatting.LIGHT_PURPLE),
        )
        return InteractionResult.SUCCESS
    }
}

class LeyTapBlockEntity(pos: BlockPos, state: BlockState) : BlockEntity(IndustryRegistry.LEY_TAP_ENTITY.get(), pos, state) {
    var charge: Double = 0.0
    var storedShards: Int = 0
    private var ticks = 0

    fun serverTick(level: ServerLevel, pos: BlockPos) {
        ticks++
        if (ticks % 20 != 0) return
        val strength = LeyLines.strength(level, pos)
        if (strength <= 0) return

        if (storedShards < 16) {
            // 100-strength Nexus yields a shard every ~25s; weak ground takes ~120s
            charge += 0.4 + (strength / 25.0)
            if (charge >= 100.0) {
                charge -= 100.0
                storedShards++
                AetherData.get(level).addStrain(pos, 1.5)
                level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.5f, 1.4f)
            }
            setChanged()
        }

        if (ticks % 40 == 0) {
            level.sendParticles(ParticleTypes.PORTAL, pos.x + 0.5, pos.y + 1.25, pos.z + 0.5, 4, 0.3, 0.4, 0.3, 0.03)
        }
    }

    override fun saveAdditional(output: ValueOutput) {
        super.saveAdditional(output)
        output.putDouble("charge", charge)
        output.putInt("shards", storedShards)
    }

    override fun loadAdditional(input: ValueInput) {
        super.loadAdditional(input)
        charge = input.getDoubleOr("charge", 0.0)
        storedShards = input.getIntOr("shards", 0)
    }
}
