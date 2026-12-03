package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.empire.AbyssActionPayload
import io.github.vaspyyy.guildmark.empire.AbyssSnapPayload
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.client.network.ClientPacketDistributor

/**
 * Era IV **Abyssal Lift-Shaft** console: a five-strata depth chart with colour-coded rows, and per layer the three
 * things a player can do there (Delve, garrison a FOB, hire an NPC company), the hoisted ore waiting at the surface,
 * and an Ascend banner when the lift stands inside an Abyss vault.
 */
class AbyssLiftScreen(private var data: AbyssSnapPayload) :
    MachineParchmentScreen(Component.translatable("gui.guildmark.machine.abyss.title"), data.pos) {

    private companion object {
        const val SUMMARY_Y = MachineParchmentScreen.TOP
        const val ROWS_Y = 38
        const val ROW_H = 22
        const val ROW_STEP = 24
        const val COLLECT_Y = 162

        const val BANNER_Y = 38
        const val BANNER_H = 24
        const val DEEP_ROWS_Y = 66
        const val DEEP_ROW_H = 20
        const val DEEP_ROW_STEP = 22

        const val DELVE_W = 38
        const val FOB_W = 56
        const val HIRE_W = 56
        const val BTN_GAP = 3
        const val BUTTONS_W = DELVE_W + FOB_W + HIRE_W + BTN_GAP * 2
        const val NAME_X = 26
        const val LAST_LAYER = 5

        /** Ash-Vein, Sunken Foundry, Crystal Mire, Shattered Conduit, Heart of the Abyss. */
        val STRATA = intArrayOf(
            0xFF8C7B6B.toInt(),
            0xFFB0602F.toInt(),
            0xFF3E9C8C.toInt(),
            0xFF7E57C2.toInt(),
            0xFFB0283F.toInt(),
        )
        val SEALED = 0xFF8F8A80.toInt()
        val BANNER = 0xE02A1640.toInt()
        val BANNER_EDGE = 0xFF7E57C2.toInt()
        val BANNER_TEXT = 0xFFF1E8FF.toInt()
        val BANNER_SOFT = 0xFFC9B6EE.toInt()
    }

    fun refresh(next: AbyssSnapPayload) {
        val same = next.copy(refreshOnly = data.refreshOnly, feedback = data.feedback) == data
        data = next
        showFeedback(next.feedback)
        if (!same) rebuildWidgets()
    }

    override fun header(): Component = title

    override fun requestRefresh() = send("refresh")

    private fun send(action: String, arg: String = "") {
        ClientPacketDistributor.sendToServer(AbyssActionPayload(machinePos, action, arg))
    }

    private fun open(row: AbyssSnapPayload.LayerRow): Boolean = row.depth <= data.unlockedLayer || data.creative

    private fun color(row: AbyssSnapPayload.LayerRow): Int =
        if (row.depth <= data.unlockedLayer) STRATA[(row.depth - 1).coerceIn(0, STRATA.lastIndex)] else SEALED

    private fun shortName(row: AbyssSnapPayload.LayerRow): Component = Component.translatable("gui.guildmark.machine.abyss.short.${row.id}")

    // ───────────── widgets ─────────────

    override fun buildContent() {
        if (data.underground) {
            val ascend = Button.builder(Component.translatable("gui.guildmark.machine.abyss.ascend")) {
                send("ascend")
                onClose()
            }.bounds(right - 96, py + BANNER_Y + 3, 92, 18).build()
            ascend.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.machine.abyss.ascend_tip")))
            addRenderableWidget(ascend)
            return
        }

        data.layers.forEachIndexed { i, row ->
            val y = py + ROWS_Y + i * ROW_STEP + 2
            var x = right - 2 - BUTTONS_W
            val sealedWhy = sealedReason(row)

            val delve = Button.builder(Component.translatable("gui.guildmark.machine.abyss.delve")) {
                send("delve", row.depth.toString())
                onClose()
            }.bounds(x, y, DELVE_W, 18).build()
            delve.active = open(row)
            delve.setTooltip(
                Tooltip.create(
                    sealedWhy ?: Component.translatable(
                        if (row.hasFob) "gui.guildmark.machine.abyss.delve_tip_fob" else "gui.guildmark.machine.abyss.delve_tip_hostile",
                        row.depth, row.guardians,
                    ),
                ),
            )
            addRenderableWidget(delve)
            x += DELVE_W + BTN_GAP

            val fobLabel = if (row.hasFob) Component.translatable("gui.guildmark.machine.abyss.fob_built")
            else Component.translatable("gui.guildmark.machine.abyss.fob", row.fobCost)
            val fob = Button.builder(fobLabel) { send("fob", row.depth.toString()) }.bounds(x, y, FOB_W, 18).build()
            val fobBlock = when {
                row.hasFob -> Component.translatable("gui.guildmark.machine.abyss.fob_exists", row.depth)
                sealedWhy != null -> sealedWhy
                else -> spendRefusal(row.fobCost)
            }
            fob.active = fobBlock == null
            fob.setTooltip(
                Tooltip.create(
                    fobBlock ?: Component.translatable("gui.guildmark.machine.abyss.fob_tip", row.fobCost, row.dailyDeepIron, row.dailyVoidstone),
                ),
            )
            addRenderableWidget(fob)
            x += FOB_W + BTN_GAP

            val hire = Button.builder(Component.translatable("gui.guildmark.machine.abyss.hire", row.companyCost)) {
                send("company", row.depth.toString())
            }.bounds(x, y, HIRE_W, 18).build()
            val hireBlock = sealedWhy ?: spendRefusal(row.companyCost)
            hire.active = hireBlock == null
            hire.setTooltip(
                Tooltip.create(
                    hireBlock ?: Component.translatable(
                        if (row.depth >= LAST_LAYER) "gui.guildmark.machine.abyss.hire_tip_last" else "gui.guildmark.machine.abyss.hire_tip",
                        row.companyCost, row.dailyDeepIron, row.dailyVoidstone, row.depth + 1,
                    ),
                ),
            )
            addRenderableWidget(hire)
        }

        val stored = storedTotals()
        val collect = Button.builder(Component.translatable("gui.guildmark.machine.abyss.collect")) { send("collect") }
            .bounds(right - 104, py + COLLECT_Y, 104, 18).build()
        collect.active = stored.first + stored.second > 0
        collect.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.machine.abyss.collect_tip")))
        addRenderableWidget(collect)
    }

    /** Why a layer's buttons are closed, or null when it is open. */
    private fun sealedReason(row: AbyssSnapPayload.LayerRow): Component? =
        if (open(row)) null
        else Component.translatable("gui.guildmark.machine.abyss.sealed_tip", row.depth, data.unlockedLayer)

    /** Why the player may not spend [cost] from the treasury, or null when they may. */
    private fun spendRefusal(cost: Int): Component? = when {
        !data.hasCity -> Component.translatable("message.guildmark.empire.not_in_city")
        !data.mayCommand -> Component.translatable("message.guildmark.empire.not_founder", data.cityName)
        !data.creative && data.treasury < cost -> Component.translatable("gui.guildmark.machine.treasury_short", data.treasury, cost)
        else -> null
    }

    private fun storedTotals(): Pair<Int, Int> =
        data.layers.sumOf { it.storedDeepIron } to data.layers.sumOf { it.storedVoidstone }

    // ───────────── decor ─────────────

    override fun drawDecor(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (data.underground) {
            graphics.fill(left, py + BANNER_Y, right, py + BANNER_Y + BANNER_H, BANNER)
            graphics.outline(left, py + BANNER_Y, INNER_W, BANNER_H, BANNER_EDGE)
            data.layers.forEachIndexed { i, row ->
                stratumRow(graphics, row, py + DEEP_ROWS_Y + i * DEEP_ROW_STEP, DEEP_ROW_H)
            }
            return
        }
        data.layers.forEachIndexed { i, row ->
            stratumRow(graphics, row, py + ROWS_Y + i * ROW_STEP, ROW_H)
        }
        graphics.fill(left, py + COLLECT_Y - 3, right, py + COLLECT_Y - 2, RULE)
    }

    private fun stratumRow(graphics: GuiGraphicsExtractor, row: AbyssSnapPayload.LayerRow, y: Int, h: Int) {
        val c = color(row)
        val unlocked = row.depth <= data.unlockedLayer
        graphics.fill(left, y, right, y + h, alpha(c, if (unlocked) 0x46 else 0x1C))
        graphics.fill(left, y, left + 4, y + h, c)
        graphics.outline(left, y, INNER_W, h, alpha(c, if (unlocked) 0x99 else 0x55))
    }

    // ───────────── text ─────────────

    override fun drawText(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y0 = py + SUMMARY_Y
        val seal = Component.translatable("gui.guildmark.machine.abyss.unlocked", roman(data.unlockedLayer))
        text(graphics, seal, left, y0, INK, INNER_W / 2)
        val purse = if (data.hasCity) {
            Component.translatable("gui.guildmark.machine.abyss.purse", data.treasury, data.activeCompanies)
        } else {
            Component.translatable("gui.guildmark.machine.no_city")
        }
        textRight(graphics, purse, right, y0, SOFT_INK, INNER_W / 2 - 6)

        if (data.underground) {
            drawBanner(graphics)
            data.layers.forEachIndexed { i, row ->
                val y = py + DEEP_ROWS_Y + i * DEEP_ROW_STEP
                drawRowText(graphics, row, y, INNER_W - NAME_X - 6, compact = true)
                if (hovered(mouseX, mouseY, left, y, INNER_W, DEEP_ROW_H)) tooltip(graphics, rowTip(row), mouseX, mouseY)
            }
            return
        }

        val textW = INNER_W - 2 - BUTTONS_W - NAME_X - 4
        data.layers.forEachIndexed { i, row ->
            val y = py + ROWS_Y + i * ROW_STEP
            drawRowText(graphics, row, y, textW, compact = false)
            if (hovered(mouseX, mouseY, left, y, NAME_X + textW, ROW_H)) tooltip(graphics, rowTip(row), mouseX, mouseY)
        }

        val (iron, voidstone) = storedTotals()
        val hoist = Component.translatable("gui.guildmark.machine.abyss.hoisted", iron, voidstone)
        text(graphics, hoist, left, py + COLLECT_Y + 5, if (iron + voidstone > 0) ARCANE_INK else FAINT_INK, INNER_W - 112)
    }

    private fun drawBanner(graphics: GuiGraphicsExtractor) {
        val y = py + BANNER_Y
        text(graphics, Component.translatable("gui.guildmark.machine.abyss.banner", machinePos.y), left + 8, y + 3, BANNER_TEXT, INNER_W - 112)
        text(graphics, Component.translatable("gui.guildmark.machine.abyss.banner_sub"), left + 8, y + 13, BANNER_SOFT, INNER_W - 112)
    }

    private fun drawRowText(graphics: GuiGraphicsExtractor, row: AbyssSnapPayload.LayerRow, y: Int, textW: Int, compact: Boolean) {
        val unlocked = row.depth <= data.unlockedLayer
        val ink = if (unlocked) INK else FAINT_INK
        val numeral = Component.literal(roman(row.depth)).withStyle(ChatFormatting.BOLD)
        val nx = left + 6 + (NAME_X - 6 - font.width(numeral)) / 2
        val sub = rowStatus(row)
        val subColor = when {
            row.hasFob -> GOOD_INK
            unlocked -> SOFT_INK
            else -> FAINT_INK
        }
        if (compact) {
            graphics.text(font, numeral.visualOrderText, nx, y + 6, ink, false)
            val subW = font.width(sub).coerceAtMost(textW / 2)
            text(graphics, shortName(row), left + NAME_X, y + 6, ink, textW - subW - 8)
            textRight(graphics, sub, right - 6, y + 6, subColor, textW / 2)
        } else {
            graphics.text(font, numeral.visualOrderText, nx, y + 7, ink, false)
            text(graphics, shortName(row), left + NAME_X, y + 3, ink, textW)
            text(graphics, sub, left + NAME_X, y + 12, subColor, textW)
        }
    }

    private fun rowStatus(row: AbyssSnapPayload.LayerRow): Component {
        val base = when {
            row.hasFob -> Component.translatable("gui.guildmark.machine.abyss.status_fob")
            row.depth <= data.unlockedLayer -> Component.translatable("gui.guildmark.machine.abyss.status_open", row.guardians)
            else -> Component.translatable("gui.guildmark.machine.abyss.status_sealed")
        }
        return if (row.companiesOut > 0) {
            base.copy().append(Component.translatable("gui.guildmark.machine.abyss.status_companies", row.companiesOut))
        } else {
            base
        }
    }

    private fun rowTip(row: AbyssSnapPayload.LayerRow): Component {
        val tip = Component.empty().append(Component.translatable("abyss.guildmark.layer.${row.id}").withStyle(ChatFormatting.BOLD))
        tip.append("\n").append(Component.translatable("gui.guildmark.machine.abyss.tip_guardians", row.guardians))
        tip.append("\n").append(Component.translatable("gui.guildmark.machine.abyss.tip_fob", row.fobCost, row.dailyDeepIron, row.dailyVoidstone))
        if (row.hasFob) {
            tip.append("\n").append(Component.translatable("gui.guildmark.machine.abyss.tip_stored", row.storedDeepIron, row.storedVoidstone))
        }
        tip.append("\n").append(
            Component.translatable(
                if (row.depth >= LAST_LAYER) "gui.guildmark.machine.abyss.tip_company_last" else "gui.guildmark.machine.abyss.tip_company",
                row.companyCost, row.depth + 1,
            ),
        )
        if (row.depth > data.unlockedLayer) {
            tip.append("\n").append(Component.translatable("gui.guildmark.machine.abyss.sealed_tip", row.depth, data.unlockedLayer))
        }
        return tip
    }
}
