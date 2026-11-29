package io.github.vaspyyy.guildmark.war

import io.github.vaspyyy.guildmark.townsfolk.Townsperson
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
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import java.util.function.Consumer

/**
 * The Imperial War Table: place in your keep or headquarters and right-click to open the
 * interactive Hybrid War-Table screen (4 sovereign powers, regiments, campaigns, live assaults,
 * and blueprint siege repair).
 */
class WarTableBlock(properties: Properties) : Block(properties) {
    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        level.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 0.8f, 0.9f)
        WarPayloads.openWarTable(player)
        return InteractionResult.SUCCESS
    }
}

/**
 * Marshal's War Horn: blow during a live siege or frontier assault to rally yourself and all
 * nearby allied players, town guards, and iron golems with Strength, Speed, and Absorption!
 */
class WarHornItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS

        player.cooldowns.addCooldown(stack, 20 * 25)
        val area = player.boundingBox.inflate(28.0, 12.0, 28.0)
        var rallied = 0

        fun buff(entity: net.minecraft.world.entity.LivingEntity) {
            entity.addEffect(MobEffectInstance(MobEffects.STRENGTH, 20 * 20, 0))
            entity.addEffect(MobEffectInstance(MobEffects.SPEED, 20 * 20, 0))
            entity.addEffect(MobEffectInstance(MobEffects.ABSORPTION, 20 * 20, 1))
            rallied++
        }

        buff(player)
        for (p in level.getEntitiesOfClass(ServerPlayer::class.java, area) { it != player && it.isAlive }) buff(p)
        for (g in level.getEntitiesOfClass(Townsperson::class.java, area) { it.isAlive }) buff(g)
        for (golem in level.getEntitiesOfClass(IronGolem::class.java, area) { it.isAlive }) buff(golem)

        level.playSound(null, player.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 1.0f, 1.15f)
        level.sendParticles(ParticleTypes.END_ROD, player.x, player.y + 1.8, player.z, 20, 2.5, 0.8, 2.5, 0.05)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.war.horn_rallied", rallied).withStyle(ChatFormatting.GOLD),
        )
        return InteractionResult.SUCCESS
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        display: TooltipDisplay,
        add: Consumer<Component>,
        flag: TooltipFlag,
    ) {
        add.accept(Component.translatable("item.guildmark.war_horn.desc").withStyle(ChatFormatting.GRAY))
    }
}
