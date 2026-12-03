package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.entity.EmpireEntities
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.ContainerHelper
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult

/**
 * Era IV **Consecrated Golem Fabricator**: combines Sorcery logic + Prayer soul-binding to
 * assemble `Civic Ward-Golems` from 2 Tempered Steel + 2 Ward-Forged Alloy + 1 Aether Shard.
 * Each assembled golem patrols your city streets with permanent Resistance & Regeneration and
 * adds immediate civic automation value to your city's treasury & prosperity.
 */
class GolemAssemblerBlock(properties: Properties) : Block(properties) {
    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS

        val steel = ContainerHelper.clearOrCountMatchingItems(player.inventory, { it.`is`(IndustryRegistry.TEMPERED_STEEL.get()) }, Int.MAX_VALUE, true)
        val ward = ContainerHelper.clearOrCountMatchingItems(player.inventory, { it.`is`(IndustryRegistry.WARD_ALLOY.get()) }, Int.MAX_VALUE, true)
        val shard = ContainerHelper.clearOrCountMatchingItems(player.inventory, { it.`is`(IndustryRegistry.AETHER_SHARD.get()) }, Int.MAX_VALUE, true)

        if (!player.isCreative && (steel < 2 || ward < 2 || shard < 1)) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.industry.golem.need_parts", steel, ward, shard)
                    .withStyle(ChatFormatting.GOLD),
            )
            return InteractionResult.SUCCESS
        }

        if (!player.isCreative) {
            ContainerHelper.clearOrCountMatchingItems(player.inventory, { it.`is`(IndustryRegistry.TEMPERED_STEEL.get()) }, 2, false)
            ContainerHelper.clearOrCountMatchingItems(player.inventory, { it.`is`(IndustryRegistry.WARD_ALLOY.get()) }, 2, false)
            ContainerHelper.clearOrCountMatchingItems(player.inventory, { it.`is`(IndustryRegistry.AETHER_SHARD.get()) }, 1, false)
        }

        // The bespoke Consecrated Ward-Golem, keeping watch over the city it was forged in (it adds itself to the world)
        EmpireEntities.spawnWardGolem(level, pos.above(), Empires.cityAt(level, pos)?.name, player.yRot)

        // Balanced Prayer+Sorcery craft generates minimal strain and boosts city automation
        AetherData.get(level).addStrain(pos, 1.0)
        Empires.cityAt(level, pos)?.let { city ->
            city.prosperity = (city.prosperity + 3).coerceAtMost(100)
            city.treasury += 15
            Empires.get(level).changed()
        }

        level.playSound(null, pos, SoundEvents.IRON_GOLEM_REPAIR, SoundSource.BLOCKS, 1.0f, 1.0f)
        level.sendParticles(ParticleTypes.END_ROD, pos.x + 0.5, pos.y + 1.5, pos.z + 0.5, 22, 0.8, 1.0, 0.8, 0.05)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.industry.golem.assembled").withStyle(ChatFormatting.GOLD),
        )
        return InteractionResult.SUCCESS
    }
}
