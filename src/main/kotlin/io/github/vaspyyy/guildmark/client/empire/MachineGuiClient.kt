package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.empire.MachinePayloads
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.core.BlockPos
import net.minecraft.locale.Language
import net.minecraft.network.chat.CommonComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.resources.Identifier
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.phys.Vec3

/**
 * Client side of the Era II–V machine consoles: binds [MachinePayloads]' S2C hooks to the four parchment screens.
 * Call [register] once from the client mod constructor (GuildmarkClient).
 */
object MachineGuiClient {
    fun register() {
        MachinePayloads.openFoundryHook = { p ->
            route(p.pos, p.refreshOnly, { s -> if (s is FoundryScreen) { s.refresh(p); true } else false }) { FoundryScreen(p) }
        }
        MachinePayloads.openAbyssHook = { p ->
            route(p.pos, p.refreshOnly, { s -> if (s is AbyssLiftScreen) { s.refresh(p); true } else false }) { AbyssLiftScreen(p) }
        }
        MachinePayloads.openSkyDockHook = { p ->
            route(p.pos, p.refreshOnly, { s -> if (s is SkyDockScreen) { s.refresh(p); true } else false }) { SkyDockScreen(p) }
        }
        MachinePayloads.openWonderHook = { p ->
            route(p.pos, p.refreshOnly, { s -> if (s is WonderPlinthScreen) { s.refresh(p); true } else false }) { WonderPlinthScreen(p) }
        }
    }

    /**
     * Refreshes the open console for the same block if there is one ([tryRefresh] returns true when it handled it),
     * otherwise opens a new one, unless the snapshot is only a refresh (a late answer must not reopen a closed screen).
     */
    private fun route(pos: BlockPos, refreshOnly: Boolean, tryRefresh: (Screen) -> Boolean, open: () -> Screen) {
        val minecraft = Minecraft.getInstance()
        val current = minecraft.gui.screen()
        if (current is MachineParchmentScreen && current.machinePos == pos && tryRefresh(current)) return
        if (!refreshOnly) minecraft.gui.setScreen(open())
    }
}

/**
 * Shared frame for the machine consoles, in the same parchment-and-ink style as the Charter Ledger and War Table:
 * the nine-sliced `ledger/panel` sprite, a bold header, a status line for the server's answer, Refresh and Done.
 *
 * Decorations (fills, bars, outlines) go in [drawDecor], which runs before the widgets so it never covers a button;
 * text and item icons go in [drawText], after them. The screen asks the server for a fresh snapshot every two seconds
 * and closes itself when the player walks away from the machine.
 */
abstract class MachineParchmentScreen(title: Component, val machinePos: BlockPos) : Screen(title) {
    companion object {
        const val PANEL_W = 332
        const val PANEL_H = 232
        const val PAD = 14
        const val INNER_W = PANEL_W - PAD * 2

        /** Top of the content area, just under the header rule. */
        const val TOP = 26

        /** Baseline of the one-line answer from the server, above the bottom buttons. */
        const val FEEDBACK_Y = PANEL_H - 39
        const val BUTTONS_Y = PANEL_H - 26

        val INK = 0xFF2B1D0E.toInt()
        val SOFT_INK = 0xFF543D24.toInt()
        val FAINT_INK = 0xFF8A7358.toInt()
        val GOOD_INK = 0xFF1F6A2E.toInt()
        val BAD_INK = 0xFF981B1E.toInt()
        val GOLD_INK = 0xFF8A5A00.toInt()
        val ARCANE_INK = 0xFF5B2E91.toInt()
        val RULE = 0x55543D24
        val WELL = 0x22543D24
        val BAR_BACK = 0xFF3A2A1A.toInt()
        val BAR_EDGE = 0xFF1C130A.toInt()

        val PANEL: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "ledger/panel")

        const val REFRESH_EVERY_TICKS = 40
        const val FEEDBACK_TICKS = 200
        const val TOOLTIP_W = 220

        /** A little more than the server's [MachinePayloads.REACH], measured from the block centre. */
        const val CLOSE_DISTANCE = MachinePayloads.REACH + 1.5

        fun roman(n: Int): String = when (n) {
            1 -> "I"
            2 -> "II"
            3 -> "III"
            4 -> "IV"
            5 -> "V"
            else -> n.toString()
        }

        /** Same colour with a new alpha (0..255). */
        fun alpha(color: Int, a: Int): Int = (a.coerceIn(0, 255) shl 24) or (color and 0xFFFFFF)
    }

    protected var px = 0
    protected var py = 0

    /** Ticks since the screen opened. */
    protected var age = 0
        private set

    private var feedback: Component = Component.empty()
    private var feedbackLeft = 0

    protected val left: Int get() = px + PAD
    protected val right: Int get() = px + PANEL_W - PAD

    /** Header text; the frame draws it bold and centred. */
    protected abstract fun header(): Component

    /** Adds this console's widgets; px/py are already set. */
    protected abstract fun buildContent()

    /** Sends the console's "refresh" action. */
    protected abstract fun requestRefresh()

    protected abstract fun drawDecor(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int)
    protected abstract fun drawText(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int)

    /** Shows the server's answer in the status line for ten seconds; empty answers (auto-refresh) keep the last one. */
    protected fun showFeedback(c: Component) {
        if (c.string.isEmpty()) return
        feedback = c
        feedbackLeft = FEEDBACK_TICKS
    }

    final override fun init() {
        px = (width - PANEL_W) / 2
        py = (height - PANEL_H) / 2
        buildContent()
        addRenderableWidget(
            Button.builder(Component.translatable("gui.guildmark.machine.refresh")) { requestRefresh() }
                .bounds(left, py + BUTTONS_Y, 70, 18).build(),
        )
        addRenderableWidget(
            Button.builder(CommonComponents.GUI_DONE) { onClose() }
                .bounds(px + PANEL_W / 2 - 44, py + BUTTONS_Y, 88, 18).build(),
        )
    }

    override fun tick() {
        super.tick()
        age++
        if (feedbackLeft > 0) feedbackLeft--
        val player = minecraft.player
        if (player == null || !player.isAlive || player.distanceToSqr(Vec3.atCenterOf(machinePos)) > CLOSE_DISTANCE * CLOSE_DISTANCE) {
            onClose()
            return
        }
        if (age % REFRESH_EVERY_TICKS == 0) requestRefresh()
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractBackground(graphics, mouseX, mouseY, a)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL, px, py, PANEL_W, PANEL_H)
        graphics.fill(left, py + 21, right, py + 22, RULE)
        drawDecor(graphics, mouseX, mouseY)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val head = fit(header().copy().withStyle(ChatFormatting.BOLD), INNER_W)
        graphics.text(font, head, px + (PANEL_W - font.width(head)) / 2, py + 9, INK, false)
        drawText(graphics, mouseX, mouseY)
        if (feedbackLeft > 0) {
            val line = fit(feedback, INNER_W)
            val w = font.width(line)
            val x = px + (PANEL_W - w) / 2
            val y = py + FEEDBACK_Y
            graphics.text(font, line, x, y, INK, false)
            if (font.width(feedback) > INNER_W && hovered(mouseX, mouseY, x, y - 1, w, 11)) tooltip(graphics, feedback, mouseX, mouseY)
        }
    }

    override fun isPauseScreen(): Boolean = false

    // ───────────── drawing helpers ─────────────

    /** [c] cut to [width] pixels, with an ellipsis when it had to be shortened. */
    protected fun fit(c: Component, width: Int): FormattedCharSequence {
        if (font.width(c) <= width) return c.visualOrderText
        val dots = "…"
        val cut = font.substrByWidth(c, (width - font.width(dots)).coerceAtLeast(0))
        return Language.getInstance().getVisualOrder(FormattedText.composite(cut, FormattedText.of(dots)))
    }

    protected fun text(graphics: GuiGraphicsExtractor, c: Component, x: Int, y: Int, color: Int, maxWidth: Int = INNER_W) {
        graphics.text(font, fit(c, maxWidth), x, y, color, false)
    }

    /** Right-aligned text ending at [rightX]. */
    protected fun textRight(graphics: GuiGraphicsExtractor, c: Component, rightX: Int, y: Int, color: Int, maxWidth: Int = INNER_W) {
        val seq = fit(c, maxWidth)
        graphics.text(font, seq, rightX - font.width(seq), y, color, false)
    }

    protected fun hovered(mouseX: Int, mouseY: Int, x: Int, y: Int, w: Int, h: Int): Boolean =
        mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h

    protected fun tooltip(graphics: GuiGraphicsExtractor, c: Component, mouseX: Int, mouseY: Int) {
        graphics.setTooltipForNextFrame(font, font.split(c, TOOLTIP_W), mouseX, mouseY)
    }

    /** A framed bar: dark well, [fraction] filled with [color], a 1px highlight on top of the fill. */
    protected fun bar(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, fraction: Float, color: Int) {
        graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, BAR_EDGE)
        graphics.fill(x, y, x + w, y + h, BAR_BACK)
        val filled = (w * fraction.coerceIn(0f, 1f)).toInt()
        if (filled > 0) {
            graphics.fill(x, y, x + filled, y + h, color)
            graphics.fill(x, y, x + filled, y + 1, alpha(0xFFFFFF, 0x55))
        }
    }

    /** A tinted card with an ink outline, for rows and boxes. */
    protected fun card(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, tint: Int = WELL, edge: Int = RULE) {
        graphics.fill(x, y, x + w, y + h, tint)
        graphics.outline(x, y, w, h, edge)
    }
}
