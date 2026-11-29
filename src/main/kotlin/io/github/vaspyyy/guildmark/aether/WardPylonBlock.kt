package io.github.vaspyyy.guildmark.aether

import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.industry.SpellCoreItem
import io.github.vaspyyy.guildmark.magic.School
import io.github.vaspyyy.guildmark.magic.Spell
import io.github.vaspyyy.guildmark.magic.SpellScrollItem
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
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityTicker
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.BlockHitResult

/**
 * Prayer Ward Pylon: stabilizes Sorcery-driven industry by scrubbing regional Aether-Strain.
 * Base scrub power is 2; socketing a Prayer Spell-Core or Prayer Scroll boosts containment up to 6:
 * - `HEARTHLIGHT` / `FLARE` -> 3
 * - `VIGIL` / `WAYFLAME` -> 4
 * - `HALLOWED_GROUND` -> 5
 * - `DAWNBURST` -> 6
 */
class WardPylonBlock(properties: Properties) : Block(properties), EntityBlock {
    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = WardPylonBlockEntity(pos, state)

    override fun <T : BlockEntity> getTicker(
        level: Level,
        state: BlockState,
        type: BlockEntityType<T>,
    ): BlockEntityTicker<T>? {
        if (level.isClientSide || type != IndustryRegistry.WARD_PYLON_ENTITY.get()) return null
        @Suppress("UNCHECKED_CAST")
        return BlockEntityTicker<WardPylonBlockEntity> { lvl, pos, _, be ->
            if (lvl is ServerLevel) be.serverTick(lvl, pos)
        } as BlockEntityTicker<T>
    }

    override fun onPlace(state: BlockState, level: Level, pos: BlockPos, oldState: BlockState, moved: Boolean) {
        super.onPlace(state, level, pos, oldState, moved)
        if (level is ServerLevel && !oldState.`is`(this)) {
            AetherData.get(level).setPylon(pos, 2)
        }
    }

    override fun affectNeighborsAfterRemoval(state: BlockState, level: ServerLevel, pos: BlockPos, moved: Boolean) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved)
        AetherData.peek(level)?.setPylon(pos, 0)
    }

    override fun useItemOn(
        stack: ItemStack,
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hand: InteractionHand,
        hit: BlockHitResult,
    ): InteractionResult {
        val be = level.getBlockEntity(pos) as? WardPylonBlockEntity ?: return InteractionResult.PASS
        val boundSpell = extractPrayerSpell(stack)
        if (boundSpell != null) {
            if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
            be.bindSpell(level, boundSpell)
            if (!player.isCreative && stack.item is SpellScrollItem) stack.shrink(1)
            player.sendOverlayMessage(
                Component.translatable("message.guildmark.aether.pylon_bound", boundSpell.title, be.power())
                    .withStyle(ChatFormatting.GOLD),
            )
            level.playSound(null, pos, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 0.7f, 1.3f)
            level.sendParticles(ParticleTypes.END_ROD, pos.x + 0.5, pos.y + 1.2, pos.z + 0.5, 14, 0.5, 0.6, 0.5, 0.04)
            return InteractionResult.SUCCESS
        }
        return InteractionResult.TRY_WITH_EMPTY_HAND
    }

    override fun useWithoutItem(
        state: BlockState,
        level: Level,
        pos: BlockPos,
        player: Player,
        hit: BlockHitResult,
    ): InteractionResult {
        if (level !is ServerLevel || player !is ServerPlayer) return InteractionResult.SUCCESS
        val be = level.getBlockEntity(pos) as? WardPylonBlockEntity ?: return InteractionResult.SUCCESS
        val strain = AetherData.strainAt(level, pos)
        val tier = AetherTier.of(strain)
        val containment = AetherData.peek(level)?.containmentAt(pos) ?: be.power()
        val spellLabel = be.prayerSpell?.title ?: Component.translatable("industry.guildmark.socket.empty")
        player.sendSystemMessage(
            Component.translatable(
                "message.guildmark.aether.pylon_status",
                spellLabel, be.power(), containment, tier.label, strain.toInt(),
            ).withStyle(ChatFormatting.GOLD),
        )
        return InteractionResult.SUCCESS
    }

    private fun extractPrayerSpell(stack: ItemStack): Spell? {
        val spell = SpellCoreItem.spellOf(stack) ?: return null
        return if (spell.school == School.PRAYER) spell else null
    }
}

class WardPylonBlockEntity(pos: BlockPos, state: BlockState) : BlockEntity(IndustryRegistry.WARD_PYLON_ENTITY.get(), pos, state) {
    var prayerSpell: Spell? = null
    private var ticks = 0

    fun power(): Int = when (prayerSpell) {
        Spell.DAWNBURST -> 6
        Spell.HALLOWED_GROUND -> 5
        Spell.VIGIL, Spell.WAYFLAME -> 4
        Spell.HEARTHLIGHT, Spell.FLARE -> 3
        else -> 2
    }

    fun bindSpell(level: ServerLevel, spell: Spell) {
        prayerSpell = spell
        setChanged()
        AetherData.get(level).setPylon(blockPos, power())
    }

    fun serverTick(level: ServerLevel, pos: BlockPos) {
        ticks++
        if (ticks % 40 == 0) {
            AetherData.get(level).setPylon(pos, power())
            level.sendParticles(ParticleTypes.END_ROD, pos.x + 0.5, pos.y + 1.15, pos.z + 0.5, 2, 0.25, 0.3, 0.25, 0.01)
        }
    }

    override fun saveAdditional(output: ValueOutput) {
        super.saveAdditional(output)
        output.putString("prayer_spell", prayerSpell?.id ?: "")
    }

    override fun loadAdditional(input: ValueInput) {
        super.loadAdditional(input)
        val id = input.getStringOr("prayer_spell", "")
        prayerSpell = Spell.byId(id)?.takeIf { it.school == School.PRAYER }
    }
}
