package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.city.Capitals
import io.github.vaspyyy.guildmark.economy.SupplierRank
import io.github.vaspyyy.guildmark.economy.Suppliers
import io.github.vaspyyy.guildmark.guild.GuildNews
import io.github.vaspyyy.guildmark.guild.Guilds
import io.github.vaspyyy.guildmark.guild.Holdings
import io.github.vaspyyy.guildmark.guild.TownControl
import io.github.vaspyyy.guildmark.homestead.Homesteads
import io.github.vaspyyy.guildmark.progression.AdventurerRank
import io.github.vaspyyy.guildmark.progression.Progression
import io.github.vaspyyy.guildmark.progression.Skill
import io.github.vaspyyy.guildmark.progression.Skills
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.trade.TradeHouses
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.Level
import net.minecraft.world.level.levelgen.Heightmap

/**
 * Civic Legitimacy & Charter Approval engine (docs/empire-vision.md section 1).
 *
 * Founding a city is never locked behind a single linear quest or boss, and never handed out
 * to a Day-1 stranger either. A player earns approval through any of four grounded life paths:
 * - [CharterPath.AGRARIAN]: Tier 2+ Homestead OR Farming 20+ with Known Supplier standing.
 * - [CharterPath.COMMERCIAL]: Trusted Supplier standing, an open Trade House, OR Trade 20+.
 * - [CharterPath.MARTIAL]: Adventurer Rank C+, OR leading a guild holding at least one village.
 * - [CharterPath.ARTISAN]: Level 25+ in Smithing, Cooking, Sorcery, Prayer, Mining, or Woodcutting.
 *
 * Plus a real Charter Seal fee in Guild Marks and a valid site (your Homestead or a held Village).
 */
object CivicLegitimacy {
    /** Guild Marks deposited as the Charter Seal fee when filing a petition. */
    const val CHARTER_FEE = 120

    /** In-game days a regional council takes to review and seal a charter petition. */
    const val REVIEW_DAYS = 1L

    /** Minimum separation between a newly chartered city's centre and another city or capital. */
    const val SITE_MARGIN = 96

    data class PathStanding(
        val path: CharterPath,
        val qualified: Boolean,
        val summary: Component,
    )

    data class SiteCandidate(
        val origin: CityOrigin,
        val originKey: Long,
        val center: BlockPos,
    )

    data class Verdict(val ok: Boolean, val message: Component)

    /** Evaluates all four parallel legitimacy paths for [player] from live Guildmark records. */
    fun evaluate(level: ServerLevel, player: ServerPlayer): List<PathStanding> {
        val homestead = Homesteads.of(level, player.uuid)
        val farming = Skills.level(player, Skill.FARMING)
        val bestSupplier = Suppliers.get(level).everywhere(player.uuid).firstOrNull()?.second?.rank ?: SupplierRank.STRANGER
        val agrarianOk = (homestead != null && homestead.tier >= 2) ||
            (farming >= 20 && bestSupplier >= SupplierRank.KNOWN)

        val tradeSkill = Skills.level(player, Skill.TRADE)
        val hasHouse = TradeHouses.peek(level)?.of(player.uuid) != null
        val commercialOk = bestSupplier >= SupplierRank.TRUSTED || hasHouse || tradeSkill >= 20

        val rank = AdventurerRank.of(Progression.get(player).adventurerRank)
        val guild = Guilds.get(level).ledBy(player.uuid)
        val heldCount = guild?.let { Holdings.get(level).of(it.id).size } ?: 0
        val martialOk = rank.ordinal >= AdventurerRank.C.ordinal || heldCount >= 1

        val bestArtisan = listOf(
            Skill.SMITHING, Skill.COOKING, Skill.SORCERY, Skill.PRAYER, Skill.MINING, Skill.WOODCUTTING,
        ).maxOf { Skills.level(player, it) }
        val artisanOk = bestArtisan >= 25

        return listOf(
            PathStanding(
                CharterPath.AGRARIAN, agrarianOk,
                Component.translatable(
                    "empire.guildmark.check.agrarian",
                    homestead?.tier ?: 0, farming, bestSupplier.id,
                ),
            ),
            PathStanding(
                CharterPath.COMMERCIAL, commercialOk,
                Component.translatable(
                    "empire.guildmark.check.commercial",
                    bestSupplier.id, if (hasHouse) 1 else 0, tradeSkill,
                ),
            ),
            PathStanding(
                CharterPath.MARTIAL, martialOk,
                Component.translatable(
                    "empire.guildmark.check.martial",
                    rank.letter, heldCount,
                ),
            ),
            PathStanding(
                CharterPath.ARTISAN, artisanOk,
                Component.translatable(
                    "empire.guildmark.check.artisan",
                    bestArtisan,
                ),
            ),
        )
    }

    /** Finds whether [player] is currently standing at a valid founding site (their Homestead or a village they hold). */
    fun findSite(level: ServerLevel, player: ServerPlayer): SiteCandidate? {
        val pos = player.blockPosition()
        // 1. Standing on or near their own Tier 2+ Homestead
        val homestead = Homesteads.of(level, player.uuid)
        if (homestead != null && homestead.tier >= 2 && homestead.near(pos.x, pos.z, 32)) {
            return SiteCandidate(CityOrigin.HOMESTEAD, homestead.id.toLong(), homestead.post)
        }
        // 2. Standing inside a village held by their guild
        val guild = Guilds.get(level).ledBy(player.uuid)
        if (guild != null) {
            val holding = Holdings.get(level).of(guild.id).firstOrNull {
                it.anchor.distSqr(pos) <= 96.0 * 96.0
            }
            if (holding != null) {
                return SiteCandidate(CityOrigin.VILLAGE, holding.anchor.asLong(), holding.anchor)
            }
        }
        return null
    }

    /** Files a formal Charter Petition for [proposedName] via [requestedPath] (or the first qualified path). */
    fun petition(
        level: ServerLevel,
        player: ServerPlayer,
        proposedName: String,
        requestedPath: CharterPath? = null,
    ): Verdict {
        if (level.dimension() != Level.OVERWORLD) {
            return Verdict(false, Component.translatable("message.guildmark.empire.overworld_only"))
        }
        val cleanName = proposedName.trim()
        if (cleanName.length !in 2..28) {
            return Verdict(false, Component.translatable("message.guildmark.empire.bad_name"))
        }
        val store = Empires.get(level)
        if (store.byName(cleanName) != null || store.applications.any { it.proposedName.equals(cleanName, ignoreCase = true) }) {
            return Verdict(false, Component.translatable("message.guildmark.empire.name_taken", cleanName))
        }
        if (store.applicationsOf(player.uuid).isNotEmpty()) {
            return Verdict(false, Component.translatable("message.guildmark.empire.pending_exists"))
        }

        val paths = evaluate(level, player)
        val chosen = if (requestedPath != null) {
            paths.firstOrNull { it.path == requestedPath }
        } else {
            paths.firstOrNull { it.qualified }
        }
        if (chosen == null || !chosen.qualified) {
            return Verdict(false, Component.translatable("message.guildmark.empire.unqualified"))
        }

        val site = findSite(level, player)
            ?: return Verdict(false, Component.translatable("message.guildmark.empire.no_site"))

        if (store.near(site.center, SITE_MARGIN) != null || Capitals.covering(level, site.center) != null) {
            return Verdict(false, Component.translatable("message.guildmark.empire.too_close"))
        }

        val heldMarks = TownControl.marks(player)
        if (!player.isCreative && heldMarks < CHARTER_FEE) {
            return Verdict(false, Component.translatable("message.guildmark.empire.need_marks", CHARTER_FEE, heldMarks))
        }
        if (!player.isCreative) TownControl.pay(player, CHARTER_FEE)

        val today = VillageBoards.day(level)
        val app = CharterApplication(
            id = store.nextApplicationId,
            applicant = player.uuid,
            applicantName = player.name.string,
            proposedName = cleanName,
            center = site.center,
            origin = site.origin,
            originKey = site.originKey,
            path = chosen.path,
            appliedDay = today,
            reviewReadyDay = today + REVIEW_DAYS,
            feePaid = if (player.isCreative) 0 else CHARTER_FEE,
        )
        store.addApplication(app)
        level.playSound(null, player.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 0.9f, 1.0f)
        return Verdict(
            true,
            Component.translatable("message.guildmark.empire.petition_filed", cleanName, chosen.path.label, REVIEW_DAYS),
        )
    }

    /** Seals and approves [app], founding its [CharterCity] and lighting up Guildmark's Living World systems there. */
    fun approve(level: ServerLevel, app: CharterApplication): CharterCity {
        val store = Empires.get(level)
        store.removeApplication(app.id)
        return foundCity(
            level = level,
            name = app.proposedName,
            founder = app.applicant,
            founderName = app.applicantName,
            origin = app.origin,
            originKey = app.originKey,
            center = app.center,
            path = app.path,
            initialTier = if (app.origin == CityOrigin.VILLAGE) CityTier.CHARTER_TOWN else CityTier.OUTPOST,
        ).also { EmpireSoundCues.playCharterFanfare(level, it.center) }
    }

    /** Direct op/test charter grant at [center] without waiting for council review. */
    fun grantDirect(
        level: ServerLevel,
        player: ServerPlayer,
        name: String,
        tier: CityTier = CityTier.CHARTER_TOWN,
        path: CharterPath = CharterPath.AGRARIAN,
    ): CharterCity {
        return foundCity(
            level = level,
            name = name.trim(),
            founder = player.uuid,
            founderName = player.name.string,
            origin = CityOrigin.GRANT,
            originKey = 0L,
            center = player.blockPosition(),
            path = path,
            initialTier = tier,
        ).also { EmpireSoundCues.playCharterFanfare(level, it.center) }
    }

    private fun foundCity(
        level: ServerLevel,
        name: String,
        founder: java.util.UUID,
        founderName: String,
        origin: CityOrigin,
        originKey: Long,
        center: BlockPos,
        path: CharterPath,
        initialTier: CityTier,
    ): CharterCity {
        val store = Empires.get(level)
        val today = VillageBoards.day(level)
        val city = CharterCity(
            id = store.nextCityId,
            name = name,
            founder = founder,
            founderName = founderName,
            origin = origin,
            originKey = originKey,
            center = center,
            tier = initialTier,
            era = Era.CHARTER,
            charterPath = path,
            foundedDay = today,
            treasury = 40,
            morale = 65,
            prosperity = 40,
            lastTickDay = today,
        )
        // Seed the central square district so market ambience & city identity exist from Day 1
        city.districts.add(
            DistrictZone(
                id = city.nextDistrictId++,
                kind = DistrictKind.SQUARE,
                minX = center.x - 16,
                minZ = center.z - 16,
                maxX = center.x + 16,
                maxZ = center.z + 16,
                createdDay = today,
            ),
        )
        store.addCity(city)

        // A real village bell for the city's folk (its own village's, or a Civic Bell Post raised beside the centre), and the crowd
        // zone set beside the village's so the two never wipe each other
        city.bellPos = LivingCityBridge.ensureTownBell(level, city, null)
        LivingCityBridge.syncZoneSafely(level, city, city.bellPos)
        seedFoundingFolk(level, city)

        GuildNews.add(level, "news.guildmark.empire.chartered", name, founderName)
        level.server.playerList.getPlayer(founder)?.let { p ->
            p.sendSystemMessage(
                Component.translatable("message.guildmark.empire.charter_sealed", name, city.tier.founderTitle)
                    .withStyle(ChatFormatting.GOLD),
            )
            level.playSound(null, p.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.0f, 0.9f)
            level.playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.9f, 1.0f)
        }
        return city
    }

    /**
     * Spawns a small founding civic nucleus (guard, merchant, citizen) on solid ground if chunks are loaded: residents of the city's
     * bell where it rings one, so they keep its homes, beds and days from the first.
     */
    private fun seedFoundingFolk(level: ServerLevel, city: CharterCity) {
        if (!level.isLoaded(city.center)) return
        val offsets = listOf(
            Triple(3, 2, TownRole.GUARD),
            Triple(-3, 2, TownRole.MERCHANT),
            Triple(2, -3, TownRole.CITIZEN),
        )
        for ((dx, dz, role) in offsets) {
            val col = city.center.offset(dx, 0, dz)
            if (!level.isLoaded(col)) continue
            val surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, col)
            LivingCityBridge.spawnTownsperson(level, city, surface, role, home = city.center)
        }
    }
}
