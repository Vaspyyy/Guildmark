package io.github.vaspyyy.guildmark.abyss

import io.github.vaspyyy.guildmark.empire.MachinePayloads
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult

/**
 * Era IV **Abyssal Lift-Shaft Hoist**: right-click opens the Abyssal depth chart ([MachinePayloads.openAbyss]).
 * - On the surface: delve an unlocked Stratified Abyss layer, garrison FOBs, dispatch companies, collect the hoist.
 * - Underground inside an Abyss Vault (Y < -20): ascend safely back to the surface.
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
        // The parchment depth chart: delve, ascend, FOBs, companies and the hoist all live on its buttons
        MachinePayloads.openAbyss(player, pos)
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
