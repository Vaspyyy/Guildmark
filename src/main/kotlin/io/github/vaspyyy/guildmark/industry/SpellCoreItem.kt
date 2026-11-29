package io.github.vaspyyy.guildmark.industry

import io.github.vaspyyy.guildmark.magic.MagicRegistry
import io.github.vaspyyy.guildmark.magic.School
import io.github.vaspyyy.guildmark.magic.Spell
import io.github.vaspyyy.guildmark.magic.Spellbook
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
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
import net.minecraft.world.level.Level
import java.util.function.Consumer

/**
 * Dual-Axis Magitech machine behavior for each of Guildmark's 12 real [Spell]s when socketed
 * into an Era II+ industrial machine (docs/empire-vision.md section 3).
 */
data class SpellMachineProfile(
    val speedMultiplier: Double,
    val yieldBonus: Int,
    val strainDelta: Double, // positive = Sorcery strain, negative = Prayer scrubbing
    val outputMode: OutputMode,
    val autoExport: Boolean = false,
) {
    enum class OutputMode { STANDARD, CRYO_STEEL, WARD_ALLOY, STARFORGED }

    companion object {
        fun of(spell: Spell?): SpellMachineProfile = when (spell) {
            Spell.ARC_BOLT -> SpellMachineProfile(1.35, 0, 2.5, OutputMode.STANDARD)
            Spell.SPLINTER_HAIL -> SpellMachineProfile(1.15, 1, 3.0, OutputMode.STANDARD)
            Spell.FLICKER -> SpellMachineProfile(1.15, 0, 2.0, OutputMode.STANDARD, autoExport = true)
            Spell.RIME_LANCE -> SpellMachineProfile(1.25, 1, 3.5, OutputMode.CRYO_STEEL)
            Spell.UNDERTOW -> SpellMachineProfile(1.50, 1, 3.0, OutputMode.STANDARD)
            Spell.STARBREAK -> SpellMachineProfile(1.65, 1, 6.0, OutputMode.STARFORGED)
            Spell.HEARTHLIGHT -> SpellMachineProfile(1.10, 0, -1.5, OutputMode.STANDARD)
            Spell.FLARE -> SpellMachineProfile(1.25, 0, -1.0, OutputMode.STANDARD)
            Spell.VIGIL -> SpellMachineProfile(1.00, 0, -3.5, OutputMode.WARD_ALLOY)
            Spell.WAYFLAME -> SpellMachineProfile(1.20, 0, -2.5, OutputMode.WARD_ALLOY)
            Spell.HALLOWED_GROUND -> SpellMachineProfile(1.05, 0, -5.0, OutputMode.WARD_ALLOY)
            Spell.DAWNBURST -> SpellMachineProfile(1.20, 1, -6.0, OutputMode.WARD_ALLOY)
            null -> SpellMachineProfile(1.00, 0, 0.5, OutputMode.STANDARD)
        }
    }
}

/**
 * Spell-Core Socket: bind any spell you have attuned in Guildmark's [Spellbook] by right-clicking
 * in the air (right-click again to cycle attuned spells), then socket it into a Foundry Core or Ward Pylon!
 */
class SpellCoreItem(properties: Properties) : Item(properties) {
    override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (level.isClientSide || player !is ServerPlayer) return InteractionResult.SUCCESS
        val attuned = Spellbook.get(player).attunedSpells()
        if (attuned.isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.guildmark.industry.no_attuned").withStyle(ChatFormatting.RED))
            return InteractionResult.FAIL
        }
        val current = spellOf(stack)
        val idx = attuned.indexOf(current)
        val next = attuned[(idx + 1) % attuned.size]
        stack.set(MagicRegistry.SPELL.get(), next.id)
        val color = if (next.school == School.SORCERY) ChatFormatting.LIGHT_PURPLE else ChatFormatting.GOLD
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.industry.core_imprinted", next.title).withStyle(color),
        )
        level.playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 0.7f, 1.25f)
        return InteractionResult.SUCCESS
    }

    override fun getName(stack: ItemStack): Component {
        val spell = spellOf(stack) ?: return super.getName(stack)
        return Component.translatable("item.guildmark.spell_core.bound", spell.title)
    }

    override fun appendHoverText(
        stack: ItemStack,
        context: TooltipContext,
        display: TooltipDisplay,
        add: Consumer<Component>,
        flag: TooltipFlag,
    ) {
        val spell = spellOf(stack)
        if (spell == null) {
            add.accept(Component.translatable("item.guildmark.spell_core.empty").withStyle(ChatFormatting.GRAY))
            return
        }
        val schoolColor = if (spell.school == School.SORCERY) ChatFormatting.LIGHT_PURPLE else ChatFormatting.GOLD
        add.accept(Component.translatable("industry.guildmark.core.effect.${spell.id}").withStyle(schoolColor))
        val prof = SpellMachineProfile.of(spell)
        val strainText = if (prof.strainDelta > 0) "+${prof.strainDelta}" else "${prof.strainDelta}"
        add.accept(
            Component.translatable("industry.guildmark.core.stats", (prof.speedMultiplier * 100).toInt(), strainText)
                .withStyle(ChatFormatting.DARK_GRAY),
        )
    }

    companion object {
        /** Reads the bound [Spell] from either a [SpellCoreItem] or a Guildmark [io.github.vaspyyy.guildmark.magic.SpellScrollItem]. */
        fun spellOf(stack: ItemStack): Spell? {
            val id = stack.get(MagicRegistry.SPELL.get()) ?: return null
            return Spell.byId(id)
        }

        fun of(spell: Spell): ItemStack = ItemStack(IndustryRegistry.SPELL_CORE.get()).also {
            it.set(MagicRegistry.SPELL.get(), spell.id)
        }
    }
}
