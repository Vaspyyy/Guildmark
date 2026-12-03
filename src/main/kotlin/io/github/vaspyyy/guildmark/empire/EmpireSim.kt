package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.townsfolk.Townsfolk
import io.github.vaspyyy.guildmark.townsfolk.Townsperson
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
import kotlin.math.roundToInt

/**
 * Lightweight abstract simulation for all chartered cities (matching Guildmark's low-TPS-cost
 * philosophy) plus the Morning Awakening moment and hand-built plot protection.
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

    fun reset() {
        wasSleeping.clear()
        morningDay.clear()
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

        // 2. Abstract daily tick for each chartered city (O(cities), negligible cost)
        var dirty = false
        for (city in store.cities) {
            if (city.lastTickDay < today) {
                val days = (today - city.lastTickDay).coerceIn(1L, 7L)
                repeat(days.toInt()) { tickCityDay(level, city, today) }
                city.lastTickDay = today
                dirty = true
            }
        }
        if (dirty) store.changed()
    }

    /** Executes one abstract civic day for [city]: calculates morale, prosperity, and daily tax income. */
    fun tickCityDay(level: ServerLevel, city: CharterCity, today: Long) {
        val plotMarks = city.plots.sumOf { it.role.dailyMarks }
        val plotFood = city.plots.sumOf { it.role.foodScore }
        val plotMorale = city.plots.sumOf { it.role.moraleScore }
        val lawTax = city.activeLaws.sumOf { it.taxDelta }
        val lawMorale = city.activeLaws.sumOf { it.moraleDelta }
        val lawProsperity = city.activeLaws.sumOf { it.prosperityDelta }

        val targetMorale = (55 + plotMorale + lawMorale + city.stewards.size * 2).coerceIn(10, 100)
        city.morale = ((city.morale * 0.7) + (targetMorale * 0.3)).roundToInt().coerceIn(0, 100)

        val foodHealth = (plotFood * 2).coerceAtMost(25)
        val districtBonus = (city.districts.size * 4).coerceAtMost(24)
        val eraBonus = (city.era.number - 1) * 6
        val targetProsperity = (28 + foodHealth + districtBonus + lawProsperity + eraBonus + (city.plots.size * 3).coerceAtMost(30)).coerceIn(10, 100)
        city.prosperity = ((city.prosperity * 0.75) + (targetProsperity * 0.25)).roundToInt().coerceIn(0, 100)

        val baseTax = 4 + city.tier.ordinal * 8 + plotMarks + lawTax
        val moraleFactor = 0.6 + (city.morale / 100.0) * 0.6
        val income = (baseTax * moraleFactor).roundToInt().coerceAtLeast(1)
        city.dailyTaxIncome = income
        city.treasury += income

        // Keep TownZones in sync with city radius
        Townsfolk.registerTown(level, city.center, city.radius)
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
        triggerMorning(level, player, city)
    }

    /**
     * Plays the city's morning awakening moment: a resonant dawn bell, an era-flavoured morning
     * herald, and nearby townsfolk turning toward the founder to greet the new day.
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

        // Nearby townsfolk notice the founder stepping into the morning square
        val nearby = level.getEntitiesOfClass(Townsperson::class.java, player.boundingBox.inflate(18.0, 6.0, 18.0)) { it.isAlive }
        for (folk in nearby.take(5)) {
            folk.lookControl.setLookAt(player, 30f, 30f)
        }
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
        Townsfolk.registerTown(level, city.center, city.radius)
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
