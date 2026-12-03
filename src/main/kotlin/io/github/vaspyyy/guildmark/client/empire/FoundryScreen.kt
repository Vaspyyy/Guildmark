package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.empire.FoundryActionPayload
import io.github.vaspyyy.guildmark.empire.FoundrySnapPayload
import io.github.vaspyyy.guildmark.empire.MachinePayloads
import io.github.vaspyyy.guildmark.industry.IndustryRegistry
import io.github.vaspyyy.guildmark.industry.SpellMachineProfile
import io.github.vaspyyy.guildmark.magic.School
import io.github.vaspyyy.guildmark.magic.Spell
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.neoforged.neoforge.client.network.ClientPacketDistributor
import java.util.Locale

/**
 * Era II **Civic Blast Foundry** console: casing and torque diagnostics, crucible stock with one-click feeding from
 * the pack, a live forging bar, the socketed Spell-Core with its Sorcery/Prayer badge, the regional Aether-Strain
 * meter, and one-click collection of every forged alloy.
 */
class FoundryScreen(private var data: FoundrySnapPayload) :
    MachineParchmentScreen(Component.translatable("gui.guildmark.machine.foundry.title"), data.pos) {

    private companion object {
        const val STATUS_Y = MachineParchmentScreen.TOP
        const val STOCK_Y = 40
        const val STOCK_BAR_Y = 59
        const val FEED_Y = 66
        const val FORGE_Y = 90
        const val FORGE_BAR_Y = 101
        const val BOX_Y = 112
        const val BOX_H = 48
        const val BOX_W = 150
        const val OUT_Y = 165
        const val COL_W = 97
        const val COL_GAP = 6
        const val PIP = 5
        const val PIP_GAP = 2

        val IRON_BAR = 0xFFC9CED6.toInt()
        val FUEL_BAR = 0xFFE07B2A.toInt()
        val SHARD_BAR = 0xFFB79CF2.toInt()
        val EMBER = 0xFFE8892E.toInt()
        val PIP_ON = 0xFF3E8E4A.toInt()
        val PIP_PART = 0xFFC08A2A.toInt()
        val PIP_OFF = 0x44543D24
    }

    private val ironIcon = ItemStack(Items.IRON_INGOT)
    private val fuelIcon = ItemStack(Items.COAL)
    private val shardIcon = ItemStack(IndustryRegistry.AETHER_SHARD.get())
    private val steelIcon = ItemStack(IndustryRegistry.TEMPERED_STEEL.get())
    private val wardIcon = ItemStack(IndustryRegistry.WARD_ALLOY.get())
    private val starIcon = ItemStack(IndustryRegistry.STARFORGED_INGOT.get())

    /** Ticks since the last snapshot, to keep the forging bar moving between refreshes. */
    private var sinceSnap = 0

    fun refresh(next: FoundrySnapPayload) {
        // Progress ticks on every refresh while forging; no widget depends on it, so it never forces a rebuild.
        val same = next.copy(refreshOnly = data.refreshOnly, feedback = data.feedback, progress = data.progress) == data
        data = next
        sinceSnap = 0
        showFeedback(next.feedback)
        if (!same) rebuildWidgets()
    }

    private val spell: Spell? get() = Spell.byId(data.spellId)
    private val profile: SpellMachineProfile get() = SpellMachineProfile.of(spell)
    private val speed: Double get() = profile.speedMultiplier * if (data.torque) 1.5 else 1.0
    private val forging: Boolean get() = data.formed && data.iron > 0 && data.fuel > 0
    private val outputsReady: Int get() = data.outSteel + data.outWard + data.outStarforged

    override fun header(): Component = title

    override fun tick() {
        super.tick()
        sinceSnap++
    }

    override fun buildContent() {
        val stocks = intArrayOf(data.iron, data.fuel, data.shards)
        val actions = listOf("feed_iron", "feed_coal", "feed_shard")
        for (i in 0 until 3) {
            val x = left + i * (COL_W + COL_GAP)
            val btn = Button.builder(Component.translatable("gui.guildmark.machine.foundry.feed.$i")) { send(actions[i]) }
                .bounds(x, py + FEED_Y, COL_W, 18).build()
            val full = stocks[i] >= MachinePayloads.FOUNDRY_STOCK_CAP
            btn.active = !full
            btn.setTooltip(
                Tooltip.create(
                    if (full) Component.translatable("gui.guildmark.machine.foundry.full")
                    else Component.translatable("gui.guildmark.machine.foundry.feed_tip.$i", MachinePayloads.FOUNDRY_STOCK_CAP),
                ),
            )
            addRenderableWidget(btn)
        }

        val eject = Button.builder(Component.translatable("gui.guildmark.machine.foundry.eject")) { send("eject") }
            .bounds(left + BOX_W - 42, py + BOX_Y + 2, 40, 14).build()
        eject.active = spell != null
        eject.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.machine.foundry.eject_tip")))
        addRenderableWidget(eject)

        val ready = outputsReady
        val collect = Button.builder(Component.translatable("gui.guildmark.machine.foundry.collect", ready)) { send("collect") }
            .bounds(right - 118, py + OUT_Y, 118, 18).build()
        collect.active = ready > 0
        collect.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.machine.foundry.collect_tip", data.totalForged)))
        addRenderableWidget(collect)
    }

    override fun requestRefresh() = send("refresh")

    private fun send(action: String) {
        ClientPacketDistributor.sendToServer(FoundryActionPayload(machinePos, action))
    }

    // ───────────── decor (before widgets) ─────────────

    override fun drawDecor(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        // Casing pips: one per required casing block
        val pipsX = pipsX()
        val lit = data.casing.coerceAtMost(MachinePayloads.FOUNDRY_CASING_NEEDED)
        for (i in 0 until MachinePayloads.FOUNDRY_CASING_NEEDED) {
            val x = pipsX + i * (PIP + PIP_GAP)
            val color = when {
                i >= lit -> PIP_OFF
                data.formed -> PIP_ON
                else -> PIP_PART
            }
            graphics.fill(x, py + STATUS_Y + 1, x + PIP, py + STATUS_Y + 1 + PIP, color)
        }

        // Crucible stock gauges
        val stocks = intArrayOf(data.iron, data.fuel, data.shards)
        val colors = intArrayOf(IRON_BAR, FUEL_BAR, SHARD_BAR)
        for (i in 0 until 3) {
            val x = left + i * (COL_W + COL_GAP)
            bar(graphics, x, py + STOCK_BAR_Y, COL_W, 3, stocks[i] / MachinePayloads.FOUNDRY_STOCK_CAP.toFloat(), colors[i])
        }

        // Forging progress
        bar(graphics, left, py + FORGE_BAR_Y, INNER_W, 6, shownProgress() / 100f, forgeColor())

        // Spell-Core box with its school badge
        card(graphics, left, py + BOX_Y, BOX_W, BOX_H)
        val s = spell
        if (s != null) {
            val badge = s.school.title
            val bw = font.width(badge) + 6
            val bx = left + 4 + nameWidth(s) + 4
            graphics.fill(bx, py + BOX_Y + 16, bx + bw, py + BOX_Y + 27, alpha(s.school.color, 0xD0))
            graphics.outline(bx, py + BOX_Y + 16, bw, 11, alpha(INK, 0x80))
        }

        // Aether-Strain meter
        val sx = left + INNER_W - BOX_W
        card(graphics, sx, py + BOX_Y, BOX_W, BOX_H)
        val tier = tier()
        val barX = sx + 4
        val barW = BOX_W - 8
        bar(graphics, barX, py + BOX_Y + 16, barW, 6, data.strain / 100f, tier.color)
        for (t in AetherTier.entries) {
            if (t.minStrain <= 0) continue
            val tx = barX + barW * t.minStrain / 100
            graphics.fill(tx, py + BOX_Y + 23, tx + 1, py + BOX_Y + 25, alpha(t.color, 0xFF))
        }
    }

    // ───────────── text (after widgets) ─────────────

    override fun drawText(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        drawStatus(graphics, mouseX, mouseY)
        drawStock(graphics, mouseX, mouseY)
        drawForge(graphics)
        drawCore(graphics, mouseX, mouseY)
        drawStrain(graphics, mouseX, mouseY)
        drawOutputs(graphics, mouseX, mouseY)
    }

    private fun statusLine(): Component = Component.translatable(
        if (data.formed) "gui.guildmark.machine.foundry.formed" else "gui.guildmark.machine.foundry.unformed",
        data.casing, MachinePayloads.FOUNDRY_CASING_NEEDED,
    )

    private fun pipsX(): Int = left + font.width(statusLine()) + 6

    private fun drawStatus(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y = py + STATUS_Y
        val status = statusLine()
        text(graphics, status, left, y, if (data.formed) GOOD_INK else BAD_INK)
        val pipsW = MachinePayloads.FOUNDRY_CASING_NEEDED * (PIP + PIP_GAP)
        val torque = Component.translatable(if (data.torque) "gui.guildmark.machine.foundry.torque_on" else "gui.guildmark.machine.foundry.torque_off")
        textRight(graphics, torque, right, y, if (data.torque) GOOD_INK else FAINT_INK)

        if (hovered(mouseX, mouseY, left, y - 1, font.width(status) + 6 + pipsW, 10)) {
            tooltip(graphics, Component.translatable("gui.guildmark.machine.foundry.casing_tip", MachinePayloads.FOUNDRY_CASING_NEEDED), mouseX, mouseY)
        }
        val tw = font.width(torque)
        if (hovered(mouseX, mouseY, right - tw, y - 1, tw, 10)) {
            tooltip(graphics, Component.translatable("gui.guildmark.machine.foundry.torque_tip"), mouseX, mouseY)
        }
    }

    private fun drawStock(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val icons = listOf(ironIcon, fuelIcon, shardIcon)
        val stocks = intArrayOf(data.iron, data.fuel, data.shards)
        for (i in 0 until 3) {
            val x = left + i * (COL_W + COL_GAP)
            val y = py + STOCK_Y
            graphics.item(icons[i], x, y)
            text(graphics, Component.translatable("gui.guildmark.machine.foundry.stock.$i"), x + 20, y + 1, INK, COL_W - 20)
            text(
                graphics,
                Component.translatable("gui.guildmark.machine.foundry.stock_count", stocks[i], MachinePayloads.FOUNDRY_STOCK_CAP),
                x + 20, y + 10, SOFT_INK, COL_W - 20,
            )
            if (hovered(mouseX, mouseY, x, y, COL_W, 22)) {
                tooltip(graphics, Component.translatable("gui.guildmark.machine.foundry.stock_tip.$i"), mouseX, mouseY)
            }
        }
    }

    private fun drawForge(graphics: GuiGraphicsExtractor) {
        val y = py + FORGE_Y
        val status: Component
        val color: Int
        when {
            !data.formed -> { status = Component.translatable("gui.guildmark.machine.foundry.idle_casing"); color = BAD_INK }
            data.iron <= 0 -> { status = Component.translatable("gui.guildmark.machine.foundry.idle_iron"); color = BAD_INK }
            data.fuel <= 0 -> { status = Component.translatable("gui.guildmark.machine.foundry.idle_fuel"); color = BAD_INK }
            else -> { status = Component.translatable("gui.guildmark.machine.foundry.forging", shownProgress()); color = GOOD_INK }
        }
        text(graphics, status, left, y, color)
        val detail = Component.translatable(
            "gui.guildmark.machine.foundry.forge_detail",
            String.format(Locale.ROOT, "%.2f", speed),
            nextOutputName(),
        )
        val room = INNER_W - font.width(status) - 10
        if (room > 30) textRight(graphics, detail, right, y, SOFT_INK, room)
    }

    private fun drawCore(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val x = left + 4
        val y = py + BOX_Y
        text(graphics, Component.translatable("gui.guildmark.machine.foundry.core_label"), x, y + 4, SOFT_INK, BOX_W - 50)
        val s = spell
        if (s == null) {
            text(graphics, Component.translatable("industry.guildmark.socket.empty"), x, y + 18, FAINT_INK, BOX_W - 8)
            graphics.textWithWordWrap(font, Component.translatable("gui.guildmark.machine.foundry.socket_hint"), x, y + 28, BOX_W - 8, FAINT_INK, false)
        } else {
            text(graphics, s.title, x, y + 18, INK, nameWidth(s))
            val badgeX = x + nameWidth(s) + 7
            text(graphics, s.school.title, badgeX, y + 18, INK, BOX_W)
            val p = profile
            val stats = Component.translatable(
                "gui.guildmark.machine.foundry.core_stats",
                String.format(Locale.ROOT, "%.2f", p.speedMultiplier),
                p.yieldBonus,
            )
            text(graphics, stats, x, y + 28, SOFT_INK, BOX_W - 8)
            text(graphics, Component.translatable("gui.guildmark.machine.foundry.core_output", outputName(p)), x, y + 38, SOFT_INK, BOX_W - 8)
        }
        if (hovered(mouseX, mouseY, left, y + 16, BOX_W, BOX_H - 16)) {
            val tip = if (s == null) Component.translatable("gui.guildmark.machine.foundry.socket_tip")
            else Component.translatable("industry.guildmark.core.effect.${s.id}")
            tooltip(graphics, tip, mouseX, mouseY)
        }
    }

    private fun drawStrain(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val sx = left + INNER_W - BOX_W
        val x = sx + 4
        val y = py + BOX_Y
        val tier = tier()
        text(graphics, Component.translatable("gui.guildmark.machine.foundry.strain_label"), x, y + 4, SOFT_INK, BOX_W / 2)
        textRight(graphics, tier.label, sx + BOX_W - 4, y + 4, tierInk(tier), BOX_W / 2 - 8)
        text(graphics, Component.translatable("gui.guildmark.machine.foundry.strain_value", data.strain), x, y + 28, INK, BOX_W - 8)
        val delta = profile.strainDelta
        val deltaText = String.format(Locale.ROOT, "%.1f", kotlin.math.abs(delta))
        val key = if (delta > 0) "gui.guildmark.machine.foundry.strain_raise" else "gui.guildmark.machine.foundry.strain_scrub"
        text(graphics, Component.translatable(key, deltaText), x, y + 38, if (delta > 0) ARCANE_INK else GOLD_INK, BOX_W - 8)
        if (hovered(mouseX, mouseY, sx, y, BOX_W, BOX_H)) {
            tooltip(graphics, Component.translatable("gui.guildmark.machine.foundry.strain_tip"), mouseX, mouseY)
        }
    }

    private fun drawOutputs(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y = py + OUT_Y
        val icons = listOf(steelIcon, wardIcon, starIcon)
        val counts = intArrayOf(data.outSteel, data.outWard, data.outStarforged)
        for (i in 0 until 3) {
            val x = left + i * 52
            graphics.item(icons[i], x, y + 1)
            text(graphics, Component.literal("×" + counts[i]), x + 18, y + 5, if (counts[i] > 0) INK else FAINT_INK, 30)
            if (hovered(mouseX, mouseY, x, y, 48, 18)) {
                tooltip(graphics, icons[i].hoverName.copy().append(Component.literal(" ×" + counts[i])), mouseX, mouseY)
            }
        }
    }

    // ───────────── helpers ─────────────

    private fun tier(): AetherTier = AetherTier.entries.firstOrNull { it.id == data.tierId } ?: AetherTier.of(data.strain.toDouble())

    private fun tierInk(t: AetherTier): Int = when (t.id) {
        "calm" -> GOOD_INK
        "humming" -> ARCANE_INK
        "scarred" -> 0xFF8E2C9E.toInt()
        else -> BAD_INK
    }

    /** Room left for the spell's name beside its school badge. */
    private fun nameWidth(s: Spell): Int {
        val badge = font.width(s.school.title) + 6
        return font.width(s.title).coerceAtMost(BOX_W - 8 - badge - 4)
    }

    private fun forgeColor(): Int = when (spell?.school) {
        School.SORCERY -> School.SORCERY.color
        School.PRAYER -> School.PRAYER.color
        null -> EMBER
    }

    /** The server's progress plus what the core has forged since, at 12.5% × speed every 10 ticks. */
    private fun shownProgress(): Int {
        if (!forging) return data.progress
        val gained = (sinceSnap / 10) * 12.5 * speed
        return ((data.progress + gained) % 100.0).toInt().coerceIn(0, 99)
    }

    private fun outputName(p: SpellMachineProfile): Component = when (p.outputMode) {
        SpellMachineProfile.OutputMode.STARFORGED -> starIcon.hoverName
        SpellMachineProfile.OutputMode.WARD_ALLOY -> wardIcon.hoverName
        else -> steelIcon.hoverName
    }

    /** What the next finished cycle drops (Starforged needs an Aether Shard in the crucible, else Tempered Steel). */
    private fun nextOutputName(): Component {
        val p = profile
        return if (p.outputMode == SpellMachineProfile.OutputMode.STARFORGED && data.shards <= 0) steelIcon.hoverName else outputName(p)
    }
}
