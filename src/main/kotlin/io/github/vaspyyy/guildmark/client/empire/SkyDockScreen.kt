package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.empire.MachinePayloads
import io.github.vaspyyy.guildmark.empire.SkyDockActionPayload
import io.github.vaspyyy.guildmark.empire.SkyDockSnapPayload
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.client.network.ClientPacketDistributor

/**
 * Era IV **Imperial Sky-Dock** terminal: paginated Airship Express routes to every other dock (one click flies),
 * the Launch Rideable Airship button, and three Outer-Sea Frontier expedition cards with what each costs and brings.
 */
class SkyDockScreen(private var data: SkyDockSnapPayload) :
    MachineParchmentScreen(Component.translatable("gui.guildmark.machine.sky.title"), data.pos) {

    private companion object {
        const val STATUS_Y = MachineParchmentScreen.TOP
        const val LIST_W = 178
        const val COL_GAP = 8
        const val RIGHT_W = MachineParchmentScreen.INNER_W - LIST_W - COL_GAP
        const val LIST_LABEL_Y = 38
        const val ROWS_Y = 50
        const val ROW_H = 20
        const val ROW_STEP = 22
        const val PAGE_SIZE = 5
        const val PAGER_Y = 162
        const val FLY_W = 38

        const val LAUNCH_Y = 36
        const val FLEET_LABEL_Y = 62
        const val CARDS_Y = 74
        const val CARD_H = 28
        const val CARD_STEP = 30
        const val SEND_W = 32
        const val ALOFT_Y = 168

        val HIGH_INK = 0xFF1F5E8A.toInt()
        val TIER_TINT = intArrayOf(0xFF4A90C2.toInt(), 0xFF2E9C8A.toInt(), 0xFF6B4FB0.toInt())
    }

    private var page = 0

    fun refresh(next: SkyDockSnapPayload) {
        val same = next.copy(refreshOnly = data.refreshOnly, feedback = data.feedback) == data
        data = next
        showFeedback(next.feedback)
        if (!same) rebuildWidgets()
    }

    override fun header(): Component = Component.translatable("gui.guildmark.machine.sky.header", data.originName)

    override fun requestRefresh() = send("refresh")

    private fun send(action: String, arg: String = "") {
        ClientPacketDistributor.sendToServer(SkyDockActionPayload(machinePos, action, arg))
    }

    private val pages: Int get() = ((data.ports.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
    private val rightX: Int get() = left + LIST_W + COL_GAP

    private fun visiblePorts(): List<SkyDockSnapPayload.PortRow> =
        data.ports.drop(page * PAGE_SIZE).take(PAGE_SIZE)

    // ───────────── widgets ─────────────

    override fun buildContent() {
        page = page.coerceIn(0, pages - 1)

        visiblePorts().forEachIndexed { i, port ->
            val y = py + ROWS_Y + i * ROW_STEP + 1
            val fly = Button.builder(Component.translatable("gui.guildmark.machine.sky.fly")) {
                send("board", port.id.toString())
                onClose()
            }.bounds(left + LIST_W - FLY_W - 1, y, FLY_W, 18).build()
            fly.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.machine.sky.fly_tip", port.name, port.distance)))
            addRenderableWidget(fly)
        }

        if (pages > 1) {
            val prev = Button.builder(Component.literal("◀")) { page--; rebuildWidgets() }
                .bounds(left, py + PAGER_Y, 20, 16).build()
            prev.active = page > 0
            addRenderableWidget(prev)
            val next = Button.builder(Component.literal("▶")) { page++; rebuildWidgets() }
                .bounds(left + LIST_W - 20, py + PAGER_Y, 20, 16).build()
            next.active = page < pages - 1
            addRenderableWidget(next)
        }

        val launch = Button.builder(Component.translatable("gui.guildmark.machine.sky.launch")) {
            send("launch")
            onClose()
        }.bounds(rightX, py + LAUNCH_Y, RIGHT_W, 20).build()
        launch.active = data.canLaunchAirship
        launch.setTooltip(
            Tooltip.create(
                Component.translatable(
                    if (data.canLaunchAirship) "gui.guildmark.machine.sky.launch_tip" else "gui.guildmark.machine.sky.launch_unavailable",
                ),
            ),
        )
        addRenderableWidget(launch)

        for (tier in 1..3) {
            val cost = MachinePayloads.FRONTIER_COSTS[tier - 1]
            val y = py + CARDS_Y + (tier - 1) * CARD_STEP + 5
            val btn = Button.builder(Component.translatable("gui.guildmark.machine.sky.send")) {
                send("expedition", tier.toString())
            }.bounds(rightX + RIGHT_W - SEND_W - 3, y, SEND_W, 18).build()
            val refusal = spendRefusal(cost)
            btn.active = refusal == null
            btn.setTooltip(Tooltip.create(refusal ?: expeditionTip(tier)))
            addRenderableWidget(btn)
        }
    }

    private fun spendRefusal(cost: Int): Component? = when {
        !data.hasCity -> Component.translatable("message.guildmark.empire.not_in_city")
        !data.mayCommand -> Component.translatable("message.guildmark.empire.not_founder", data.cityName)
        !data.creative && data.treasury < cost -> Component.translatable("gui.guildmark.machine.treasury_short", data.treasury, cost)
        else -> null
    }

    private fun expeditionTip(tier: Int): Component = Component.translatable(
        "gui.guildmark.machine.sky.exp_tip.$tier",
        MachinePayloads.FRONTIER_COSTS[tier - 1],
        tier,
        MachinePayloads.FRONTIER_MARKS_PER_TIER * tier,
        2 * tier,
        tier,
    )

    // ───────────── decor ─────────────

    override fun drawDecor(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        // Column divider
        graphics.fill(rightX - COL_GAP / 2, py + LIST_LABEL_Y, rightX - COL_GAP / 2 + 1, py + ALOFT_Y + 10, RULE)

        visiblePorts().forEachIndexed { i, port ->
            val y = py + ROWS_Y + i * ROW_STEP
            card(graphics, left, y, LIST_W, ROW_H, if (port.highAlt) alpha(HIGH_INK, 0x26) else WELL)
        }

        for (tier in 1..3) {
            val y = py + CARDS_Y + (tier - 1) * CARD_STEP
            val tint = TIER_TINT[tier - 1]
            card(graphics, rightX, y, RIGHT_W, CARD_H, alpha(tint, 0x30), alpha(tint, 0xA0))
            graphics.fill(rightX, y, rightX + 3, y + CARD_H, tint)
        }
    }

    // ───────────── text ─────────────

    override fun drawText(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y0 = py + STATUS_Y
        val mooring = Component.translatable(
            if (data.originHighAlt) "gui.guildmark.machine.sky.high_alt" else "gui.guildmark.machine.sky.low_alt",
        )
        text(graphics, mooring, left, y0, if (data.originHighAlt) HIGH_INK else FAINT_INK, INNER_W / 2 + 20)
        val mw = font.width(mooring).coerceAtMost(INNER_W / 2 + 20)
        if (hovered(mouseX, mouseY, left, y0 - 1, mw, 10)) {
            tooltip(graphics, Component.translatable("gui.guildmark.machine.sky.altitude_tip"), mouseX, mouseY)
        }
        val purse = if (data.hasCity) Component.translatable("gui.guildmark.machine.treasury", data.treasury)
        else Component.translatable("gui.guildmark.machine.no_city")
        textRight(graphics, purse, right, y0, SOFT_INK, INNER_W / 2 - 26)

        drawRoutes(graphics, mouseX, mouseY)
        drawFleet(graphics, mouseX, mouseY)
    }

    private fun drawRoutes(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        text(graphics, Component.translatable("gui.guildmark.machine.sky.routes", data.ports.size), left, py + LIST_LABEL_Y, SOFT_INK, LIST_W)
        if (data.ports.isEmpty()) {
            graphics.textWithWordWrap(font, Component.translatable("gui.guildmark.machine.sky.no_routes"), left + 2, py + ROWS_Y + 4, LIST_W - 4, FAINT_INK, false)
            return
        }
        val textW = LIST_W - FLY_W - 8
        visiblePorts().forEachIndexed { i, port ->
            val y = py + ROWS_Y + i * ROW_STEP
            text(graphics, Component.literal(port.name), left + 4, y + 2, INK, textW)
            val sub = Component.translatable(
                if (port.highAlt) "gui.guildmark.machine.sky.port_sub_high" else "gui.guildmark.machine.sky.port_sub",
                port.distance, port.x, port.z,
            )
            text(graphics, sub, left + 4, y + 11, if (port.highAlt) HIGH_INK else SOFT_INK, textW)
            if (hovered(mouseX, mouseY, left, y, textW + 4, ROW_H)) {
                tooltip(graphics, Component.translatable("gui.guildmark.machine.sky.port_tip", port.name, port.x, port.y, port.z, port.distance), mouseX, mouseY)
            }
        }
        if (pages > 1) {
            val label = Component.translatable("gui.guildmark.machine.page", page + 1, pages)
            graphics.text(font, label.visualOrderText, left + (LIST_W - font.width(label)) / 2, py + PAGER_Y + 4, SOFT_INK, false)
        }
    }

    private fun drawFleet(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        text(graphics, Component.translatable("gui.guildmark.machine.sky.fleet"), rightX, py + FLEET_LABEL_Y, SOFT_INK, RIGHT_W)
        val textW = RIGHT_W - SEND_W - 10
        for (tier in 1..3) {
            val y = py + CARDS_Y + (tier - 1) * CARD_STEP
            val name = Component.translatable("gui.guildmark.machine.sky.tier_name.$tier")
            text(graphics, Component.literal(roman(tier) + " ").append(name), rightX + 6, y + 4, INK, textW)
            val sub = Component.translatable("gui.guildmark.machine.sky.tier_sub", MachinePayloads.FRONTIER_COSTS[tier - 1], tier)
            text(graphics, sub, rightX + 6, y + 15, SOFT_INK, textW)
            if (hovered(mouseX, mouseY, rightX, y, textW + 6, CARD_H)) tooltip(graphics, expeditionTip(tier), mouseX, mouseY)
        }

        val aloft = data.expeditions
        val line = if (aloft.isEmpty()) {
            Component.translatable("gui.guildmark.machine.sky.aloft_none")
        } else {
            Component.translatable("gui.guildmark.machine.sky.aloft", aloft.size, aloft.minOf { it.daysLeft })
        }
        text(graphics, line, rightX, py + ALOFT_Y, if (aloft.isEmpty()) FAINT_INK else INK, RIGHT_W)
        if (aloft.isNotEmpty() && hovered(mouseX, mouseY, rightX, py + ALOFT_Y - 1, RIGHT_W, 10)) {
            val tip = Component.empty()
            aloft.forEachIndexed { i, e ->
                if (i > 0) tip.append("\n")
                tip.append(Component.translatable("gui.guildmark.machine.sky.aloft_line", roman(e.tier), Component.translatable("gui.guildmark.machine.sky.tier_name.${e.tier}"), e.daysLeft))
            }
            tooltip(graphics, tip, mouseX, mouseY)
        }
    }
}
