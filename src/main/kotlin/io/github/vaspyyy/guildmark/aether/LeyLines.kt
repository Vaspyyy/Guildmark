package io.github.vaspyyy.guildmark.aether

import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.level.Level
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Deterministic world-seeded Ley-Line network across the Overworld (docs/empire-vision.md, Slice 3).
 *
 * Uses O(1) seeded cell hashing (one Ley Nexus per 384x384 macro-cell, connected by shimmering
 * Ley veins) so any block in the Overworld has an instant, reproducible Ley Strength (0..100)
 * with zero SavedData bloat.
 */
object LeyLines {
    private const val CELL = 384
    private const val NEXUS_RADIUS = 44.0

    /** Deterministic Nexus world position inside macro-cell ([cx], [cz]). */
    fun nexusInCell(seed: Long, cx: Int, cz: Int): BlockPos {
        var h = seed xor (cx.toLong() * 341873128712L) xor (cz.toLong() * 132897987541L)
        h = (h xor (h ushr 33)) * -49064778989728563L
        h = (h xor (h ushr 33)) * -4265267296055464877L
        h = h xor (h ushr 33)
        val ox = 64 + ((h and 0xFFL).toInt() % (CELL - 128))
        val oz = 64 + (((h ushr 16) and 0xFFL).toInt() % (CELL - 128))
        return BlockPos(cx * CELL + ox, 70, cz * CELL + oz)
    }

    /** Nearest Ley Nexus to [pos] in the Overworld. */
    fun nearestNexus(level: ServerLevel, pos: BlockPos): BlockPos {
        val seed = level.seed
        val baseX = Math.floorDiv(pos.x, CELL)
        val baseZ = Math.floorDiv(pos.z, CELL)
        var best = nexusInCell(seed, baseX, baseZ)
        var bestDist = dist2D(pos, best)
        for (dx in -1..1) for (dz in -1..1) {
            if (dx == 0 && dz == 0) continue
            val cand = nexusInCell(seed, baseX + dx, baseZ + dz)
            val d = dist2D(pos, cand)
            if (d < bestDist) {
                bestDist = d
                best = cand
            }
        }
        return best
    }

    /** Ley energy strength (0..100) at [pos]: peaks at 90..100 on Nexuses, 45..70 along veins, 5..30 between. */
    fun strength(level: ServerLevel, pos: BlockPos): Int {
        if (level.dimension() != Level.OVERWORLD) return 0
        val nexus = nearestNexus(level, pos)
        val d = dist2D(pos, nexus)
        val nexusBoost = if (d <= NEXUS_RADIUS) (100.0 - (d / NEXUS_RADIUS) * 40.0) else 0.0

        // Sinusoidal ley-vein grid seeded by world seed
        val phaseA = (level.seed and 0xFFFFL) * 0.001
        val phaseB = ((level.seed ushr 16) and 0xFFFFL) * 0.001
        val vein1 = abs(sin(pos.x * 0.009 + pos.z * 0.005 + phaseA))
        val vein2 = abs(cos(pos.x * 0.004 - pos.z * 0.010 + phaseB))
        val ridge = maxOf(1.0 - vein1, 1.0 - vein2)
        val veinScore = (ridge * ridge * 68.0)

        return maxOf(nexusBoost, veinScore).roundToInt().coerceIn(5, 100)
    }

    fun cardinalDirection(from: BlockPos, to: BlockPos): String {
        val dx = to.x - from.x
        val dz = to.z - from.z
        val ns = when {
            dz < -24 -> "N"
            dz > 24 -> "S"
            else -> ""
        }
        val ew = when {
            dx < -24 -> "W"
            dx > 24 -> "E"
            else -> ""
        }
        return (ns + ew).ifEmpty { "here" }
    }

    fun dist2D(a: BlockPos, b: BlockPos): Double = hypot((a.x - b.x).toDouble(), (a.z - b.z).toDouble())
}

/**
 * Ley-Line Divining Compass: right-click anywhere to measure local Ley-Line Strength (0..100)
 * and release glowing violet motes streaming toward the nearest Ley Nexus.
 */
class LeyCompassItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        if (level.dimension() != Level.OVERWORLD) {
            player.sendOverlayMessage(Component.translatable("message.guildmark.aether.ley_overworld").withStyle(ChatFormatting.RED))
            return InteractionResult.FAIL
        }
        val pos = player.blockPosition()
        val strength = LeyLines.strength(level, pos)
        val nexus = LeyLines.nearestNexus(level, pos)
        val dist = LeyLines.dist2D(pos, nexus).roundToInt()
        val dir = LeyLines.cardinalDirection(pos, nexus)

        player.sendOverlayMessage(
            Component.translatable("message.guildmark.aether.ley_reading", strength, dist, dir)
                .withStyle(if (strength >= 70) ChatFormatting.LIGHT_PURPLE else ChatFormatting.AQUA),
        )
        level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.9f, 0.8f + (strength / 150f))

        // Stream glowing violet motes toward the nearest Ley Nexus
        val vx = nexus.x - pos.x
        val vz = nexus.z - pos.z
        val len = hypot(vx.toDouble(), vz.toDouble()).coerceAtLeast(1.0)
        val nx = vx / len
        val nz = vz / len
        for (step in 1..6) {
            level.sendParticles(
                ParticleTypes.PORTAL,
                player.x + nx * step * 1.1,
                player.y + 1.3 + step * 0.08,
                player.z + nz * step * 1.1,
                3, 0.15, 0.15, 0.15, 0.02,
            )
        }
        return InteractionResult.SUCCESS
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        display: TooltipDisplay,
        add: Consumer<Component>,
        flag: TooltipFlag,
    ) {
        add.accept(Component.translatable("item.guildmark.ley_compass.desc").withStyle(ChatFormatting.GRAY))
    }
}
