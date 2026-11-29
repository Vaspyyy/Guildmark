package io.github.vaspyyy.guildmark.client.war

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.war.DiplomaticStance
import io.github.vaspyyy.guildmark.war.OpenWarTablePayload
import io.github.vaspyyy.guildmark.war.RegimentKind
import io.github.vaspyyy.guildmark.war.WarActionPayload
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.network.ClientPacketDistributor

/**
 * The Imperial War Table screen (Slice 4), styled with Guildmark's parchment ledger panel.
 * Manages the 4 Sovereign Rival Powers, standing regiments, active frontier campaigns,
 * live materialized assaults, and blueprint siege repairs.
 */
class WarTableScreen(
    private var data: OpenWarTablePayload,
    private var tab: Tab = Tab.POWERS,
) : Screen(Component.translatable("gui.guildmark.war.title")) {

    enum class Tab(val key: String) {
        POWERS("gui.guildmark.war.tab.powers"),
        ARMIES("gui.guildmark.war.tab.armies"),
        FRONTS("gui.guildmark.war.tab.fronts"),
    }

    private companion object {
        const val PANEL_W = 320
        const val PANEL_H = 224
        const val PAD = 14
        val INK = 0xFF2B1D0E.toInt()
        val SOFT_INK = 0xFF543D24.toInt()
        val WAR_INK = 0xFF981B1E.toInt()
        val PANEL: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "ledger/panel")
    }

    private var px = 0
    private var py = 0

    fun refresh(next: OpenWarTablePayload) {
        data = next
        rebuildWidgets()
    }

    override fun init() {
        px = (width - PANEL_W) / 2
        py = (height - PANEL_H) / 2

        val innerX = px + PAD
        val innerW = PANEL_W - PAD * 2

        val tabW = (innerW - 8) / 3
        Tab.entries.forEachIndexed { i, t ->
            val btn = Button.builder(Component.translatable(t.key)) {
                tab = t
                rebuildWidgets()
            }.bounds(innerX + i * (tabW + 4), py + 28, tabW, 18).build()
            btn.active = tab != t
            addRenderableWidget(btn)
        }

        when (tab) {
            Tab.POWERS -> buildPowers(innerX, py + 54, innerW)
            Tab.ARMIES -> buildArmies(innerX, py + 54, innerW)
            Tab.FRONTS -> buildFronts(innerX, py + 54, innerW)
        }

        addRenderableWidget(
            Button.builder(CommonComponents.GUI_DONE) { onClose() }
                .bounds(px + PANEL_W / 2 - 44, py + PANEL_H - 26, 88, 18).build(),
        )
    }

    private fun buildPowers(x: Int, y: Int, w: Int) {
        data.powers.forEachIndexed { i, p ->
            val rowY = y + 10 + i * 28
            val atWar = p.stanceId == DiplomaticStance.AT_WAR.id
            val actionLabel = if (atWar) Component.translatable("gui.guildmark.war.btn.peace")
            else Component.translatable("gui.guildmark.war.btn.war")
            val btn = Button.builder(actionLabel) {
                send(if (atWar) "peace" else "declare_war", p.id)
            }.bounds(x + w - 58, rowY, 58, 18).build()
            btn.active = data.hasCity
            addRenderableWidget(btn)

            if (!atWar) {
                val pactBtn = Button.builder(Component.translatable("gui.guildmark.war.btn.pact")) {
                    send("treaty", p.id)
                }.bounds(x + w - 114, rowY, 52, 18).build()
                pactBtn.active = p.stanceId != DiplomaticStance.TRADE_PACT.id && p.stanceId != DiplomaticStance.ALLIED.id
                addRenderableWidget(pactBtn)
            }
        }
    }

    private fun buildArmies(x: Int, y: Int, w: Int) {
        RegimentKind.entries.forEachIndexed { i, kind ->
            val rowY = y + 36 + i * 26
            val btn = Button.builder(Component.translatable("gui.guildmark.war.raise_btn", kind.label, kind.costMarks)) {
                send("raise", kind.id)
            }.bounds(x, rowY, w, 20).build()
            btn.active = data.hasCity && data.eraOrdinal >= kind.minEra.ordinal && data.treasury >= kind.costMarks
            addRenderableWidget(btn)
        }
    }

    private fun buildFronts(x: Int, y: Int, w: Int) {
        data.campaigns.forEachIndexed { i, c ->
            val rowY = y + 12 + i * 26
            val btn = Button.builder(Component.translatable("gui.guildmark.war.assault_btn")) {
                send("assault", c.targetId)
                onClose()
            }.bounds(x + w - 92, rowY, 92, 18).build()
            btn.active = !c.live
            addRenderableWidget(btn)
        }

        val repairBtn = Button.builder(Component.translatable("gui.guildmark.war.repair_btn", data.repairCount)) {
            send("repair", "")
        }.bounds(x, y + 102, w, 20).build()
        repairBtn.active = data.hasCity && data.repairCount > 0
        addRenderableWidget(repairBtn)
    }

    private fun send(action: String, arg: String) {
        ClientPacketDistributor.sendToServer(WarActionPayload(action, arg))
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractBackground(graphics, mouseX, mouseY, a)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL, px, py, PANEL_W, PANEL_H)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val header = if (data.hasCity) {
            Component.translatable("gui.guildmark.war.header_city", data.cityName)
        } else title
        graphics.centeredText(font, header.copy().withStyle(ChatFormatting.BOLD).withColor(INK), width / 2, py + 11, INK)

        val x = px + PAD
        val y = py + 54
        when (tab) {
            Tab.POWERS -> {
                data.powers.forEachIndexed { i, p ->
                    val rowY = y + 10 + i * 28
                    val color = if (p.stanceId == DiplomaticStance.AT_WAR.id) WAR_INK else INK
                    graphics.text(font, Component.literal(p.name), x, rowY + 1, color, false)
                    val stance = DiplomaticStance.byId(p.stanceId).label.string
                    graphics.text(
                        font,
                        Component.translatable("gui.guildmark.war.power_sub", stance, p.relation, p.provinces, p.military),
                        x, rowY + 11, SOFT_INK, false,
                    )
                }
            }
            Tab.ARMIES -> {
                graphics.text(
                    font,
                    Component.translatable("gui.guildmark.war.army_summary", data.armyPower, data.supplyRating, data.treasury),
                    x, y + 4, INK, false,
                )
                val inf = data.regimentCounts.getOrElse(0) { 0 }
                val wk = data.regimentCounts.getOrElse(1) { 0 }
                val art = data.regimentCounts.getOrElse(2) { 0 }
                graphics.text(
                    font,
                    Component.translatable("gui.guildmark.war.regiment_counts", inf, wk, art),
                    x, y + 18, SOFT_INK, false,
                )
            }
            Tab.FRONTS -> {
                if (data.campaigns.isEmpty()) {
                    graphics.text(font, Component.translatable("gui.guildmark.war.no_fronts"), x, y + 14, SOFT_INK, false)
                } else {
                    data.campaigns.forEachIndexed { i, c ->
                        val rowY = y + 14 + i * 26
                        graphics.text(
                            font,
                            Component.translatable("gui.guildmark.war.front_line", c.targetName, c.progress),
                            x, rowY + 2, WAR_INK, false,
                        )
                    }
                }
            }
        }

        if (data.feedback.string.isNotEmpty()) {
            graphics.centeredText(font, data.feedback, width / 2, py + PANEL_H - 40, INK)
        }
    }

    override fun isPauseScreen(): Boolean = false
}
