package io.github.vaspyyy.guildmark.empire

import net.minecraft.ChatFormatting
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
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CropBlock
import java.util.function.Consumer

/**
 * Surveyor's Stake:
 * - Right-click inside an enclosed hand-built structure in your chartered city to survey, protect,
 *   and staff it with a living Townsperson.
 * - Sneak + right-click (or right-click farmland) to inspect soil fertility, crop rotation,
 *   irrigation, and the active district ward.
 */
class SurveyStakeItem(properties: Properties) : Item(properties) {
    override fun useOn(context: UseOnContext): InteractionResult {
        val level = context.level
        val player = context.player ?: return InteractionResult.PASS
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS

        val clickedState = level.getBlockState(context.clickedPos)
        val isFarmBlock = clickedState.`is`(Blocks.FARMLAND) || clickedState.block is CropBlock
        if (player.isShiftKeyDown || isFarmBlock) {
            inspect(level, player, context.clickedPos)
            return InteractionResult.SUCCESS
        }

        surveyHere(level, player)
        return InteractionResult.SUCCESS
    }

    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        if (player.isShiftKeyDown) {
            inspect(level, player, player.blockPosition())
        } else {
            surveyHere(level, player)
        }
        return InteractionResult.SUCCESS
    }

    private fun surveyHere(level: ServerLevel, player: ServerPlayer) {
        val result = PlotSurveyor.survey(level, player, "", null)
        if (result.ok) {
            player.sendSystemMessage(result.message.copy().withStyle(ChatFormatting.GREEN))
            val pos = player.blockPosition()
            level.sendParticles(
                ParticleTypes.HAPPY_VILLAGER,
                pos.x + 0.5, pos.y + 1.2, pos.z + 0.5,
                16, 1.2, 0.8, 1.2, 0.05,
            )
        } else {
            player.sendSystemMessage(result.message.copy().withStyle(ChatFormatting.RED))
            level.playSound(null, player.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.7f, 1.0f)
        }
    }

    private fun inspect(level: ServerLevel, player: ServerPlayer, pos: net.minecraft.core.BlockPos) {
        DeepFarming.sendSoilReport(level, player, pos)
        val city = Empires.cityAt(level, pos)
        if (city != null) {
            val district = city.districts.firstOrNull { it.contains(pos.x, pos.z) }
            val wardLabel = district?.kind?.label ?: Component.translatable("empire.guildmark.district.residential")
            player.sendSystemMessage(
                Component.translatable("message.guildmark.empire.inspect_ward", city.name, wardLabel, city.era.label)
                    .withStyle(ChatFormatting.GOLD),
            )
        }
        level.playSound(null, pos, SoundEvents.WOOD_HIT, SoundSource.PLAYERS, 0.6f, 1.3f)
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        display: TooltipDisplay,
        add: Consumer<Component>,
        flag: TooltipFlag,
    ) {
        add.accept(Component.translatable("item.guildmark.survey_stake.desc").withStyle(ChatFormatting.GRAY))
        add.accept(Component.translatable("item.guildmark.survey_stake.sneak").withStyle(ChatFormatting.DARK_GRAY))
    }
}

/**
 * Rich Mulch: right-click farmland or crops to enrich the chunk's soil fertility (+20) and
 * accelerate crop vigour across a 3x3 area.
 */
class RichMulchItem(properties: Properties) : Item(properties) {
    override fun useOn(context: UseOnContext): InteractionResult {
        val level = context.level
        val player = context.player ?: return InteractionResult.PASS
        val pos = context.clickedPos
        val state = level.getBlockState(pos)
        if (!state.`is`(Blocks.FARMLAND) && state.block !is CropBlock && !state.`is`(Blocks.DIRT) && !state.`is`(Blocks.GRASS_BLOCK)) {
            return InteractionResult.PASS
        }
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS

        val applied = DeepFarming.applyMulch(level, player, pos)
        if (!applied) return InteractionResult.FAIL
        if (!player.isCreative) context.itemInHand.shrink(1)
        level.playSound(null, pos, SoundEvents.BONE_MEAL_USE, SoundSource.BLOCKS, 0.9f, 0.85f)
        level.sendParticles(
            ParticleTypes.HAPPY_VILLAGER,
            pos.x + 0.5, pos.y + 1.0, pos.z + 0.5,
            14, 1.4, 0.4, 1.4, 0.04,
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
        add.accept(Component.translatable("item.guildmark.rich_mulch.desc").withStyle(ChatFormatting.GRAY))
    }
}
