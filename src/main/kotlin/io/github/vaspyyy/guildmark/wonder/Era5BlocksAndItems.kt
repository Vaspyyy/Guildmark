package io.github.vaspyyy.guildmark.wonder

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.aether.LeyLines
import io.github.vaspyyy.guildmark.empire.Empires
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Prediction
import net.minecraft.util.RandomSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult

/**
 * Era V Harmonized Aether Reactor (`guildmark:aether_reactor`).
 *
 * Bridges Sorcery (local Ley-Line draw) and Prayer (Ward Containment) into clean Continental
 * Power Grid output. Sneak-right-click to toggle Harmonized vs Overclocked mode, or right-click
 * while holding an Aether Shard to distill a Transcendent Capacitor when Grid Power >= 200 MW.
 */
class AetherReactorBlock(props: Properties) : Block(props) {
    override fun setPlacedBy(level: Level, pos: BlockPos, state: BlockState, placer: LivingEntity?, stack: ItemStack) {
        super.setPlacedBy(level, pos, state, placer, stack)
        val srv = level as? ServerLevel ?: return
        val city = Empires.cityAt(srv, pos)
        val ley = LeyLines.strength(srv, pos)
        val rec = WonderData.get(srv).addReactor(city?.id ?: -1, pos, ley, true)
        if (placer is ServerPlayer) {
            placer.sendOverlayMessage(
                Component.translatable("message.guildmark.wonder.reactor.placed", rec.megawatts, ley)
                    .withStyle(ChatFormatting.AQUA),
            )
            srv.playSound(null, pos, SoundEvents.BEACON_POWER_SELECT, SoundSource.BLOCKS, 0.9f, 1.1f)
        }
    }

    override fun affectNeighborsAfterRemoval(state: BlockState, level: ServerLevel, pos: BlockPos, moved: Boolean) {
        WonderData.peek(level)?.removeReactorAt(pos)
        super.affectNeighborsAfterRemoval(state, level, pos, moved)
    }

    override fun useWithoutItem(state: BlockState, level: Level, pos: BlockPos, player: Player, hit: BlockHitResult): InteractionResult {
        if (level.isClientSide) return InteractionResult.SUCCESS
        val srv = level as ServerLevel
        val sp = player as ServerPlayer
        val data = WonderData.get(srv)
        val rec = data.reactorAt(pos) ?: data.addReactor(Empires.cityAt(srv, pos)?.id ?: -1, pos, LeyLines.strength(srv, pos), true)

        if (sp.isShiftKeyDown) {
            rec.harmonized = !rec.harmonized
            rec.leyStrength = LeyLines.strength(srv, pos)
            data.changed()
            val key = if (rec.harmonized) "message.guildmark.wonder.reactor.harmonized" else "message.guildmark.wonder.reactor.overclocked"
            sp.sendOverlayMessage(Component.translatable(key, rec.megawatts).withStyle(if (rec.harmonized) ChatFormatting.AQUA else ChatFormatting.LIGHT_PURPLE))
            srv.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.9f, if (rec.harmonized) 1.2f else 0.7f)
            return InteractionResult.CONSUME
        }

        srv.sendParticles(ParticleTypes.END_ROD, pos.x + 0.5, pos.y + 1.2, pos.z + 0.5, 16, 0.5, 0.5, 0.5, 0.03)
        WonderSim.sendGridReport(srv, sp)
        return InteractionResult.CONSUME
    }

    override fun animateTick(state: BlockState, level: Level, pos: BlockPos, random: RandomSource) {
        if (random.nextInt(3) == 0) {
            level.addParticle(
                ParticleTypes.END_ROD,
                pos.x + 0.2 + random.nextDouble() * 0.6,
                pos.y + 1.05,
                pos.z + 0.2 + random.nextDouble() * 0.6,
                0.0, 0.04, 0.0,
            )
        }
    }
}

/**
 * Era V Continental Rift-Freight Gate (`guildmark:rift_gate`).
 *
 * Right-click to Sovereign-Jump instantaneously to the linked Rift-Gate across continents.
 * Sneak-right-click to cycle link target to the next registered gate in the empire.
 */
class RiftGateBlock(props: Properties) : Block(props) {
    override fun setPlacedBy(level: Level, pos: BlockPos, state: BlockState, placer: LivingEntity?, stack: ItemStack) {
        super.setPlacedBy(level, pos, state, placer, stack)
        val srv = level as? ServerLevel ?: return
        val city = Empires.cityAt(srv, pos)
        val data = WonderData.get(srv)
        val name = if (city != null) "${city.name} Rift-Gate" else "Rift-Gate #${data.nextGateId}"
        val rec = data.addGate(name, city?.id ?: -1, pos)
        if (placer is ServerPlayer) {
            placer.sendOverlayMessage(
                Component.translatable("message.guildmark.wonder.rift.registered", rec.name)
                    .withStyle(ChatFormatting.LIGHT_PURPLE),
            )
            srv.playSound(null, pos, SoundEvents.PORTAL_TRIGGER, SoundSource.BLOCKS, 0.75f, 1.2f)
        }
    }

    override fun affectNeighborsAfterRemoval(state: BlockState, level: ServerLevel, pos: BlockPos, moved: Boolean) {
        WonderData.peek(level)?.removeGateAt(pos)
        super.affectNeighborsAfterRemoval(state, level, pos, moved)
    }

    override fun useWithoutItem(state: BlockState, level: Level, pos: BlockPos, player: Player, hit: BlockHitResult): InteractionResult {
        if (level.isClientSide) return InteractionResult.SUCCESS
        val srv = level as ServerLevel
        val sp = player as ServerPlayer
        val data = WonderData.get(srv)
        val here = data.gateAt(pos) ?: data.addGate("Rift-Gate #${data.nextGateId}", Empires.cityAt(srv, pos)?.id ?: -1, pos)

        val others = data.gates.filter { it.id != here.id }
        if (others.isEmpty()) {
            sp.sendOverlayMessage(Component.translatable("message.guildmark.wonder.rift.need_pair").withStyle(ChatFormatting.GRAY))
            return InteractionResult.CONSUME
        }

        if (sp.isShiftKeyDown) {
            val idx = others.indexOfFirst { it.id == here.linkedGateId }
            val next = others[(idx + 1) % others.size]
            here.linkedGateId = next.id
            data.changed()
            sp.sendOverlayMessage(Component.translatable("message.guildmark.wonder.rift.linked", here.name, next.name).withStyle(ChatFormatting.GOLD))
            srv.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.8f, 1.15f)
            return InteractionResult.CONSUME
        }

        val target = data.gateById(here.linkedGateId) ?: others.first()
        val dest = target.pos.above()
        srv.sendParticles(ParticleTypes.PORTAL, pos.x + 0.5, pos.y + 1.0, pos.z + 0.5, 30, 0.6, 0.8, 0.6, 0.1)
        sp.teleportTo(srv, dest.x + 0.5, dest.y.toDouble(), dest.z + 0.5, emptySet(), sp.yRot, sp.xRot, false)
        srv.playSound(null, dest, SoundEvents.PORTAL_TRAVEL, SoundSource.BLOCKS, 0.7f, 1.1f)
        srv.sendParticles(ParticleTypes.END_ROD, dest.x + 0.5, dest.y + 1.0, dest.z + 0.5, 24, 0.6, 0.8, 0.6, 0.05)
        sp.sendOverlayMessage(Component.translatable("message.guildmark.wonder.rift.jumped", target.name).withStyle(ChatFormatting.LIGHT_PURPLE))
        return InteractionResult.CONSUME
    }

    override fun animateTick(state: BlockState, level: Level, pos: BlockPos, random: RandomSource) {
        for (i in 0 until 2) {
            level.addParticle(
                ParticleTypes.PORTAL,
                pos.x + 0.5 + (random.nextDouble() - 0.5) * 0.9,
                pos.y + 0.4 + random.nextDouble() * 0.9,
                pos.z + 0.5 + (random.nextDouble() - 0.5) * 0.9,
                (random.nextDouble() - 0.5) * 0.15, 0.05, (random.nextDouble() - 0.5) * 0.15,
            )
        }
    }
}

/**
 * Era V World-Wonder Plinth (`guildmark:wonder_plinth`).
 *
 * Anchor block for Distant Horizons–visible monumental World-Wonders:
 * - Right-click to inspect active Wonder progress & available blueprints.
 * - Sneak-right-click to commission the next unbuilt World-Wonder directly at this Plinth
 *   (or use `/empire wonder build <celestial_harvester|floating_citadel|rift_engine>`).
 */
class WonderPlinthBlock(props: Properties) : Block(props) {
    override fun useWithoutItem(state: BlockState, level: Level, pos: BlockPos, player: Player, hit: BlockHitResult): InteractionResult {
        if (level.isClientSide) return InteractionResult.SUCCESS
        val srv = level as ServerLevel
        val sp = player as ServerPlayer
        val data = WonderData.get(srv)
        val existing = data.wonderAt(pos)

        if (existing != null) {
            val key = if (existing.completed) "message.guildmark.wonder.plinth_done" else "message.guildmark.wonder.plinth_building"
            sp.sendSystemMessage(
                Component.translatable(key, existing.kind.label, existing.cityName, existing.percent)
                    .withStyle(ChatFormatting.GOLD),
            )
            return InteractionResult.CONSUME
        }

        val nextKind = WonderKind.entries.firstOrNull { k -> data.wonders.none { it.kind == k } } ?: WonderKind.CELESTIAL_HARVESTER
        if (sp.isShiftKeyDown) {
            val verdict = WonderSim.commissionWonder(srv, sp, pos, nextKind)
            if (!verdict.ok) {
                sp.sendSystemMessage(verdict.message.copy().withStyle(ChatFormatting.RED))
            }
            return InteractionResult.CONSUME
        }

        sp.sendSystemMessage(
            Component.translatable("message.guildmark.wonder.plinth_ready", nextKind.label, nextKind.costMarks)
                .withStyle(ChatFormatting.GOLD),
        )
        return InteractionResult.CONSUME
    }

    override fun animateTick(state: BlockState, level: Level, pos: BlockPos, random: RandomSource) {
        if (random.nextInt(4) == 0) {
            level.addParticle(
                ParticleTypes.END_ROD,
                pos.x + 0.5 + (random.nextDouble() - 0.5) * 0.5,
                pos.y + 1.1,
                pos.z + 0.5 + (random.nextDouble() - 0.5) * 0.5,
                0.0, 0.07, 0.0,
            )
        }
    }
}

/**
 * Era V Sovereign Crown (`guildmark:sovereign_crown`) — pinnacle imperial relic.
 *
 * Right-click to sound a Sovereign Benediction across your city:
 * - Scrubs local Aether-Strain by -20 into golden harmony
 * - Grants Regeneration II, Speed II, and Resistance I to you and nearby citizens/golems
 * - Displays your full Continental Grid & World-Wonder ledger
 */
class SovereignCrownItem(props: Properties) : Item(props) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        if (level.isClientSide) return InteractionResult.SUCCESS
        val srv = level as ServerLevel
        val sp = player as ServerPlayer
        val pos = sp.blockPosition()

        AetherData.peek(srv)?.addStrain(pos, -20.0)
        sp.addEffect(MobEffectInstance(MobEffects.REGENERATION, 20 * 45, 1))
        sp.addEffect(MobEffectInstance(MobEffects.SPEED, 20 * 60, 1))
        sp.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 20 * 60, 0))

        val allies = srv.getEntitiesOfClass(LivingEntity::class.java, AABB(pos).inflate(24.0))
        var blessed = 0
        for (mob in allies) {
            if (mob == sp) continue
            if (mob is Player || mob.type == net.minecraft.world.entity.EntityTypes.IRON_GOLEM) {
                mob.addEffect(MobEffectInstance(MobEffects.REGENERATION, 20 * 45, 1))
                mob.addEffect(MobEffectInstance(MobEffects.RESISTANCE, 20 * 60, 0))
                blessed++
            }
        }

        srv.playSound(null, pos, SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.9f, 1.25f)
        srv.sendParticles(ParticleTypes.END_ROD, pos.x + 0.5, pos.y + 1.5, pos.z + 0.5, 40, 3.0, 1.5, 3.0, 0.05)
        sp.sendSystemMessage(Component.translatable("message.guildmark.wonder.crown_benediction", blessed).withStyle(ChatFormatting.GOLD))
        WonderSim.sendGridReport(srv, sp)
        sp.cooldowns.addCooldown(sp.getItemInHand(hand), 20 * 15)
        return InteractionResult.SUCCESS
    }
}
