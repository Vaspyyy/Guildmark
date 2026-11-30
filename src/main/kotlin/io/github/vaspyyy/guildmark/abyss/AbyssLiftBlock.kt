package io.github.vaspyyy.guildmark.abyss

import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult

/**
 * Era IV **Abyssal Lift-Shaft Hoist**:
 * - On the surface: right-click to delve your deepest unlocked Stratified Abyss layer;
 *   sneak-click to collect hoisted Deep-Iron & Voidstone from your garrisoned FOBs.
 * - Underground inside an Abyss Vault (Y < -20): right-click to ascend safely back to the surface.
 */
class AbyssLiftBlock(properties: Properties) : Block(properties) {
    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS

        if (pos.y < -20) {
            if (!AbyssSim.ascend(level, player)) {
                player.sendOverlayMessage(Component.translatable("message.guildmark.abyss.no_return").withStyle(ChatFormatting.RED))
            }
            return InteractionResult.SUCCESS
        }

        if (player.isShiftKeyDown) {
            val got = AbyssSim.collectHoist(level, player)
            if (got == 0) {
                val data = AbyssData.peek(level)
                player.sendSystemMessage(
                    Component.translatable(
                        "message.guildmark.abyss.status",
                        data?.unlockedLayer ?: 1, data?.fobs?.size ?: 0,
                    ).withStyle(ChatFormatting.LIGHT_PURPLE),
                )
            }
            return InteractionResult.SUCCESS
        }

        val depth = AbyssData.get(level).unlockedLayer
        val verdict = AbyssSim.delve(level, player, pos, depth)
        player.sendSystemMessage(verdict.message.copy().withStyle(if (verdict.ok) ChatFormatting.LIGHT_PURPLE else ChatFormatting.RED))
        return InteractionResult.SUCCESS
    }

    override fun animateTick(state: BlockState, level: Level, pos: BlockPos, random: net.minecraft.util.RandomSource) {
        if (random.nextInt(4) == 0) {
            level.addParticle(
                net.minecraft.core.particles.ParticleTypes.SOUL_FIRE_FLAME,
                pos.x + 0.5 + (random.nextDouble() - 0.5) * 0.6,
                pos.y + 1.05,
                pos.z + 0.5 + (random.nextDouble() - 0.5) * 0.6,
                0.0, 0.025, 0.0,
            )
        }
    }
}
