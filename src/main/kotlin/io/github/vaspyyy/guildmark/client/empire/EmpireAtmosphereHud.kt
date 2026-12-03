package io.github.vaspyyy.guildmark.client.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.aether.AetherTier
import io.github.vaspyyy.guildmark.client.GuildmarkClientConfig
import io.github.vaspyyy.guildmark.client.atlas.PlaceBanner
import io.github.vaspyyy.guildmark.client.atlas.TaleBanner
import io.github.vaspyyy.guildmark.client.region.RegionTitle
import io.github.vaspyyy.guildmark.client.season.SeasonBanner
import io.github.vaspyyy.guildmark.client.ui.Ui
import io.github.vaspyyy.guildmark.empire.CityTier
import io.github.vaspyyy.guildmark.empire.EmpireHudPayload
import io.github.vaspyyy.guildmark.empire.EmpireHudSync
import io.github.vaspyyy.guildmark.empire.Era
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.util.Util
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent
import net.neoforged.neoforge.client.event.ClientTickEvent
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent
import net.neoforged.neoforge.client.gui.GuiLayer
import net.neoforged.neoforge.client.gui.VanillaGuiLayers
import net.neoforged.neoforge.common.NeoForge
import java.util.Locale
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The Empire's atmosphere on the HUD, fed by [EmpireHudSync]'s snapshots:
 *
 * - **City-entry banner**: walking into a Chartered City (from the wilds or from another city) sets its name across the
 *   upper screen between two gilded rules, "Tier • Era" under it (and your title there if you founded it), for ~4.5 s.
 * - **Era fanfare**: when the city you stand in climbs an Era, or completes a World-Wonder, a grander card: the crest
 *   with slow gold rays turning behind it, the new Era's name, a line of what it means, gold motes rising (~5 s).
 * - **Aether-Strain vignette** ([Vignette], its own layer under the crosshair and hotbar): a soft violet pulse at the
 *   screen's edges in SCARRED air, a deeper shifting arcane shimmer in FRACTURED air, a slow crimson-purple heartbeat
 *   near a Convergence Crisis. It never reaches inward past the edge band and peaks at about 0x50 alpha.
 * - **Status pill**: a small dark-and-gold plate at the top right while you are in a city, in Aether-Strain of 25 or more,
 *   or near a crisis: the Era numeral and the city's name, a mini strain bar in the tier's colour, and the city's grid
 *   power (or its morale and treasury; outside a city the Ley strength or the strain). Toggle with [shown].
 *
 * The banners are title cards like [PlaceBanner], [RegionTitle], [SeasonBanner] and [TaleBanner]: one waits for those to
 * finish rather than talk over them, and gives way quickly if one of them comes in while it is up. The pill steps aside
 * (fades) while any title card is across the screen.
 *
 * Where the pill sits, and why nothing of Guildmark's is there: the top-left holds the contract tracker and the combat
 * bars, the top centre the compass strip (its label to y≈28) and the season line (to y≈32), the boss bars hang in the
 * centre ±91 px from y 12 (38 with the compass), the bottom-left the flask, spell and companion, the bottom-right the
 * ship's rose, the middle the crosshair hints. The pill is right-aligned 4 px from the right edge, its top at y 34
 * (below the compass label, the season line and vanilla's good-effect icons, which end at y 25), or y 55 while a bad
 * effect's icon is up (that row ends at y 51), +15 in the demo; and its left edge never comes nearer the centre than
 * 97 px, clear of the boss bars and the hotbar's column. Too narrow a screen gets a compact pill, or none.
 */
object EmpireAtmosphereHud : GuiLayer {
    val ID: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "empire_atmosphere")

    /** Whether the status pill shows (the banners and the vignette are not affected). */
    var shown = true

    // ---- What the server last said ----

    private var hud: EmpireHudPayload? = null
    private var syncedAt = 0L

    /** A snapshot older than this (six missed syncs) is not trusted: the HUD fades as if told to clear. */
    private const val STALE_MS = 12_000L

    /** The latest snapshot, while it is fresh. */
    private fun live(): EmpireHudPayload? = hud?.takeIf { Util.getMillis() - syncedAt < STALE_MS }

    // ---- The banners ----

    private enum class Kind { ENTRY, ERA, WONDER }

    private class Card(val kind: Kind, val over: Component, val title: Component, val line: Component) {
        val seconds: Float = if (kind == Kind.ENTRY) 4.5f else 5f
        val fadeIn: Float = if (kind == Kind.ENTRY) 0.7f else 1.0f
        val fadeOut: Float = if (kind == Kind.ENTRY) 1.1f else 1.4f
        var start = 0L
        /** When it began giving way to another title card (millis), or -1. */
        var leaving = -1L
        var waited = 0
        var retried = false
    }

    private var card: Card? = null
    private val waiting = ArrayDeque<Card>()

    /** Ticks a card may wait for the other title cards before it is let go. */
    private const val PATIENCE = 20 * 25
    /** How quickly a card fades when another title card comes in over it (seconds). */
    private const val GIVE_WAY = 0.45f
    /** The same city's entry banner shows again only after this long (millis), so its border is no tripwire. */
    private const val ENTRY_REPEAT_MS = 150_000L

    private val lastEntry = HashMap<Int, Long>()

    // ---- The pill ----

    private const val BASE_TOP = 34
    private const val HARMFUL_TOP = 55
    private const val DEMO_SHIFT = 15
    private const val RIGHT_MARGIN = 4
    /** The pill's left edge stays at least this far right of the screen's centre (boss bars and hotbar are ±91). */
    private const val CENTRE_CLEAR = 97
    private const val PILL_MIN = 92
    private const val PILL_MAX = 150
    private const val PILL_H = 29
    private const val COMPACT_H = 17
    /** Narrower room than this gets the compact pill; narrower than [COMPACT_MIN], none. */
    private const val FULL_MIN = 104
    private const val COMPACT_MIN = 52
    private const val BAR_W = 34
    private const val BAR_H = 3

    private val PILL_PANEL: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "tracker/panel")
    private val BADGE: Identifier = Ui.NAME_PLATE
    private val CREST: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "ui/crest")

    private const val CRIMSON = 0xFFE0506A.toInt()
    private const val LEY = 0xFF9FD8F0.toInt()
    private const val WONDER_GOLD = 0xFFFFE6A8.toInt()

    private var pillAlpha = 0f
    private var pillTop = BASE_TOP.toFloat()
    /** What the pill shows; kept while it fades out after the snapshot stops asking for it. */
    private var pillData: EmpireHudPayload? = null
    private var lastFrame = 0L

    // ---- Wiring ----

    fun register(modBus: IEventBus) {
        EmpireHudSync.onHudSync = ::onSync
        modBus.addListener(RegisterGuiLayersEvent::class.java) { event ->
            // The vignette under the crosshair and the hotbar, so it only ever tints the world at the edges
            event.registerAbove(VanillaGuiLayers.CAMERA_OVERLAYS, Vignette.ID, Vignette)
            // The banners and the pill with the compass and the season line, under the boss bars, titles and chat
            event.registerBelow(VanillaGuiLayers.BOSS_OVERLAY, ID, EmpireAtmosphereHud)
        }
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post::class.java) { _ -> tick() }
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut::class.java) { _ -> reset() }
    }

    /** Forgets everything (logging out). */
    fun reset() {
        hud = null
        syncedAt = 0L
        card = null
        waiting.clear()
        lastEntry.clear()
        pillAlpha = 0f
        pillTop = BASE_TOP.toFloat()
        pillData = null
        lastFrame = 0L
        Vignette.reset()
    }

    /** A snapshot from the server: notices walking into a city, and its Era or Wonders climbing while you are in it. */
    fun onSync(payload: EmpireHudPayload) {
        val previous = live()
        hud = payload
        syncedAt = Util.getMillis()
        if (!payload.inCity || payload.cityId < 0) return
        if (previous == null || !previous.inCity || previous.cityId != payload.cityId) {
            entered(payload)
            return
        }
        val eraUp = Era.byId(payload.eraId).ordinal > Era.byId(previous.eraId).ordinal
        val wonderUp = payload.completedWonders > previous.completedWonders
        if (eraUp) queue(eraCard(payload, wonderUp)) else if (wonderUp) queue(wonderCard(payload))
    }

    private fun entered(p: EmpireHudPayload) {
        if (GuildmarkClientConfig.SPEC.isLoaded && !GuildmarkClientConfig.PLACE_BANNERS.get()) return
        val now = Util.getMillis()
        val last = lastEntry[p.cityId]
        if (last != null && now - last < ENTRY_REPEAT_MS) return
        lastEntry[p.cityId] = now
        // A newer arrival replaces an older one still waiting its turn
        waiting.removeAll { it.kind == Kind.ENTRY }
        queue(entryCard(p))
    }

    private fun queue(next: Card) {
        if (waiting.size >= 4) waiting.removeFirst()
        waiting.addLast(next)
    }

    // ---- The cards' words ----

    private fun era(p: EmpireHudPayload): Era = Era.byId(p.eraId)

    private fun eraName(era: Era): Component = Component.translatable("hud.guildmark.empire.era.${era.id}")

    private fun entryCard(p: EmpireHudPayload): Card {
        val tier = CityTier.byId(p.tierId)
        val eraName = eraName(era(p))
        val over = Component.translatable(if (p.isFounder) "hud.guildmark.empire.entry.over_founder" else "hud.guildmark.empire.entry.over")
        val line = when {
            p.isFounder -> Component.translatable("hud.guildmark.empire.entry.subtitle_founder", tier.label, eraName, tier.founderTitle)
            p.founderName.isNotEmpty() -> Component.translatable("hud.guildmark.empire.entry.subtitle_held", tier.label, eraName, p.founderName)
            else -> Component.translatable("hud.guildmark.empire.entry.subtitle", tier.label, eraName)
        }
        return Card(Kind.ENTRY, over, Component.literal(p.cityName), line)
    }

    private fun eraCard(p: EmpireHudPayload, byWonder: Boolean): Card {
        val era = era(p)
        val line = if (byWonder) Component.translatable("hud.guildmark.empire.fanfare.era_by_wonder")
            else Component.translatable("hud.guildmark.empire.era_line.${era.id}")
        return Card(Kind.ERA, Component.translatable("hud.guildmark.empire.fanfare.era_over", p.cityName), eraName(era), line)
    }

    private fun wonderCard(p: EmpireHudPayload): Card = Card(
        Kind.WONDER,
        Component.translatable("hud.guildmark.empire.fanfare.wonder_over", p.cityName),
        Component.translatable("hud.guildmark.empire.fanfare.wonder_title"),
        Component.translatable("hud.guildmark.empire.fanfare.wonder_line", p.completedWonders),
    )

    // ---- Each tick: the cards take their turns ----

    /** Whether another of Guildmark's title cards is up (or about to come up). */
    private fun others(): Boolean = PlaceBanner.showing() || RegionTitle.showing() || SeasonBanner.showing() || TaleBanner.showing()

    fun tick() {
        if (Minecraft.getInstance().player == null) return
        val current = card
        if (current != null) {
            if (current.leaving < 0 && others()) {
                // Another card is coming in: give way quickly; one cut short in its first half comes back after it
                val now = Util.getMillis()
                current.leaving = now
                if (!current.retried && (now - current.start) / 1000f < current.seconds * 0.5f) {
                    current.retried = true
                    current.waited = 0
                    waiting.addFirst(current)
                }
            }
            return
        }
        val next = waiting.firstOrNull() ?: return
        if (++next.waited > PATIENCE) {
            waiting.removeFirst()
            return
        }
        if (others()) return
        waiting.removeFirst()
        next.start = Util.getMillis()
        next.leaving = -1L
        card = next
        sting(next.kind)
    }

    /** A quiet UI sting under the card (the big layered sound is the world's, from EmpireSoundCues on the server). */
    private fun sting(kind: Kind) {
        when (kind) {
            Kind.ENTRY -> {
                Ui.play(SoundEvents.UI_TOAST_IN, 0.9f, 0.55f)
                Ui.play(SoundEvents.AMETHYST_BLOCK_CHIME, 1.3f, 0.45f)
            }
            Kind.ERA -> {
                Ui.play(SoundEvents.AMETHYST_BLOCK_RESONATE, 1.2f, 0.55f)
                Ui.play(SoundEvents.BELL_RESONATE, 1.0f, 0.35f)
            }
            Kind.WONDER -> {
                Ui.play(SoundEvents.BEACON_POWER_SELECT, 1.2f, 0.45f)
                Ui.play(SoundEvents.BELL_RESONATE, 1.26f, 0.35f)
            }
        }
    }

    // ---- Each frame ----

    override fun render(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
        val minecraft = Minecraft.getInstance()
        val now = Util.getMillis()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1000f).coerceIn(0f, 0.1f)
        lastFrame = now
        if (minecraft.player == null) return
        renderCard(graphics, minecraft, now)
        renderPill(graphics, minecraft, dt)
    }

    private fun renderCard(graphics: GuiGraphicsExtractor, minecraft: Minecraft, now: Long) {
        val shown = card ?: return
        val time = (now - shown.start) / 1000f
        var alpha = min(min(time / shown.fadeIn, (shown.seconds - time) / shown.fadeOut), 1f)
        if (shown.leaving >= 0) {
            val gone = (now - shown.leaving) / 1000f
            if (gone >= GIVE_WAY) {
                card = null
                return
            }
            alpha = min(alpha, 1f - gone / GIVE_WAY)
        }
        if (time > shown.seconds) {
            card = null
            return
        }
        if (minecraft.gui.hud.isHidden) return
        alpha = alpha.coerceIn(0f, 1f)
        if (alpha < FAINTEST) return
        when (shown.kind) {
            Kind.ENTRY -> renderEntry(graphics, minecraft.font, shown, time, alpha)
            Kind.ERA, Kind.WONDER -> renderFanfare(graphics, minecraft.font, shown, time, alpha)
        }
    }

    /** The city's name between two gilded rules, the over-line set into the upper one. */
    private fun renderEntry(graphics: GuiGraphicsExtractor, font: Font, c: Card, time: Float, alpha: Float) {
        val width = graphics.guiWidth()
        val cx = width / 2
        val rise = ((1 - min(time / c.fadeIn, 1f)) * 4).toInt()
        val top = (graphics.guiHeight() * 0.22f).toInt() + rise

        val title = Ui.heading(c.title)
        val titleWidth = font.width(title).coerceAtLeast(1)
        val scale = min(2f, (width - 40f) / titleWidth)
        val scaled = (titleWidth * scale).toInt()

        // A soft warmth behind the name
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.GLOW, cx - scaled / 2 - 40, top - 24, scaled + 80, 60, ARGB.color(alpha * 0.22f, Ui.GOLD))

        // The rules draw out from the middle
        val grown = smooth(time / 1.2f)
        val rule = (min(scaled + 90, width - 40) * grown).toInt().coerceAtLeast(8)
        val half = rule / 2

        // The over-line, set into the upper rule
        val over = Ui.heading(c.over)
        val overWidth = font.width(over)
        val overTop = top - 15
        graphics.text(font, over, cx - overWidth / 2, overTop + Ui.HEADING_RISE, tint(alpha, Ui.GOLD), true)
        val gap = overWidth / 2 + 6
        if (half > gap + 6) {
            val ruleColor = ARGB.color(alpha * 0.8f, Ui.GOLD)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIVIDER, cx - half, overTop + 3, half - gap, 3, ruleColor)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIVIDER, cx + gap, overTop + 3, half - gap, 3, ruleColor)
        }

        // The name in the carved capitals at up to twice the size
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), top.toFloat())
        pose.scale(scale, scale)
        graphics.text(font, title, -titleWidth / 2, Ui.HEADING_RISE, tint(alpha, Ui.GOLD_BRIGHT), true)
        pose.popMatrix()

        // The lower rule, its diamond, and a small diamond at each gilded end
        val below = top + (Ui.HEADING_HEIGHT * scale).toInt() + 7
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIVIDER, cx - half, below, rule, 3, ARGB.color(alpha, Ui.GOLD))
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIAMOND, cx - 2, below - 1, 5, 5, alpha)
        if (grown > 0.6f) {
            val ends = alpha * smooth((grown - 0.6f) / 0.4f)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIAMOND, cx - half - 6, below - 1, 5, 5, ends)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIAMOND, cx + half + 1, below - 1, 5, 5, ends)
        }

        // Tier • Era • (your title), a breath after the name
        val lineAlpha = alpha * smooth((time - 0.25f) / 0.6f)
        if (lineAlpha >= FAINTEST) centredFit(graphics, font, c.line, cx, below + 8, tint(lineAlpha, Ui.TEXT_SOFT))
    }

    /** The crest with gold rays turning behind it, the new Era (or the Wonder) large, its line, and motes rising. */
    private fun renderFanfare(graphics: GuiGraphicsExtractor, font: Font, c: Card, time: Float, alpha: Float) {
        val width = graphics.guiWidth()
        val cx = width / 2
        val rise = ((1 - min(time / c.fadeIn, 1f)) * 6).toInt()
        val top = (graphics.guiHeight() * 0.2f).toInt() + rise + 18
        val crestY = top - 40
        val crestCy = crestY + 15f
        val pose = graphics.pose()
        val accent = if (c.kind == Kind.WONDER) WONDER_GOLD else Ui.GOLD_BRIGHT

        // A slow breath of light behind the crest
        val breath = 0.85f + 0.15f * sin(time * 2.2f)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.GLOW, cx - 56, crestCy.toInt() - 56, 112, 112, ARGB.color(alpha * 0.4f * breath, Ui.GOLD))

        // Rays turning slowly about the crest, each fading outward
        val rays = 14
        val rayAlpha = alpha * 0.32f * smooth(time / 0.9f)
        if (rayAlpha >= FAINTEST) {
            for (i in 0 until rays) {
                val angle = (i * 2.0 * PI / rays).toFloat() + time * 0.22f
                val length = 30 + (8 * sin(time * 1.7f + i * 1.3f)).toInt() + if (i % 2 == 0) 10 else 0
                pose.pushMatrix()
                pose.translate(cx.toFloat(), crestCy)
                pose.rotate(angle)
                graphics.fillGradient(-1, 12, 1, 12 + length, ARGB.color(rayAlpha, accent), ARGB.color(0f, accent))
                pose.popMatrix()
            }
        }

        // The crest comes in with a little overshoot
        val pop = backOut(time / 0.8f)
        if (pop > 0.01f) {
            pose.pushMatrix()
            pose.translate(cx.toFloat(), crestCy)
            pose.scale(pop, pop)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, CREST, -15, -15, 30, 30, alpha)
            pose.popMatrix()
        }

        // Gold motes rising through the card
        motes(graphics, cx, top, time, alpha, accent)

        // "<City> Ascends" in the carved capitals, the Era's name large under it
        val over = Ui.heading(c.over)
        graphics.text(font, over, cx - font.width(over) / 2, top - 13 + Ui.HEADING_RISE, tint(alpha, Ui.GOLD), true)
        val title = Ui.heading(c.title)
        val titleWidth = font.width(title).coerceAtLeast(1)
        val scale = min(2.5f, (width - 40f) / titleWidth)
        pose.pushMatrix()
        pose.translate(cx.toFloat(), top.toFloat())
        pose.scale(scale, scale)
        graphics.text(font, title, -titleWidth / 2, Ui.HEADING_RISE, tint(alpha, accent), true)
        pose.popMatrix()

        val below = top + (Ui.HEADING_HEIGHT * scale).toInt() + 8
        val grown = smooth(time / 1.4f)
        val rule = (min((titleWidth * scale).toInt() + 100, width - 40) * grown).toInt().coerceAtLeast(8)
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIVIDER, cx - rule / 2, below, rule, 3, ARGB.color(alpha, Ui.GOLD))
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIAMOND_LARGE, cx - 3, below - 2, 7, 7, alpha)

        val lineAlpha = alpha * smooth((time - 0.4f) / 0.7f)
        if (lineAlpha >= FAINTEST) centredFit(graphics, font, c.line, cx, below + 9, tint(lineAlpha, Ui.TEXT))
    }

    /** A score of small gold diamonds rising across the fanfare on paths of their own. */
    private fun motes(graphics: GuiGraphicsExtractor, cx: Int, top: Int, time: Float, alpha: Float, color: Int) {
        val pose = graphics.pose()
        val span = min(graphics.guiWidth() - 20, 320)
        for (i in 0 until 18) {
            val seed = i * 0.6180339f
            val speed = 0.8f + (seed * 7.3f % 1f) * 0.5f
            val t = (time * speed * 0.16f + seed) % 1f
            val x = cx - span / 2 + span * ((seed * 3.7f % 1f) + sin(time * 0.9f + i) * 0.015f)
            val y = top + 46 - 100 * t + sin(time * 1.3f + i * 1.7f) * 3f
            val edge = min(1f, min(t / 0.15f, (1f - t) / 0.2f))
            val a = alpha * edge * (0.35f + 0.4f * (seed * 5.1f % 1f))
            if (a < FAINTEST) continue
            pose.pushMatrix()
            pose.translate(x, y)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIAMOND, -1, -1, 3, 3, ARGB.color(a, color))
            pose.popMatrix()
        }
    }

    // ---- The pill ----

    private fun pillWanted(p: EmpireHudPayload?): Boolean =
        p != null && (p.inCity || p.aetherStrain >= 25 || p.crisisActive)

    private fun renderPill(graphics: GuiGraphicsExtractor, minecraft: Minecraft, dt: Float) {
        val p = live()
        val clear = !minecraft.gui.hud.isHidden && !minecraft.debugOverlay.showDebugScreen() && card == null && !others()
        val want = shown && clear && pillWanted(p)
        if (want) pillData = p
        pillAlpha = if (want) min(1f, pillAlpha + dt / 0.35f) else max(0f, pillAlpha - dt / 0.25f)
        val data = pillData
        if (pillAlpha < FAINTEST || data == null) {
            if (pillAlpha <= 0f) pillData = null
            return
        }
        val alpha = smooth(pillAlpha)

        val width = graphics.guiWidth()
        val room = width - RIGHT_MARGIN - (width / 2 + CENTRE_CLEAR)
        if (room < COMPACT_MIN) return
        val compact = room < FULL_MIN

        // Glide below vanilla's bad-effect icons while they are up
        val targetTop = pillTopTarget(minecraft)
        pillTop += (targetTop - pillTop) * min(1f, dt * 10f)
        val top = pillTop.toInt()
        val font = minecraft.font
        val now = clock(Util.getMillis())
        val tier = aetherTier(data)

        // The badge: the Era's numeral in a city, a diamond in the wilds, a warning near a crisis
        val badgeText = Ui.heading(Component.literal(badge(data)))
        val badgeColor = when {
            data.inCity -> Ui.GOLD_BRIGHT
            data.crisisActive -> CRIMSON
            else -> tier.color
        }
        val badgeW = font.width(badgeText) + 8

        if (compact) {
            val pillW = 5 + badgeW + 4 + BAR_W + 5
            val left = width - RIGHT_MARGIN - pillW
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PILL_PANEL, left, top, pillW, COMPACT_H, alpha)
            drawBadge(graphics, font, badgeText, badgeColor, left + 4, top + 3, badgeW, alpha)
            strainBar(graphics, left + 5 + badgeW + 4, top + 7, BAR_W, data, tier, now, alpha)
            return
        }

        // Row one: the city's name (or the air's tier, or the crisis)
        val label: Component = when {
            data.inCity -> Component.literal(data.cityName)
            data.crisisActive -> Component.translatable("hud.guildmark.empire.pill.crisis", data.crisisPhase)
            else -> Component.translatable("hud.guildmark.empire.pill.aether", tier.label)
        }
        val labelColor = when {
            data.inCity && data.isFounder -> Ui.GOLD_BRIGHT
            data.inCity -> Ui.TEXT
            data.crisisActive -> CRIMSON
            else -> tier.color
        }
        // Row two: the grid's power, or the city's morale and treasury, or outside the Ley or the strain
        val values = rowTwo(data)
        val valuesWidth = values.sumOf { font.width(it.first) } + 4 * (values.size - 1)
        val warn = if (data.inCity && data.crisisActive) 8 else 0

        val inner = max(font.width(label) + warn, BAR_W + 6 + valuesWidth)
        val pillW = (5 + badgeW + 4 + inner + 5).coerceIn(PILL_MIN, min(PILL_MAX, room))
        val left = width - RIGHT_MARGIN - pillW
        val right = left + pillW

        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, PILL_PANEL, left, top, pillW, PILL_H, alpha)
        drawBadge(graphics, font, badgeText, badgeColor, left + 4, top + 4, badgeW, alpha)

        val textLeft = left + 5 + badgeW + 4
        val labelRoom = right - 5 - warn - textLeft
        graphics.text(font, fit(font, label, labelRoom), textLeft, top + 6, tint(alpha, labelColor), true)
        if (warn > 0) {
            // A crisis near the city you are in: a crimson diamond beating at the row's end
            val beat = 0.55f + 0.45f * sin(now * 2f * PI.toFloat() / 1.6f)
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Ui.DIAMOND, right - 5 - 5, top + 7, 5, 5, ARGB.color(alpha * beat, CRIMSON))
        }

        // On a pill clamped to a narrow screen the bar gives up width before the numbers would touch it
        val barW = min(BAR_W, pillW - 10 - 6 - valuesWidth).coerceAtLeast(12)
        strainBar(graphics, left + 5, top + 20, barW, data, tier, now, alpha)
        var x = right - 5 - valuesWidth
        for ((text, color) in values) {
            graphics.text(font, text, x, top + 18, tint(alpha, color), true)
            x += font.width(text) + 4
        }
    }

    private fun drawBadge(graphics: GuiGraphicsExtractor, font: Font, text: Component, color: Int, x: Int, y: Int, w: Int, alpha: Float) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, BADGE, x, y, w, 11, alpha)
        // The capitals stand HEADING_RISE above their y; this sets their top 2 px inside the plate
        graphics.text(font, text, x + 4, y + 2 + Ui.HEADING_RISE, tint(alpha, color), true)
    }

    /** The mini strain bar: the tier's colour filled to the strain, faint ticks at the tier lines, a pulse when scarred. */
    private fun strainBar(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, p: EmpireHudPayload, tier: AetherTier, now: Float, alpha: Float) {
        graphics.fill(x - 1, y - 1, x + w + 1, y + BAR_H + 1, ARGB.color(alpha * 0.75f, 0x0B0A0E))
        val filled = (w * p.aetherStrain.coerceIn(0, 100) / 100f).toInt()
        if (filled > 0) {
            val pulse = if (tier.ordinal >= AetherTier.SCARRED.ordinal) 0.75f + 0.25f * sin(now * 2f * PI.toFloat() / 1.4f) else 1f
            graphics.fill(x, y, x + filled, y + BAR_H, ARGB.color(alpha * pulse, tier.color))
            // A brighter top line, as of light along it
            graphics.fill(x, y, x + filled, y + 1, ARGB.color(alpha * 0.45f * pulse, 0xFFFFFF))
        }
        for (mark in intArrayOf(AetherTier.HUMMING.minStrain, AetherTier.SCARRED.minStrain, AetherTier.FRACTURED.minStrain)) {
            val mx = x + w * mark / 100
            graphics.fill(mx, y, mx + 1, y + BAR_H, ARGB.color(alpha * 0.5f, Ui.TEXT_FAINT))
        }
    }

    private fun rowTwo(p: EmpireHudPayload): List<Pair<Component, Int>> = when {
        p.inCity && p.gridMw > 0 -> listOf(Component.translatable("hud.guildmark.empire.pill.grid", p.gridMw) to Ui.BLUE)
        p.inCity -> listOf(
            Component.translatable("hud.guildmark.empire.pill.morale", p.morale) to moraleColor(p.morale),
            Component.translatable("hud.guildmark.empire.pill.treasury", short(p.treasury)) to Ui.GOLD,
        )
        p.leyStrength >= EmpireHudSync.LEY_SYNC -> listOf(Component.translatable("hud.guildmark.empire.pill.ley", p.leyStrength) to LEY)
        else -> listOf(Component.translatable("hud.guildmark.empire.pill.strain", p.aetherStrain) to Ui.TEXT_SOFT)
    }

    private fun pillTopTarget(minecraft: Minecraft): Int {
        val player = minecraft.player ?: return BASE_TOP
        // Vanilla's effect icons: the good ones in a row at y 1..25, the bad ones at y 27..51 (+15 each in the demo)
        val harmful = player.activeEffects.any { it.showIcon() && !it.effect.value().isBeneficial }
        val demo = if (minecraft.isDemo) DEMO_SHIFT else 0
        return demo + if (harmful) HARMFUL_TOP else BASE_TOP
    }

    private fun badge(p: EmpireHudPayload): String = when {
        p.inCity -> roman(Era.byId(p.eraId).number)
        p.crisisActive -> "!"
        else -> "♦"
    }

    private fun roman(n: Int): String = when (n) {
        1 -> "I"
        2 -> "II"
        3 -> "III"
        4 -> "IV"
        5 -> "V"
        else -> n.toString()
    }

    private fun moraleColor(morale: Int): Int = when {
        morale >= 65 -> Ui.GREEN
        morale >= 35 -> Ui.GOLD
        else -> Ui.RED
    }

    /** 940, 1.2k, 12k, 1.2M: a treasury in a few letters. */
    private fun short(n: Int): String = when {
        n < 1_000 -> n.toString()
        n < 10_000 -> String.format(Locale.ROOT, "%.1fk", n / 1000f)
        n < 1_000_000 -> "${n / 1000}k"
        else -> String.format(Locale.ROOT, "%.1fM", n / 1_000_000f)
    }

    // ---- Small helpers ----

    /** Below this an element is not drawn (and text never gets an alpha so low the font would take it as opaque). */
    private const val FAINTEST = 0.03f

    private fun tint(alpha: Float, rgb: Int): Int = ARGB.color(alpha.coerceIn(FAINTEST, 1f), rgb)

    /** Seconds for the pulses, wrapped every hour so a float keeps them smooth however long the game has run. */
    private fun clock(millis: Long): Float = (millis % 3_600_000L) / 1000f

    private fun aetherTier(p: EmpireHudPayload): AetherTier =
        AetherTier.entries.firstOrNull { it.id == p.aetherTierId } ?: AetherTier.of(p.aetherStrain.toDouble())

    /** [text] cut to [room] px with an ellipsis if it is longer. */
    private fun fit(font: Font, text: Component, room: Int): Component {
        if (room <= 0) return Component.empty()
        if (font.width(text) <= room) return text
        val ellipsis = "…"
        val cut = font.plainSubstrByWidth(text.string, (room - font.width(ellipsis)).coerceAtLeast(0))
        return Component.literal(cut + ellipsis).withStyle(text.style)
    }

    /** [text] centred on [cx], scaled down to fit the screen if it is wider. */
    private fun centredFit(graphics: GuiGraphicsExtractor, font: Font, text: Component, cx: Int, y: Int, color: Int) {
        val w = font.width(text).coerceAtLeast(1)
        val room = graphics.guiWidth() - 16
        if (w <= room) {
            graphics.text(font, text, cx - w / 2, y, color, true)
            return
        }
        val scale = room.toFloat() / w
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), y.toFloat())
        pose.scale(scale, scale)
        graphics.text(font, text, -w / 2, 0, color, true)
        pose.popMatrix()
    }

    private fun smooth(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 0 to 1 with a small overshoot past 1 near the end (for the crest settling). */
    private fun backOut(x: Float): Float {
        val t = x.coerceIn(0f, 1f) - 1f
        val s = 1.70158f
        return 1f + t * t * ((s + 1f) * t + s)
    }

    // ---- The vignette ----

    /**
     * The regional Aether-Strain and Convergence Crisis at the screen's edges: four gradient bands (top and bottom with
     * [GuiGraphicsExtractor.fillGradient] as it is, the sides with the same turned a quarter), each from a modest alpha
     * at the very edge to nothing a sixth of the screen in. Drawn under the crosshair and hotbar.
     */
    object Vignette : GuiLayer {
        val ID: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "empire_vignette")

        /** Edge alpha at full strength: SCARRED's violet, FRACTURED's shimmer, the crisis' heartbeat. */
        private const val SCARRED_PEAK = 0.22f
        private const val FRACTURED_PEAK = 0.31f
        private const val CRISIS_PEAK = 0.30f

        private const val SCARRED_VIOLET = 0xA066E8
        private const val ARCANE_DEEP = 0x6A2BD9
        private const val ARCANE_BRIGHT = 0xC04DFF
        private const val ARCANE_COOL = 0x7F6BFF
        private const val CRISIS_CRIMSON = 0xB0204A
        private const val CRISIS_PURPLE = 0x7A1F8F

        /** How much of each is showing (eased toward what the snapshot asks for). */
        private var strain = 0f
        private var fractured = 0f
        private var crisis = 0f
        private var lastFrame = 0L

        fun reset() {
            strain = 0f
            fractured = 0f
            crisis = 0f
            lastFrame = 0L
        }

        override fun render(graphics: GuiGraphicsExtractor, delta: DeltaTracker) {
            val minecraft = Minecraft.getInstance()
            val now = Util.getMillis()
            val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1000f).coerceIn(0f, 0.1f)
            lastFrame = now
            val p = if (minecraft.player == null || minecraft.gui.hud.isHidden) null else live()
            val tier = p?.let { aetherTier(it) }
            val strainLevel = p?.aetherStrain ?: 0
            val strainTarget = when (tier) {
                AetherTier.FRACTURED -> 1f
                AetherTier.SCARRED -> 0.6f + 0.25f * ((strainLevel - AetherTier.SCARRED.minStrain) / 30f).coerceIn(0f, 1f)
                else -> 0f
            }
            val fracturedTarget = if (tier == AetherTier.FRACTURED) 1f else 0f
            val crisisTarget = if (p != null && p.crisisActive) 0.7f + 0.15f * (p.crisisPhase - 1).coerceIn(0, 2) else 0f
            // About a second to gather or fade, so a step over a cell's border never snaps
            val k = min(1f, dt * 1.6f)
            strain += (strainTarget - strain) * k
            fractured += (fracturedTarget - fractured) * k
            crisis += (crisisTarget - crisis) * k
            if (strain < 0.01f && crisis < 0.01f) return

            val width = graphics.guiWidth()
            val height = graphics.guiHeight()
            val t = clock(now)
            val tau = 2f * PI.toFloat()
            val small = min(width, height)

            if (strain >= 0.01f) {
                // SCARRED: a slow violet breath; FRACTURED: deeper, its hue shifting with a faster flutter
                val breath = 0.72f + 0.28f * sin(t * tau / 3.2f)
                val flutter = 0.5f + 0.5f * sin(t * tau / 0.85f)
                val shimmer = ARGB.srgbLerp(0.5f + 0.5f * sin(t * tau / 1.7f), ARCANE_DEEP, ARCANE_BRIGHT)
                val arcane = ARGB.srgbLerp(0.25f * flutter, shimmer, ARCANE_COOL)
                val color = ARGB.srgbLerp(fractured, SCARRED_VIOLET, arcane)
                val peak = SCARRED_PEAK + (FRACTURED_PEAK - SCARRED_PEAK) * fractured
                val pulse = breath * (1f - 0.15f * fractured) + 0.15f * fractured * flutter
                // A crisis' heartbeat takes the lead when both are up, so the edge never doubles in strength
                val alpha = strain * peak * pulse * (1f - 0.5f * crisis)
                edges(graphics, width, height, color, alpha, (small * (0.16f + 0.04f * fractured)).toInt())
            }
            if (crisis >= 0.01f) {
                // A slow double heartbeat in crimson, drifting toward purple and back
                val phase = (t % 1.6f) / 1.6f
                val thump = max(beat(phase, 0.0f), 0.7f * beat(phase, 0.22f))
                val color = ARGB.srgbLerp(0.5f + 0.5f * sin(t * tau / 4.8f), CRISIS_CRIMSON, CRISIS_PURPLE)
                val alpha = crisis * CRISIS_PEAK * (0.55f + 0.45f * thump)
                edges(graphics, width, height, color, alpha, (small * 0.14f).toInt())
            }
        }

        /** A soft bump of width 0.2 centred on [at] in a 0..1 cycle. */
        private fun beat(phase: Float, at: Float): Float {
            val d = (phase - at) / 0.1f
            return if (d < -1f || d > 1f) 0f else (1f - d * d).let { it * it }
        }

        /** Four bands of [rgb], [alpha] at the screen's very edge fading to clear [depth] px in. */
        private fun edges(graphics: GuiGraphicsExtractor, width: Int, height: Int, rgb: Int, alpha: Float, depth: Int) {
            if (alpha < 0.004f || depth < 2) return
            val edge = ARGB.color(alpha.coerceAtMost(1f), rgb)
            val clear = ARGB.color(0f, rgb)
            graphics.fillGradient(0, 0, width, depth, edge, clear)
            graphics.fillGradient(0, height - depth, width, height, clear, edge)
            val pose = graphics.pose()
            val quarter = (PI / 2).toFloat()
            // Right: turned a quarter about (width, 0), the gradient's top lands on the right edge
            pose.pushMatrix()
            pose.translate(width.toFloat(), 0f)
            pose.rotate(quarter)
            graphics.fillGradient(0, 0, height, depth, edge, clear)
            pose.popMatrix()
            // Left: turned a quarter about (0, 0), drawn above its own axis so its bottom lands on the left edge
            pose.pushMatrix()
            pose.rotate(quarter)
            graphics.fillGradient(0, -depth, height, 0, clear, edge)
            pose.popMatrix()
        }
    }
}
