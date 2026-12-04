package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.townsfolk.Activity
import io.github.vaspyyy.guildmark.townsfolk.Speech
import io.github.vaspyyy.guildmark.townsfolk.talk.Ask
import io.github.vaspyyy.guildmark.townsfolk.talk.Choice
import io.github.vaspyyy.guildmark.townsfolk.talk.Familiarity
import io.github.vaspyyy.guildmark.townsfolk.talk.Kind
import io.github.vaspyyy.guildmark.townsfolk.talk.Occasion
import io.github.vaspyyy.guildmark.townsfolk.talk.Topic
import io.github.vaspyyy.guildmark.townsfolk.talk.TopicSource
import io.github.vaspyyy.guildmark.townsfolk.talk.Utterance
import io.github.vaspyyy.guildmark.townsfolk.talk.sources.Say
import net.minecraft.network.chat.Component

/**
 * Townsfolk recognition inside a player-chartered city (docs/empire-vision.md section 2).
 *
 * Plugs directly into Guildmark's [io.github.vaspyyy.guildmark.townsfolk.talk.Topics]:
 * - Street greetings & openers recognize the city's founder by civic title, using recorded
 *   voices (`greet.morning`, `greet.hero`, `greet.friend`) paired with live city details
 *   (active laws, era, newly surveyed plots, prosperity).
 * - Adds a clickable talk-screen dialogue choice ("About <CityName>...") so any citizen
 *   can give an immediate, voiced street-level pulse check of the city.
 * - Talks of how the city really stands today ([CityStreetLife.offerLivingTopics] on its [LivingCityBridge.CityPulse]).
 */
object EmpireTalk : TopicSource {
    override val id = "empire"

    private const val CHOICE_CITY = "empire:city"
    private val OCCASIONS = setOf(Occasion.OPENER, Occasion.ANSWER, Occasion.BARK, Occasion.CHAT)

    override fun offer(ask: Ask, out: MutableList<Topic>) {
        if (!Empire.enabled() || ask.occasion !in OCCASIONS) return
        val city = Empires.cityAt(ask.level, ask.speaker.blockPosition()) ?: return
        val player = ask.player ?: return
        val isFounder = city.founder == player.uuid

        // 1. Founder morning / street greeting
        if (isFounder) {
            val hour = Say.hour(ask.level)
            val voiceFamily = when {
                hour in 5.5..10.5 -> "greet.morning"
                city.tier >= CityTier.FREE_CITY -> "greet.hero"
                else -> "greet.friend"
            }
            val detail = Speech.of(
                "talk.detail.empire.founder",
                city.tier.founderTitleKey,
                city.name,
            )
            val say = Say.line(ask, voiceFamily, detail)
            if (say != null) {
                out.add(
                    Topic(
                        id = "empire.greet.${city.id}.${Say.day(ask.level)}",
                        kind = Kind.DEEDS,
                        weight = if (hour in 5.5..10.5) 0.92 else 0.75,
                        say = say,
                        least = Familiarity.STRANGER,
                        tone = 1,
                        gesture = Activity.WAVE,
                        about = player.uuid,
                    ),
                )
            }
        }

        // 2. How the city really stands: rationing, factory smog, works waiting on supplies, a feast, crowded homes
        val pulse = LivingCityBridge.samplePulse(ask.level, city, city.bellPos, scanPlots = false)
        CityStreetLife.offerLivingTopics(
            ask, city, pulse.rationing, pulse.aetherStrain, CityStreetLife.waitingFor(city.id),
            CityStreetLife.feastHeldToday(ask.level, city.id), pulse.livingResidents, pulse.realBeds, out,
        )

        // 3. Active civic law chatter
        val law = city.activeLaws.firstOrNull()
        if (law != null) {
            val detail = Speech.of("talk.detail.empire.law.${law.id}", city.name)
            val say = Say.line(ask, "deed.praise", detail)
            if (say != null) {
                out.add(
                    Topic(
                        id = "empire.law.${city.id}.${law.id}",
                        kind = Kind.NEWS,
                        weight = 0.52,
                        say = say,
                        least = Familiarity.STRANGER,
                        tone = if (law.moraleDelta >= 0) 1 else -1,
                    ),
                )
            }
        }

        // 4. Hand-built plot & era growth chatter
        val latestPlot = city.plots.lastOrNull()
        if (latestPlot != null) {
            val detail = Speech.of(
                "talk.detail.empire.plot",
                latestPlot.name,
                "empire.guildmark.plot.${latestPlot.role.id}",
            )
            val say = Say.line(ask, "deed.homestead", detail)
            if (say != null) {
                out.add(
                    Topic(
                        id = "empire.plot.${city.id}.${latestPlot.id}",
                        kind = Kind.WORKS,
                        weight = 0.48,
                        say = say,
                        least = Familiarity.STRANGER,
                        tone = 1,
                        gesture = Activity.POINT,
                        toward = latestPlot.anchor,
                    ),
                )
            }
        }

        // 5. Geopolitical chatter about active treaties / alliances / wars with the 4 powers
        val dip = io.github.vaspyyy.guildmark.war.DiplomacyData.peek(ask.level)
        val notable = dip?.powers?.firstOrNull {
            it.stance == io.github.vaspyyy.guildmark.war.DiplomaticStance.ALLIED ||
                it.stance == io.github.vaspyyy.guildmark.war.DiplomaticStance.TRADE_PACT ||
                it.stance == io.github.vaspyyy.guildmark.war.DiplomaticStance.AT_WAR
        }
        if (notable != null) {
            val key = "talk.detail.empire.diplomacy.${notable.stance.id}"
            val detail = Speech.of(key, notable.displayName)
            val say = Say.line(ask, "deed.praise", detail)
            if (say != null) {
                out.add(
                    Topic(
                        id = "empire.dip.${notable.doctrine.id}.${notable.stance.id}",
                        kind = Kind.NEWS,
                        weight = 0.50,
                        say = say,
                        least = Familiarity.STRANGER,
                        tone = if (notable.stance == io.github.vaspyyy.guildmark.war.DiplomaticStance.AT_WAR) -1 else 1,
                    ),
                )
            }
        }

        // 6. Era V World-Wonder awe & Endgame Convergence Crisis alarm
        val wonderData = io.github.vaspyyy.guildmark.wonder.WonderData.peek(ask.level)
        if (wonderData != null) {
            if (wonderData.crisis.active) {
                val detail = Speech.of("talk.detail.empire.crisis", wonderData.crisis.targetCityName, wonderData.crisis.phase)
                val say = Say.line(ask, "deed.praise", detail)
                if (say != null) {
                    out.add(
                        Topic(
                            id = "empire.crisis.${wonderData.crisis.phase}",
                            kind = Kind.NEWS,
                            weight = 0.95,
                            say = say,
                            least = Familiarity.STRANGER,
                            tone = -1,
                        ),
                    )
                }
            } else {
                val completed = wonderData.wonders.lastOrNull { it.completed }
                if (completed != null) {
                    val detail = Speech.of(
                        "talk.detail.empire.wonder",
                        "wonder.guildmark.kind.${completed.kind.id}",
                        completed.cityName,
                    )
                    val say = Say.line(ask, "greet.hero", detail)
                    if (say != null) {
                        out.add(
                            Topic(
                                id = "empire.wonder.${completed.id}",
                                kind = Kind.WORKS,
                                weight = 0.62,
                                say = say,
                                least = Familiarity.STRANGER,
                                tone = 1,
                                gesture = Activity.POINT,
                                toward = completed.anchor,
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun choice(ask: Ask): Choice? {
        if (!Empire.enabled()) return null
        val city = Empires.cityAt(ask.level, ask.speaker.blockPosition()) ?: return null
        return Choice(
            id = CHOICE_CITY,
            label = Component.translatable("talk.guildmark.choice.empire.city", city.name),
            pressing = 0.65,
        )
    }

    override fun answer(ask: Ask, choice: String): Utterance? {
        if (choice != CHOICE_CITY || !Empire.enabled()) return null
        val city = Empires.cityAt(ask.level, ask.speaker.blockPosition()) ?: return null
        val moodKey = when {
            city.morale >= 75 -> "talk.detail.empire.mood.high"
            city.morale >= 45 -> "talk.detail.empire.mood.steady"
            else -> "talk.detail.empire.mood.low"
        }
        val detail = Speech.of(
            moodKey,
            city.name,
            "empire.guildmark.tier.${city.tier.id}",
            "empire.guildmark.era.${city.era.id}",
            city.plots.size,
            city.prosperity,
        )
        return Say.line(ask, "greet.morning", detail)
            ?: Utterance.of("", detail)
    }
}
