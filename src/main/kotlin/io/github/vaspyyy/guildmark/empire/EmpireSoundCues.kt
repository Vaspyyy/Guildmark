package io.github.vaspyyy.guildmark.empire

import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.Level

/**
 * The Empire's sound choreography: each cue is a short phrase of vanilla sounds layered over a second or two (a bell,
 * then its harmony a few ticks later, a shimmer to close), heard by everyone near [BlockPos] in the world. Server side;
 * on a client level the calls do nothing.
 *
 * A layer with a delay waits in a small queue that [EmpireHudSync]'s server tick drives ([tick]); if that tick was never
 * registered, every layer plays at once instead of being lost.
 *
 * Vanilla's sounds come two ways in 26.3: most are a plain [SoundEvent] (BELL_BLOCK, BEACON_ACTIVATE...), a few are a
 * registry [Holder] (RAID_HORN, NOTE_BLOCK_*), and each has its own `playSound` overload, so [Layer] keeps whichever it is.
 */
object EmpireSoundCues {
    /** One sound of a phrase: [delay] ticks after the cue starts. */
    private class Layer(
        val event: SoundEvent?,
        val holder: Holder<SoundEvent>?,
        val source: SoundSource,
        val volume: Float,
        val pitch: Float,
        val delay: Int,
    )

    private class Pending(val due: Int, val level: ServerLevel, val pos: BlockPos, val layer: Layer)

    /** Most layers waiting at once; past this a cue plays whole at once rather than growing the queue. */
    private const val MAX_PENDING = 256

    private val pending = ArrayList<Pending>()

    private fun at(delay: Int, event: SoundEvent, source: SoundSource, volume: Float, pitch: Float) =
        Layer(event, null, source, volume, pitch, delay)

    private fun at(delay: Int, holder: Holder<SoundEvent>, source: SoundSource, volume: Float, pitch: Float) =
        Layer(null, holder, source, volume, pitch, delay)

    // ---- The cues ----

    /** A city's charter is granted: the town bell, the toast's chime, the bell again a fifth higher, a bright note to close. */
    fun playCharterFanfare(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 0.8f),
        at(0, SoundEvents.UI_TOAST_IN, SoundSource.PLAYERS, 0.9f, 1.0f),
        at(6, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.7f, 1.2f),
        at(12, SoundEvents.NOTE_BLOCK_CHIME, SoundSource.PLAYERS, 0.6f, 1.6f),
        at(16, SoundEvents.BELL_RESONATE, SoundSource.BLOCKS, 0.5f, 1.0f),
    )

    /** A city climbs to a new Era: the beacon wakes, amethyst answers, then a rising bell triad rings out over it. */
    fun playEraAscension(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.2f, 0.9f),
        at(4, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.BLOCKS, 1.0f, 0.8f),
        at(10, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 0.8f),
        at(13, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.75f, 1.0f),
        at(16, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.6f, 1.2f),
        at(22, SoundEvents.BELL_RESONATE, SoundSource.BLOCKS, 0.6f, 1.0f),
    )

    /** A foundry heat: the hammer on the anvil over the furnace's crackle, a second lighter strike, the fire settling. */
    fun playFoundryForge(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.8f, 0.7f),
        at(0, SoundEvents.BLASTFURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 1.0f, 0.9f),
        at(5, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.55f, 0.85f),
        at(9, SoundEvents.LAVA_POP, SoundSource.BLOCKS, 0.5f, 0.8f),
        at(12, SoundEvents.BLASTFURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 0.8f, 0.75f),
    )

    /** The ley answers: an amethyst chime over the conduit's hum, two softer chimes climbing after it. */
    fun playLeyPulse(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 0.9f, 1.0f),
        at(0, SoundEvents.CONDUIT_AMBIENT_SHORT, SoundSource.AMBIENT, 0.8f, 1.1f),
        at(5, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 0.7f, 1.26f),
        at(10, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 0.5f, 1.5f),
    )

    /** A Rift-Gate jump: the portal's rush (quiet and quickened), the ender blink, an amethyst shimmer trailing off. */
    fun playRiftJump(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.PORTAL_TRAVEL, SoundSource.PLAYERS, 0.3f, 1.5f),
        at(0, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.9f, 0.9f),
        at(3, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.7f, 1.4f),
        at(6, SoundEvents.CHORUS_FRUIT_TELEPORT, SoundSource.PLAYERS, 0.5f, 1.2f),
        at(9, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.5f, 1.7f),
    )

    /** A World-Wonder stands: the beacons wake, the challenge fanfare, then high bells ringing it in. */
    fun playWonderComplete(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.4f, 0.8f),
        at(0, SoundEvents.BEACON_POWER_SELECT, SoundSource.BLOCKS, 1.0f, 1.0f),
        at(8, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.2f, 1.0f),
        at(20, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 1.6f),
        at(24, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.8f, 2.0f),
        at(30, SoundEvents.BELL_RESONATE, SoundSource.BLOCKS, 0.7f, 1.4f),
    )

    /** A Convergence Crisis breaks: the raid horn carries far, the wither's cry low beneath it, the horn again. */
    fun playCrisisHorn(level: Level, pos: BlockPos) = cue(
        level, pos,
        at(0, SoundEvents.RAID_HORN, SoundSource.HOSTILE, 4.0f, 0.9f),
        at(10, SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 0.6f, 0.55f),
        at(30, SoundEvents.RAID_HORN, SoundSource.HOSTILE, 3.0f, 0.75f),
    )

    // ---- Playing ----

    private fun cue(level: Level, pos: BlockPos, vararg layers: Layer) {
        val server = level as? ServerLevel ?: return
        val now = server.server.tickCount
        val queue = EmpireHudSync.ticking() && pending.size + layers.size <= MAX_PENDING
        for (layer in layers) {
            if (layer.delay <= 0 || !queue) play(server, pos, layer)
            else pending.add(Pending(now + layer.delay, server, pos.immutable(), layer))
        }
    }

    private fun play(level: ServerLevel, pos: BlockPos, layer: Layer) {
        val event = layer.event
        val holder = layer.holder
        if (event != null) {
            level.playSound(null, pos, event, layer.source, layer.volume, layer.pitch)
        } else if (holder != null) {
            level.playSound(null, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, holder, layer.source, layer.volume, layer.pitch)
        }
    }

    /** Every server tick (from [EmpireHudSync]): plays the layers that are due. */
    fun tick(server: MinecraftServer) {
        if (pending.isEmpty()) return
        val now = server.tickCount
        val due = pending.filter { now >= it.due }
        if (due.isEmpty()) return
        pending.removeAll(due.toSet())
        for (p in due) play(p.level, p.pos, p.layer)
    }

    /** Drops whatever is still waiting (the server stopped). */
    fun reset() {
        pending.clear()
    }
}
