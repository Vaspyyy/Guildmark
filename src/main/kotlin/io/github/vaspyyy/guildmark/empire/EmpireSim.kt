package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.block.VillageBoards
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.animal.sheep.Sheep
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent
import net.neoforged.neoforge.event.level.ExplosionEvent
import java.util.UUID

/**
 * The daily life of every chartered city, read from the world as it really stands ([LivingCityBridge.computeRealDayOutcome]: its
 * bell's village, its folk and beds, its larder plots and market, its times and its Aether-Strain), plus the Morning Awakening
 * moment and hand-built plot protection. Cheap: once a city-day, and the morning once a player-day.
 */
object EmpireSim {
    /** Ticks between server-wide empire passes (once per second). */
    private const val TICK_EVERY = 20

    /** Dawn window in Minecraft day ticks (0 = 6:00 AM, 2000 = 8:00 AM). */
    private const val DAWN_END = 2000L

    /** Tracks players who were sleeping last tick so waking up in their city triggers a dawn greeting. */
    private val wasSleeping = HashSet<UUID>()

    /** Last in-game day each player heard their city's morning awakening (once per day per player). */
    private val morningDay = HashMap<UUID, Long>()

    /** Each city's last real day as the Morning Herald tells it: the living pulse's summary and any word of families wanting homes. */
    private val morningBrief = HashMap<Int, Component>()

    /** Everything kept in memory is forgotten (server stop). */
    fun reset() {
        wasSleeping.clear()
        morningDay.clear()
        morningBrief.clear()
        LivingCityBridge.reset()
        CityStockpile.reset()
        CivicArchitecture.clearCache()
    }

    /** Server-wide throttled pass: reviews pending charter petitions and runs daily city accounting. */
    fun tick(server: MinecraftServer) {
        if (server.tickCount % TICK_EVERY != 13 || !Empire.enabled()) return
        val level = server.overworld()
        val store = Empires.peek(level) ?: return
        val today = VillageBoards.day(level)

        // 1. Review mature charter petitions
        if (store.applications.isNotEmpty()) {
            val ready = store.applications.filter { today >= it.reviewReadyDay }.toList()
            for (app in ready) {
                CivicLegitimacy.approve(level, app)
            }
        }

        // 2. Each chartered city's day, once a day
        var dirty = false
        for (city in store.cities) {
            if (catchUp(level, city, today)) dirty = true
        }
        if (dirty) store.changed()
    }

    /**
     * Runs [city]'s days up to [today] if it is behind: the days slept through or spent away (six at most) pass at the flat rate,
     * leaving the chests and the market alone; only today reads and moves the town's real stock. Whether anything ran.
     */
    private fun catchUp(level: ServerLevel, city: CharterCity, today: Long): Boolean {
        if (city.lastTickDay >= today) return false
        val days = (today - city.lastTickDay).coerceIn(1L, 7L).toInt()
        repeat(days - 1) { tickCityDay(level, city, today, catchUp = true) }
        tickCityDay(level, city, today)
        city.lastTickDay = today
        return true
    }

    /**
     * One civic day of [city], as the world really has it: its bell made sure of ([LivingCityBridge.ensureTownBell]), bare folk taken
     * into its village, the day's outcome ([LivingCityBridge.computeRealDayOutcome]: the larder's intake, the physical laws, the
     * pulse) applied to its morale, prosperity and treasury, its crowd zone kept clear of its village's, the street told of rationing
     * and feasts, and organic growth weighed ([growth]). A [catchUp] day (one slept through) only eases the numbers at the flat rate.
     */
    fun tickCityDay(level: ServerLevel, city: CharterCity, today: Long, catchUp: Boolean = false) {
        if (catchUp) {
            apply(city, LivingCityBridge.computeRealDayOutcome(level, city, city.bellPos, runStockpile = false))
            return
        }
        val bell = LivingCityBridge.ensureTownBell(level, city, city.bellPos)
        city.bellPos = bell
        LivingCityBridge.adoptBareFolk(level, city, bell)
        val out = LivingCityBridge.computeRealDayOutcome(level, city, bell)
        apply(city, out)
        LivingCityBridge.syncZoneSafely(level, city, bell)
        CityStreetLife.reportRationing(city.id, out.pulse.rationing, today)
        if (out.laws.feastHeld) CityStreetLife.markFeastHeld(city.id, today)
        val brief = out.summary.copy()
        growth(level, city, out.pulse)?.let { brief.append(" ").append(it) }
        morningBrief[city.id] = brief
    }

    /** The day's [out]come on [city]: morale and prosperity eased toward their targets, the day's Marks into the treasury. */
    private fun apply(city: CharterCity, out: LivingCityBridge.DayOutcome) {
        city.morale = (city.morale + out.moraleDelta).coerceIn(0, 100)
        city.prosperity = (city.prosperity + out.prosperityDelta).coerceIn(0, 100)
        city.dailyTaxIncome = out.taxMarks
        city.treasury = (city.treasury + out.taxMarks).coerceAtLeast(0)
    }

    /**
     * Organic growth, weighed while [city]'s centre is loaded and it has room for another site: when every bed is taken and there is
     * food to spare ([OrganicGrowth.checkOrganicDemand]), the town stakes a community Cottage itself (Free Charters, Marks in the
     * treasury: [CivicBuilder.commissionAuto] on [OrganicGrowth.findAutoCottageSpot]'s ground) or the founder hears families are
     * waiting. The Morning Herald's words for it, or null for nothing to tell.
     */
    private fun growth(level: ServerLevel, city: CharterCity, pulse: LivingCityBridge.CityPulse): Component? {
        if (!level.isLoaded(city.center) || city.buildSites.size >= OrganicGrowth.MAX_SITES) return null
        val verdict = OrganicGrowth.checkOrganicDemand(city, pulse.livingResidents, pulse.realBeds, pulse.surplus, false)
        return when (verdict.action) {
            GrowthAction.NONE -> null
            GrowthAction.NOTIFY_FOUNDER -> verdict.message
            GrowthAction.AUTO_STAKE -> {
                val (origin, facing) = OrganicGrowth.findAutoCottageSpot(level, city) ?: return OrganicGrowth.noSpotLine(city)
                val started = CivicBuilder.commissionAuto(level, city, ArchTemplate.COTTAGE, origin, facing)
                if (!started.ok) return verdict.message.copy().append(" ").append(started.message)
                LivingCityBridge.noteChronicle(level, city.bellPos, LivingCityBridge.NOTE_STAKED, ArchTemplate.COTTAGE.label.string)
                OrganicGrowth.stakedLine(city, origin)
            }
        }
    }

    /** Per-player tick: detects waking up at dawn inside a chartered city and triggers the Morning Awakening. */
    fun tickPlayer(player: ServerPlayer) {
        if (!Empire.enabled()) return
        val level = player.level()
        if (level.dimension() != Level.OVERWORLD) return

        val sleeping = player.isSleeping
        val justWoke = !sleeping && wasSleeping.remove(player.uuid)
        if (sleeping) {
            wasSleeping.add(player.uuid)
            return
        }

        if (!justWoke && player.tickCount % 40 != 17) return
        val dayTime = Math.floorMod(level.overworldClockTime, 24000L)
        if (dayTime > DAWN_END) return

        val today = VillageBoards.day(level)
        if (morningDay[player.uuid] == today) return

        val city = Empires.cityAt(level, player.blockPosition()) ?: return
        morningDay[player.uuid] = today
        // Waking can come before the server's pass for the new day: run it first, so the herald tells of today
        if (catchUp(level, city, today)) Empires.get(level).changed()
        triggerMorning(level, player, city)
    }

    /**
     * Plays the city's morning awakening moment: a resonant dawn bell, an era-flavoured morning herald, for the founder the town's
     * real pulse (yesterday's day as it went, and what the builders still wait for), and a townsperson or two walking over to wave.
     */
    fun triggerMorning(level: ServerLevel, player: ServerPlayer, city: CharterCity) {
        val bellPitch = when (city.tier) {
            CityTier.OUTPOST -> 1.1f
            CityTier.CHARTER_TOWN -> 0.95f
            CityTier.FREE_CITY -> 0.85f
            CityTier.GRAND_CITY -> 0.78f
            CityTier.METROPOLIS -> 0.72f
        }
        level.playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.65f, bellPitch)

        val isFounder = city.founder == player.uuid
        val key = when {
            isFounder && city.era.number >= 3 -> "message.guildmark.empire.morning.industrial"
            isFounder -> "message.guildmark.empire.morning.founder"
            else -> "message.guildmark.empire.morning.visitor"
        }
        player.sendOverlayMessage(
            Component.translatable(key, city.name, city.tier.founderTitle, city.dailyTaxIncome)
                .withStyle(ChatFormatting.GOLD),
        )

        if (isFounder) {
            morningBrief[city.id]?.let { player.sendSystemMessage(it.copy().withStyle(ChatFormatting.YELLOW)) }
            val waiting = BuildStockpile.missingSummary(level, city.id)
            if (waiting.isNotEmpty()) {
                player.sendSystemMessage(Component.translatable(LivingCityBridge.KEY_PULSE_WAITING, waiting).withStyle(ChatFormatting.GOLD))
            }
        }
        CityStreetLife.triggerMorningGreeting(level, player, city)
    }

    /** Elevates [city] to its next [CityTier] when plot, treasury, and prosperity requirements are met. */
    fun elevate(level: ServerLevel, player: ServerPlayer, city: CharterCity): CivicLegitimacy.Verdict {
        val next = city.tier.next
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.max_tier", city.name))
        if (city.plots.size < next.minPlots) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.empire.elevate.plots", next.label, city.plots.size, next.minPlots),
            )
        }
        if (city.prosperity < next.minProsperity) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.empire.elevate.prosperity", next.label, city.prosperity, next.minProsperity),
            )
        }
        if (city.treasury < next.elevationCost) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.empire.elevate.treasury", next.label, city.treasury, next.elevationCost),
            )
        }
        city.treasury -= next.elevationCost
        city.tier = next
        Empires.get(level).changed()
        LivingCityBridge.syncZoneSafely(level, city, city.bellPos)
        LivingCityBridge.noteChronicle(level, city.bellPos, LivingCityBridge.NOTE_TIER, next.label.string)
        level.playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 0.9f)
        level.playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 0.8f)
        return CivicLegitimacy.Verdict(
            true,
            Component.translatable("message.guildmark.empire.elevated", city.name, next.label, next.founderTitle, next.radius),
        )
    }

    /**
     * Advances [city] to the next Arcano-Industrial [Era] when earned civic/industrial milestones
     * are met (no forced boss locks — purely grounded in real city capacity & crafted alloys).
     */
    fun advanceEra(level: ServerLevel, player: ServerPlayer, city: CharterCity): CivicLegitimacy.Verdict {
        val next = city.era.next
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.max_era", city.name))

        when (next) {
            Era.FOUNDRY -> {
                if (city.tier < CityTier.CHARTER_TOWN) {
                    return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.era.need_tier", next.label, CityTier.CHARTER_TOWN.label))
                }
                val hasSmithOrAlloy = city.plots.any { it.role == PlotRole.SMITHY } ||
                    net.minecraft.world.ContainerHelper.clearOrCountMatchingItems(
                        player.inventory,
                        { it.`is`(io.github.vaspyyy.guildmark.industry.IndustryRegistry.TEMPERED_STEEL.get()) },
                        Int.MAX_VALUE,
                        true,
                    ) >= 4
                if (!hasSmithOrAlloy) {
                    return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.era.need_foundry"))
                }
                if (city.treasury < 200) {
                    return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.era.need_treasury", next.label, 200, city.treasury))
                }
                city.treasury -= 200
            }
            else -> {
                val cost = next.number * 400
                if (city.treasury < cost) {
                    return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.era.need_treasury", next.label, cost, city.treasury))
                }
                city.treasury -= cost
            }
        }

        city.era = next
        Empires.get(level).changed()
        LivingCityBridge.noteChronicle(level, city.bellPos, LivingCityBridge.NOTE_ERA, next.label.string)
        level.playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 0.85f)
        level.playSound(null, player.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 0.75f)
        EmpireSoundCues.playEraAscension(level, city.center)
        EmpireHudSync.sendImmediate(player)
        EmpireHudSync.sendImmediateCity(level, city.id)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.empire.era_set", city.name, next.label))
    }

    // ---- Hand-Built Plot Protection (safe from creeper/explosion/mob griefing) ----

    fun onExplode(event: ExplosionEvent.Detonate) {
        val level = event.level as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val store = Empires.peek(level) ?: return
        if (store.cities.isEmpty()) return
        event.affectedBlocks.removeIf { pos -> store.at(pos)?.protectedPlotAt(pos) != null }
    }

    fun onGrief(event: EntityMobGriefingEvent) {
        val entity = event.entity
        if (entity is Sheep || entity is Player) return
        val level = entity.level() as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val store = Empires.peek(level) ?: return
        val pos = entity.blockPosition()
        if (store.at(pos)?.protectedPlotAt(pos) != null) event.setCanGrief(false)
    }
}
