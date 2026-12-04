package io.github.vaspyyy.guildmark.empire

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.ambience.District
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import java.util.Optional
import java.util.UUID
import java.util.function.Supplier
import kotlin.math.abs

/**
 * The five arcano-industrial eras of Guildmark's empire progression (docs/empire-vision.md).
 * Kept on each chartered city so districts, ambience, street chatter, and future industrial/aether
 * systems share one canonical era ladder from Slice 1 onward.
 */
enum class Era(val id: String, val number: Int) {
    CHARTER("charter", 1),
    FOUNDRY("foundry", 2),
    STEAM_LEY("steam_ley", 3),
    ARCANA_HIGH("arcana_high", 4),
    TRANSCENDENT("transcendent", 5);

    val label: Component get() = Component.translatable("empire.guildmark.era.$id")
    val next: Era? get() = entries.getOrNull(ordinal + 1)

    companion object {
        fun byId(id: String): Era = entries.firstOrNull { it.id == id } ?: CHARTER
    }
}

/**
 * Physical and civic growth tiers of a player-chartered settlement.
 * Radius governs TownZones crowd gathering, CityAmbience reach, and buildable district bounds.
 */
enum class CityTier(
    val id: String,
    val radius: Int,
    val minPlots: Int,
    val minTreasury: Int,
    val minProsperity: Int,
    val elevationCost: Int,
    val basePop: Int,
) {
    OUTPOST("outpost", 48, 0, 0, 0, 0, 6),
    CHARTER_TOWN("charter_town", 80, 3, 150, 35, 120, 16),
    FREE_CITY("free_city", 120, 7, 500, 50, 350, 36),
    GRAND_CITY("grand_city", 168, 12, 1500, 65, 900, 72),
    METROPOLIS("metropolis", 224, 20, 4000, 80, 2200, 140);

    val label: Component get() = Component.translatable("empire.guildmark.tier.$id")
    val founderTitleKey: String get() = "empire.guildmark.founder_title.$id"
    val founderTitle: Component get() = Component.translatable(founderTitleKey)
    val next: CityTier? get() = entries.getOrNull(ordinal + 1)

    companion object {
        fun byId(id: String): CityTier = entries.firstOrNull { it.id == id } ?: OUTPOST
    }
}

/** The four parallel Civic Legitimacy paths by which a player may earn a Settlement/City Charter. */
enum class CharterPath(val id: String) {
    AGRARIAN("agrarian"),
    COMMERCIAL("commercial"),
    MARTIAL("martial"),
    ARTISAN("artisan");

    val label: Component get() = Component.translatable("empire.guildmark.path.$id")

    companion object {
        fun byId(id: String): CharterPath? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** How a chartered city began: evolved from a player's Homestead or elevated from a held Village. */
enum class CityOrigin(val id: String) {
    HOMESTEAD("homestead"),
    VILLAGE("village"),
    GRANT("grant");

    companion object {
        fun byId(id: String): CityOrigin = entries.firstOrNull { it.id == id } ?: HOMESTEAD
    }
}

/**
 * Zoned city wards. Each maps cleanly to Guildmark's [District] so [io.github.vaspyyy.guildmark.client.ambience.CityAmbience]
 * plays the fitting ElevenLabs soundscape (market crowd, harbour, quiet citadel, walls, or streets).
 */
enum class DistrictKind(val id: String, val ambience: District, val minEra: Era = Era.CHARTER) {
    SQUARE("square", District.MARKET),
    MARKET("market", District.MARKET),
    RESIDENTIAL("residential", District.NONE),
    AGRICULTURAL("agricultural", District.NONE),
    HARBOUR("harbour", District.HARBOUR),
    CITADEL("citadel", District.QUIET),
    TEMPLE_QUARTER("temple_quarter", District.QUIET),
    WALLS("walls", District.WALLS),
    FOUNDRY("foundry", District.NONE, Era.FOUNDRY),
    ARCANE("arcane", District.QUIET, Era.STEAM_LEY),
    SKY_DOCK("sky_dock", District.WALLS, Era.ARCANA_HIGH);

    val label: Component get() = Component.translatable("empire.guildmark.district.$id")

    companion object {
        fun byId(id: String): DistrictKind? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** Functional roles a hand-built structure can be recognized as by [PlotSurveyor]. */
enum class PlotRole(
    val id: String,
    val workerRole: TownRole,
    val housing: Int,
    val dailyMarks: Int,
    val foodScore: Int,
    val moraleScore: Int,
) {
    HOME("home", TownRole.CITIZEN, 2, 1, 0, 2),
    FARMHOUSE("farmhouse", TownRole.FARMER, 2, 2, 6, 1),
    GRANARY("granary", TownRole.FARMER, 0, 1, 10, 1),
    MARKET_STALL("market_stall", TownRole.MERCHANT, 0, 6, 1, 2),
    BAKERY("bakery", TownRole.BAKER, 1, 4, 5, 3),
    SMITHY("smithy", TownRole.SMITH, 1, 5, 0, 1),
    TAVERN("tavern", TownRole.INNKEEPER, 2, 5, 2, 6),
    TEMPLE("temple", TownRole.PRIEST, 1, 1, 0, 6),
    WORKSHOP("workshop", TownRole.CITIZEN, 1, 4, 0, 1),
    KEEP("keep", TownRole.GUARD, 4, 3, 0, 5);

    val label: Component get() = Component.translatable("empire.guildmark.plot.$id")

    companion object {
        fun byId(id: String): PlotRole? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** Civic laws a founder may enact or repeal; townsfolk react to active laws in street chatter and city ticks. */
enum class CivicLaw(
    val id: String,
    val taxDelta: Int,
    val moraleDelta: Int,
    val prosperityDelta: Int,
) {
    OPEN_MARKETS("open_markets", -2, 4, 8),
    NIGHT_WATCH("night_watch", -3, 6, 3),
    HARVEST_TITHE("harvest_tithe", 8, -5, 2),
    FEAST_DAYS("feast_days", -5, 10, 4),
    WARD_LIGHTING("ward_lighting", -2, 5, 4),
    FREE_CHARTERS("free_charters", -2, 3, 6);

    val label: Component get() = Component.translatable("empire.guildmark.law.$id")
    val description: Component get() = Component.translatable("empire.guildmark.law.$id.desc")

    companion object {
        fun byId(id: String): CivicLaw? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** Civic offices players can delegate to named townsfolk or companions. */
enum class StewardOffice(val id: String) {
    STEWARD("steward"),
    MARSHAL("marshal"),
    TREASURER("treasurer"),
    CHIEF_ENGINEER("chief_engineer");

    val label: Component get() = Component.translatable("empire.guildmark.office.$id")

    companion object {
        fun byId(id: String): StewardOffice? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/** A hand-built (or commissioned) structure surveyed and recognized inside a [CharterCity]. */
data class RecognizedPlot(
    val id: Int,
    val name: String,
    val role: PlotRole,
    val minPos: BlockPos,
    val maxPos: BlockPos,
    val anchor: BlockPos,
    var workerUuid: UUID? = null,
    val surveyedDay: Long = 0L,
    var protectedPlot: Boolean = true,
) {
    fun contains(pos: BlockPos): Boolean =
        pos.x in minPos.x..maxPos.x && pos.y in minPos.y..maxPos.y && pos.z in minPos.z..maxPos.z

    companion object {
        private val OPT_UUID: Codec<String> = Codec.STRING

        val CODEC: Codec<RecognizedPlot> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(RecognizedPlot::id),
                Codec.STRING.optionalFieldOf("name", "").forGetter(RecognizedPlot::name),
                Codec.STRING.optionalFieldOf("role", "home").forGetter { it.role.id },
                BlockPos.CODEC.fieldOf("min_pos").forGetter(RecognizedPlot::minPos),
                BlockPos.CODEC.fieldOf("max_pos").forGetter(RecognizedPlot::maxPos),
                BlockPos.CODEC.fieldOf("anchor").forGetter(RecognizedPlot::anchor),
                OPT_UUID.optionalFieldOf("worker_uuid", "").forGetter { it.workerUuid?.toString() ?: "" },
                Codec.LONG.optionalFieldOf("surveyed_day", 0L).forGetter(RecognizedPlot::surveyedDay),
                Codec.BOOL.optionalFieldOf("protected", true).forGetter(RecognizedPlot::protectedPlot),
            ).apply(i) { id, name, role, minPos, maxPos, anchor, worker, day, prot ->
                val uuid = worker.takeIf { it.isNotEmpty() }?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                RecognizedPlot(id, name, PlotRole.byId(role) ?: PlotRole.HOME, minPos, maxPos, anchor, uuid, day, prot)
            }
        }
    }
}

/** A zoned district rectangle inside a [CharterCity]. */
data class DistrictZone(
    val id: Int,
    val kind: DistrictKind,
    val minX: Int,
    val minZ: Int,
    val maxX: Int,
    val maxZ: Int,
    val createdDay: Long = 0L,
) {
    fun contains(x: Int, z: Int): Boolean = x in minX..maxX && z in minZ..maxZ

    companion object {
        val CODEC: Codec<DistrictZone> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(DistrictZone::id),
                Codec.STRING.optionalFieldOf("kind", "residential").forGetter { it.kind.id },
                Codec.INT.fieldOf("min_x").forGetter(DistrictZone::minX),
                Codec.INT.fieldOf("min_z").forGetter(DistrictZone::minZ),
                Codec.INT.fieldOf("max_x").forGetter(DistrictZone::maxX),
                Codec.INT.fieldOf("max_z").forGetter(DistrictZone::maxZ),
                Codec.LONG.optionalFieldOf("created_day", 0L).forGetter(DistrictZone::createdDay),
            ).apply(i) { id, kind, minX, minZ, maxX, maxZ, day ->
                DistrictZone(id, DistrictKind.byId(kind) ?: DistrictKind.RESIDENTIAL, minX, minZ, maxX, maxZ, day)
            }
        }
    }
}

/** An appointed civic officer for a [CharterCity]. */
data class StewardRec(
    val name: String,
    val office: StewardOffice,
    val appointedDay: Long = 0L,
) {
    companion object {
        val CODEC: Codec<StewardRec> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.STRING.fieldOf("name").forGetter(StewardRec::name),
                Codec.STRING.optionalFieldOf("office", "steward").forGetter { it.office.id },
                Codec.LONG.optionalFieldOf("appointed_day", 0L).forGetter(StewardRec::appointedDay),
            ).apply(i) { name, office, day ->
                StewardRec(name, StewardOffice.byId(office) ?: StewardOffice.STEWARD, day)
            }
        }
    }
}

/** A pending petition awaiting regional council/guild seal approval. */
data class CharterApplication(
    val id: Int,
    val applicant: UUID,
    val applicantName: String,
    val proposedName: String,
    val center: BlockPos,
    val origin: CityOrigin,
    val originKey: Long,
    val path: CharterPath,
    val appliedDay: Long,
    val reviewReadyDay: Long,
    val feePaid: Int,
) {
    companion object {
        val CODEC: Codec<CharterApplication> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(CharterApplication::id),
                UUIDUtil.CODEC.fieldOf("applicant").forGetter(CharterApplication::applicant),
                Codec.STRING.optionalFieldOf("applicant_name", "").forGetter(CharterApplication::applicantName),
                Codec.STRING.fieldOf("proposed_name").forGetter(CharterApplication::proposedName),
                BlockPos.CODEC.fieldOf("center").forGetter(CharterApplication::center),
                Codec.STRING.optionalFieldOf("origin", "homestead").forGetter { it.origin.id },
                Codec.LONG.optionalFieldOf("origin_key", 0L).forGetter(CharterApplication::originKey),
                Codec.STRING.optionalFieldOf("path", "agrarian").forGetter { it.path.id },
                Codec.LONG.optionalFieldOf("applied_day", 0L).forGetter(CharterApplication::appliedDay),
                Codec.LONG.optionalFieldOf("review_ready_day", 1L).forGetter(CharterApplication::reviewReadyDay),
                Codec.INT.optionalFieldOf("fee_paid", 0).forGetter(CharterApplication::feePaid),
            ).apply(i) { id, app, appName, prop, center, origin, key, path, applied, ready, fee ->
                CharterApplication(
                    id, app, appName, prop, center, CityOrigin.byId(origin), key,
                    CharterPath.byId(path) ?: CharterPath.AGRARIAN, applied, ready, fee,
                )
            }
        }
    }
}

/**
 * A player-founded or elevated sovereign settlement in the overworld.
 * Ticks abstractly once per in-game day via [EmpireSim] and connects directly into Guildmark's
 * TownZones, CityAmbience, and Townsfolk Talk engines when players are nearby.
 */
class CharterCity(
    val id: Int,
    var name: String,
    val founder: UUID,
    var founderName: String,
    val origin: CityOrigin,
    val originKey: Long,
    val center: BlockPos,
    var tier: CityTier = CityTier.OUTPOST,
    var era: Era = Era.CHARTER,
    val charterPath: CharterPath = CharterPath.AGRARIAN,
    val foundedDay: Long = 0L,
    var treasury: Int = 0,
    var morale: Int = 60,
    var prosperity: Int = 35,
    var dailyTaxIncome: Int = 0,
    var lastTickDay: Long = -1L,
    var lastDecreeDay: Long = -1L,
    var lastDecreeId: String = "",
    val activeLaws: MutableSet<CivicLaw> = LinkedHashSet(),
    val districts: MutableList<DistrictZone> = ArrayList(),
    val plots: MutableList<RecognizedPlot> = ArrayList(),
    val stewards: MutableList<StewardRec> = ArrayList(),
    val buildSites: MutableList<BuildSite> = ArrayList(),
    var nextPlotId: Int = 1,
    var nextDistrictId: Int = 1,
    var nextBuildId: Int = 1,
    /** The village bell the city rings ([LivingCityBridge.ensureTownBell]), null until one stands: its people are that village's. */
    var bellPos: BlockPos? = null,
) {
    val radius: Int get() = tier.radius

    fun contains(x: Int, z: Int): Boolean = abs(x - center.x) <= radius && abs(z - center.z) <= radius
    fun contains(pos: BlockPos): Boolean = contains(pos.x, pos.z)

    /** The [District] ambience hint for [pos] inside this city. */
    fun ambienceAt(pos: BlockPos): District {
        for (d in districts) {
            if (d.contains(pos.x, pos.z)) return d.kind.ambience
        }
        // Central square defaults to bustling market ambience once Charter Town+
        if (tier >= CityTier.CHARTER_TOWN && abs(pos.x - center.x) <= 20 && abs(pos.z - center.z) <= 20) {
            return District.MARKET
        }
        return District.NONE
    }

    /** Total housing capacity across base tier + recognized residential plots. */
    fun populationCapacity(): Int = tier.basePop + plots.sumOf { it.role.housing }

    /** Protected hand-built plot covering [pos], if any. */
    fun protectedPlotAt(pos: BlockPos): RecognizedPlot? = plots.firstOrNull { it.protectedPlot && it.contains(pos) }

    companion object {
        private class Stats(
            val treasury: Int,
            val morale: Int,
            val prosperity: Int,
            val dailyTax: Int,
            val lastTickDay: Long,
            val lastDecreeDay: Long,
            val lastDecreeId: String,
            val nextPlotId: Int,
            val nextDistrictId: Int,
            val nextBuildId: Int,
            val buildSites: List<BuildSite>,
            val bellPos: Optional<BlockPos>,
        )

        private val STATS_CODEC: Codec<Stats> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.optionalFieldOf("treasury", 0).forGetter(Stats::treasury),
                Codec.INT.optionalFieldOf("morale", 60).forGetter(Stats::morale),
                Codec.INT.optionalFieldOf("prosperity", 35).forGetter(Stats::prosperity),
                Codec.INT.optionalFieldOf("daily_tax", 0).forGetter(Stats::dailyTax),
                Codec.LONG.optionalFieldOf("last_tick_day", -1L).forGetter(Stats::lastTickDay),
                Codec.LONG.optionalFieldOf("last_decree_day", -1L).forGetter(Stats::lastDecreeDay),
                Codec.STRING.optionalFieldOf("last_decree_id", "").forGetter(Stats::lastDecreeId),
                Codec.INT.optionalFieldOf("next_plot_id", 1).forGetter(Stats::nextPlotId),
                Codec.INT.optionalFieldOf("next_district_id", 1).forGetter(Stats::nextDistrictId),
                Codec.INT.optionalFieldOf("next_build_id", 1).forGetter(Stats::nextBuildId),
                keptList(BuildSite.CODEC).keptField("build_sites") { listOf() }.forGetter(Stats::buildSites),
                BlockPos.CODEC.optionalFieldOf("bell_pos").forGetter(Stats::bellPos),
            ).apply(i, ::Stats)
        }

        val CODEC: Codec<CharterCity> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(CharterCity::id),
                Codec.STRING.fieldOf("name").forGetter(CharterCity::name),
                UUIDUtil.CODEC.fieldOf("founder").forGetter(CharterCity::founder),
                Codec.STRING.optionalFieldOf("founder_name", "").forGetter(CharterCity::founderName),
                Codec.STRING.optionalFieldOf("origin", "homestead").forGetter { it.origin.id },
                Codec.LONG.optionalFieldOf("origin_key", 0L).forGetter(CharterCity::originKey),
                BlockPos.CODEC.fieldOf("center").forGetter(CharterCity::center),
                Codec.STRING.optionalFieldOf("tier", "outpost").forGetter { it.tier.id },
                Codec.STRING.optionalFieldOf("era", "charter").forGetter { it.era.id },
                Codec.STRING.optionalFieldOf("charter_path", "agrarian").forGetter { it.charterPath.id },
                Codec.LONG.optionalFieldOf("founded_day", 0L).forGetter(CharterCity::foundedDay),
                STATS_CODEC.optionalFieldOf("stats", Stats(0, 60, 35, 0, -1L, -1L, "", 1, 1, 1, listOf(), Optional.empty())).forGetter {
                    Stats(
                        it.treasury, it.morale, it.prosperity, it.dailyTaxIncome,
                        it.lastTickDay, it.lastDecreeDay, it.lastDecreeId, it.nextPlotId, it.nextDistrictId, it.nextBuildId, it.buildSites,
                        Optional.ofNullable(it.bellPos),
                    )
                },
                Codec.STRING.listOf().optionalFieldOf("laws", listOf()).forGetter { c -> c.activeLaws.map { it.id } },
                keptList(DistrictZone.CODEC).keptField("districts") { listOf() }.forGetter { it.districts },
                keptList(RecognizedPlot.CODEC).keptField("plots") { listOf() }.forGetter { it.plots },
                keptList(StewardRec.CODEC).keptField("stewards") { listOf() }.forGetter { it.stewards },
            ).apply(i) { id, name, founder, founderName, origin, originKey, center, tier, era, path, day, stats, laws, districts, plots, stewards ->
                CharterCity(
                    id = id,
                    name = name,
                    founder = founder,
                    founderName = founderName,
                    origin = CityOrigin.byId(origin),
                    originKey = originKey,
                    center = center,
                    tier = CityTier.byId(tier),
                    era = Era.byId(era),
                    charterPath = CharterPath.byId(path) ?: CharterPath.AGRARIAN,
                    foundedDay = day,
                    treasury = stats.treasury.coerceAtLeast(0),
                    morale = stats.morale.coerceIn(0, 100),
                    prosperity = stats.prosperity.coerceIn(0, 100),
                    dailyTaxIncome = stats.dailyTax,
                    lastTickDay = stats.lastTickDay,
                    lastDecreeDay = stats.lastDecreeDay,
                    lastDecreeId = stats.lastDecreeId,
                    activeLaws = laws.mapNotNull(CivicLaw::byId).toCollection(LinkedHashSet()),
                    districts = ArrayList(districts),
                    plots = ArrayList(plots),
                    stewards = ArrayList(stewards),
                    buildSites = ArrayList(stats.buildSites),
                    nextPlotId = maxOf(stats.nextPlotId, (plots.maxOfOrNull { it.id } ?: 0) + 1),
                    nextDistrictId = maxOf(stats.nextDistrictId, (districts.maxOfOrNull { it.id } ?: 0) + 1),
                    nextBuildId = maxOf(stats.nextBuildId, (stats.buildSites.maxOfOrNull { it.id } ?: 0) + 1),
                    bellPos = stats.bellPos.orElse(null),
                )
            }
        }
    }
}

/**
 * Overworld saved-data store for every chartered city and pending charter petition.
 * Uses [peek] for read-only lookups so untouched worlds do not allocate or write a file until needed.
 */
class Empires(
    val schemaVersion: Int = SCHEMA_VERSION,
    val cities: MutableList<CharterCity> = ArrayList(),
    val applications: MutableList<CharterApplication> = ArrayList(),
    var nextCityId: Int = 1,
    var nextApplicationId: Int = 1,
) : SavedData() {

    fun byId(id: Int): CharterCity? = cities.firstOrNull { it.id == id }
    fun byName(name: String): CharterCity? = cities.firstOrNull { it.name.equals(name, ignoreCase = true) }
    fun ownedBy(founder: UUID): List<CharterCity> = cities.filter { it.founder == founder }
    fun at(pos: BlockPos): CharterCity? = cities.firstOrNull { it.contains(pos) }
    fun at(x: Int, z: Int): CharterCity? = cities.firstOrNull { it.contains(x, z) }

    fun near(pos: BlockPos, margin: Int): CharterCity? = cities.firstOrNull {
        abs(pos.x - it.center.x) <= it.radius + margin && abs(pos.z - it.center.z) <= it.radius + margin
    }

    fun applicationsOf(applicant: UUID): List<CharterApplication> = applications.filter { it.applicant == applicant }

    fun addCity(city: CharterCity) {
        cities.add(city)
        if (city.id >= nextCityId) nextCityId = city.id + 1
        setDirty()
    }

    fun addApplication(app: CharterApplication) {
        applications.add(app)
        if (app.id >= nextApplicationId) nextApplicationId = app.id + 1
        setDirty()
    }

    fun removeApplication(id: Int): Boolean {
        val removed = applications.removeIf { it.id == id }
        if (removed) setDirty()
        return removed
    }

    fun changed() = setDirty()

    companion object {
        const val SCHEMA_VERSION = 1

        private val CODEC: Codec<Empires> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.optionalFieldOf("schema_version", SCHEMA_VERSION).forGetter(Empires::schemaVersion),
                keptList(CharterCity.CODEC).keptField("cities") { listOf() }.forGetter { it.cities },
                keptList(CharterApplication.CODEC).keptField("applications") { listOf() }.forGetter { it.applications },
                Codec.INT.optionalFieldOf("next_city_id", 1).forGetter(Empires::nextCityId),
                Codec.INT.optionalFieldOf("next_application_id", 1).forGetter(Empires::nextApplicationId),
            ).apply(i) { version, cities, apps, nextCity, nextApp ->
                Empires(
                    schemaVersion = version,
                    cities = ArrayList(cities),
                    applications = ArrayList(apps),
                    nextCityId = maxOf(nextCity, (cities.maxOfOrNull { it.id } ?: 0) + 1),
                    nextApplicationId = maxOf(nextApp, (apps.maxOfOrNull { it.id } ?: 0) + 1),
                )
            }
        }

        private val TYPE = SavedDataType(
            Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "empires"),
            Supplier { Empires() },
            CODEC,
        )

        fun get(level: ServerLevel): Empires = level.server.overworld().dataStorage.computeIfAbsent(TYPE)

        fun peek(level: ServerLevel): Empires? = level.server.overworld().dataStorage.get(TYPE)

        /** City at [pos] in the overworld, or null without creating saved data. */
        fun cityAt(level: ServerLevel, pos: BlockPos): CharterCity? {
            if (level.dimension() != Level.OVERWORLD) return null
            return peek(level)?.at(pos)
        }

        /** Ambience district hint if [pos] lies inside a player-chartered city, else null. */
        fun districtAt(level: ServerLevel, pos: BlockPos): District? = cityAt(level, pos)?.ambienceAt(pos)
    }
}
