package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.aether.AetherData
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.cooking.DishKind
import io.github.vaspyyy.guildmark.cooking.Stage
import io.github.vaspyyy.guildmark.cooking.Tier
import io.github.vaspyyy.guildmark.cooking.dish.Dishes
import io.github.vaspyyy.guildmark.cooking.dish.LarderBlockEntity
import io.github.vaspyyy.guildmark.economy.Good
import io.github.vaspyyy.guildmark.economy.Market
import io.github.vaspyyy.guildmark.economy.Markets
import io.github.vaspyyy.guildmark.economy.Site
import io.github.vaspyyy.guildmark.economy.Tally
import io.github.vaspyyy.guildmark.economy.Trading
import io.github.vaspyyy.guildmark.economy.VillageMarkets
import io.github.vaspyyy.guildmark.economy.fortune.Fortunes
import io.github.vaspyyy.guildmark.economy.fortune.Noted
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.ItemTags
import net.minecraft.world.Container
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.BarrelBlockEntity
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.ChestBlockEntity
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A chartered city's physical Larder and Depot: the real chests, barrels and Hearthcraft Larders standing inside its
 * recognized GRANARY, BAKERY, FARMHOUSE, TAVERN, MARKET_STALL and SMITHY plots, read and emptied into the town's REAL market
 * (the [Markets.Entry] of the village whose bell the city rings, see [LivingCityBridge]).
 *
 * What is never touched: a HOME or KEEP plot's containers (even where a larder plot's box overlaps one), any container outside a
 * recognized larder plot, a container inside a construction site's footprint, a chest or barrel that still holds an unrolled loot
 * table, a renamed item stack, and any container a player is using right now. Nothing is ever destroyed: with no market open the
 * chests are left as they are, and only what the market is short of (up to a modest daily cap) is moved.
 *
 * The physical civic laws ([applyPhysicalLaws]) spend and take real stock: a feast eats real bread and ale, the harvest tithe takes
 * real surplus grain, ward-lighting adds real candles to the pool the village's street lamps burn. Each runs at most once per city
 * per in-game day (a catch-up pass gets the cached report back), so a sleep or a lag spike never feasts a town twice.
 *
 * The daily passes never touch a city's treasury: [LivingCityBridge.computeRealDayOutcome] folds their Marks into the day's income,
 * which EmpireSim adds in one place. [depositHeldItemToMarket] is a player's own act and pays its excise at once.
 */
object CityStockpile {
    /** The plot roles whose containers feed the town market, in the order they are emptied. */
    val LARDER_ROLES: List<PlotRole> = listOf(
        PlotRole.GRANARY, PlotRole.BAKERY, PlotRole.TAVERN, PlotRole.MARKET_STALL, PlotRole.FARMHOUSE, PlotRole.SMITHY,
    )

    /** The plot roles whose containers are private: never opened, even where a larder plot's box overlaps them. */
    val PRIVATE_ROLES: Set<PlotRole> = setOf(PlotRole.HOME, PlotRole.KEEP)

    /** A feast needs this many meals in the market, or [FEAST_BREAD] bread with [FEAST_ALE] ale. */
    const val FEAST_MEALS = 6
    const val FEAST_BREAD = 4
    const val FEAST_ALE = 2

    /** The most the harvest tithe takes in a day (each unit a Mark), and the morale a tithe on a hungry town costs on top of the law's own. */
    const val TITHE_MAX = 8
    const val TITHE_ANGER = -8

    /** Ward-lighting: below this Aether-Strain the wards hold; the candles it consecrates and what it costs the treasury. */
    const val WARD_STRAIN = 55.0
    const val WARD_CANDLES = 2
    const val WARD_COST = 2

    /** Units of a good per "stack unit" for the excise (one Mark each, two while the market was short of the good). */
    private const val EXCISE_STACK = 16.0

    /** How the daily intake is capped; the defaults are modest on purpose. */
    data class IntakeRules(
        /** The most units moved in one harvest, all goods together. */
        val dailyCap: Int = 96,
        /** The most units of any one good moved in one harvest. */
        val perGoodCap: Int = 32,
        /** Each good is filled up to this share of what the market likes to keep ([io.github.vaspyyy.guildmark.economy.Town.target]). */
        val fillTo: Double = 1.25,
        /** Items left in every slot, as a reserve for the plot's own keeper (0: the market may take a whole stack). */
        val keepPerSlot: Int = 0,
        /** The most Marks of excise one harvest pays. */
        val maxExcise: Int = 12,
    )

    /**
     * What a harvest moved: [goodsAdded] units of everything, the [exciseMarks] it earned the treasury, the Hearthcraft portions among
     * them that were Fine or Hallmarked ([fineDishes]) and a [summary] for the Morning Herald ("The Granary supplied 18 Bread and 4
     * Candles to the town market.").
     */
    data class IntakeReport(
        val goodsAdded: Int,
        val exciseMarks: Int,
        val summary: Component,
        val fineDishes: Int = 0,
    ) {
        val any: Boolean get() = goodsAdded > 0
    }

    /**
     * What the physical laws did today: whether the feast was held, whether the tithe angered a hungry town. [moraleDelta],
     * [prosperityDelta] and [taxDelta] are the three laws' real effect (they replace those laws' flat [CivicLaw] numbers; the other
     * laws keep theirs). [taxDelta] is net Marks: the tithe's take, less the feast's and the ward-lights' cost. [lines] are the
     * herald's words for each.
     */
    data class LawReport(
        val feastHeld: Boolean = false,
        val titheAngered: Boolean = false,
        val moraleDelta: Int = 0,
        val prosperityDelta: Int = 0,
        val taxDelta: Int = 0,
        val lines: List<Component> = emptyList(),
    )

    /** What one item of a stack is to the market: [units] of [good]; [dish] for a Hearthcraft portion ([fine] if Fine or better); [bowl] if it leaves a bowl. */
    class Pick(val good: Good, val units: Double, val dish: Boolean = false, val fine: Boolean = false, val bowl: Boolean = false)

    // ---- Lang keys ----

    const val KEY_INTAKE_SUPPLIED = "message.guildmark.empire.living.intake.supplied"
    const val KEY_INTAKE_NONE = "message.guildmark.empire.living.intake.none"
    const val KEY_INTAKE_NO_MARKET = "message.guildmark.empire.living.intake.no_market"
    const val KEY_COUNT = "message.guildmark.empire.living.count"
    const val KEY_LIST_TWO = "message.guildmark.empire.living.list.two"
    const val KEY_LIST_THREE = "message.guildmark.empire.living.list.three"
    const val KEY_FEAST_HELD = "message.guildmark.empire.living.feast.held"
    const val KEY_FEAST_SHORT = "message.guildmark.empire.living.feast.short"
    const val KEY_TITHE_COLLECTED = "message.guildmark.empire.living.tithe.collected"
    const val KEY_TITHE_NONE = "message.guildmark.empire.living.tithe.none"
    const val KEY_TITHE_ANGERED = "message.guildmark.empire.living.tithe.angered"
    const val KEY_WARD_LIT = "message.guildmark.empire.living.ward.lit"
    const val KEY_WARD_OVERWHELMED = "message.guildmark.empire.living.ward.overwhelmed"
    const val KEY_WARD_UNFUNDED = "message.guildmark.empire.living.ward.unfunded"
    const val KEY_DEPOSIT_DONE = "message.guildmark.empire.living.deposit.done"
    const val KEY_DEPOSIT_EMPTY = "message.guildmark.empire.living.deposit.empty_hand"
    const val KEY_DEPOSIT_NO_MARKET = "message.guildmark.empire.living.deposit.no_market"
    const val KEY_DEPOSIT_NOT_WANTED = "message.guildmark.empire.living.deposit.not_wanted"
    const val KEY_DEPOSIT_SPOILED = "message.guildmark.empire.living.deposit.spoiled"
    const val KEY_DEPOSIT_FULL = "message.guildmark.empire.living.deposit.full"
    const val KEY_DEPOSIT_NOT_IN_CITY = "message.guildmark.empire.living.deposit.not_in_city"

    // ---- Once a day per city ----

    private val lastIntake = HashMap<Int, Pair<Long, IntakeReport>>()
    private val lastLaws = HashMap<Int, Pair<Long, LawReport>>()

    /** Everything kept in memory is forgotten (EmpireSim.reset, at server stop). */
    fun reset() {
        lastIntake.clear()
        lastLaws.clear()
    }

    // ---- What a stack is worth ----

    /** The good each Hearthcraft dish feeds the market as: the main thing on its bill. */
    fun dishGood(kind: DishKind): Good = when (kind) {
        DishKind.POTTAGE -> Good.POTATO
        DishKind.STEW, DishKind.ROAST -> Good.BEEF
        DishKind.BROTH, DishKind.STRIPS -> Good.MUTTON
        DishKind.ROOTS -> Good.CARROT
        DishKind.CHOWDER -> Good.COD
        DishKind.CAKES, DishKind.LOAF -> Good.BREAD
        DishKind.PIE -> Good.PORK
        DishKind.TART -> Good.APPLE
        DishKind.FISH -> Good.SALMON
    }

    /** Meals one Sound, fresh Hearthcraft portion is worth: a cooked dish feeds richer than a plain loaf. */
    private const val DISH_MEALS = 1.5

    /** Plain items the market takes: the good, and units of it per item (cooked foods by how filling they are against a loaf). */
    private val VANILLA: Map<Item, Pair<Good, Double>> = mapOf(
        Items.BREAD to (Good.BREAD to 1.0),
        Items.WHEAT to (Good.WHEAT to 1.0),
        Items.POTATO to (Good.POTATO to 1.0),
        Items.BAKED_POTATO to (Good.POTATO to 1.25),
        Items.CARROT to (Good.CARROT to 1.0),
        Items.BEETROOT to (Good.BEETROOT to 1.0),
        Items.APPLE to (Good.APPLE to 1.0),
        Items.COD to (Good.COD to 1.0),
        Items.SALMON to (Good.SALMON to 1.0),
        Items.COOKED_COD to (Good.COD to 1.0),
        Items.COOKED_SALMON to (Good.SALMON to 1.0),
        Items.COOKED_BEEF to (Good.BEEF to 1.0),
        Items.COOKED_PORKCHOP to (Good.PORK to 1.0),
        Items.COOKED_MUTTON to (Good.MUTTON to 1.0),
        Items.COOKED_CHICKEN to (Good.CHICKEN to 1.0),
        Items.COOKED_RABBIT to (Good.CHICKEN to 1.0),
        Items.HONEY_BOTTLE to (Good.HONEY to 1.0),
        Items.PUMPKIN_PIE to (Good.BREAD to 1.6),
        Items.COOKIE to (Good.BREAD to 0.4),
        Items.COAL to (Good.COAL to 1.0),
        Items.CHARCOAL to (Good.COAL to 1.0),
        Items.IRON_INGOT to (Good.IRON to 1.0),
        Items.LEATHER to (Good.LEATHER to 1.0),
        Items.ARROW to (Good.ARROW to 1.0),
        Items.GLASS_BOTTLE to (Good.BOTTLE to 1.0),
        Items.STRING to (Good.STRING to 1.0),
        Items.FEATHER to (Good.FEATHER to 1.0),
        Items.FLINT to (Good.FLINT to 1.0),
    )

    /** Bowl foods: eaten (or stocked), they leave the bowl in the chest. Units of bread per bowl. */
    private val BOWLS: Map<Item, Double> = mapOf(
        Items.MUSHROOM_STEW to 1.2,
        Items.BEETROOT_SOUP to 1.2,
        Items.RABBIT_STEW to 2.0,
    )

    /** What one item of [stack] is to the town market, or null for anything it does not deal in (a gone-off dish, a renamed stack). */
    fun pick(level: ServerLevel, stack: ItemStack): Pick? {
        if (stack.isEmpty || stack.has(DataComponents.CUSTOM_NAME)) return null
        val kind = Dishes.kindOf(stack)
        if (kind != null) {
            val stage = Dishes.stage(level, stack)
            if (stage == Stage.GONE) return null
            val tier = Dishes.dataOf(stack)?.tier ?: Tier.PLAIN
            if (tier == Tier.SPOILT) return null
            val good = dishGood(kind)
            val meals = DISH_MEALS * tier.value * (if (stage == Stage.STALE) 0.6 else 1.0)
            return Pick(good, meals / good.food, dish = true, fine = tier >= Tier.FINE)
        }
        val item = stack.item
        VANILLA[item]?.let { (good, units) -> return Pick(good, units) }
        BOWLS[item]?.let { return Pick(Good.BREAD, it, bowl = true) }
        if (stack.`is`(ItemTags.CANDLES)) return Pick(Good.CANDLE, 1.0)
        if (stack.`is`(ItemTags.WOOL)) return Pick(Good.WOOL, 1.0)
        return null
    }

    private val FOOD_GOODS: Set<Good> = Good.FOODS.toSet()
    private val FARM_GOODS: Set<Good> = setOf(Good.WOOL, Good.LEATHER, Good.FEATHER, Good.STRING)
    private val FORGE_GOODS: Set<Good> = setOf(Good.COAL, Good.IRON, Good.FLINT)

    /** Whether a [role] plot's stores hold [good] for the market (a smithy's coal, not its supper). */
    fun accepts(role: PlotRole, good: Good): Boolean = when (role) {
        PlotRole.GRANARY, PlotRole.BAKERY -> good == Good.WHEAT || good in FOOD_GOODS
        PlotRole.TAVERN -> good in FOOD_GOODS || good == Good.CANDLE || good == Good.BOTTLE
        PlotRole.FARMHOUSE -> good == Good.WHEAT || good in FOOD_GOODS || good in FARM_GOODS
        PlotRole.MARKET_STALL -> true
        PlotRole.SMITHY -> good in FORGE_GOODS
        else -> false
    }

    // ---- Finding the stores ----

    private class Store(val pos: BlockPos, val container: Container, val role: PlotRole)

    /**
     * The container a block entity is, if it is one the larder reads: a chest or barrel with no loot left to roll, or a Hearthcraft
     * Larder of its own 18 slots (a Larder with a [LarderBlockEntity.backing] is a player cookshop's view of its stock: never touched).
     */
    private fun larderContainer(be: BlockEntity): Container? = when (be) {
        is ChestBlockEntity -> be.takeIf { it.getLootTable() == null }
        is BarrelBlockEntity -> be.takeIf { it.getLootTable() == null }
        is LarderBlockEntity -> be.takeIf { it.backing == null }
        else -> null
    }

    /** Whether a player near [pos] has a container open now: their menu might be this one, so it is left alone. */
    private fun watched(level: ServerLevel, pos: BlockPos): Boolean =
        level.players().any { it.containerMenu !== it.inventoryMenu && it.blockPosition().distSqr(pos) <= 64.0 }

    /**
     * The containers of [city]'s plots of [roles], in their order, from loaded chunks only (nothing is loaded to find them). A
     * container is skipped if any private plot (HOME, KEEP) takes it in, if it stands on a construction site's ground
     * ([BuildSite.takesIn]) or outside the city, and if it is any site's Works Supply Barrel ([BuildStockpile.ledgerAtBarrel],
     * wherever it stands): what the founder brought for the builders is never the market's.
     */
    private fun stores(level: ServerLevel, city: CharterCity, roles: Collection<PlotRole>): List<Store> {
        if (level.dimension() != Level.OVERWORLD) return emptyList()
        val privatePlots = city.plots.filter { it.role in PRIVATE_ROLES }
        val out = ArrayList<Store>()
        val seen = HashSet<Long>()
        for (role in roles) {
            for (plot in city.plots) {
                if (plot.role != role) continue
                for (cx in (plot.minPos.x shr 4)..(plot.maxPos.x shr 4)) {
                    for (cz in (plot.minPos.z shr 4)..(plot.maxPos.z shr 4)) {
                        val chunk = level.chunkSource.getChunkNow(cx, cz) ?: continue
                        for ((pos, be) in chunk.blockEntities) {
                            if (!plot.contains(pos) || !seen.add(pos.asLong())) continue
                            val container = larderContainer(be) ?: continue
                            if (privatePlots.any { it.contains(pos) }) continue
                            if (!city.contains(pos) || city.buildSites.any { it.takesIn(pos) }) continue
                            if (BuildStockpile.ledgerAtBarrel(level, pos) != null) continue
                            out.add(Store(pos.immutable(), container, role))
                        }
                    }
                }
            }
        }
        return out
    }

    /**
     * What [city]'s larder plots hold, by good (units, as [pick] counts them), read and not moved: for a city with no market of its
     * own yet (see [LivingCityBridge.samplePulse]). Reads loaded chunks only.
     */
    fun countPlotGoods(level: ServerLevel, city: CharterCity): Map<Good, Double> {
        val out = HashMap<Good, Double>()
        for (s in stores(level, city, LARDER_ROLES)) {
            val c = s.container
            for (slot in 0 until c.containerSize) {
                val stack = c.getItem(slot)
                val p = pick(level, stack) ?: continue
                if (!accepts(s.role, p.good)) continue
                out.merge(p.good, stack.count * p.units, Double::plus)
            }
        }
        return out
    }

    // ---- The daily intake ----

    /**
     * Empties what the town market is short of from [city]'s larder plots into the market of the village whose bell is [bellPos]:
     * each good up to [IntakeRules.fillTo] of what the market likes to keep, [IntakeRules.perGoodCap] of it at most and
     * [IntakeRules.dailyCap] in all. Every chest, barrel or Larder changed is marked changed; the goods go in as a delivery does
     * (`Market.traded`, tallied SOLD, so prices fall for them at once), the market's store is marked dirty, and where the market
     * was short of something the town's fortunes note the founder's supply. Excise: a Mark per [EXCISE_STACK] items of a good (two
     * while the market was short of it), [IntakeRules.maxExcise] at most, for the day's income.
     *
     * Once a day per city: a second call the same day hands back the first report. With no market open (no bell, village markets
     * off, or no census yet) nothing is moved and the report says so.
     */
    fun harvestPlotContainers(
        level: ServerLevel,
        city: CharterCity,
        bellPos: BlockPos?,
        rules: IntakeRules = IntakeRules(),
    ): IntakeReport {
        val today = VillageBoards.day(level)
        lastIntake[city.id]?.let { (day, report) -> if (day == today) return report }
        val noMarket = IntakeReport(0, 0, Component.translatable(KEY_INTAKE_NO_MARKET, city.name))
        val key = bellPos?.asLong() ?: return noMarket
        val entry = Markets.find(level, key) ?: return noMarket
        val m = entry.market
        val town = entry.town
        val goods = Good.entries
        val room = DoubleArray(goods.size) { i ->
            val g = goods[i]
            minOf(rules.perGoodCap.toDouble(), town.target(g) * rules.fillTo - m.stock(g)).coerceAtLeast(0.0)
        }
        val short = BooleanArray(goods.size) { i -> m.stock(goods[i]) < town.target(goods[i]) * 0.5 }
        val added = DoubleArray(goods.size)
        val items = IntArray(goods.size)
        val byRole = HashMap<PlotRole, Double>()
        var budget = rules.dailyCap.toDouble()
        var fine = 0
        for (s in stores(level, city, LARDER_ROLES)) {
            if (budget <= 0.0) break
            if (watched(level, s.pos)) continue
            val c = s.container
            var changed = false
            for (slot in 0 until c.containerSize) {
                if (budget <= 0.0) break
                val stack = c.getItem(slot)
                val p = pick(level, stack) ?: continue
                if (!accepts(s.role, p.good)) continue
                // A bowl food is taken only where its bowl can stay in the slot
                if (p.bowl && stack.count > 1) continue
                val gi = p.good.ordinal
                val left = minOf(room[gi] - added[gi], budget)
                if (left < p.units * 0.5) continue
                val n = minOf((stack.count - rules.keepPerSlot).coerceAtLeast(0), ceil(left / p.units).toInt())
                if (n <= 0) continue
                val taken = c.removeItem(slot, n)
                if (taken.isEmpty) continue
                val got = taken.count
                if (p.bowl && c.getItem(slot).isEmpty) c.setItem(slot, ItemStack(Items.BOWL, got))
                val units = got * p.units
                added[gi] += units
                items[gi] += got
                budget -= units
                byRole.merge(s.role, units, Double::plus)
                if (p.dish && p.fine) fine += got
                changed = true
            }
            if (changed) c.setChanged()
        }
        var total = 0.0
        var excise = 0
        var eased = false
        val byGood = LinkedHashMap<Good, Int>()
        for (g in goods) {
            val u = added[g.ordinal]
            if (u <= 0.0) continue
            m.traded(g, u)
            m.tally(Tally.SOLD, g, u)
            total += u
            byGood[g] = u.roundToInt().coerceAtLeast(1)
            excise += ceil(items[g.ordinal] / EXCISE_STACK).toInt() * (if (short[g.ordinal]) 2 else 1)
            if (short[g.ordinal]) eased = true
        }
        excise = excise.coerceAtMost(rules.maxExcise)
        if (total > 0.0) {
            VillageMarkets.changed(level, entry)
            if (eased) Fortunes.note(level, key, Noted.SUPPLIED, listOf(city.founderName), city.founder)
        }
        val top = byRole.maxByOrNull { it.value }?.key
        val summary = if (total > 0.0 && top != null) {
            Component.translatable(KEY_INTAKE_SUPPLIED, top.label, goodsList(byGood))
        } else {
            Component.translatable(KEY_INTAKE_NONE, city.name)
        }
        val report = IntakeReport(total.roundToInt(), excise, summary, fine)
        lastIntake[city.id] = today to report
        return report
    }

    /** "18 Bread, 4 Candles and 2 Coal": the three goods most moved, by name and count. */
    fun goodsList(byGood: Map<Good, Int>): Component {
        val parts = byGood.entries.sortedByDescending { it.value }.take(3).map { (g, n) ->
            Component.translatable(KEY_COUNT, n, Component.translatable(if (n == 1) g.key else g.key + ".many"))
        }
        return when (parts.size) {
            0 -> Component.empty()
            1 -> parts[0]
            2 -> Component.translatable(KEY_LIST_TWO, parts[0], parts[1])
            else -> Component.translatable(KEY_LIST_THREE, parts[0], parts[1], parts[2])
        }
    }

    // ---- The physical laws ----

    /** Meals the market holds, all foods together. */
    fun meals(m: Market): Double = Good.FOODS.sumOf { m.stock(it) * it.food }

    /** Meals the town likes to keep in, all foods together. */
    fun mealTarget(entry: Markets.Entry): Double = Good.FOODS.sumOf { entry.town.target(it) * it.food }

    /** Whether the town under [entry] is going hungry: its market under a third of the meals it keeps, or meals gone without yesterday. */
    fun starving(entry: Markets.Entry): Boolean =
        meals(entry.market) < mealTarget(entry) * 0.35 || (entry.market.hungry.lastOrNull() ?: 0.0) >= 1.0

    /** Ale on tap and on the shelf. */
    fun ale(m: Market): Double = m[Site.TAVERN, Good.ALE] + m.stock(Good.ALE)

    /**
     * The three laws that spend real stock, for [city] today (once a day; a repeat the same day hands back the first report):
     *
     * - FEAST_DAYS: with [FEAST_MEALS] meals in the market (or [FEAST_BREAD] bread and [FEAST_ALE] ale) the feast is held and eats
     *   them: the law's full morale and prosperity, its cost in Marks, and a line in the village's chronicle. Without, no feast,
     *   no cost and no cheer.
     * - HARVEST_TITHE: takes up to [TITHE_MAX] units of surplus (wheat above what the town keeps, then bread and roots above a
     *   reserve of half its meals), a Mark each. On a hungry town it takes nothing and costs [TITHE_ANGER] morale on top of the law's.
     * - WARD_LIGHTING: under [WARD_STRAIN] Aether-Strain and with [WARD_COST] Marks in the treasury, consecrates up to
     *   [WARD_CANDLES] candles into the pool the street lamps burn (up to what the market keeps), for [WARD_COST] Marks.
     *
     * With no market of the village's, the feast and the tithe draw on the larder plots' chests themselves. The Marks are
     * [LawReport.taxDelta], for the day's income.
     */
    fun applyPhysicalLaws(
        level: ServerLevel,
        city: CharterCity,
        bellPos: BlockPos?,
    ): LawReport {
        val today = VillageBoards.day(level)
        lastLaws[city.id]?.let { (day, report) -> if (day == today) return report }
        val laws = city.activeLaws
        if (CivicLaw.FEAST_DAYS !in laws && CivicLaw.HARVEST_TITHE !in laws && CivicLaw.WARD_LIGHTING !in laws) {
            return LawReport().also { lastLaws[city.id] = today to it }
        }
        val entry = bellPos?.let { Markets.find(level, it.asLong()) }
        var morale = 0
        var prosperity = 0
        var tax = 0
        val lines = ArrayList<Component>()
        var feastHeld = false
        var titheAngered = false

        if (CivicLaw.FEAST_DAYS in laws) {
            val feastMeals = if (entry != null) feastFromMarket(level, entry) else feastFromPlots(level, city)
            if (feastMeals > 0) {
                feastHeld = true
                morale += CivicLaw.FEAST_DAYS.moraleDelta
                prosperity += CivicLaw.FEAST_DAYS.prosperityDelta
                tax += CivicLaw.FEAST_DAYS.taxDelta
                lines.add(Component.translatable(KEY_FEAST_HELD, feastMeals))
                LivingCityBridge.noteChronicle(level, bellPos, LivingCityBridge.NOTE_FEAST, city.name)
            } else {
                lines.add(Component.translatable(KEY_FEAST_SHORT))
            }
        }

        if (CivicLaw.HARVEST_TITHE in laws) {
            val hungry = if (entry != null) starving(entry) else plotMeals(level, city) < FEAST_MEALS
            morale += CivicLaw.HARVEST_TITHE.moraleDelta
            if (hungry) {
                titheAngered = true
                morale += TITHE_ANGER
                lines.add(Component.translatable(KEY_TITHE_ANGERED))
            } else {
                val titheMarks = if (entry != null) titheFromMarket(level, entry) else titheFromPlots(level, city)
                if (titheMarks > 0) {
                    prosperity += CivicLaw.HARVEST_TITHE.prosperityDelta
                    tax += titheMarks
                    lines.add(Component.translatable(KEY_TITHE_COLLECTED, titheMarks, titheMarks))
                } else {
                    lines.add(Component.translatable(KEY_TITHE_NONE))
                }
            }
        }

        if (CivicLaw.WARD_LIGHTING in laws) {
            val strain = AetherData.strainAt(level, city.center)
            when {
                strain >= WARD_STRAIN -> {
                    morale += 1
                    lines.add(Component.translatable(KEY_WARD_OVERWHELMED))
                }
                city.treasury + tax < WARD_COST -> {
                    morale += 2
                    lines.add(Component.translatable(KEY_WARD_UNFUNDED))
                }
                else -> {
                    var wardCandles = 0
                    if (entry != null) {
                        val m = entry.market
                        wardCandles = floor(minOf(WARD_CANDLES.toDouble(), entry.town.target(Good.CANDLE) - m.stock(Good.CANDLE))).toInt().coerceAtLeast(0)
                        if (wardCandles > 0) {
                            m.traded(Good.CANDLE, wardCandles.toDouble())
                            m.tally(Tally.MADE, Good.CANDLE, wardCandles.toDouble())
                            VillageMarkets.changed(level, entry)
                        }
                    }
                    tax -= WARD_COST
                    morale += CivicLaw.WARD_LIGHTING.moraleDelta
                    prosperity += CivicLaw.WARD_LIGHTING.prosperityDelta
                    lines.add(Component.translatable(KEY_WARD_LIT, wardCandles, WARD_COST))
                }
            }
        }

        val report = LawReport(feastHeld, titheAngered, morale, prosperity, tax, lines)
        lastLaws[city.id] = today to report
        return report
    }

    /** Takes [amount] of [good] out of the market as the town's own use: the price rises for it. */
    private fun use(m: Market, good: Good, amount: Double) {
        if (amount <= 0.0) return
        val took = -m.traded(good, -amount)
        if (took > 0.0) m.tally(Tally.USED, good, took)
    }

    /** The feast from the market: bread and ale if there are both, else six meals of whatever it holds most of. Meals served, or 0. */
    private fun feastFromMarket(level: ServerLevel, entry: Markets.Entry): Int {
        val m = entry.market
        if (m.stock(Good.BREAD) >= FEAST_BREAD && ale(m) >= FEAST_ALE) {
            use(m, Good.BREAD, FEAST_BREAD.toDouble())
            val tap = m.take(Site.TAVERN, Good.ALE, FEAST_ALE.toDouble())
            if (tap > 0.0) m.tally(Tally.USED, Good.ALE, tap)
            use(m, Good.ALE, FEAST_ALE - tap)
            VillageMarkets.changed(level, entry)
            return FEAST_BREAD + FEAST_ALE
        }
        if (meals(m) < FEAST_MEALS) return 0
        var need = FEAST_MEALS.toDouble()
        for (g in Good.FOODS.sortedByDescending { m.stock(it) * it.food }) {
            if (need <= 1e-6) break
            val take = minOf(m.stock(g), need / g.food)
            if (take <= 0.0) continue
            use(m, g, take)
            need -= take * g.food
        }
        VillageMarkets.changed(level, entry)
        return FEAST_MEALS
    }

    /** The tithe from the market: wheat above what the town keeps, then bread and roots above a reserve. Units taken (a Mark each). */
    private fun titheFromMarket(level: ServerLevel, entry: Markets.Entry): Int {
        val m = entry.market
        var took = 0
        val wheat = floor(m.stock(Good.WHEAT) - entry.town.target(Good.WHEAT)).toInt().coerceIn(0, TITHE_MAX)
        if (wheat > 0) {
            val got = -m.traded(Good.WHEAT, -wheat.toDouble())
            m.tally(Tally.EXPORTED, Good.WHEAT, got)
            took += got.toInt()
        }
        var spare = meals(m) - maxOf(mealTarget(entry) * 0.5, FEAST_MEALS.toDouble())
        for (g in listOf(Good.BREAD, Good.POTATO, Good.CARROT, Good.BEETROOT, Good.APPLE)) {
            if (took >= TITHE_MAX || spare <= 0.0) break
            val n = minOf(TITHE_MAX - took, floor(m.stock(g)).toInt(), floor(spare / g.food).toInt())
            if (n <= 0) continue
            val got = -m.traded(g, -n.toDouble())
            m.tally(Tally.EXPORTED, g, got)
            took += got.toInt()
            spare -= got * g.food
        }
        if (took > 0) VillageMarkets.changed(level, entry)
        return took
    }

    /** Meals in [city]'s larder plots' chests, read and not moved. */
    private fun plotMeals(level: ServerLevel, city: CharterCity): Double =
        countPlotGoods(level, city).entries.sumOf { (g, u) -> u * g.food }

    /**
     * Takes from [city]'s larder plots' chests (of [roles]) goods [filter] allows, up to [maxUnits] units and [maxMeals] meals.
     * Gives units and meals taken. For a city with no market of its own: the feast and the tithe eat the chests themselves.
     */
    private fun drainPlots(
        level: ServerLevel, city: CharterCity, roles: List<PlotRole>, maxUnits: Double, maxMeals: Double, filter: (Good) -> Boolean,
    ): Pair<Double, Double> {
        var units = 0.0
        var meals = 0.0
        for (s in stores(level, city, roles)) {
            if (units >= maxUnits || meals >= maxMeals) break
            if (watched(level, s.pos)) continue
            val c = s.container
            var changed = false
            for (slot in 0 until c.containerSize) {
                if (units >= maxUnits || meals >= maxMeals) break
                val stack = c.getItem(slot)
                val p = pick(level, stack) ?: continue
                if (!accepts(s.role, p.good) || !filter(p.good)) continue
                if (p.bowl && stack.count > 1) continue
                val perMeal = p.units * p.good.food
                val byUnits = ceil((maxUnits - units) / p.units).toInt()
                val byMeals = if (perMeal > 0.0) ceil((maxMeals - meals) / perMeal).toInt() else byUnits
                val n = minOf(stack.count, byUnits, byMeals)
                if (n <= 0) continue
                val taken = c.removeItem(slot, n)
                if (taken.isEmpty) continue
                if (p.bowl && c.getItem(slot).isEmpty) c.setItem(slot, ItemStack(Items.BOWL, taken.count))
                units += taken.count * p.units
                meals += taken.count * perMeal
                changed = true
            }
            if (changed) c.setChanged()
        }
        return units to meals
    }

    /** The feast from the chests: six meals from the tavern, bakery and granary. Meals served, or 0 (nothing is taken without six). */
    private fun feastFromPlots(level: ServerLevel, city: CharterCity): Int {
        if (plotMeals(level, city) < FEAST_MEALS) return 0
        val (_, meals) = drainPlots(
            level, city, listOf(PlotRole.TAVERN, PlotRole.BAKERY, PlotRole.GRANARY, PlotRole.FARMHOUSE, PlotRole.MARKET_STALL),
            Double.MAX_VALUE, FEAST_MEALS.toDouble(),
        ) { it in FOOD_GOODS }
        return if (meals > 0.0) FEAST_MEALS else 0
    }

    /** The tithe from the chests: up to [TITHE_MAX] units of grain, bread and roots from the granary and farmhouses, above a reserve. */
    private fun titheFromPlots(level: ServerLevel, city: CharterCity): Int {
        val held = countPlotGoods(level, city)
        val wheat = held[Good.WHEAT] ?: 0.0
        val spareMeals = held.entries.sumOf { (g, u) -> u * g.food } - FEAST_MEALS * 2
        val can = minOf(TITHE_MAX.toDouble(), wheat + spareMeals.coerceAtLeast(0.0))
        if (can < 1.0) return 0
        val tithed = setOf(Good.WHEAT, Good.BREAD, Good.POTATO, Good.CARROT, Good.BEETROOT, Good.APPLE)
        val (units, _) = drainPlots(
            level, city, listOf(PlotRole.GRANARY, PlotRole.FARMHOUSE), floor(can), Double.MAX_VALUE,
        ) { it in tithed }
        return floor(units).toInt().coerceIn(0, TITHE_MAX)
    }

    // ---- A player's own delivery ----

    /**
     * [player] gives the town market the stack in their main hand (food, a Hearthcraft dish, candles, coal, iron, wool...): as
     * much of it as takes the market up to twice what it likes to keep, a bowl given back for a bowl food. Pays the treasury its
     * excise at once (a Mark per [EXCISE_STACK] items, two while the market was short, four at most) and, where the town was short
     * of the good, notes the player's supply in its fortunes. For the Charter Desk or a command; [player] must stand in [city].
     */
    fun depositHeldItemToMarket(level: ServerLevel, player: ServerPlayer, city: CharterCity, bellPos: BlockPos?): CivicLegitimacy.Verdict {
        if (!city.contains(player.blockPosition())) {
            return CivicLegitimacy.Verdict(false, Component.translatable(KEY_DEPOSIT_NOT_IN_CITY, city.name))
        }
        val stack = player.getItemInHand(InteractionHand.MAIN_HAND)
        if (stack.isEmpty) return CivicLegitimacy.Verdict(false, Component.translatable(KEY_DEPOSIT_EMPTY))
        val noMarket = CivicLegitimacy.Verdict(false, Component.translatable(KEY_DEPOSIT_NO_MARKET, city.name))
        val key = bellPos?.asLong() ?: return noMarket
        val entry = Markets.find(level, key) ?: return noMarket
        if (Dishes.kindOf(stack) != null && Dishes.stage(level, stack) == Stage.GONE) {
            return CivicLegitimacy.Verdict(false, Component.translatable(KEY_DEPOSIT_SPOILED, stack.hoverName))
        }
        val p = pick(level, stack)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable(KEY_DEPOSIT_NOT_WANTED, stack.hoverName))
        val m = entry.market
        val target = entry.town.target(p.good)
        val wasShort = m.stock(p.good) < target * 0.5
        val room = target * 2.0 - m.stock(p.good)
        val n = minOf(stack.count, floor(room / p.units).toInt())
        if (n <= 0) {
            return CivicLegitimacy.Verdict(false, Component.translatable(KEY_DEPOSIT_FULL, Component.translatable(p.good.key + ".many")))
        }
        val name = stack.hoverName.copy()
        stack.shrink(n)
        if (p.bowl) Trading.give(player, Items.BOWL, n)
        val units = n * p.units
        m.traded(p.good, units)
        m.tally(Tally.SOLD, p.good, units)
        VillageMarkets.changed(level, entry)
        val marks = (ceil(n / EXCISE_STACK).toInt() * (if (wasShort) 2 else 1)).coerceAtMost(4)
        city.treasury += marks
        Empires.get(level).changed()
        if (wasShort) Fortunes.note(level, key, Noted.SUPPLIED, listOf(player.name.string), player.uuid)
        return CivicLegitimacy.Verdict(true, Component.translatable(KEY_DEPOSIT_DONE, n, name, city.name, marks))
    }
}
