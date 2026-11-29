package io.github.vaspyyy.guildmark.aether

import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.registry.ModEntities
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.CropBlock
import net.minecraft.world.level.levelgen.Heightmap
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.level.BlockDropsEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent

/**
 * Regional Aether-Strain simulation & Playable Hubris loop (Slice 2).
 *
 * - Prayer Ward Pylons continuously scrub Aether-Strain across their 64x64 cell and neighbours.
 * - `HUMMING` & `SCARRED` zones drift with arcane particles; crops & foes harvested in `SCARRED`
 *   and `FRACTURED` regions yield rare [IndustryRegistry.AETHER_SHARD] and [IndustryRegistry.MUTANT_ESSENCE].
 * - `FRACTURED` regions (strain >= 80) periodically erupt into Aether Storms with warnings and
 *   hostile Hollow surges until contained by Prayer Wards.
 */
object AetherSim {
    private const val DECAY_EVERY = 100 // every 5 seconds
    private const val AMBIENT_EVERY = 20 // once per second

    fun register() {
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
        bus.addListener(BlockDropsEvent::class.java, ::onCropDrop)
        bus.addListener(LivingDeathEvent::class.java, ::onMobDeath)
    }

    private fun tick(server: MinecraftServer) {
        if (!Empire.enabled()) return
        val level = server.overworld()
        val store = AetherData.peek(level) ?: return
        val t = server.tickCount

        if (t % DECAY_EVERY == 19) {
            var dirty = false
            val empty = ArrayList<Long>()
            for ((key, cell) in store.cells) {
                val cx = (key and 0xFFFFFFFFL).toInt()
                val cz = (key ushr 32).toInt()
                val samplePos = BlockPos((cx shl 6) + 32, 64, (cz shl 6) + 32)
                val scrub = store.containmentAt(samplePos)
                val decay = 0.08 + scrub * 0.35
                if (cell.strain > 0.0) {
                    cell.strain = (cell.strain - decay).coerceAtLeast(0.0)
                    dirty = true
                }
                if (cell.strain <= 0.01 && cell.mutantHarvests == 0) empty.add(key)
            }
            for (k in empty) {
                store.cells.remove(k)
                dirty = true
            }
            if (dirty) store.changed()
        }

        if (t % AMBIENT_EVERY == 7) {
            for (player in level.players()) {
                tickPlayerAtmosphere(level, player, store)
            }
        }
    }

    private fun tickPlayerAtmosphere(level: ServerLevel, player: ServerPlayer, store: AetherData) {
        val pos = player.blockPosition()
        val cell = store.peekCell(AetherData.cellKey(pos)) ?: return
        if (cell.strain < AetherTier.HUMMING.minStrain) return

        val particle = when (cell.tier) {
            AetherTier.HUMMING -> ParticleTypes.PORTAL
            AetherTier.SCARRED -> ParticleTypes.WITCH
            AetherTier.FRACTURED -> ParticleTypes.SOUL_FIRE_FLAME
            AetherTier.CALM -> return
        }
        val count = when (cell.tier) {
            AetherTier.HUMMING -> 4
            AetherTier.SCARRED -> 10
            AetherTier.FRACTURED -> 18
            AetherTier.CALM -> 0
        }
        level.sendParticles(
            particle,
            player.x, player.y + 2.2, player.z,
            count, 8.0, 2.5, 8.0, 0.02,
        )

        // Fractured Aether Storm surge (at most once per in-game day per cell)
        if (cell.tier == AetherTier.FRACTURED && level.random.nextInt(30) == 0) {
            val today = VillageBoards.day(level)
            if (cell.lastStormDay < today) {
                cell.lastStormDay = today
                cell.strain = (cell.strain - 12.0).coerceAtLeast(50.0)
                store.changed()
                triggerAetherStorm(level, player)
            }
        }
    }

    private fun triggerAetherStorm(level: ServerLevel, player: ServerPlayer) {
        val pos = player.blockPosition()
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.aether.storm").withStyle(ChatFormatting.LIGHT_PURPLE),
        )
        level.playSound(null, pos, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER, 0.7f, 1.3f)
        level.sendParticles(ParticleTypes.WITCH, player.x, player.y + 3.0, player.z, 40, 10.0, 4.0, 10.0, 0.08)

        // Spawn 2 rift-borne Hollow Soldiers nearby unless peaceful
        repeat(2) {
            val dx = level.random.nextInt(17) - 8
            val dz = level.random.nextInt(17) - 8
            if (dx * dx + dz * dz < 25) return@repeat
            val col = pos.offset(dx, 0, dz)
            if (!level.isLoaded(col)) return@repeat
            val surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col)
            val hollow = ModEntities.HOLLOW_SOLDIER.get().create(level, EntitySpawnReason.EVENT) ?: return@repeat
            hollow.snapTo(surface.x + 0.5, surface.y.toDouble(), surface.z + 0.5, level.random.nextFloat() * 360f, 0f)
            level.addFreshEntity(hollow)
        }
    }

    /** Playable Hubris: crops harvested in Scarred/Fractured zones can yield Mutant Essence or Aether Shards. */
    private fun onCropDrop(event: BlockDropsEvent) {
        val level = event.level as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val crop = event.state.block as? CropBlock ?: return
        if (!crop.isMaxAge(event.state)) return

        val pos = event.pos
        val store = AetherData.peek(level) ?: return
        val cell = store.peekCell(AetherData.cellKey(pos)) ?: return
        if (cell.tier < AetherTier.SCARRED) return

        val chance = if (cell.tier == AetherTier.FRACTURED) 0.45 else 0.22
        if (level.random.nextDouble() < chance) {
            val dropItem = if (level.random.nextInt(3) == 0) IndustryRegistry.AETHER_SHARD.get() else IndustryRegistry.MUTANT_ESSENCE.get()
            event.drops.add(ItemEntity(level, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, ItemStack(dropItem, 1)))
            cell.mutantHarvests++
            store.changed()
            level.sendParticles(ParticleTypes.WITCH, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, 6, 0.3, 0.3, 0.3, 0.02)
        }
    }

    /** Playable Hubris: hostile mobs slain in Scarred/Fractured zones drop Aether Shards & Mutant Essence. */
    private fun onMobDeath(event: LivingDeathEvent) {
        val victim = event.entity
        if (victim !is Enemy) return
        val level = victim.level() as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val store = AetherData.peek(level) ?: return
        val cell = store.peekCell(AetherData.cellKey(victim.blockPosition())) ?: return
        if (cell.tier < AetherTier.SCARRED) return

        val chance = if (cell.tier == AetherTier.FRACTURED) 0.65 else 0.30
        if (level.random.nextDouble() < chance) {
            val item = if (level.random.nextBoolean()) IndustryRegistry.AETHER_SHARD.get() else IndustryRegistry.MUTANT_ESSENCE.get()
            victim.spawnAtLocation(level, ItemStack(item, 1))
        }
    }
}
