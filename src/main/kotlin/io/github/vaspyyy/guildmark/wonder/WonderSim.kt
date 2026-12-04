package io.github.vaspyyy.guildmark.wonder

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.LeyLines
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.empire.EmpireHudSync
import io.github.vaspyyy.guildmark.empire.EmpireSoundCues
import io.github.vaspyyy.guildmark.empire.Era
import io.github.vaspyyy.guildmark.empire.LivingCityBridge
import io.github.vaspyyy.guildmark.entity.EmpireEntities
import io.github.vaspyyy.guildmark.entity.RiftArchonEntity
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.registry.ModEntities
import io.github.vaspyyy.guildmark.war.DiplomacyData
import io.github.vaspyyy.guildmark.war.DiplomaticStance
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.world.BossEvent
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.AABB
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import java.util.UUID

/**
 * Era V Simulation Engine (Slice 6):
 * - Monumental block-by-block World-Wonder construction (Distant Horizons landmarks)
 * - Continental Aether Power Grid & daily harmonized payouts / strain scrubbing
 * - Instant Continental Rift-Freight Gate revenue & Sovereign Portals
 * - Endgame Continental / Abyssal Convergence Crisis (3 phases + Archon boss)
 */
object WonderSim {
    /** Runtime tracking for the active Phase-3 Archon of the Fractured Rift boss. */
    private val activeArchons = HashSet<UUID>()

    /** Runtime tracking for active crisis vanguard mobs (slaying them advances crisis progress). */
    private val crisisMobs = HashSet<UUID>()

    /** Live bossbar shown to players near an active Endgame Convergence Crisis. */
    private val crisisBar = ServerBossEvent(
        UUID.randomUUID(),
        Component.empty(),
        BossEvent.BossBarColor.PURPLE,
        BossEvent.BossBarOverlay.NOTCHED_10,
    ).apply { isVisible = false }

    /** Seconds between two Ward-Golem rallies, per player (the console and /empire crisis rally share it). */
    const val RALLY_COOLDOWN_SECONDS = 30

    /** No two World-Wonders may be anchored closer than this (horizontal blocks): their blueprints would overlap. */
    const val WONDER_SPACING = 28

    /** Game time of each player's last successful rally (runtime). */
    private val lastRally = HashMap<UUID, Long>()

    /** Server ticks the crisis has been loaded with nothing tracked fighting for it (re-spawn guard, runtime). */
    private var crisisIdleTicks = 0

    fun register() {
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
        bus.addListener(LivingDeathEvent::class.java, ::onEntityDeath)
        bus.addListener(ServerStoppedEvent::class.java) { _ -> clearRuntime() }
    }

    /** Forgets the crisis' tracked mobs, the rally cooldowns and hides the crisis bossbar (the server stopped). */
    private fun clearRuntime() {
        activeArchons.clear()
        crisisMobs.clear()
        lastRally.clear()
        crisisIdleTicks = 0
        crisisBar.removeAllPlayers()
        crisisBar.isVisible = false
    }

    /** Commissions a new Era V World-Wonder centered on [anchor], which must stand inside the city that pays for it. */
    fun commissionWonder(level: ServerLevel, player: ServerPlayer, anchor: BlockPos, kind: WonderKind): CivicLegitimacy.Verdict {
        val data = WonderData.get(level)
        val empires = Empires.peek(level)
        // No fallback to the player's own city: a Wonder raised outside its city would build over other people's land
        val city = empires?.at(anchor)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))

        if (city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        if (data.wonders.any { it.anchor == anchor }) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.already_at_plinth"))
        }
        val crowded = data.wonders.firstOrNull {
            val dx = (it.anchor.x - anchor.x).toLong()
            val dz = (it.anchor.z - anchor.z).toLong()
            dx * dx + dz * dz < WONDER_SPACING.toLong() * WONDER_SPACING
        }
        if (crowded != null) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.wonder.too_close", crowded.kind.label, WONDER_SPACING),
            )
        }
        if (data.wonders.any { it.kind == kind && !it.completed }) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.already_building", kind.label))
        }
        if (!player.isCreative && city.treasury < kind.costMarks) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }

        if (!player.isCreative) {
            city.treasury -= kind.costMarks
            empires.changed()
        }
        val steps = WonderBlueprints.stepsFor(kind)
        data.addWonder(kind, city.id, city.name, anchor, steps.size, VillageBoards.day(level))

        level.playSound(null, anchor, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.2f, 0.9f)
        level.sendParticles(ParticleTypes.END_ROD, anchor.x + 0.5, anchor.y + 1.5, anchor.z + 0.5, 45, 2.0, 2.5, 2.0, 0.06)

        val broadcast = Component.translatable("message.guildmark.wonder.commissioned", kind.label, city.name, steps.size)
            .withStyle(ChatFormatting.GOLD)
        for (p in level.server.playerList.players) p.sendSystemMessage(broadcast)
        return CivicLegitimacy.Verdict(true, broadcast)
    }

    /** Links a Rift-Freight Gate near [player] to another gate by name. */
    fun linkGate(level: ServerLevel, player: ServerPlayer, targetName: String): CivicLegitimacy.Verdict {
        val data = WonderData.peek(level)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.rift.none"))
        val here = data.gates.minByOrNull { it.pos.distSqr(player.blockPosition()) }
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.rift.none"))
        if (here.pos.distSqr(player.blockPosition()) > 32 * 32) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.rift.too_far"))
        }
        val target = data.gateByName(targetName)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.rift.not_found", targetName))
        if (target.id == here.id) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.rift.self"))
        }
        here.linkedGateId = target.id
        target.linkedGateId = here.id
        data.changed()
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.wonder.rift.linked", here.name, target.name))
    }

    /** Triggers or escalates the Endgame Continental / Abyssal Convergence Crisis. */
    fun triggerCrisis(level: ServerLevel, player: ServerPlayer?): CivicLegitimacy.Verdict {
        val data = WonderData.get(level)
        if (data.crisis.active) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.wonder.crisis.already_active", data.crisis.phase, data.crisis.targetCityName),
            )
        }
        val empires = Empires.peek(level)
        val city = if (player != null) {
            empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
        } else {
            empires?.cities?.maxByOrNull { it.prosperity }
        } ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))

        val targetPos = player?.blockPosition() ?: city.center
        data.crisis = CrisisRec(
            active = true,
            phase = 1,
            targetCityId = city.id,
            targetCityName = city.name,
            targetPos = targetPos,
            progress = 0,
            startedDay = VillageBoards.day(level),
            victories = data.crisis.victories,
        )
        data.changed()

        val msg = Component.translatable("message.guildmark.wonder.crisis.started", city.name).withStyle(ChatFormatting.DARK_PURPLE)
        for (p in level.server.playerList.players) {
            p.sendSystemMessage(msg)
            p.playSound(SoundEvents.WITHER_SPAWN, 0.75f, 0.7f)
        }
        crisisIdleTicks = 0
        spawnCrisisWave(level, targetPos, 1)
        EmpireSoundCues.playCrisisHorn(level, targetPos)
        EmpireHudSync.sendImmediateCity(level, city.id)
        return CivicLegitimacy.Verdict(true, msg)
    }

    /** Rallies allied Civic Ward-Golems around the player during an active Convergence Crisis, once per 30 seconds. */
    fun rallyDefenders(level: ServerLevel, player: ServerPlayer): CivicLegitimacy.Verdict {
        val data = WonderData.peek(level)
        if (data == null || !data.crisis.active) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.wonder.crisis.none"))
        }
        val now = level.gameTime
        val last = lastRally[player.uuid]
        val waitTicks = if (last == null || now < last) 0L else RALLY_COOLDOWN_SECONDS * 20L - (now - last)
        if (waitTicks > 0L) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("gui.guildmark.machine.wonder.rally_cooldown", (waitTicks + 19L) / 20L),
            )
        }
        lastRally[player.uuid] = now
        val pos = player.blockPosition()
        var spawned = 0
        for (i in 0 until 2) {
            val angle = i * Math.PI
            val sx = pos.x + (kotlin.math.cos(angle) * 4.0).toInt()
            val sz = pos.z + (kotlin.math.sin(angle) * 4.0).toInt()
            val sy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz)
            // spawnWardGolem adds the golem to the world itself
            val golem = EmpireEntities.spawnWardGolem(level, BlockPos(sx, sy, sz), data.crisis.targetCityName) ?: continue
            golem.addEffect(MobEffectInstance(MobEffects.STRENGTH, 20 * 240, 1))
            golem.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 20 * 240, 1))
            spawned++
        }
        player.addEffect(MobEffectInstance(MobEffects.REGENERATION, 20 * 60, 1))
        player.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 20 * 60, 0))
        level.playSound(null, pos, SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 1.0f, 1.15f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.wonder.crisis.rallied", spawned))
    }

    private fun tick(server: MinecraftServer) {
        if (!Empire.enabled()) return
        val level = server.overworld()
        val data = WonderData.peek(level) ?: return

        // 1. Block-by-block World-Wonder construction (12 blocks every 10 ticks = smooth, dramatic skyline growth)
        if (server.tickCount % 10 == 3) {
            tickWonderBuilders(level, data)
        }

        // 2. Daily Continental Aether Grid, Rift-Freight Dividends & Organic Crisis Check
        if (server.tickCount % 60 == 43) {
            tickDailyGridAndRifts(level, data)
        }

        // 3. Ambient shimmer particles on completed Wonders & active Crisis check
        if (server.tickCount % 40 == 17) {
            tickAmbientEffects(level, data)
        }

        // 4. Sync live Convergence Crisis Bossbar every 10 ticks
        if (server.tickCount % 10 == 5) {
            syncCrisisBossbar(level, data)
        }

        // 5. Keep an active crisis winnable: after a restart (or its mobs despawning) nothing is tracked any more
        if (server.tickCount % 20 == 11) {
            recoverCrisis(level, data)
        }
    }

    /**
     * An active crisis with no tracked Archon or vanguard left (the runtime sets are empty after a restart, and a mob
     * may despawn or be removed) would never end. Once its target has been loaded with nothing tracked for over 100
     * ticks, this adopts an Archon still standing within 64 blocks, or sends the current phase's wave again.
     */
    private fun recoverCrisis(level: ServerLevel, data: WonderData) {
        val c = data.crisis
        if (!c.active || !level.isLoaded(c.targetPos) || !entitiesLoadedAround(level, c.targetPos)) {
            crisisIdleTicks = 0
            return
        }
        // Forget tracked mobs that are gone (dead, despawned or removed), so the sets can empty. The battlefield's
        // entities are loaded here, so a mob not found really is gone rather than waiting in an unloaded chunk.
        activeArchons.removeIf { (level.getEntity(it) as? LivingEntity)?.isAlive != true }
        crisisMobs.removeIf { (level.getEntity(it) as? LivingEntity)?.isAlive != true }
        if (activeArchons.isNotEmpty() || crisisMobs.isNotEmpty()) {
            crisisIdleTicks = 0
            return
        }
        crisisIdleTicks += 20
        if (crisisIdleTicks <= 100) return
        crisisIdleTicks = 0

        val archons = level.getEntitiesOfClass(RiftArchonEntity::class.java, AABB(c.targetPos).inflate(64.0)) { it.isAlive }
        if (c.phase >= 3 && archons.isNotEmpty()) {
            archons.forEach { activeArchons.add(it.uuid) }
            return
        }
        spawnCrisisWave(level, c.targetPos, c.phase.coerceIn(1, 3))
    }

    /** Whether the entities of every chunk within two chunks of [pos] (the crisis battlefield) are loaded. */
    private fun entitiesLoadedAround(level: ServerLevel, pos: BlockPos): Boolean {
        val cx = pos.x shr 4
        val cz = pos.z shr 4
        for (dx in -2..2) for (dz in -2..2) {
            if (!level.areEntitiesLoaded(ChunkPos.pack(cx + dx, cz + dz))) return false
        }
        return true
    }

    private fun syncCrisisBossbar(level: ServerLevel, data: WonderData) {
        val c = data.crisis
        if (!c.active) {
            if (crisisBar.isVisible) {
                crisisBar.isVisible = false
                crisisBar.removeAllPlayers()
            }
            return
        }
        crisisBar.isVisible = true
        crisisBar.name = Component.translatable("bossbar.guildmark.empire.crisis", c.phase, c.targetCityName, c.progress)
        val archon = activeArchons.firstOrNull()?.let { level.getEntity(it) as? LivingEntity }
        crisisBar.progress = if (archon != null && archon.isAlive && archon.maxHealth > 0f) {
            (archon.health / archon.maxHealth).coerceIn(0f, 1f)
        } else {
            (1f - c.progress / 100f).coerceIn(0.05f, 1f)
        }
        val nearby = level.players().filter { it.blockPosition().distSqr(c.targetPos) <= 180 * 180 }.toSet()
        for (p in crisisBar.players.toList()) {
            if (p !in nearby) crisisBar.removePlayer(p)
        }
        for (p in nearby) crisisBar.addPlayer(p)
    }

    private fun tickWonderBuilders(level: ServerLevel, data: WonderData) {
        var dirty = false
        for (wonder in data.wonders) {
            if (wonder.completed) continue
            if (!level.isLoaded(wonder.anchor)) continue

            val steps = WonderBlueprints.stepsFor(wonder.kind)
            wonder.totalBlocks = steps.size
            val budget = 14
            var placed = 0
            val empires = Empires.peek(level)
            while (wonder.cursor < steps.size && placed < budget) {
                val step = steps[wonder.cursor++]
                val pos = wonder.anchor.offset(step.offset)
                // A protected (player-built, recognized) plot is never built over: the Wonder leaves that block alone
                val protectedPlot = empires?.at(pos)?.protectedPlotAt(pos) != null
                if (!protectedPlot && pos.y < level.maxY - 2 && pos.y > level.minY + 2) {
                    level.setBlock(pos, step.state, Block.UPDATE_ALL)
                    if (placed % 4 == 0) {
                        level.sendParticles(
                            ParticleTypes.END_ROD,
                            pos.x + 0.5, pos.y + 0.5, pos.z + 0.5,
                            2, 0.25, 0.25, 0.25, 0.02,
                        )
                    }
                }
                placed++
                dirty = true
            }

            if (placed > 0) {
                level.playSound(null, wonder.anchor, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.45f, 1.1f)
            }

            val pct = wonder.percent
            val milestone = (pct / 25) * 25
            if (milestone >= 25 && milestone > wonder.lastMilestone && wonder.cursor < steps.size) {
                wonder.lastMilestone = milestone
                val msg = Component.translatable("message.guildmark.wonder.milestone", wonder.kind.label, wonder.cityName, milestone)
                    .withStyle(ChatFormatting.AQUA)
                for (p in level.server.playerList.players) p.sendSystemMessage(msg)
            }

            if (wonder.cursor >= steps.size) {
                wonder.completed = true
                wonder.lastMilestone = 100
                dirty = true
                onWonderCompleted(level, wonder)
            }
        }
        if (dirty) data.changed()
    }

    private fun onWonderCompleted(level: ServerLevel, wonder: WonderRec) {
        val empires = Empires.peek(level)
        val city = empires?.byId(wonder.cityId)
        if (city != null) {
            city.prosperity = (city.prosperity + 120).coerceAtMost(9999)
            city.morale = (city.morale + 20).coerceAtMost(100)
            if (city.era.ordinal < Era.TRANSCENDENT.ordinal) {
                city.era = Era.TRANSCENDENT
            }
            empires.changed()
            LivingCityBridge.noteChronicle(level, city.bellPos, LivingCityBridge.NOTE_WONDER, wonder.kind.label.string)
        }
        level.playSound(null, wonder.anchor, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.BLOCKS, 1.4f, 1.0f)
        level.sendParticles(ParticleTypes.END_ROD, wonder.anchor.x + 0.5, wonder.anchor.y + 20.0, wonder.anchor.z + 0.5, 90, 6.0, 12.0, 6.0, 0.08)

        val msg = Component.translatable("message.guildmark.wonder.completed", wonder.kind.label, wonder.cityName)
            .withStyle(ChatFormatting.GOLD)
        for (p in level.server.playerList.players) {
            p.sendSystemMessage(msg)
        }
        EmpireSoundCues.playWonderComplete(level, wonder.anchor)
        EmpireHudSync.sendImmediateCity(level, wonder.cityId)
    }

    private fun tickDailyGridAndRifts(level: ServerLevel, data: WonderData) {
        val today = VillageBoards.day(level)
        if (data.lastGridDay >= today) return
        data.lastGridDay = today
        var dirty = true

        val empires = Empires.peek(level)
        val aether = AetherData.peek(level)

        // 1. Harmonized Reactors scrub local Aether-Strain and pay Grid Dividends
        for (r in data.reactors) {
            if (r.harmonized) {
                aether?.addStrain(r.pos, -8.0)
            } else {
                aether?.addStrain(r.pos, 6.0)
            }
            val city = empires?.byId(r.cityId)
            if (city != null) {
                city.treasury += (r.megawatts / 6).coerceIn(10, 65)
            }
        }

        // 2. Completed World-Wonders deliver daily dividends & regional strain purification
        val hasRiftEngine = data.hasCompleted(WonderKind.RIFT_ENGINE)
        for (w in data.wonders) {
            if (!w.completed) continue
            aether?.addStrain(w.anchor, -w.kind.strainScrub)
            val city = empires?.byId(w.cityId)
            if (city != null) {
                city.treasury += w.kind.dailyDividend
                if (w.kind == WonderKind.FLOATING_CITADEL) {
                    city.morale = (city.morale + 5).coerceAtMost(100)
                }
            }
        }

        // 3. Linked Rift-Freight Gates deliver massive Era V Inter-Continental Freight Marks
        val linkedGates = data.gates.filter { it.linkedGateId != -1 }
        if (linkedGates.size >= 2) {
            val mult = if (hasRiftEngine) 2 else 1
            for (g in linkedGates) {
                val city = empires?.byId(g.cityId) ?: continue
                city.treasury += (45 + linkedGates.size * 12).coerceAtMost(140) * mult
            }
        }

        // 4. Organic Convergence Crisis Check: if a Transcendent city pushes local Aether-Strain >= 80
        if (!data.crisis.active && empires != null && aether != null) {
            val strainedCity = empires.cities.firstOrNull {
                it.era == Era.TRANSCENDENT && AetherData.strainAt(level, it.center) >= 80.0
            }
            if (strainedCity != null) {
                triggerCrisis(level, null)
            }
        }

        empires?.changed()
        if (dirty) data.changed()
    }

    private fun tickAmbientEffects(level: ServerLevel, data: WonderData) {
        for (w in data.wonders) {
            if (!w.completed || !level.isLoaded(w.anchor)) continue
            val topY = when (w.kind) {
                WonderKind.CELESTIAL_HARVESTER -> 52.0
                WonderKind.FLOATING_CITADEL -> 53.0
                WonderKind.RIFT_ENGINE -> 18.0
            }
            level.sendParticles(
                if (w.kind == WonderKind.RIFT_ENGINE) ParticleTypes.PORTAL else ParticleTypes.END_ROD,
                w.anchor.x + 0.5, w.anchor.y + topY, w.anchor.z + 0.5,
                6, 1.5, 1.5, 1.5, 0.03,
            )
            // Floating Citadel grants inspiring sovereign aura to nearby players
            if (w.kind == WonderKind.FLOATING_CITADEL) {
                for (p in level.players()) {
                    if (p.blockPosition().distSqr(w.anchor) <= 96 * 96) {
                        p.addEffect(MobEffectInstance(MobEffects.SPEED, 20 * 6, 0, true, false))
                        p.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 20 * 6, 0, true, false))
                    }
                }
            }
        }
    }

    private fun spawnCrisisWave(level: ServerLevel, center: BlockPos, phase: Int) {
        val count = when (phase) {
            1 -> 5
            2 -> 7
            else -> 4
        }
        val mobType = when (phase) {
            1 -> ModEntities.RIME_HOLLOW.get()
            2 -> ModEntities.CINDER_HOLLOW.get()
            else -> ModEntities.GLIMMER_HOLLOW.get()
        }
        for (i in 0 until count) {
            val angle = (i.toDouble() / count) * Math.PI * 2.0
            val sx = center.x + (kotlin.math.cos(angle) * 14.0).toInt()
            val sz = center.z + (kotlin.math.sin(angle) * 14.0).toInt()
            val sy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz)
            val entity = mobType.create(level, EntitySpawnReason.EVENT) ?: continue
            entity.setPos(sx + 0.5, sy.toDouble(), sz + 0.5)
            entity.addEffect(MobEffectInstance(MobEffects.STRENGTH, 20 * 600, phase - 1))
            entity.addEffect(MobEffectInstance(MobEffects.GLOWING, 20 * 600, 0, false, false))
            level.addFreshEntity(entity)
            crisisMobs.add(entity.uuid)
        }

        if (phase >= 3) {
            val sx = center.x + 12
            val sz = center.z
            val sy = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz)
            // The bespoke Archon of the Fractured Rift (spawnRiftArchon adds it to the world; this system keeps its bar)
            EmpireEntities.spawnRiftArchon(level, BlockPos(sx, sy, sz))?.let {
                activeArchons.add(it.uuid)
                val bossMsg = Component.translatable("message.guildmark.wonder.crisis.archon_arrived").withStyle(ChatFormatting.DARK_PURPLE)
                for (p in level.server.playerList.players) p.sendSystemMessage(bossMsg)
            }
        }
    }

    private fun onEntityDeath(event: LivingDeathEvent) {
        val victim: LivingEntity = event.entity
        val level = victim.level() as? ServerLevel ?: return
        val data = WonderData.peek(level) ?: return
        if (!data.crisis.active) return

        // An Archon counts even untracked (after a restart), as long as it falls in the final phase near the crisis
        val wasArchon = activeArchons.remove(victim.uuid) || (
            victim is RiftArchonEntity && data.crisis.phase >= 3 &&
                victim.blockPosition().distSqr(data.crisis.targetPos) <= 160.0 * 160.0
            )
        val wasVanguard = crisisMobs.remove(victim.uuid)
        if (!wasArchon && !wasVanguard) return

        val killer = event.source.entity as? ServerPlayer

        if (wasArchon) {
            completeCrisisVictory(level, data, killer)
            return
        }

        data.crisis.progress = (data.crisis.progress + 14).coerceAtMost(100)
        if (data.crisis.phase == 1 && data.crisis.progress >= 35) {
            data.crisis.phase = 2
            val msg = Component.translatable("message.guildmark.wonder.crisis.phase2", data.crisis.targetCityName)
                .withStyle(ChatFormatting.RED)
            for (p in level.server.playerList.players) p.sendSystemMessage(msg)
            spawnCrisisWave(level, data.crisis.targetPos, 2)
        } else if (data.crisis.phase == 2 && data.crisis.progress >= 75) {
            data.crisis.phase = 3
            spawnCrisisWave(level, data.crisis.targetPos, 3)
        }
        data.changed()
    }

    private fun completeCrisisVictory(level: ServerLevel, data: WonderData, killer: ServerPlayer?) {
        val cityName = data.crisis.targetCityName
        val cityId = data.crisis.targetCityId
        val targetPos = data.crisis.targetPos

        data.crisis.active = false
        data.crisis.phase = 0
        data.crisis.progress = 100
        data.crisis.victories += 1
        data.changed()
        activeArchons.clear()
        crisisIdleTicks = 0

        // Calm regional Aether-Strain into golden harmony
        AetherData.peek(level)?.addStrain(targetPos, -100.0)

        // Reward empire treasury & global diplomatic prestige
        val empires = Empires.peek(level)
        val city = empires?.byId(cityId)
        if (city != null) {
            city.treasury += 500
            city.prosperity = (city.prosperity + 200).coerceAtMost(9999)
            city.morale = 100
            empires.changed()
        }
        val dip = DiplomacyData.peek(level)
        if (dip != null) {
            for (power in dip.powers) {
                if (power.stance != DiplomaticStance.AT_WAR) {
                    power.relation = (power.relation + 30).coerceAtMost(100)
                }
            }
            dip.changed()
        }

        // Award Transcendent Victory Spoils to the champion
        if (killer != null) {
            killer.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.ABYSSAL_CORE.get(), 3), Prediction.SERVER_ONLY)
            killer.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.STARFORGED_INGOT.get(), 8), Prediction.SERVER_ONLY)
            killer.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.SOVEREIGN_CROWN.get(), 1), Prediction.SERVER_ONLY)
        }

        level.playSound(null, targetPos, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.5f, 1.0f)
        val msg = Component.translatable("message.guildmark.wonder.crisis.victory", cityName, data.crisis.victories)
            .withStyle(ChatFormatting.GOLD)
        for (p in level.server.playerList.players) p.sendSystemMessage(msg)
    }

    /** Formats a live Continental Aether Grid readout for a player. */
    fun sendGridReport(level: ServerLevel, player: ServerPlayer) {
        val data = WonderData.peek(level)
        val mw = data?.totalGridPower() ?: 0
        val reactors = data?.reactors?.size ?: 0
        val gates = data?.gates?.size ?: 0
        val completedWonders = data?.wonders?.count { it.completed } ?: 0
        val ley = LeyLines.strength(level, player.blockPosition())
        player.sendSystemMessage(
            Component.translatable("message.guildmark.wonder.grid.report", mw, reactors, gates, completedWonders, ley)
                .withStyle(ChatFormatting.AQUA),
        )
    }
}
