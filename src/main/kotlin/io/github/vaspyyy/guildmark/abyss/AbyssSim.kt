package io.github.vaspyyy.guildmark.abyss

import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.Empire
import io.github.vaspyyy.guildmark.empire.Empires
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
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import java.util.UUID

/**
 * Stratified Abyss Vault generator, Layer Boss fights, Garrisoned FOB hoisting, and
 * NPC Expedition Companies (Slice 5).
 */
object AbyssSim {
    /** Active Layer Warden boss UUID -> layer depth (runtime). */
    private val activeWardens = HashMap<UUID, Int>()

    /** Active Layer Warden boss UUID -> live ServerBossEvent (runtime). */
    private val wardenBars = HashMap<UUID, ServerBossEvent>()

    /** Remembers each delving player's surface return lift position (runtime). */
    private val returnLift = HashMap<UUID, BlockPos>()

    fun register() {
        val bus = NeoForge.EVENT_BUS
        bus.addListener(ServerTickEvent.Post::class.java) { tick(it.server) }
        bus.addListener(LivingDeathEvent::class.java, ::onBossDeath)
    }

    /** Carves/enters a physical subterranean Abyss Vault at Y=-48 beneath [liftPos] for [layerNum]. */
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
        val vaultCenter = BlockPos(liftPos.x + (layerNum - 1) * 28, -48, liftPos.z)
        carveVault(level, vaultCenter, layer)

        // Place a return Abyss Lift on the safe entry ledge
        val returnPos = vaultCenter.offset(0, 0, -7)
        level.setBlock(returnPos, IndustryRegistry.ABYSS_LIFT.get().defaultBlockState(), Block.UPDATE_ALL)
        returnLift[player.uuid] = liftPos

        val entry = returnPos.offset(0, 1, 1)
        player.teleportTo(level, entry.x + 0.5, entry.y.toDouble(), entry.z + 0.5, emptySet(), 0f, 0f, false)
        level.playSound(null, entry, SoundEvents.PORTAL_TRAVEL, SoundSource.BLOCKS, 0.7f, 0.75f)
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, entry.x + 0.5, entry.y + 1.0, entry.z + 0.5, 25, 1.5, 0.8, 1.5, 0.04)

        // If no FOB is garrisoned on this layer yet, wake the Layer Guardians & Abyssal Layer Warden!
        if (data.fobFor(layerNum) == null) {
            spawnLayerEncounter(level, vaultCenter, layer)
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

    /** Returns a delving player back up the lift-shaft to the surface. */
    fun ascend(level: ServerLevel, player: ServerPlayer): Boolean {
        val surface = returnLift.remove(player.uuid) ?: return false
        val target = surface.above()
        player.teleportTo(level, target.x + 0.5, target.y.toDouble(), target.z + 0.5, emptySet(), player.yRot, player.xRot, false)
        level.playSound(null, target, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.9f, 0.9f)
        player.sendOverlayMessage(Component.translatable("message.guildmark.abyss.ascended").withStyle(ChatFormatting.GOLD))
        return true
    }

    /** Establishes a Garrisoned Forward Operating Base (FOB) on an unlocked layer for daily ore hoisting. */
    fun establishFob(level: ServerLevel, player: ServerPlayer, layerNum: Int): CivicLegitimacy.Verdict {
        val data = AbyssData.get(level)
        if (layerNum !in 1..5 || (layerNum > data.unlockedLayer && !player.isCreative)) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.abyss.locked", layerNum, data.unlockedLayer))
        }
        val layer = AbyssLayer.of(layerNum)
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (!player.isCreative && city.treasury < layer.fobCostMarks) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) city.treasury -= layer.fobCostMarks
        empires?.changed()

        val liftPos = player.blockPosition()
        val vaultPos = BlockPos(liftPos.x + (layerNum - 1) * 28, -48, liftPos.z)
        data.putFob(FobRec(layerNum, liftPos, vaultPos, 0, 0, VillageBoards.day(level)))
        level.playSound(null, liftPos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.9f, 1.0f)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.abyss.fob_built", layerNum, layer.label, layer.dailyDeepIron, layer.dailyVoidstone),
        )
    }

    /** Dispatches an NPC Expedition Company into an Abyss layer (peaceful alternative to personal delving). */
    fun dispatchCompany(level: ServerLevel, player: ServerPlayer, layerNum: Int): CivicLegitimacy.Verdict {
        val data = AbyssData.get(level)
        val clamped = layerNum.coerceIn(1, 5)
        val cost = 100 * clamped
        val empires = Empires.peek(level)
        val city = empires?.at(player.blockPosition()) ?: empires?.ownedBy(player.uuid)?.firstOrNull()
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (!player.isCreative && city.treasury < cost) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
        }
        if (!player.isCreative) city.treasury -= cost
        empires?.changed()
        data.addCompany(player.uuid, clamped, VillageBoards.day(level) + 1L)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.abyss.company_sent", clamped, cost),
        )
    }

    /** Collects all Deep-Iron & Voidstone hoisted to the surface by your garrisoned Abyssal FOBs. */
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
        if (iron > 0) player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.DEEP_IRON.get(), iron.coerceAtMost(64)), Prediction.SERVER_ONLY)
        if (voidstone > 0) player.inventory.placeItemBackInInventory(ItemStack(IndustryRegistry.VOIDSTONE.get(), voidstone.coerceAtMost(64)), Prediction.SERVER_ONLY)
        level.playSound(null, player.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 0.9f, 1.1f)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.abyss.hoist_collected", iron, voidstone).withStyle(ChatFormatting.LIGHT_PURPLE),
        )
        return iron + voidstone
    }

    private fun tick(server: MinecraftServer) {
        val level = server.overworld()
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

        // 2. Returning NPC Abyssal Expedition Companies
        val done = data.companies.filter { today >= it.returnDay }.toList()
        for (comp in done) {
            data.companies.remove(comp)
            dirty = true
            val layer = AbyssLayer.of(comp.layer)
            val player = level.server.playerList.getPlayer(comp.owner) ?: continue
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
        val depth = activeWardens.remove(event.entity.uuid) ?: return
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

    /** Carves an atmospheric 17x8x17 deepslate-pillared Abyssal Vault safely underground. */
    private fun carveVault(level: ServerLevel, center: BlockPos, layer: AbyssLayer) {
        val m = BlockPos.MutableBlockPos()
        val floorBlock = when (layer.depth) {
            1 -> Blocks.DEEPSLATE_TILES
            2 -> Blocks.POLISHED_BLACKSTONE_BRICKS
            3 -> Blocks.MOSSY_STONE_BRICKS
            4 -> Blocks.CRYING_OBSIDIAN
            else -> Blocks.BLACKSTONE
        }.defaultBlockState()
        val wallBlock = Blocks.DEEPSLATE_BRICKS.defaultBlockState()

        for (dx in -8..8) for (dz in -8..8) for (dy in 0..7) {
            m.set(center.x + dx, center.y + dy, center.z + dz)
            val edge = dx == -8 || dx == 8 || dz == -8 || dz == 8
            val state = when {
                dy == 0 -> floorBlock
                dy == 7 || edge -> wallBlock
                else -> Blocks.AIR.defaultBlockState()
            }
            level.setBlock(m, state, Block.UPDATE_CLIENTS)
        }
        // Four corner pillars with soul lanterns
        for ((px, pz) in listOf(-4 to -4, 4 to -4, -4 to 4, 4 to 4)) {
            for (dy in 1..6) {
                level.setBlock(center.offset(px, dy, pz), Blocks.CHISELED_DEEPSLATE.defaultBlockState(), Block.UPDATE_CLIENTS)
            }
            level.setBlock(center.offset(px, 2, pz + if (pz < 0) 1 else -1), Blocks.SOUL_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS)
        }
    }

    private fun spawnLayerEncounter(level: ServerLevel, center: BlockPos, layer: AbyssLayer) {
        val mobType = when (layer.depth) {
            1 -> ModEntities.HOLLOW_SOLDIER.get()
            2 -> ModEntities.CINDER_HOLLOW.get()
            3 -> ModEntities.MIRE_HOLLOW.get()
            4 -> ModEntities.RIME_HOLLOW.get()
            else -> ModEntities.GLIMMER_HOLLOW.get()
        }
        for (i in 0 until layer.guardianCount) {
            val angle = (i * Math.PI * 2.0) / layer.guardianCount
            val at = center.offset((kotlin.math.cos(angle) * 5.0).toInt(), 1, (kotlin.math.sin(angle) * 5.0).toInt())
            val mob: LivingEntity? = mobType.create(level, EntitySpawnReason.EVENT)
            if (mob != null) {
                mob.snapTo(at.x + 0.5, at.y.toDouble(), at.z + 0.5, 0f, 0f)
                if (i == 0) {
                    mob.customName = Component.translatable("entity.guildmark.abyss_warden", layer.depth).withStyle(ChatFormatting.LIGHT_PURPLE)
                    mob.isCustomNameVisible = true
                    mob.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 20 * 300, (layer.depth - 1).coerceAtMost(2)))
                    mob.addEffect(MobEffectInstance(MobEffects.STRENGTH, 20 * 300, (layer.depth / 2).coerceAtMost(2)))
                    activeWardens[mob.uuid] = layer.depth
                    wardenBars[mob.uuid] = ServerBossEvent(
                        UUID.randomUUID(),
                        Component.translatable("bossbar.guildmark.empire.abyss_warden", layer.depth),
                        BossEvent.BossBarColor.PURPLE,
                        BossEvent.BossBarOverlay.NOTCHED_6,
                    )
                }
                level.addFreshEntity(mob)
            }
        }
    }
}
