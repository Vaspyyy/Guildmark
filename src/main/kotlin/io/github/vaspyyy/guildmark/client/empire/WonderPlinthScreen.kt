package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.empire.WonderActionPayload
import io.github.vaspyyy.guildmark.empire.WonderSnapPayload
import io.github.vaspyyy.guildmark.wonder.WonderKind
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.network.chat.Component
import net.neoforged.neoforge.client.network.ClientPacketDistributor
import java.util.Locale

/**
 * Era V **Sovereign Engineering Console** at a Wonder Plinth, in three tabs:
 * - Wonders: the three World-Wonders with cost, Horizon Landmark bonuses, construction progress and Commission.
 * - Grid & Rifts: Continental Aether Grid output, local Ley strength, and every Rift-Freight Gate with Link / Jump.
 * - Crisis: the Convergence Crisis status, its three phases and containment bar, Trigger (two clicks) and Rally.
 */
class WonderPlinthScreen(private var data: WonderSnapPayload, private var tab: Tab = Tab.WONDERS) :
    MachineParchmentScreen(Component.translatable("gui.guildmark.machine.wonder.title"), data.pos) {

    enum class Tab(val key: String) {
        WONDERS("gui.guildmark.machine.wonder.tab.wonders"),
        GRID("gui.guildmark.machine.wonder.tab.grid"),
        CRISIS("gui.guildmark.machine.wonder.tab.crisis"),
    }

    private companion object {
        const val TABS_Y = MachineParchmentScreen.TOP
        const val TABS_W = MachineParchmentScreen.INNER_W - 90
        const val BODY_Y = 50

        // Wonders tab
        const val W_ROW_H = 42
        const val W_ROW_STEP = 44
        const val W_BTN_W = 82
        const val W_BAR_W = 90

        // Grid tab
        const val LEY_Y = 62
        const val GATES_LABEL_Y = 80
        const val GATES_Y = 92
        const val GATE_ROW_H = 20
        const val GATE_STEP = 22
        const val GATE_PAGE = 3
        const val GATE_PAGER_Y = 160
        const val GATE_BTN_W = 36

        // Crisis tab
        const val BAND_H = 24
        const val PHASE_Y = 80
        const val PHASE_H = 14
        const val CONTAIN_Y = 98
        const val CONTAIN_BAR_Y = 108
        const val EXPLAIN_Y = 120
        const val CRISIS_BTN_Y = 160

        const val CONFIRM_TICKS = 80

        val BUILT_TINT = 0xFFD9A632.toInt()
        val RISING_TINT = 0xFF4A90C2.toInt()
        val RISING_BAR = 0xFF6FB7E8.toInt()
        val BUILT_BAR = 0xFFE8C04A.toInt()
        val LEY_BAR = 0xFF7FD8C8.toInt()
        val CRISIS_BAND = 0xE0601020.toInt()
        val CRISIS_EDGE = 0xFFB0283F.toInt()
        val CRISIS_TEXT = 0xFFFFE6E6.toInt()
        val CRISIS_SOFT = 0xFFF0B8B8.toInt()
        val CALM_TINT = 0xFF3E8E4A.toInt()
        val PHASE_ON = 0xFFB0283F.toInt()
        val PHASE_NOW = 0xFFE0485F.toInt()
        val CONTAIN_BAR = 0xFFE8C04A.toInt()
        val LOCAL_INK = 0xFF1F5E8A.toInt()
    }

    private var gatePage = 0

    /** Age (in ticks) until which the Trigger button waits for its confirming second click, or -1. */
    private var armedUntil = -1

    fun refresh(next: WonderSnapPayload) {
        val same = next.copy(refreshOnly = data.refreshOnly, feedback = data.feedback) == data
        data = next
        showFeedback(next.feedback)
        if (!same) rebuildWidgets()
    }

    override fun header(): Component =
        if (data.hasCity) Component.translatable("gui.guildmark.machine.wonder.header", data.cityName) else title

    override fun requestRefresh() = send("refresh")

    private fun send(action: String, arg: String = "") {
        ClientPacketDistributor.sendToServer(WonderActionPayload(machinePos, action, arg))
    }

    override fun tick() {
        super.tick()
        if (armedUntil >= 0 && age >= armedUntil) {
            armedUntil = -1
            rebuildWidgets()
        }
    }

    private fun kindLabel(id: String): Component =
        WonderKind.tryById(id)?.label ?: Component.literal(id)

    // ───────────── widgets ─────────────

    override fun buildContent() {
        val tabW = (TABS_W - 8) / 3
        Tab.entries.forEachIndexed { i, t ->
            val btn = Button.builder(Component.translatable(t.key)) {
                tab = t
                armedUntil = -1
                rebuildWidgets()
            }.bounds(left + i * (tabW + 4), py + TABS_Y, tabW, 18).build()
            btn.active = tab != t
            addRenderableWidget(btn)
        }
        when (tab) {
            Tab.WONDERS -> buildWonders()
            Tab.GRID -> buildGrid()
            Tab.CRISIS -> buildCrisis()
        }
    }

    private fun spendRefusal(cost: Int): Component? = when {
        !data.hasCity -> Component.translatable("message.guildmark.empire.not_in_city")
        !data.mayCommand -> Component.translatable("message.guildmark.empire.not_founder", data.cityName)
        !data.creative && data.treasury < cost -> Component.translatable("gui.guildmark.machine.treasury_short", data.treasury, cost)
        else -> null
    }

    private fun buildWonders() {
        data.wonders.forEachIndexed { i, w ->
            val y = py + BODY_Y + i * W_ROW_STEP + 12
            val btn = Button.builder(Component.translatable("gui.guildmark.machine.wonder.commission")) {
                send("commission", w.id)
            }.bounds(right - W_BTN_W - 2, y, W_BTN_W, 18).build()
            val refusal = when {
                data.plinthKindId.isNotEmpty() ->
                    Component.translatable("gui.guildmark.machine.wonder.plinth_taken", kindLabel(data.plinthKindId))
                w.building -> Component.translatable("message.guildmark.wonder.already_building", kindLabel(w.id))
                else -> spendRefusal(w.cost)
            }
            btn.active = refusal == null
            btn.setTooltip(Tooltip.create(refusal ?: Component.translatable("gui.guildmark.machine.wonder.commission_tip", w.cost, kindLabel(w.id))))
            addRenderableWidget(btn)
        }
    }

    private val gatePages: Int get() = ((data.gates.size + GATE_PAGE - 1) / GATE_PAGE).coerceAtLeast(1)

    private fun visibleGates(): List<WonderSnapPayload.GateRow> = data.gates.drop(gatePage * GATE_PAGE).take(GATE_PAGE)

    private fun localGate(): WonderSnapPayload.GateRow? = data.gates.firstOrNull { it.id == data.localGateId }

    private fun buildGrid() {
        gatePage = gatePage.coerceIn(0, gatePages - 1)
        val here = localGate()
        visibleGates().forEachIndexed { i, g ->
            val y = py + GATES_Y + i * GATE_STEP + 1
            val linkX = right - 2 - GATE_BTN_W * 2 - 3
            val link = Button.builder(Component.translatable("gui.guildmark.machine.wonder.link")) {
                send("link", g.id.toString())
            }.bounds(linkX, y, GATE_BTN_W, 18).build()
            val linkRefusal = when {
                here == null -> Component.translatable("message.guildmark.wonder.rift.too_far")
                here.id == g.id -> Component.translatable("gui.guildmark.machine.wonder.gate_here")
                here.linkedId == g.id -> Component.translatable("gui.guildmark.machine.wonder.already_linked", here.name, g.name)
                else -> null
            }
            link.active = linkRefusal == null
            link.setTooltip(Tooltip.create(linkRefusal ?: Component.translatable("gui.guildmark.machine.wonder.link_tip", here?.name ?: "", g.name)))
            addRenderableWidget(link)

            val jump = Button.builder(Component.translatable("gui.guildmark.machine.wonder.jump")) {
                send("jump", g.id.toString())
                onClose()
            }.bounds(linkX + GATE_BTN_W + 3, y, GATE_BTN_W, 18).build()
            val jumpRefusal = when {
                here == null -> Component.translatable("gui.guildmark.machine.wonder.jump_too_far")
                here.id == g.id -> Component.translatable("gui.guildmark.machine.wonder.gate_here")
                else -> null
            }
            jump.active = jumpRefusal == null
            jump.setTooltip(Tooltip.create(jumpRefusal ?: Component.translatable("gui.guildmark.machine.wonder.jump_tip", g.name)))
            addRenderableWidget(jump)
        }
        if (gatePages > 1) {
            val prev = Button.builder(Component.literal("◀")) { gatePage--; rebuildWidgets() }
                .bounds(left, py + GATE_PAGER_Y, 20, 16).build()
            prev.active = gatePage > 0
            addRenderableWidget(prev)
            val next = Button.builder(Component.literal("▶")) { gatePage++; rebuildWidgets() }
                .bounds(right - 20, py + GATE_PAGER_Y, 20, 16).build()
            next.active = gatePage < gatePages - 1
            addRenderableWidget(next)
        }
    }

    private fun buildCrisis() {
        val half = (INNER_W - 6) / 2
        val armed = armedUntil >= 0 && age < armedUntil
        val triggerLabel = if (armed) {
            Component.translatable("gui.guildmark.machine.wonder.trigger_confirm").withStyle(ChatFormatting.DARK_RED)
        } else {
            Component.translatable("gui.guildmark.machine.wonder.trigger")
        }
        val trigger = Button.builder(triggerLabel) {
            if (armedUntil >= 0 && age < armedUntil) {
                armedUntil = -1
                send("crisis_trigger")
            } else {
                armedUntil = age + CONFIRM_TICKS
            }
            rebuildWidgets()
        }.bounds(left, py + CRISIS_BTN_Y, half, 20).build()
        val triggerRefusal = when {
            data.crisisActive -> Component.translatable("message.guildmark.wonder.crisis.already_active", data.crisisPhase, data.crisisCity)
            !data.hasCity -> Component.translatable("message.guildmark.empire.not_in_city")
            !data.mayCommand -> Component.translatable("message.guildmark.empire.not_founder", data.cityName)
            else -> null
        }
        trigger.active = triggerRefusal == null
        trigger.setTooltip(Tooltip.create(triggerRefusal ?: Component.translatable("gui.guildmark.machine.wonder.trigger_tip")))
        addRenderableWidget(trigger)

        val rally = Button.builder(Component.translatable("gui.guildmark.machine.wonder.rally")) { send("rally") }
            .bounds(left + half + 6, py + CRISIS_BTN_Y, half, 20).build()
        rally.active = data.crisisActive
        rally.setTooltip(
            Tooltip.create(
                if (data.crisisActive) Component.translatable("gui.guildmark.machine.wonder.rally_tip")
                else Component.translatable("message.guildmark.wonder.crisis.none"),
            ),
        )
        addRenderableWidget(rally)
    }

    // ───────────── decor ─────────────

    override fun drawDecor(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        when (tab) {
            Tab.WONDERS -> data.wonders.forEachIndexed { i, w ->
                val y = py + BODY_Y + i * W_ROW_STEP
                val atPlinth = data.plinthKindId == w.id
                val tint = when {
                    w.building -> RISING_TINT
                    w.builtCount > 0 -> BUILT_TINT
                    else -> 0
                }
                if (tint != 0) card(graphics, left, y, INNER_W, W_ROW_H, alpha(tint, if (atPlinth) 0x40 else 0x24), alpha(tint, 0xA0))
                else card(graphics, left, y, INNER_W, W_ROW_H)
                val fraction = if (w.building) w.percent / 100f else if (w.builtCount > 0) 1f else 0f
                bar(graphics, left + 5, py + BODY_Y + i * W_ROW_STEP + 30, W_BAR_W, 4, fraction, if (w.building) RISING_BAR else BUILT_BAR)
            }
            Tab.GRID -> {
                val barX = left + 96
                val barW = INNER_W - 96 - 30
                bar(graphics, barX, py + LEY_Y + 2, barW, 5, data.leyStrength / 100f, LEY_BAR)
                graphics.fill(left, py + GATES_LABEL_Y - 5, right, py + GATES_LABEL_Y - 4, RULE)
                visibleGates().forEachIndexed { i, g ->
                    val y = py + GATES_Y + i * GATE_STEP
                    val local = g.id == data.localGateId
                    card(graphics, left, y, INNER_W, GATE_ROW_H, if (local) alpha(LOCAL_INK, 0x26) else WELL)
                }
            }
            Tab.CRISIS -> {
                val y = py + BODY_Y
                if (data.crisisActive) {
                    graphics.fill(left, y, right, y + BAND_H, CRISIS_BAND)
                    graphics.outline(left, y, INNER_W, BAND_H, CRISIS_EDGE)
                } else {
                    card(graphics, left, y, INNER_W, BAND_H, alpha(CALM_TINT, 0x30), alpha(CALM_TINT, 0xA0))
                }
                val boxW = (INNER_W - 8) / 3
                for (phase in 1..3) {
                    val x = left + (phase - 1) * (boxW + 4)
                    val reached = data.crisisActive && phase <= data.crisisPhase
                    val now = data.crisisActive && phase == data.crisisPhase
                    val fill = when {
                        now -> alpha(PHASE_NOW, 0xC0)
                        reached -> alpha(PHASE_ON, 0x90)
                        else -> WELL
                    }
                    card(graphics, x, py + PHASE_Y, boxW, PHASE_H, fill, if (reached) PHASE_ON else RULE)
                }
                bar(graphics, left, py + CONTAIN_BAR_Y, INNER_W, 6, data.crisisProgress / 100f, CONTAIN_BAR)
            }
        }
    }

    // ───────────── text ─────────────

    override fun drawText(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val purse = if (data.hasCity) Component.translatable("gui.guildmark.machine.marks", data.treasury)
        else Component.translatable("gui.guildmark.machine.no_city")
        textRight(graphics, purse, right, py + TABS_Y + 5, SOFT_INK, INNER_W - TABS_W - 6)
        val pw = font.width(purse).coerceAtMost(INNER_W - TABS_W - 6)
        if (data.hasCity && hovered(mouseX, mouseY, right - pw, py + TABS_Y + 4, pw, 10)) {
            tooltip(graphics, Component.translatable("gui.guildmark.machine.treasury", data.treasury), mouseX, mouseY)
        }
        when (tab) {
            Tab.WONDERS -> drawWonders(graphics, mouseX, mouseY)
            Tab.GRID -> drawGrid(graphics, mouseX, mouseY)
            Tab.CRISIS -> drawCrisis(graphics)
        }
    }

    private fun drawWonders(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val textW = INNER_W - W_BTN_W - 14
        data.wonders.forEachIndexed { i, w ->
            val y = py + BODY_Y + i * W_ROW_STEP
            val label = kindLabel(w.id).copy().withStyle(ChatFormatting.BOLD)
            text(graphics, label, left + 5, y + 4, INK, textW)
            val stats = Component.translatable("gui.guildmark.machine.wonder.stats", w.cost, w.gridMW, w.dividend, w.warPower)
            text(graphics, stats, left + 5, y + 15, SOFT_INK, textW)
            val (status, color) = when {
                w.building -> Component.translatable("gui.guildmark.machine.wonder.rising", w.percent, w.anchorCity) to RISING_TINT.darker()
                w.builtCount > 0 -> Component.translatable("gui.guildmark.machine.wonder.built", w.builtCount, w.anchorCity) to GOLD_INK
                else -> Component.translatable("gui.guildmark.machine.wonder.not_begun") to FAINT_INK
            }
            text(graphics, status, left + 5 + W_BAR_W + 8, y + 28, color, INNER_W - W_BAR_W - W_BTN_W - 22)
            if (hovered(mouseX, mouseY, left, y, INNER_W - W_BTN_W - 6, W_ROW_H)) tooltip(graphics, wonderTip(w), mouseX, mouseY)
        }
    }

    private fun wonderTip(w: WonderSnapPayload.WonderRow): Component {
        val tip = Component.empty()
        tip.append(kindLabel(w.id).copy().withStyle(ChatFormatting.BOLD))
        tip.append("\n").append(Component.translatable("gui.guildmark.machine.wonder.landmark"))
        tip.append("\n").append(Component.translatable("wonder.guildmark.desc.${w.id}"))
        tip.append("\n").append(
            Component.translatable(
                "gui.guildmark.machine.wonder.bonuses",
                w.gridMW, w.dividend, String.format(Locale.ROOT, "%.0f", w.strainScrub), w.warPower,
            ),
        )
        val anchor = w.anchor
        if (anchor != null) {
            tip.append("\n").append(Component.translatable("gui.guildmark.machine.wonder.anchor", anchor.x, anchor.y, anchor.z, w.anchorCity))
        }
        if (data.plinthKindId == w.id) {
            tip.append("\n").append(Component.translatable("gui.guildmark.machine.wonder.this_plinth", data.plinthPercent))
        }
        return tip
    }

    private fun drawGrid(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y0 = py + BODY_Y
        text(graphics, Component.translatable("gui.guildmark.machine.wonder.grid", data.gridMW), left, y0, INK, INNER_W / 2 + 10)
        textRight(graphics, Component.translatable("gui.guildmark.machine.wonder.grid_parts", data.reactors, data.completedWonders), right, y0, SOFT_INK, INNER_W / 2 - 16)
        text(graphics, Component.translatable("gui.guildmark.machine.wonder.ley"), left, py + LEY_Y, SOFT_INK, 92)
        textRight(graphics, Component.literal(data.leyStrength.toString()), right, py + LEY_Y, INK, 28)
        if (hovered(mouseX, mouseY, left, y0 - 1, INNER_W, LEY_Y - BODY_Y + 10)) {
            tooltip(graphics, Component.translatable("gui.guildmark.machine.wonder.grid_tip"), mouseX, mouseY)
        }

        text(graphics, Component.translatable("gui.guildmark.machine.wonder.gates", data.gates.size), left, py + GATES_LABEL_Y, SOFT_INK, INNER_W / 2)
        val here = localGate()
        val hereText = if (here != null) Component.translatable("gui.guildmark.machine.wonder.gate_near", here.name)
        else Component.translatable("gui.guildmark.machine.wonder.gate_none_near")
        textRight(graphics, hereText, right, py + GATES_LABEL_Y, if (here != null) LOCAL_INK else FAINT_INK, INNER_W / 2 - 6)

        if (data.gates.isEmpty()) {
            graphics.textWithWordWrap(font, Component.translatable("message.guildmark.wonder.rift.none"), left + 2, py + GATES_Y + 4, INNER_W - 4, FAINT_INK, false)
            return
        }
        val textW = INNER_W - 2 - GATE_BTN_W * 2 - 3 - 10
        visibleGates().forEachIndexed { i, g ->
            val y = py + GATES_Y + i * GATE_STEP
            val local = g.id == data.localGateId
            val name = if (local) Component.literal("◆ ").append(g.name) else Component.literal(g.name)
            text(graphics, name, left + 4, y + 2, if (local) LOCAL_INK else INK, textW)
            val sub = if (g.linkedName.isNotEmpty()) Component.translatable("gui.guildmark.machine.wonder.gate_linked", g.x, g.z, g.linkedName)
            else Component.translatable("gui.guildmark.machine.wonder.gate_unlinked", g.x, g.z)
            text(graphics, sub, left + 4, y + 11, SOFT_INK, textW)
        }
        if (gatePages > 1) {
            val label = Component.translatable("gui.guildmark.machine.page", gatePage + 1, gatePages)
            graphics.text(font, label.visualOrderText, px + (PANEL_W - font.width(label)) / 2, py + GATE_PAGER_Y + 4, SOFT_INK, false)
        }
    }

    private fun drawCrisis(graphics: GuiGraphicsExtractor) {
        val y = py + BODY_Y
        if (data.crisisActive) {
            val phaseName = Component.translatable("gui.guildmark.machine.wonder.phase.${data.crisisPhase.coerceIn(1, 3)}")
            text(graphics, Component.translatable("gui.guildmark.machine.wonder.crisis_active", data.crisisPhase, phaseName), left + 6, y + 3, CRISIS_TEXT, INNER_W - 12)
            text(graphics, Component.translatable("gui.guildmark.machine.wonder.crisis_over", data.crisisCity), left + 6, y + 13, CRISIS_SOFT, INNER_W / 2)
            textRight(graphics, Component.translatable("gui.guildmark.machine.wonder.victories", data.crisisVictories), right - 6, y + 13, CRISIS_SOFT, INNER_W / 2 - 12)
        } else {
            text(graphics, Component.translatable("gui.guildmark.machine.wonder.crisis_calm"), left + 6, y + 3, INK, INNER_W - 12)
            text(graphics, Component.translatable("gui.guildmark.machine.wonder.victories", data.crisisVictories), left + 6, y + 13, SOFT_INK, INNER_W - 12)
        }

        val boxW = (INNER_W - 8) / 3
        for (phase in 1..3) {
            val x = left + (phase - 1) * (boxW + 4)
            val reached = data.crisisActive && phase <= data.crisisPhase
            val label = Component.literal(roman(phase) + " ").append(Component.translatable("gui.guildmark.machine.wonder.phase.$phase"))
            val seq = fit(label, boxW - 6)
            graphics.text(font, seq, x + (boxW - font.width(seq)) / 2, py + PHASE_Y + 3, if (reached) CRISIS_TEXT else SOFT_INK, false)
        }

        text(graphics, Component.translatable("gui.guildmark.machine.wonder.containment"), left, py + CONTAIN_Y, SOFT_INK, INNER_W / 2)
        textRight(graphics, Component.literal("${data.crisisProgress}%"), right, py + CONTAIN_Y, INK, 40)

        val explain = if (data.crisisActive) Component.translatable("gui.guildmark.machine.wonder.explain_active", data.crisisCity)
        else Component.translatable("gui.guildmark.machine.wonder.explain_calm")
        graphics.textWithWordWrap(font, explain, left, py + EXPLAIN_Y, INNER_W, SOFT_INK, false)
    }

    private fun Int.darker(): Int {
        val r = ((this shr 16) and 0xFF) * 6 / 10
        val g = ((this shr 8) and 0xFF) * 6 / 10
        val b = (this and 0xFF) * 6 / 10
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
