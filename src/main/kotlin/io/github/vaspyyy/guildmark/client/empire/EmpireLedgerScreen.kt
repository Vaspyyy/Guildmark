package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.empire.ArchTemplate
import io.github.vaspyyy.guildmark.empire.CharterPath
import io.github.vaspyyy.guildmark.empire.CityTier
import io.github.vaspyyy.guildmark.empire.CivicLaw
import io.github.vaspyyy.guildmark.empire.CivicLegitimacy
import io.github.vaspyyy.guildmark.empire.DistrictKind
import io.github.vaspyyy.guildmark.empire.EmpireActionPayload
import io.github.vaspyyy.guildmark.empire.Era
import io.github.vaspyyy.guildmark.empire.LivingCityBridge
import io.github.vaspyyy.guildmark.empire.MaterialKind
import io.github.vaspyyy.guildmark.empire.OpenEmpireLedgerPayload
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.locale.Language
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

        /** Nine-sliced, so any height draws cleanly; 236 still fits the 240 a GUI scale always leaves. */
        const val PANEL_H = 236
        const val PAD = 14

        /** The Overview's text rows, and the Works tab's grid of templates. */
        const val ROW = 10
        const val GRID_COLS = 3
        val INK = 0xFF2B1D0E.toInt()
        val SOFT_INK = 0xFF543D24.toInt()
        val GOOD_INK = 0xFF1F6A2E.toInt()
        val BAD_INK = 0xFF8E1B12.toInt()
        val WARN_INK = 0xFF8A5A00.toInt()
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

    /**
     * Below the Overview's nine text rows: the treasury and Deliver Goods row (the goods for anyone standing in the city, the
     * treasury for the founder), then Elevate Tier and Advance Era side by side.
     */
    private fun buildOverview(x: Int, y: Int, w: Int) {
        if (!data.hasCity) return
        val rowA = y + ROW * 9 + 2
        val rowB = rowA + 20
        // Widths by their labels: "Withdraw 10 Marks" is the longest
        val depW = 92
        val wdW = 98
        val goodsW = w - depW - wdW - 8

        val goods = Button.builder(Component.translatable("gui.guildmark.empire.living.deliver_goods")) {
            send("deliver_goods", "")
        }.bounds(x + depW + wdW + 8, rowA, goodsW, 18).build()
        goods.active = data.inCityBounds
        goods.setTooltip(
            Tooltip.create(
                Component.translatable(if (data.inCityBounds) "gui.guildmark.empire.living.deliver_goods.tip" else "gui.guildmark.empire.must_stand_in_city"),
            ),
        )
        addRenderableWidget(goods)
        if (!data.isFounder) return

        val dep = Button.builder(Component.translatable("gui.guildmark.empire.deposit", 10)) {
            send("deposit", "10")
        }.bounds(x, rowA, depW, 18).build()
        dep.active = data.carriedMarks >= 10
        addRenderableWidget(dep)

        val wd = Button.builder(Component.translatable("gui.guildmark.empire.withdraw", 10)) {
            send("withdraw", "10")
        }.bounds(x + depW + 4, rowA, wdW, 18).build()
        wd.active = data.treasury >= 10
        addRenderableWidget(wd)

        // Elevate Tier and Advance Era share the row: left and right halves (Advance Era spans it once the tier is maxed)
        val tier = CityTier.byId(data.tierId)
        val next = tier.next
        val half = (w - 6) / 2
        val eraX = if (next != null) x + half + 6 else x
        val eraW = if (next != null) half else w
        if (next != null) {
            val elevateBtn = Button.builder(Component.translatable("gui.guildmark.empire.elevate", next.label, next.elevationCost)) {
                send("elevate", "")
            }.bounds(x, rowB, half, 18).build()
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
                .bounds(eraX, rowB, eraW, 18).build()
            maxed.active = false
            addRenderableWidget(maxed)
        } else {
            // EmpireSim.advanceEra: Era II costs 200 Marks (and wants a Charter Town with a smithy or 4 Tempered Steel),
            // every later Era costs 400 Marks per Era number
            val cost = if (nextEra == Era.FOUNDRY) 200 else nextEra.number * 400
            val eraBtn = Button.builder(Component.translatable("gui.guildmark.empire.advance_era", nextEra.label, cost)) {
                send("advance_era", "")
            }.bounds(eraX, rowB, eraW, 18).build()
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

    /**
     * Every [ArchTemplate] in a grid of [GRID_COLS] (its name on the button; its description, real material bill, labour fee and the
     * era it needs on hover), then Deliver Supplies beside the list of sites going up.
     */
    private fun buildWorks(x: Int, y: Int, w: Int) {
        if (!data.hasCity) return
        val era = Era.byId(data.eraId)
        val colW = (w - (GRID_COLS - 1) * 5) / GRID_COLS
        ArchTemplate.entries.forEachIndexed { idx, tmpl ->
            val col = idx % GRID_COLS
            val row = idx / GRID_COLS
            val btn = Button.builder(tmpl.label) {
                send("build", tmpl.id)
            }.bounds(x + col * (colW + 5), y + 12 + row * 21, colW, 19).build()
            val eraOk = era >= tmpl.minEra
            btn.active = data.isFounder && data.inCityBounds && eraOk && data.treasury >= tmpl.labourFee
            val tip = Component.empty().append(tmpl.description)
                .append("\n").append(tmpl.materialBill.line)
                .append("\n").append(Component.translatable("empire.guildmark.arch.fee", tmpl.labourFee))
            val why = when {
                !eraOk -> Component.translatable("empire.guildmark.arch.era", tmpl.minEra.label)
                !data.inCityBounds -> Component.translatable("gui.guildmark.empire.must_stand_in_city")
                data.treasury < tmpl.labourFee -> Component.translatable("gui.guildmark.empire.need_treasury_tip", tmpl.labourFee)
                else -> null
            }
            why?.let { tip.append("\n").append(it.copy().withStyle(ChatFormatting.RED)) }
            btn.setTooltip(Tooltip.create(tip))
            addRenderableWidget(btn)
        }

        val wanting = data.activeBuilds.filter { it.needs.string.isNotEmpty() }
        val deliver = Button.builder(Component.translatable("empire.guildmark.arch.deliver_btn")) {
            send("deliver", "")
        }.bounds(x + w - 100, worksListY(y) - 1, 100, 18).build()
        deliver.active = data.inCityBounds && wanting.isNotEmpty()
        val tip = when {
            !data.inCityBounds -> Component.translatable("gui.guildmark.empire.must_stand_in_city")
            wanting.isEmpty() -> Component.translatable("gui.guildmark.empire.living.deliver_none")
            else -> Component.empty().also { t ->
                wanting.forEachIndexed { i, b ->
                    if (i > 0) t.append("\n")
                    t.append(b.needs)
                }
                // What counts for each material the builders stand waiting on
                for (kind in wanting.mapNotNull { MaterialKind.byId(it.waitingFor) }.distinct()) {
                    t.append("\n").append(Component.translatable("empire.guildmark.mat.amount", kind.label, kind.hint).withStyle(ChatFormatting.GRAY))
                }
            }
        }
        deliver.setTooltip(Tooltip.create(tip))
        addRenderableWidget(deliver)
    }

    /** Where the Works tab lists its sites: under the grid. */
    private fun worksListY(y: Int): Int = y + 12 + ((ArchTemplate.entries.size + GRID_COLS - 1) / GRID_COLS) * 21 + 1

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
            Tab.WORKS -> renderWorksText(graphics, x, y)
            Tab.CHARTER -> renderCharterText(graphics, x, y)
        }

        // The last word from the server, in two lines at most over the Done button
        font.split(data.feedback, PANEL_W - PAD * 2).take(2).forEachIndexed { i, line ->
            graphics.text(font, line, width / 2 - font.width(line) / 2, py + PANEL_H - 48 + i * ROW, INK, false)
        }
    }

    /** [text] cut to [room] pixels, drawn at [x], [y]. */
    private fun clipped(graphics: GuiGraphicsExtractor, text: Component, x: Int, y: Int, room: Int, color: Int) {
        graphics.text(font, Language.getInstance().getVisualOrder(font.substrByWidth(text, room)), x, y, color, false)
    }

    /** One text row: [left] from the left edge, [right] (if any) against the right one, the left cut short so the two never meet. */
    private fun row(graphics: GuiGraphicsExtractor, y: Int, left: Component, leftColor: Int, right: Component? = null, rightColor: Int = SOFT_INK) {
        val x = px + PAD
        val w = PANEL_W - PAD * 2
        val rightW = right?.let { font.width(it) } ?: 0
        if (right != null) graphics.text(font, right, x + w - rightW, y, rightColor, false)
        clipped(graphics, left, x, y, if (right != null) w - rightW - 8 else w, leftColor)
    }

    /** The sites going up, beside Deliver Supplies: each one's stage and progress, and what its builders wait on. */
    private fun renderWorksText(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        graphics.text(font, Component.translatable("gui.guildmark.empire.works_sub"), x, y, SOFT_INK, false)
        val top = worksListY(y) + 3
        val room = PANEL_W - PAD * 2 - 106
        if (data.activeBuilds.isEmpty()) {
            clipped(graphics, Component.translatable("gui.guildmark.empire.builds_none"), x, top, room, SOFT_INK)
            return
        }
        data.activeBuilds.take(3).forEachIndexed { i, b ->
            val waiting = MaterialKind.byId(b.waitingFor)
            val line = if (waiting != null) Component.translatable("gui.guildmark.empire.living.build_waiting", b.progress, waiting.label) else b.progress
            clipped(graphics, line, x, top + i * ROW, room, if (waiting != null) WARN_INK else INK)
        }
    }

    /**
     * Nine rows: the era and whether a town bell rings, the founder, treasury and vitals, then the city's real pulse (folk and beds
     * against its times, its larder, its stores against the Aether-Strain, why its mood moves) and what the builders wait on.
     */
    private fun renderOverviewText(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val tier = CityTier.byId(data.tierId)
        val era = Era.byId(data.eraId)
        val l = data.living
        val bell = Component.translatable(if (l.bellLinked) "gui.guildmark.empire.living.bell" else "gui.guildmark.empire.living.no_bell")
        row(graphics, y, era.label, SOFT_INK, bell, if (l.bellLinked) GOOD_INK else WARN_INK)
        row(graphics, y + ROW, Component.translatable("gui.guildmark.empire.founder_line", data.founderName, tier.founderTitle), INK)
        row(graphics, y + ROW * 2, Component.translatable("gui.guildmark.empire.treasury_line", data.treasury, data.dailyTax, data.carriedMarks), INK)
        row(graphics, y + ROW * 3, Component.translatable("gui.guildmark.empire.vitals_line", data.morale, data.prosperity, data.housing), INK)
        val score = if (l.fortuneScore >= 0) "+${l.fortuneScore}" else l.fortuneScore.toString()
        row(
            graphics, y + ROW * 4, Component.translatable("gui.guildmark.empire.living.folk", l.residents, l.realBeds), INK,
            Component.translatable(LivingCityBridge.KEY_PULSE_FORTUNE, Component.translatable(LivingCityBridge.fortuneKey(l.fortuneState)), score),
        )
        row(
            graphics, y + ROW * 5,
            Component.translatable("gui.guildmark.empire.living.food", l.foodStock, l.foodTarget, l.breadStock, l.aleStock),
            if (l.rationing) BAD_INK else INK,
            if (l.rationing) Component.translatable("gui.guildmark.empire.living.rationing") else null, BAD_INK,
        )
        val tierNow = AetherTier.of(l.aetherStrain.toDouble())
        row(
            graphics, y + ROW * 6, Component.translatable("gui.guildmark.empire.living.stores", l.candleStock, l.coalStock, l.ironStock), INK,
            Component.translatable("gui.guildmark.empire.living.aether", l.aetherStrain, tierNow.label),
            if (tierNow >= AetherTier.SCARRED) BAD_INK else SOFT_INK,
        )
        row(graphics, y + ROW * 7, Component.translatable(LivingCityBridge.KEY_PULSE_MOOD, Component.translatable(l.moodReasonKey)), INK)
        if (l.missingBuildSummary.isNotEmpty()) {
            row(graphics, y + ROW * 8, Component.translatable(LivingCityBridge.KEY_PULSE_WAITING, l.missingBuildSummary), WARN_INK)
        } else {
            row(
                graphics, y + ROW * 8,
                Component.translatable("gui.guildmark.empire.counts_line", data.plotCount, data.districtCount, data.activeLawIds.size), SOFT_INK,
            )
        }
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
