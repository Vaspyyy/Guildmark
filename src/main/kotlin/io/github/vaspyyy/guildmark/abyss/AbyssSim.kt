package io.github.vaspyyy.guildmark.abyss

import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CharterCity
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.entity.AbyssWardenEntity
import io.github.vaspyyy.guildmark.entity.EmpireEntities
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.registry.ModEntities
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
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.levelgen.Heightmap
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Stratified Abyss strongholds ([AbyssStructures]), layer hazards ([AbyssHazards]), Layer Warden fights, Garrisoned FOB
 * hoisting, and NPC Expedition Companies (Slice 5).
 */
object AbyssSim {
    /** The Y every layer's stronghold floor sits on. */
    const val VAULT_Y = -48

    /** Below this Y a player counts as down in the Abyss (the lift console and the ascend fallback agree on it). */
    const val UNDERGROUND_Y = -20

    /** Active Layer Warden boss UUID -> layer depth (runtime). */
    private val activeWardens = HashMap<UUID, Int>()

    /** Active Layer Warden boss UUID -> live ServerBossEvent (runtime). */
    private val wardenBars = HashMap<UUID, ServerBossEvent>()

    /** Remembers each delving player's surface return lift position (runtime). */
    private val returnLift = HashMap<UUID, BlockPos>()

    /** Whether the saved FOB strongholds were handed to [AbyssHazards] since the server started. */
    private var hazardsPrimed = false

    fun register() {
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
        bus.addListener(LivingDeathEvent::class.java, ::onBossDeath)
        bus.addListener(ServerStoppedEvent::class.java) { _ -> clearRuntime() }
    }

    /** Forgets every runtime map and hides the Warden bossbars (the server stopped; the next world starts clean). */
    private fun clearRuntime() {
        for (bar in wardenBars.values) bar.removeAllPlayers()
        wardenBars.clear()
        activeWardens.clear()
        returnLift.clear()
        hazardsPrimed = false
        AbyssHazards.clearRuntime()
    }

    /** The stronghold centre for layer [layerNum] delved from the lift at [liftPos], for a layer with no FOB yet. */
    fun vaultCenterFor(liftPos: BlockPos, layerNum: Int): BlockPos =
        BlockPos(liftPos.x + (layerNum - 1) * AbyssStructures.VAULT_STRIDE, VAULT_Y, liftPos.z)

    /** The city whose treasury an Abyss order charges: the one [player] stands in, else their own first city. */
    private fun cityFor(level: ServerLevel, player: ServerPlayer): CharterCity? {
        val empires = Empires.peek(level) ?: return null
        return empires.at(player.blockPosition()) ?: empires.ownedBy(player.uuid).firstOrNull()
    }

    /** Null when [player] may spend [city]'s treasury (its founder, or creative), otherwise the refusal. */
    private fun founderRefusal(player: ServerPlayer, city: CharterCity?): CivicLegitimacy.Verdict? = when {
        city == null -> CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        city.founder != player.uuid && !player.isCreative ->
            CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        else -> null
    }

    /** Carves (once) and enters layer [layerNum]'s stronghold beneath [liftPos]. */
    fun delve(level: ServerLevel, player: ServerPlayer, liftPos: BlockPos, layerNum: Int): CivicLegitimacy.Verdict {
        val data = AbyssData.get(level)
        if (layerNum !in 1..5) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.abyss.bad_layer"))
        }
        if (layerNum > data.unlockedLayer && !player.isCreative) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.abyss.locked", layerNum, data.unlockedLayer),
            )
        }

        val layer = AbyssLayer.of(layerNum)
        // A garrisoned layer keeps its own stronghold (older worlds' FOBs sit 28 blocks apart), else the lift's stride
        val fob = data.fobFor(layerNum)
        val vaultCenter = fob?.vaultPos ?: vaultCenterFor(liftPos, layerNum)
        AbyssStructures.carveStronghold(level, vaultCenter, layer)
        AbyssHazards.registerActiveVault(vaultCenter, layerNum)

        // Legacy Slice-5 vaults placed their return lift at z = -7; preserve that landing when present
        val legacyReturn = vaultCenter.offset(0, 0, -7)
        val returnPos = if (level.getBlockState(legacyReturn).`is`(IndustryRegistry.ABYSS_LIFT.get())) {
            legacyReturn
        } else {
            vaultCenter.offset(AbyssStructures.ENTRY_LIFT_OFFSET)
        }
        if (!level.getBlockState(returnPos).`is`(IndustryRegistry.ABYSS_LIFT.get())) {
            level.setBlock(returnPos, IndustryRegistry.ABYSS_LIFT.get().defaultBlockState(), Block.UPDATE_ALL)
        }
        returnLift[player.uuid] = liftPos

        val entry = returnPos.offset(0, 1, 1)
        for (pos in listOf(entry, entry.above())) {
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL)
            }
        }
        player.teleportTo(level, entry.x + 0.5, entry.y.toDouble(), entry.z + 0.5, emptySet(), 0f, 0f, false)
        level.playSound(null, entry, SoundEvents.PORTAL_TRAVEL, SoundSource.BLOCKS, 0.7f, 0.75f)
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, entry.x + 0.5, entry.y + 1.0, entry.z + 0.5, 25, 1.5, 0.8, 1.5, 0.04)

        // If no FOB is garrisoned on this layer yet, wake the Layer Guardians & Warden only if no encounter is already alive
        if (fob == null) {
            val vaultBox = net.minecraft.world.phys.AABB(vaultCenter).inflate(22.0, 12.0, 22.0)
            val alreadyActive = level.getEntitiesOfClass(
                io.github.vaspyyy.guildmark.entity.AbyssWardenEntity::class.java,
                vaultBox,
            ) { it.isAlive }.isNotEmpty() || level.getEntitiesOfClass(
                LivingEntity::class.java,
                vaultBox,
            ) { it.isAlive && it is net.minecraft.world.entity.monster.Enemy }.size >= 2
            if (!alreadyActive) {
                val bossOrigin = if (returnPos == legacyReturn) {
                    vaultCenter.offset(0, 1, 2)
                } else {
                    vaultCenter.offset(AbyssStructures.BOSS_SPAWN_OFFSET)
                }
                spawnLayerEncounter(level, bossOrigin, layer)
            }
            return CivicLegitimacy.Verdict(
                true,
                Component.translatable("message.guildmark.abyss.entered_hostile", layerNum, layer.label),
            )
        }
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.abyss.entered_fob", layerNum, layer.label),
        )
    }

    /**
     * Returns a delving player up the lift-shaft to the surface. The surface lift is only remembered until a restart,
     * so a player still down in the Abyss without one climbs out at the nearest FOB's lift, or straight up where they
     * stand. False only when there is nowhere to send them (on the surface with no remembered lift).
     */
    fun ascend(level: ServerLevel, player: ServerPlayer): Boolean {
        val surface = returnLift.remove(player.uuid)
        if (surface != null) {
            val target = surface.above()
            player.teleportTo(level, target.x + 0.5, target.y.toDouble(), target.z + 0.5, emptySet(), player.yRot, player.xRot, false)
            level.playSound(null, target, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.9f, 0.9f)
            player.sendOverlayMessage(Component.translatable("message.guildmark.abyss.ascended").withStyle(ChatFormatting.GOLD))
            return true
        }
        val here = player.blockPosition()
        if (here.y >= UNDERGROUND_Y) return false
        val fob = AbyssData.peek(level)?.fobs
            ?.filter { flatDistSqr(it.vaultPos, here) <= 64.0 * 64.0 }
            ?.minByOrNull { flatDistSqr(it.vaultPos, here) }
        val x = fob?.liftPos?.x ?: here.x
        val z = fob?.liftPos?.z ?: here.z
        val top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)
        val target = BlockPos(x, top, z)
        player.teleportTo(level, x + 0.5, top.toDouble(), z + 0.5, emptySet(), player.yRot, player.xRot, false)
        level.playSound(null, target, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.9f, 0.9f)
        player.sendOverlayMessage(Component.translatable("gui.guildmark.machine.abyss.ascend_fallback").withStyle(ChatFormatting.GOLD))
        return true
    }

    private fun flatDistSqr(a: BlockPos, b: BlockPos): Double {
        val dx = (a.x - b.x).toDouble()
        val dz = (a.z - b.z).toDouble()
        return dx * dx + dz * dz
    }

    /** The surface Abyss Lift nearest [around] (within 4 blocks), the one an FOB order made there means. */
    private fun nearestSurfaceLift(level: ServerLevel, around: BlockPos): BlockPos? {
        var best: BlockPos? = null
        var bestDist = Double.MAX_VALUE
        for (pos in BlockPos.betweenClosed(around.offset(-4, -2, -4), around.offset(4, 2, 4))) {
            if (pos.y < UNDERGROUND_Y || !level.getBlockState(pos).`is`(IndustryRegistry.ABYSS_LIFT.get())) continue
            val d = pos.distSqr(around)
            if (d < bestDist) {
                bestDist = d
                best = pos.immutable()
            }
        }
        return best
    }

    /**
     * Establishes a Garrisoned Forward Operating Base (FOB) on an unlocked layer for daily ore hoisting. [liftPos] is the
     * surface lift it is ordered from (the console passes it; the command finds the lift nearest the player). The FOB
     * takes over the stronghold that lift delves into, carving it if nobody has yet, and pitches its camp in the hall.
     */
    fun establishFob(level: ServerLevel, player: ServerPlayer, layerNum: Int, liftPos: BlockPos? = null): CivicLegitimacy.Verdict {
        val data = AbyssData.get(level)
        if (layerNum !in 1..5 || (layerNum > data.unlockedLayer && !player.isCreative)) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.abyss.locked", layerNum, data.unlockedLayer))
        }
        if (data.fobFor(layerNum) != null) {
            // An FOB already holds this layer: building another would wipe its stored ore and charge twice
            return CivicLegitimacy.Verdict(false, Component.translatable("gui.guildmark.machine.abyss.fob_exists", layerNum))
        }
        if (liftPos == null && player.blockY < UNDERGROUND_Y) {
            return CivicLegitimacy.Verdict(false, Component.translatable("gui.guildmark.machine.abyss.surface_only"))
        }
        val layer = AbyssLayer.of(layerNum)
        val city = cityFor(level, player)
        founderRefusal(player, city)?.let { return it }
        city!!
        if (!player.isCreative && city.treasury < layer.fobCostMarks) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) {
            city.treasury -= layer.fobCostMarks
            Empires.get(level).changed()
        }

        val lift = liftPos ?: nearestSurfaceLift(level, player.blockPosition()) ?: player.blockPosition()
        val vaultCenter = vaultCenterFor(lift, layerNum)
        AbyssStructures.carveStronghold(level, vaultCenter, layer)
        AbyssHazards.registerActiveVault(vaultCenter, layerNum)
        AbyssStructures.buildFobCamp(level, vaultCenter, layer)
        data.putFob(FobRec(layerNum, lift.immutable(), vaultCenter, 0, 0, VillageBoards.day(level)))
        level.playSound(null, lift, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.9f, 1.0f)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.abyss.fob_built", layerNum, layer.label, layer.dailyDeepIron, layer.dailyVoidstone),
        )
    }

    /** Dispatches an NPC Expedition Company into an unlocked Abyss layer (peaceful alternative to personal delving). */
    fun dispatchCompany(level: ServerLevel, player: ServerPlayer, layerNum: Int): CivicLegitimacy.Verdict {
        val data = AbyssData.get(level)
        val clamped = layerNum.coerceIn(1, 5)
        if (clamped > data.unlockedLayer && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.abyss.locked", clamped, data.unlockedLayer))
        }
        val cost = 100 * clamped
        val city = cityFor(level, player)
        founderRefusal(player, city)?.let { return it }
        city!!
        if (!player.isCreative && city.treasury < cost) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) {
            city.treasury -= cost
            Empires.get(level).changed()
        }
        data.addCompany(player.uuid, clamped, VillageBoards.day(level) + 1L)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.abyss.company_sent", clamped, cost),
        )
    }

    /** Collects all Deep-Iron & Voidstone hoisted to the surface by your garrisoned Abyssal FOBs, in full stacks. */
    fun collectHoist(level: ServerLevel, player: ServerPlayer): Int {
        val data = AbyssData.peek(level) ?: return 0
        var iron = 0
        var voidstone = 0
        for (fob in data.fobs) {
            iron += fob.storedDeepIron
            voidstone += fob.storedVoidstone
            fob.storedDeepIron = 0
            fob.storedVoidstone = 0
        }
        if (iron + voidstone == 0) return 0
        data.changed()
        give(player, IndustryRegistry.DEEP_IRON.get(), iron)
        give(player, IndustryRegistry.VOIDSTONE.get(), voidstone)
        level.playSound(null, player.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 0.9f, 1.1f)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.abyss.hoist_collected", iron, voidstone).withStyle(ChatFormatting.LIGHT_PURPLE),
        )
        return iron + voidstone
    }

    /** Hands [amount] of [item] over in stacks of up to 64, so nothing over a stack is lost. */
    private fun give(player: ServerPlayer, item: Item, amount: Int) {
        var left = amount
        while (left > 0) {
            val n = left.coerceAtMost(64)
            player.inventory.placeItemBackInInventory(ItemStack(item, n), Prediction.SERVER_ONLY)
            left -= n
        }
    }

    private fun tick(server: MinecraftServer) {
        val level = server.overworld()

        // Saved FOB strongholds keep their wards and hazards across a restart: hand them to AbyssHazards once
        if (!hazardsPrimed) {
            hazardsPrimed = true
            AbyssData.peek(level)?.fobs?.forEach { if (it.layer in 1..5) AbyssHazards.registerActiveVault(it.vaultPos, it.layer) }
        }
        if (server.tickCount % 40 == 13) AbyssHazards.tick(level)

        if (server.tickCount % 10 == 7 && wardenBars.isNotEmpty()) {
            val stale = ArrayList<UUID>()
            for ((uuid, bar) in wardenBars) {
                val mob = level.getEntity(uuid) as? LivingEntity
                if (mob == null || !mob.isAlive) {
                    bar.removeAllPlayers()
                    stale.add(uuid)
                    continue
                }
                bar.progress = (mob.health / mob.maxHealth.coerceAtLeast(1f)).coerceIn(0f, 1f)
                val nearby = level.players().filter { it.blockPosition().distSqr(mob.blockPosition()) <= 48 * 48 }.toSet()
                for (p in bar.players.toList()) if (p !in nearby) bar.removePlayer(p)
                for (p in nearby) bar.addPlayer(p)
            }
            for (u in stale) {
                wardenBars.remove(u)
                activeWardens.remove(u)
            }
        }

        if (server.tickCount % 60 != 51 || !Empire.enabled()) return
        val data = AbyssData.peek(level) ?: return
        val today = VillageBoards.day(level)
        var dirty = false

        // 1. Daily subterranean FOB extraction
        for (fob in data.fobs) {
            if (fob.lastHoistDay >= today) continue
            fob.lastHoistDay = today
            val layer = AbyssLayer.of(fob.layer)
            fob.storedDeepIron = (fob.storedDeepIron + layer.dailyDeepIron).coerceAtMost(64)
            fob.storedVoidstone = (fob.storedVoidstone + layer.dailyVoidstone).coerceAtMost(64)
            dirty = true
        }

        // 2. Returning NPC Abyssal Expedition Companies: a company waits at the lift-head until its owner is online,
        // so a player who is away never loses its haul
        val done = data.companies.filter { today >= it.returnDay }.toList()
        for (comp in done) {
            val player = level.server.playerList.getPlayer(comp.owner) ?: continue
            data.companies.remove(comp)
            dirty = true
            val layer = AbyssLayer.of(comp.layer)
            player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.DEEP_IRON.get(), layer.dailyDeepIron), Prediction.SERVER_ONLY)
            if (layer.dailyVoidstone > 0) {
                player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.VOIDSTONE.get(), layer.dailyVoidstone), Prediction.SERVER_ONLY)
            }
            if (comp.layer >= 5) {
                player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.ABYSSAL_CORE.get(), 1), Prediction.SERVER_ONLY)
            }
            data.unlockUpTo(comp.layer + 1)
            player.sendSystemMessage(
                Component.translatable("message.guildmark.abyss.company_returned", comp.layer, layer.dailyDeepIron, layer.dailyVoidstone)
                    .withStyle(ChatFormatting.LIGHT_PURPLE),
            )
        }
        if (dirty) data.changed()
    }

    private fun onBossDeath(event: LivingDeathEvent) {
        wardenBars.remove(event.entity.uuid)?.removeAllPlayers()
        // A Warden this system spawned still counts after a restart (or its chunk unloading) emptied the runtime map
        val depth = activeWardens.remove(event.entity.uuid)
            ?: (event.entity as? AbyssWardenEntity)?.takeIf { it.managed }?.layer
            ?: return
        val level = event.entity.level() as? ServerLevel ?: return
        val data = AbyssData.get(level)
        data.unlockUpTo(depth + 1)

        val killer = event.source.entity as? ServerPlayer
        val pos = event.entity.blockPosition()
        event.entity.spawnAtLocation(level, ItemStack(IndustryRegistry.DEEP_IRON.get(), 4 + depth))
        if (depth >= 2) event.entity.spawnAtLocation(level, ItemStack(IndustryRegistry.VOIDSTONE.get(), depth))
        if (depth >= 5) event.entity.spawnAtLocation(level, ItemStack(IndustryRegistry.ABYSSAL_CORE.get(), 1))

        level.playSound(null, pos, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 0.85f)
        killer?.sendSystemMessage(
            Component.translatable("message.guildmark.abyss.warden_slain", depth, data.unlockedLayer).withStyle(ChatFormatting.GOLD),
        )
    }

    /** The first spot from [at] up to three blocks higher where a mob has room to stand (its feet and head clear). */
    private fun standable(level: ServerLevel, at: BlockPos): BlockPos {
        var spot = at
        repeat(3) {
            val clear = level.getBlockState(spot).getCollisionShape(level, spot).isEmpty &&
                level.getBlockState(spot.above()).getCollisionShape(level, spot.above()).isEmpty
            if (clear) return spot
            spot = spot.above()
        }
        return spot
    }

    /** The bespoke Layer Warden in the middle of the arena ([center]), its guardians in a ring of five blocks round it. */
    private fun spawnLayerEncounter(level: ServerLevel, center: BlockPos, layer: AbyssLayer) {
        EmpireEntities.spawnAbyssWarden(level, center, layer.depth)?.let {
            activeWardens[it.uuid] = layer.depth
            wardenBars[it.uuid] = ServerBossEvent(
                UUID.randomUUID(),
                Component.translatable("bossbar.guildmark.empire.abyss_warden", layer.depth),
                BossEvent.BossBarColor.PURPLE,
                BossEvent.BossBarOverlay.NOTCHED_6,
            )
        }
        val mobType = when (layer.depth) {
            1 -> ModEntities.HOLLOW_SOLDIER.get()
            2 -> ModEntities.CINDER_HOLLOW.get()
            3 -> ModEntities.MIRE_HOLLOW.get()
            4 -> ModEntities.RIME_HOLLOW.get()
            else -> ModEntities.GLIMMER_HOLLOW.get()
        }
        for (i in 1 until layer.guardianCount) {
            val angle = (i * Math.PI * 2.0) / layer.guardianCount
            val at = standable(level, center.offset((cos(angle) * 5.0).toInt(), 0, (sin(angle) * 5.0).toInt()))
            val mob: LivingEntity = mobType.create(level, EntitySpawnReason.EVENT) ?: continue
            mob.snapTo(at.x + 0.5, at.y.toDouble(), at.z + 0.5, level.random.nextFloat() * 360f, 0f)
            level.addFreshEntity(mob)
        }
    }
}
