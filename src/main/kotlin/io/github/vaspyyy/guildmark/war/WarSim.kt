package io.github.vaspyyy.guildmark.war

import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CharterCity
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.empire.PlotRole
import io.github.vaspyyy.guildmark.entity.EmpireEntities
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.industry.RailNetworkData
import io.github.vaspyyy.guildmark.registry.ModEntities
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.townsfolk.Towns
import io.github.vaspyyy.guildmark.townsfolk.Townsfolk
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
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.levelgen.Heightmap
import net.neoforged.bus.api.EventPriority
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import java.util.UUID

/**
 * Hybrid War-Table & Live Materialized Battle engine + Blueprint Ruin/Repair (Slice 4).
 *
 * - Distant fronts resolve abstractly each day from Regiment power + Supply Lines (Granaries,
 *   Foundries, Rail lines) vs. Rival military power.
 * - Whenever the player leads a live front (from the War Table or `/empire war assault`), a real
 *   battle materializes in-world with allied defenders + rival doctrine assault troops; defeating
 *   them swings the war front by +45 and pays immediate battle spoils.
 * - Any explosion damage inside a chartered city outside protected plots is snapshotted into
 *   [WarData.repairQueue] so BuilderCrews can restore every damaged block cleanly.
 */
object WarSim {
    /** Active materialized battle enemies mapped to their campaign id (runtime only). */
    private val liveEnemies = HashMap<UUID, Int>()

    /** Active Rival Marshal boss UUID -> crimson War Assault bossbar (runtime only). */
    private val marshalBars = HashMap<UUID, ServerBossEvent>()

    fun register() {
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
        bus.addListener(LivingDeathEvent::class.java, ::onEntityDeath)
        // Capture explosion scars BEFORE blocks are removed (after Homestead/Plot protection runs)
        bus.addListener(EventPriority.LOW, ExplosionEvent.Detonate::class.java, ::onCityExplosion)
        bus.addListener(ServerStoppedEvent::class.java) { _ -> clearRuntime() }
    }

    /** Forgets every live battle and hides every Marshal bossbar (the server stopped; a new world starts clean). */
    private fun clearRuntime() {
        for (bar in marshalBars.values) bar.removeAllPlayers()
        marshalBars.clear()
        liveEnemies.clear()
    }

    /** Null when [player] may act for [city] (its founder, or creative), otherwise the refusal. */
    private fun founderRefusal(player: ServerPlayer, city: CharterCity?): CivicLegitimacy.Verdict? = when {
        player.isCreative -> null
        city == null -> CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        city.founder != player.uuid -> CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        else -> null
    }

    /** Computes supply readiness (50..150%) for [city] from granaries, smithies, and rail links. */
    fun supplyRating(level: ServerLevel, city: CharterCity): Int {
        var score = 70
        score += city.plots.count { it.role == PlotRole.GRANARY || it.role == PlotRole.FARMHOUSE } * 12
        score += city.plots.count { it.role == PlotRole.SMITHY || it.role == PlotRole.KEEP } * 10
        val rail = RailNetworkData.peek(level)
        if (rail != null) {
            val cityStations = rail.stations.filter { it.cityId == city.id }
            val links = cityStations.sumOf { rail.linesOf(it.id).size }
            score += links * 18
        }
        return score.coerceIn(50, 150)
    }

    fun declareWar(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        founderRefusal(player, city)?.let { return it }
        val dip = DiplomacyData.get(level)
        val power = dip.of(doctrine)
        if (power.stance == DiplomaticStance.AT_WAR) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.already_war", power.displayName))
        }
        power.stance = DiplomaticStance.AT_WAR
        power.relation = (power.relation - 50).coerceAtLeast(-100)
        dip.changed()

        val war = WarData.get(level)
        if (war.campaignAgainst(doctrine) == null) {
            war.addCampaign(city.id, doctrine, VillageBoards.day(level))
        }
        level.playSound(null, player.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 0.9f, 0.9f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.declared", power.displayName))
    }

    fun offerPeace(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val dip = DiplomacyData.get(level)
        val power = dip.of(doctrine)
        if (power.stance != DiplomaticStance.AT_WAR) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.not_at_war", power.displayName))
        }
        // Peace is signed by the founder of the city waging the campaign (or, with none on record, the player's own city)
        val empires = Empires.peek(level)
        val campCity = WarData.peek(level)?.campaignAgainst(doctrine)?.let { empires?.byId(it.cityId) }
        val city = campCity ?: empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
        founderRefusal(player, city)?.let { return it }
        power.stance = DiplomaticStance.RIVALRY
        power.relation = (power.relation + 20).coerceAtMost(0)
        dip.changed()
        WarData.peek(level)?.let { w ->
            w.campaigns.removeIf { it.target == doctrine }
            w.changed()
        }
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.peace_signed", power.displayName))
    }

    fun raiseRegiment(level: ServerLevel, player: ServerPlayer, kind: RegimentKind): CivicLegitimacy.Verdict {
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        if (city.era.ordinal < kind.minEra.ordinal) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.regiment_era", kind.label, kind.minEra.label))
        }
        if (!player.isCreative && city.treasury < kind.costMarks) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) city.treasury -= kind.costMarks
        empires?.changed()
        val war = WarData.get(level)
        war.addRegiment(city.id, kind)
        level.playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON.value(), SoundSource.PLAYERS, 0.9f, 1.0f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.regiment_raised", kind.label, city.name, kind.costMarks))
    }

    /**
     * Materializes an active campaign into a live in-world battle right around [player]:
     * spawns allied city guards/iron golem support + rival doctrine assault troops.
     */
    fun materializeBattle(level: ServerLevel, player: ServerPlayer, doctrine: RivalDoctrine): CivicLegitimacy.Verdict {
        val war = WarData.get(level)
        val camp = war.campaignAgainst(doctrine)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.no_campaign", doctrine.guild.displayName))
        founderRefusal(player, Empires.peek(level)?.byId(camp.cityId))?.let { return it }
        if (camp.liveWaveActive && liveEnemies.values.any { it == camp.id }) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.wave_active"))
        }

        val origin = player.blockPosition()
        camp.liveWaveActive = true
        war.changed()

        // 1. Spawn allied defenders proportional to your standing regiments
        val regCount = war.regimentsOf(camp.cityId).size.coerceIn(1, 3)
        val town = Towns.at(level, origin)
        repeat(regCount) { i ->
            val p = surfaceNear(level, origin, 4 + i, i * 2 - 2) ?: return@repeat
            Townsfolk.spawn(level, p, TownRole.GUARD, home = origin, town = town)
        }
        if (war.regimentsOf(camp.cityId).any { it.kind == RegimentKind.WARD_KNIGHTS }) {
            surfaceNear(level, origin, -4, 3)?.let { p ->
                // A Consecrated Ward-Golem marches with the Ward-Knights (spawnWardGolem adds it to the world itself)
                EmpireEntities.spawnWardGolem(level, p, null)?.addEffect(MobEffectInstance(MobEffects.STRENGTH, 2400, 0))
            }
        }

        // 2. Spawn Rival Doctrine assault wave (5 foes + 1 named Marshal)
        var spawned = 0
        for (i in 0 until 6) {
            val angle = (i * Math.PI * 2.0) / 6.0
            val dx = (kotlin.math.cos(angle) * 16.0).toInt()
            val dz = (kotlin.math.sin(angle) * 16.0).toInt()
            val at = surfaceNear(level, origin, dx, dz) ?: continue
            if (i == 0) {
                // The rival power's bespoke Marshal leads the wave; this system keeps its bossbar and the wave's reward
                EmpireEntities.spawnRivalMarshal(level, at, doctrine, "${doctrine.guild.displayName} Marshal")?.let {
                    marshalBars[it.uuid] = ServerBossEvent(
                        UUID.randomUUID(),
                        Component.translatable("bossbar.guildmark.empire.war_assault", doctrine.guild.displayName),
                        BossEvent.BossBarColor.RED,
                        BossEvent.BossBarOverlay.NOTCHED_10,
                    )
                    liveEnemies[it.uuid] = camp.id
                    spawned++
                }
                continue
            }
            val mob: LivingEntity? = when (doctrine) {
                RivalDoctrine.ASHEN_CROWS -> ModEntities.HOLLOW_SOLDIER.get().create(level, EntitySpawnReason.EVENT)
                RivalDoctrine.IRON_HOUNDS -> if (i % 2 == 0) EntityTypes.VINDICATOR.create(level, EntitySpawnReason.EVENT)
                else ModEntities.HOLLOW_SOLDIER.get().create(level, EntitySpawnReason.EVENT)
                RivalDoctrine.SCARLET_LEDGER -> EntityTypes.PILLAGER.create(level, EntitySpawnReason.EVENT)
                RivalDoctrine.GILDED_STAG -> if (i == 0) EntityTypes.VINDICATOR.create(level, EntitySpawnReason.EVENT)
                else EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT)
            }
            if (mob != null) {
                mob.snapTo(at.x + 0.5, at.y.toDouble(), at.z + 0.5, level.random.nextFloat() * 360f, 0f)
                level.addFreshEntity(mob)
                liveEnemies[mob.uuid] = camp.id
                spawned++
            }
        }

        level.playSound(null, origin, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 1.0f, 0.85f)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.war.battle_started", doctrine.guild.displayName, spawned),
        )
    }

    /** Starts block-by-block Blueprint Repair for any siege-scarred blocks in [city]. */
    fun startRepair(level: ServerLevel, city: CharterCity): CivicLegitimacy.Verdict {
        val war = WarData.peek(level)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.no_repairs", city.name))
        val count = war.repairsFor(city.id)
        if (count == 0) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.war.no_repairs", city.name))
        }
        val cost = (count / 4).coerceIn(5, 80)
        if (city.treasury < cost) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        city.treasury -= cost
        Empires.get(level).changed()
        war.repairing = true
        war.changed()
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.war.repair_started", count, city.name, cost))
    }

    private fun tick(server: MinecraftServer) {
        if (!Empire.enabled()) return
        val level = server.overworld()

        // 0. Sync live Rival Marshal War Assault bossbars every 10 ticks
        if (server.tickCount % 10 == 9 && marshalBars.isNotEmpty()) {
            val stale = ArrayList<UUID>()
            for ((uuid, bar) in marshalBars) {
                val mob = level.getEntity(uuid) as? LivingEntity
                if (mob == null || !mob.isAlive) {
                    bar.removeAllPlayers()
                    stale.add(uuid)
                    continue
                }
                bar.progress = (mob.health / mob.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val nearby = level.players().filter { it.blockPosition().distSqr(mob.blockPosition()) <= 96 * 96 }.toSet()
                for (p in bar.players.toList()) if (p !in nearby) bar.removePlayer(p)
                for (p in nearby) bar.addPlayer(p)
            }
            for (u in stale) marshalBars.remove(u)
        }

        val war = WarData.peek(level) ?: return

        // 1. Block-by-block Blueprint Repair pass (every 6 ticks)
        if (war.repairing && server.tickCount % 6 == 3) {
            val next = war.repairQueue.firstOrNull { level.isLoaded(it.pos) }
            if (next != null) {
                level.setBlock(next.pos, next.state, Block.UPDATE_ALL)
                level.playSound(null, next.pos, SoundEvents.STONE_PLACE, SoundSource.BLOCKS, 0.5f, 1.1f)
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, next.pos.x + 0.5, next.pos.y + 0.6, next.pos.z + 0.5, 3, 0.2, 0.2, 0.2, 0.01)
                war.repairQueue.remove(next)
                if (war.repairQueue.isEmpty()) war.repairing = false
                war.changed()
            } else if (war.repairQueue.isEmpty()) {
                war.repairing = false
                war.changed()
            }
        }

        // 2. Daily abstract campaign resolution (every 60 ticks)
        if (server.tickCount % 60 != 43 || war.campaigns.isEmpty()) return
        val empires = Empires.peek(level) ?: return
        val dip = DiplomacyData.get(level)
        val today = VillageBoards.day(level)

        val resolved = ArrayList<CampaignRec>()
        var dirty = false
        for (camp in war.campaigns) {
            if (camp.lastTickDay >= today) continue
            camp.lastTickDay = today
            val city = empires.byId(camp.cityId) ?: continue
            val enemy = dip.of(camp.target)
            val supplyMult = supplyRating(level, city) / 100.0
            val ourPower = (war.totalPower(city.id) * supplyMult).toInt()
            val delta = ((ourPower - enemy.militaryPower) / 3).coerceIn(-25, 25)
            camp.progress = (camp.progress + delta).coerceIn(-100, 100)
            dirty = true

            if (camp.progress >= 100) {
                enemy.provinces = (enemy.provinces - 1).coerceAtLeast(1)
                enemy.militaryPower = (enemy.militaryPower - 15).coerceAtLeast(15)
                enemy.stance = DiplomaticStance.RIVALRY
                city.treasury += 180
                city.prosperity = (city.prosperity + 8).coerceAtMost(100)
                resolved.add(camp)
                empires.changed()
                dip.changed()
                level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
                    Component.translatable("message.guildmark.war.campaign_won", camp.target.guild.displayName, 180)
                        .withStyle(ChatFormatting.GOLD),
                )
            } else if (camp.progress <= -100) {
                city.treasury = (city.treasury - 100).coerceAtLeast(0)
                city.morale = (city.morale - 12).coerceAtLeast(15)
                camp.progress = -40
                empires.changed()
                level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
                    Component.translatable("message.guildmark.war.campaign_setback", camp.target.guild.displayName)
                        .withStyle(ChatFormatting.RED),
                )
            }
        }
        if (resolved.isNotEmpty()) {
            war.campaigns.removeAll(resolved)
            dirty = true
        }
        if (dirty) war.changed()
    }

    private fun onEntityDeath(event: LivingDeathEvent) {
        val victim = event.entity
        marshalBars.remove(victim.uuid)?.removeAllPlayers()
        val campId = liveEnemies.remove(victim.uuid) ?: return
        val level = victim.level() as? ServerLevel ?: return
        val war = WarData.peek(level) ?: return
        val camp = war.campaigns.firstOrNull { it.id == campId } ?: return

        // Check if the materialized wave is now completely defeated!
        if (liveEnemies.values.none { it == campId }) {
            camp.liveWaveActive = false
            camp.progress = (camp.progress + 45).coerceAtMost(100)
            war.changed()

            val killer = (event.source.entity as? ServerPlayer)
                ?: Empires.peek(level)?.byId(camp.cityId)?.let { level.server.playerList.getPlayer(it.founder) }
            if (killer != null) {
                val spoils = when (camp.target) {
                    RivalDoctrine.IRON_HOUNDS -> ItemStack(IndustryRegistry.TEMPERED_STEEL.get(), 4)
                    RivalDoctrine.GILDED_STAG -> ItemStack(IndustryRegistry.WARD_ALLOY.get(), 4)
                    RivalDoctrine.ASHEN_CROWS -> ItemStack(IndustryRegistry.AETHER_SHARD.get(), 4)
                    RivalDoctrine.SCARLET_LEDGER -> ItemStack(IndustryRegistry.TEMPERED_STEEL.get(), 3)
                }
                killer.inventory.placeItemBackInInventory(spoils, Prediction.SERVER_ONLY)
                killer.sendSystemMessage(
                    Component.translatable("message.guildmark.war.wave_cleared", camp.target.guild.displayName, camp.progress)
                        .withStyle(ChatFormatting.GOLD),
                )
                level.playSound(null, killer.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.9f, 1.0f)
            }
        }
    }

    /** Records non-protected blocks blown up inside a chartered city so BuilderCrews can restore them cleanly. */
    private fun onCityExplosion(event: ExplosionEvent.Detonate) {
        val level = event.level as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val empires = Empires.peek(level) ?: return
        if (empires.cities.isEmpty()) return

        var war: WarData? = null
        for (pos in event.affectedBlocks) {
            val city = empires.at(pos) ?: continue
            if (city.protectedPlotAt(pos) != null) continue
            val state = level.getBlockState(pos)
            if (state.isAir) continue
            if (war == null) war = WarData.get(level)
            war.recordDamage(city.id, pos, state)
        }
    }

    private fun surfaceNear(level: ServerLevel, origin: BlockPos, dx: Int, dz: Int): BlockPos? {
        val col = origin.offset(dx, 0, dz)
        if (!level.isLoaded(col)) return null
        return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col)
    }
}
