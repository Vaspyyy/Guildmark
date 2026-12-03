package io.github.vaspyyy.guildmark.abyss

import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import java.util.UUID

object AbyssHazards {
    private val vaults = mutableMapOf<BlockPos, Int>()
    private val lastMessage = mutableMapOf<UUID, Long>()

    fun registerActiveVault(center: BlockPos, layer: Int) {
        require(layer in 1..5)
        vaults[center.immutable()] = layer
    }

    fun clearRuntime() { vaults.clear(); lastMessage.clear() }

    /** Call once every 40 server ticks on the overworld server thread. */
    fun tick(level: ServerLevel) {
        val fobs = AbyssData.peek(level)?.fobs.orEmpty()
        for (player in level.players()) {
            val pos = player.blockPosition()
            if (pos.y >= -25) continue
            val vault = vaults.entries.firstOrNull { (center, _) ->
                pos.x in center.x - 14..center.x + 14 && pos.z in center.z - 18..center.z + 17 && pos.y in center.y..center.y + 10
            } ?: continue
            val center = vault.key
            val depth = vault.value
            val ward = fobs.any { it.layer == depth && it.vaultPos == center }
            if (ward) {
                player.addEffect(MobEffectInstance(MobEffects.REGENERATION, 60, 0, true, false))
                if (pos.z <= center.z - 10) level.sendParticles(ParticleTypes.END_ROD, player.x, player.y + 1.0, player.z, 3, 0.6, 0.5, 0.6, 0.01)
            } else {
                val protected = (0 until player.inventory.containerSize).any {
                    val stack = player.inventory.getItem(it)
                    stack.`is`(IndustryRegistry.SOVEREIGN_CROWN.get()) || stack.`is`(IndustryRegistry.WARD_ALLOY.get())
                }
                if (!protected) {
                    val particle = when (depth) { 2 -> ParticleTypes.FLAME; 3 -> ParticleTypes.SPORE_BLOSSOM_AIR; 4 -> ParticleTypes.SNOWFLAKE; 5 -> ParticleTypes.PORTAL; else -> null }
                    if (particle != null) level.sendParticles(particle, player.x, player.y + 1.0, player.z, 4, 0.6, 0.6, 0.6, 0.01)
                    when (depth) {
                        2 -> if (player.health > 2f) player.hurtServer(level, level.damageSources().inFire(), 1f)
                        3, 4 -> player.addEffect(MobEffectInstance(MobEffects.SLOWNESS, 60, 0, true, false))
                        5 -> player.addEffect(MobEffectInstance(MobEffects.DARKNESS, 60, 0, true, false))
                    }
                }
            }
            val now = level.gameTime
            if (now - (lastMessage[player.uuid] ?: (now - 600)) >= 600) {
                val key = if (ward) "ward" else "layer$depth"
                player.sendOverlayMessage(Component.translatable("message.guildmark.abyss.hazard.$key"))
                lastMessage[player.uuid] = now
            }
        }
    }
}
