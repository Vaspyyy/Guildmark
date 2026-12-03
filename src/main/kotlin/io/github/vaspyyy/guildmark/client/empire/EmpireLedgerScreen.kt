package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.empire.CharterPath
import io.github.vaspyyy.guildmark.empire.CityTier
import io.github.vaspyyy.guildmark.empire.CivicLaw
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.CivicTemplate
import io.github.vaspyyy.guildmark.empire.DistrictKind
import io.github.vaspyyy.guildmark.empire.EmpireActionPayload
import io.github.vaspyyy.guildmark.empire.Era
import io.github.vaspyyy.guildmark.empire.OpenEmpireLedgerPayload
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.neoforged.neoforge.client.network.ClientPacketDistributor

/**
 * The Imperial Charter Ledger screen, matching Guildmark's parchment-and-gold ledger style
 * (FoundGuildScreen / AdvanceScreen). Opens from the Charter Desk block or `/empire ledger`.
 */
class EmpireLedgerScreen(
    private var data: OpenEmpireLedgerPayload,
    private var tab: Tab = if (data.hasCity) Tab.OVERVIEW else Tab.CHARTER,
) : Screen(Component.translatable("gui.guildmark.empire.title")) {

    enum class Tab(val key: String) {
        OVERVIEW("gui.guildmark.empire.tab.overview"),
        DECREES("gui.guildmark.empire.tab.decrees"),
        WORKS("gui.guildmark.empire.tab.works"),
        CHARTER("gui.guildmark.empire.tab.charter"),
    }

    private companion object {
        const val PANEL_W = 312
        const val PANEL_H = 224
        const val PAD = 14
        val INK = 0xFF2B1D0E.toInt()
        val SOFT_INK = 0xFF543D24.toInt()
        val GOOD_INK = 0xFF1F6A2E.toInt()
        val PANEL: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "ledger/panel")
    }

    private var px = 0
    private var py = 0
    private var nameBox: EditBox? = null

    fun refresh(next: OpenEmpireLedgerPayload) {
        val hadCity = data.hasCity
        data = next
        if (!hadCity && next.hasCity) tab = Tab.OVERVIEW
        rebuildWidgets()
    }

    override fun init() {
        px = (width - PANEL_W) / 2
        py = (height - PANEL_H) / 2
        nameBox = null

        val innerX = px + PAD
        val innerW = PANEL_W - PAD * 2

        // Top tab bar
        val tabs = if (data.hasCity) Tab.entries else listOf(Tab.CHARTER)
        val tabW = (innerW - (tabs.size - 1) * 4) / tabs.size
        tabs.forEachIndexed { i, t ->
            val btn = Button.builder(Component.translatable(t.key)) {
                tab = t
                rebuildWidgets()
            }.bounds(innerX + i * (tabW + 4), py + 28, tabW, 18).build()
            btn.active = tab != t
            addRenderableWidget(btn)
        }

        when (tab) {
            Tab.OVERVIEW -> buildOverview(innerX, py + 54, innerW)
            Tab.DECREES -> buildDecrees(innerX, py + 54, innerW)
            Tab.WORKS -> buildWorks(innerX, py + 54, innerW)
            Tab.CHARTER -> buildCharter(innerX, py + 54, innerW)
        }

        addRenderableWidget(
            Button.builder(CommonComponents.GUI_DONE) { onClose() }
                .bounds(px + PANEL_W / 2 - 44, py + PANEL_H - 26, 88, 18).build(),
        )
    }

    private fun buildOverview(x: Int, y: Int, w: Int) {
        if (!data.hasCity || !data.isFounder) return
        val tier = CityTier.byId(data.tierId)
        val next = tier.next
        val half = (w - 6) / 2

        val dep = Button.builder(Component.translatable("gui.guildmark.empire.deposit", 10)) {
            send("deposit", "10")
        }.bounds(x, y + 76, half, 18).build()
        dep.active = data.carriedMarks >= 10
        addRenderableWidget(dep)

        val wd = Button.builder(Component.translatable("gui.guildmark.empire.withdraw", 10)) {
            send("withdraw", "10")
        }.bounds(x + half + 6, y + 76, half, 18).build()
        wd.active = data.treasury >= 10
        addRenderableWidget(wd)

        // Elevate Tier and Advance Era share the row: left and right halves (Advance Era spans it once the tier is maxed)
        val eraX = if (next != null) x + half + 6 else x
        val eraW = if (next != null) half else w
        if (next != null) {
            val elevateBtn = Button.builder(Component.translatable("gui.guildmark.empire.elevate", next.label, next.elevationCost)) {
                send("elevate", "")
            }.bounds(x, y + 100, half, 20).build()
            val ready = data.plotCount >= next.minPlots && data.prosperity >= next.minProsperity && data.treasury >= next.elevationCost
            elevateBtn.active = ready
            if (!ready) {
                elevateBtn.setTooltip(
                    Tooltip.create(
                        Component.translatable(
                            "gui.guildmark.empire.elevate.tip",
                            next.minPlots, next.minProsperity, next.elevationCost,
                        ),
                    ),
                )
            }
            addRenderableWidget(elevateBtn)
        }

        val era = Era.byId(data.eraId)
        val nextEra = era.next
        if (nextEra == null) {
            val maxed = Button.builder(Component.translatable("gui.guildmark.empire.advance_era.max")) {}
                .bounds(eraX, y + 100, eraW, 20).build()
            maxed.active = false
            addRenderableWidget(maxed)
        } else {
            // EmpireSim.advanceEra: Era II costs 200 Marks (and wants a Charter Town with a smithy or 4 Tempered Steel),
            // every later Era costs 400 Marks per Era number
            val cost = if (nextEra == Era.FOUNDRY) 200 else nextEra.number * 400
            val eraBtn = Button.builder(Component.translatable("gui.guildmark.empire.advance_era", nextEra.label, cost)) {
                send("advance_era", "")
            }.bounds(eraX, y + 100, eraW, 20).build()
            eraBtn.active = data.treasury >= cost
            eraBtn.setTooltip(
                Tooltip.create(
                    if (nextEra == Era.FOUNDRY) {
                        Component.translatable("gui.guildmark.empire.advance_era.tip_foundry", CityTier.CHARTER_TOWN.label, cost)
                    } else {
                        Component.translatable("gui.guildmark.empire.advance_era.tip", nextEra.label, cost)
                    },
                ),
            )
            addRenderableWidget(eraBtn)
        }
    }

    private fun buildDecrees(x: Int, y: Int, w: Int) {
        if (!data.hasCity) return
        val colW = (w - 6) / 2
        CivicLaw.entries.forEachIndexed { idx, law ->
            val col = idx % 2
            val row = idx / 2
            val active = law.id in data.activeLawIds
            val prefix = if (active) "✓ " else "+ "
            val btn = Button.builder(Component.literal(prefix).append(law.label)) {
                send("toggle_law", law.id)
            }.bounds(x + col * (colW + 6), y + 12 + row * 22, colW, 19).build()
            btn.active = data.isFounder
            btn.setTooltip(Tooltip.create(law.description))
            addRenderableWidget(btn)
        }

        // Quick district zoning row at bottom of tab
        val quickWards = listOf(DistrictKind.MARKET, DistrictKind.AGRICULTURAL, DistrictKind.HARBOUR, DistrictKind.CITADEL)
        val wardW = (w - (quickWards.size - 1) * 4) / quickWards.size
        quickWards.forEachIndexed { i, kind ->
            val btn = Button.builder(kind.label) {
                send("district", kind.id)
            }.bounds(x + i * (wardW + 4), y + 96, wardW, 18).build()
            btn.active = data.isFounder && data.inCityBounds
            if (!data.inCityBounds) {
                btn.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.empire.must_stand_in_city")))
            }
            addRenderableWidget(btn)
        }
    }

    private fun buildWorks(x: Int, y: Int, w: Int) {
        if (!data.hasCity) return
        val colW = (w - 6) / 2
        CivicTemplate.entries.forEachIndexed { idx, tmpl ->
            val col = idx % 2
            val row = idx / 2
            val btn = Button.builder(Component.translatable("gui.guildmark.empire.build_btn", tmpl.label, tmpl.treasuryCost)) {
                send("build", tmpl.id)
            }.bounds(x + col * (colW + 6), y + 12 + row * 22, colW, 19).build()
            btn.active = data.isFounder && data.inCityBounds && data.treasury >= tmpl.treasuryCost
            if (!data.inCityBounds) {
                btn.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.empire.must_stand_in_city")))
            } else if (data.treasury < tmpl.treasuryCost) {
                btn.setTooltip(Tooltip.create(Component.translatable("gui.guildmark.empire.need_treasury_tip", tmpl.treasuryCost)))
            }
            addRenderableWidget(btn)
        }
    }

    private fun buildCharter(x: Int, y: Int, w: Int) {
        if (data.pendingName.isNotEmpty()) return
        val box = EditBox(font, x, y + 74, w - 98, 18, Component.translatable("gui.guildmark.empire.city_name"))
        box.setMaxLength(28)
        box.setHint(Component.translatable("gui.guildmark.empire.city_hint"))
        addRenderableWidget(box)
        nameBox = box

        val anyQualified = data.paths.any { it.qualified }
        val petitionBtn = Button.builder(Component.translatable("gui.guildmark.empire.petition_btn")) {
            val typed = box.value.trim()
            if (typed.length >= 2) send("petition", typed)
        }.bounds(x + w - 94, y + 73, 94, 20).build()
        petitionBtn.active = anyQualified && data.siteReady
        if (!petitionBtn.active) {
            petitionBtn.setTooltip(
                Tooltip.create(
                    Component.translatable(
                        if (!anyQualified) "message.guildmark.empire.unqualified" else "message.guildmark.empire.no_site",
                    ),
                ),
            )
        }
        addRenderableWidget(petitionBtn)
    }

    private fun send(action: String, arg: String) {
        ClientPacketDistributor.sendToServer(EmpireActionPayload(action, arg))
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractBackground(graphics, mouseX, mouseY, a)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL, px, py, PANEL_W, PANEL_H)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val header = if (data.hasCity) {
            Component.literal(data.cityName).append(" — ").append(CityTier.byId(data.tierId).label)
        } else {
            title
        }
        graphics.centeredText(font, header.copy().withStyle(ChatFormatting.BOLD).withColor(INK), width / 2, py + 11, INK)

        val x = px + PAD
        val y = py + 54
        when (tab) {
            Tab.OVERVIEW -> renderOverviewText(graphics, x, y)
            Tab.DECREES -> {
                graphics.text(font, Component.translatable("gui.guildmark.empire.laws_sub"), x, y, SOFT_INK, false)
                graphics.text(font, Component.translatable("gui.guildmark.empire.wards_sub"), x, y + 84, SOFT_INK, false)
            }
            Tab.WORKS -> {
                graphics.text(font, Component.translatable("gui.guildmark.empire.works_sub"), x, y, SOFT_INK, false)
                val buildsText = if (data.activeBuilds.isEmpty()) {
                    Component.translatable("gui.guildmark.empire.builds_none")
                } else {
                    val list = data.activeBuilds.joinToString(", ") {
                        val t = CivicTemplate.byId(it.templateId)?.label?.string ?: it.templateId
                        "$t (${it.percent}%)"
                    }
                    Component.translatable("gui.guildmark.empire.builds_active", list)
                }
                graphics.text(font, buildsText, x, y + 86, INK, false)
            }
            Tab.CHARTER -> renderCharterText(graphics, x, y)
        }

        if (data.feedback.string.isNotEmpty()) {
            graphics.centeredText(font, data.feedback, width / 2, py + PANEL_H - 40, INK)
        }
    }

    private fun renderOverviewText(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val tier = CityTier.byId(data.tierId)
        val era = Era.byId(data.eraId)
        graphics.text(font, era.label, x, y, SOFT_INK, false)
        graphics.text(
            font,
            Component.translatable("gui.guildmark.empire.founder_line", data.founderName, tier.founderTitle),
            x, y + 14, INK, false,
        )
        graphics.text(
            font,
            Component.translatable("gui.guildmark.empire.treasury_line", data.treasury, data.dailyTax, data.carriedMarks),
            x, y + 28, INK, false,
        )
        graphics.text(
            font,
            Component.translatable("gui.guildmark.empire.vitals_line", data.morale, data.prosperity, data.housing),
            x, y + 42, INK, false,
        )
        graphics.text(
            font,
            Component.translatable("gui.guildmark.empire.counts_line", data.plotCount, data.districtCount, data.activeLawIds.size),
            x, y + 56, SOFT_INK, false,
        )
    }

    private fun renderCharterText(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        graphics.text(
            font,
            Component.translatable("gui.guildmark.empire.charter_sub", CivicLegitimacy.CHARTER_FEE),
            x, y, SOFT_INK, false,
        )
        data.paths.forEachIndexed { i, p ->
            val label = CharterPath.byId(p.pathId)?.label?.string ?: p.pathId
            val color = if (p.qualified) GOOD_INK else SOFT_INK
            val tag = if (p.qualified) "✓ " else "• "
            val line = Component.literal("$tag$label: ").append(p.summary)
            graphics.text(font, line, x, y + 14 + i * 13, color, false)
        }
        val siteLine = if (data.pendingName.isNotEmpty()) {
            Component.translatable("gui.guildmark.empire.pending_status", data.pendingName)
        } else if (data.siteReady) {
            Component.translatable("gui.guildmark.empire.site_ok")
        } else {
            Component.translatable("gui.guildmark.empire.site_no")
        }
        graphics.text(font, siteLine, x, y + 100, if (data.siteReady) GOOD_INK else SOFT_INK, false)
    }

    override fun isPauseScreen(): Boolean = false
}
