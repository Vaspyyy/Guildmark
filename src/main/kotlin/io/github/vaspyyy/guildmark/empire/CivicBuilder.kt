package io.github.vaspyyy.guildmark.empire

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.townsfolk.TownRole
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.level.levelgen.Heightmap

/**
 * A commissioned building going up inside a [CharterCity]: [template] on the lot whose north-west corner (at standing height) is
 * [origin], its front toward [facing]. [stepIndex] of [totalSteps] steps of its [Blueprint] are done; what was delivered for it
 * is kept apart, in its [SiteLedger] ([BuildStockpile]).
 */
data class BuildSite(
    val id: Int,
    val template: ArchTemplate,
    val origin: BlockPos,
    val facing: Direction,
    var stepIndex: Int = 0,
    /** Synced from the blueprint each pass, so a site begun on an older drawing takes the new one's length. */
    var totalSteps: Int = 0,
    val startedDay: Long = 0L,
) {
    val progressPercent: Int get() = if (totalSteps <= 0) 100 else ((stepIndex * 100) / totalSteps).coerceIn(0, 100)

    /** The lot's extent along x and z (the template turned to face [facing]). */
    val spanX: Int get() = template.spanX(facing)
    val spanZ: Int get() = template.spanZ(facing)

    /**
     * Whether [pos] is inside the lot or right beside it (a block round it, two under it, one over its roof): the builders' ground,
     * whose containers no larder reads and on which no bell post is raised.
     */
    fun takesIn(pos: BlockPos): Boolean =
        pos.x >= origin.x - 1 && pos.x <= origin.x + spanX &&
            pos.z >= origin.z - 1 && pos.z <= origin.z + spanZ &&
            pos.y >= origin.y - 2 && pos.y <= origin.y + template.height + 1

    companion object {
        val CODEC: Codec<BuildSite> = RecordCodecBuilder.create { i ->
            i.group(
                Codec.INT.fieldOf("id").forGetter(BuildSite::id),
                Codec.STRING.optionalFieldOf("template", "townhouse").forGetter { it.template.id },
                BlockPos.CODEC.fieldOf("origin").forGetter(BuildSite::origin),
                Codec.INT.optionalFieldOf("facing", Direction.SOUTH.get2DDataValue()).forGetter { it.facing.get2DDataValue() },
                Codec.INT.optionalFieldOf("step", 0).forGetter(BuildSite::stepIndex),
                Codec.INT.optionalFieldOf("total", 0).forGetter(BuildSite::totalSteps),
                Codec.LONG.optionalFieldOf("started_day", 0L).forGetter(BuildSite::startedDay),
            ).apply(i) { id, tmpl, origin, facing, step, total, day ->
                BuildSite(
                    // ArchTemplate.byId knows every old CivicTemplate id ("granary" is the barn now)
                    id, ArchTemplate.byId(tmpl) ?: ArchTemplate.TOWNHOUSE, origin,
                    Direction.from2DDataValue(facing), step.coerceAtLeast(0), total.coerceAtLeast(0), day,
                )
            }
        }
    }
}

/**
 * The city's builders: a founder commissions one of the [ArchTemplate]s from the Charter Desk (or `/empire build <template>`), the
 * town stakes a community cottage itself ([commissionAuto], from [OrganicGrowth]); either way the lot is checked, the labour fee
 * paid from the treasury, the worksite marked out with its Works Supply Barrel ([BuildStockpile.setupWorksite]) and a foreman of
 * the town's own sent to it. The building then goes up course by course ([CivicArchitecture.advance]) as fast as real materials
 * arrive in the barrel, and once finished becomes a protected [RecognizedPlot] with its townsfolk living in it.
 */
object CivicBuilder {
    private const val TICK_EVERY = 5

    /** Blocks that really change the world per pass of a site. */
    private const val BLOCKS_PER_PULSE = 2

    /** Commissions [template] in front of [player] inside their [CharterCity]. A creative player pays nothing and brings nothing. */
    fun commission(level: ServerLevel, player: ServerPlayer, template: ArchTemplate): CivicLegitimacy.Verdict {
        val pos = player.blockPosition()
        val city = Empires.peek(level)?.at(pos)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        val place = CivicArchitecture.placementInFront(level, pos, player.direction, template)
        return start(level, city, template, place.origin, place.facing, creative = player.isCreative)
    }

    /**
     * [player] calls off the site of their city nearest them (its lot's middle within [CANCEL_REACH] blocks): the builders down
     * tools, what was delivered but not yet built in goes back into the Supply Barrel as plain materials, the stakes come down
     * ([BuildStockpile.cleanupWorksite]) and the city has the slot free again. What already stands stays; the labour fee is spent.
     */
    fun cancel(level: ServerLevel, player: ServerPlayer): CivicLegitimacy.Verdict {
        val pos = player.blockPosition()
        val city = Empires.peek(level)?.at(pos)
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_in_city"))
        if (city.founder != player.uuid && !player.isCreative) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.not_founder", city.name))
        }
        fun middle(s: BuildSite) = s.origin.offset(s.spanX / 2, 0, s.spanZ / 2)
        val site = city.buildSites.minByOrNull { middle(it).distSqr(pos) }?.takeIf { middle(it).distSqr(pos) <= CANCEL_REACH * CANCEL_REACH }
            ?: return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.build.cancel_none"))
        val bp = CivicArchitecture.blueprint(level, site.origin, site.facing, site.template, CivicArchitecture.seedFor(city.id, site.id))
        val progress = if (bp.size == 0) 1.0 else site.stepIndex.toDouble() / bp.size
        BuildStockpile.ledger(level, city.id, site.id)?.let { BuildStockpile.cleanupWorksite(level, it, progress, bp.toppingPos) }
        city.buildSites.remove(site)
        CityStreetLife.reportSupplyWait(city.id, site.id, null, null)
        Empires.get(level).changed()
        level.playSound(null, site.origin, SoundEvents.WOOD_BREAK, SoundSource.BLOCKS, 0.8f, 0.9f)
        return CivicLegitimacy.Verdict(true, Component.translatable("message.guildmark.empire.build.cancelled", site.template.label, city.name))
    }

    /** How near a site's middle a founder must stand to call it off. */
    private const val CANCEL_REACH = 24.0

    /** The town commissions [template] itself on [origin] facing [facing] (a community cottage), paying the labour from its treasury. */
    fun commissionAuto(level: ServerLevel, city: CharterCity, template: ArchTemplate, origin: BlockPos, facing: Direction): CivicLegitimacy.Verdict =
        start(level, city, template, origin, facing, creative = false)

    /**
     * Checks [template]'s era, the site queue, the treasury and the lot, then begins the work: the fee paid (not by a [creative]
     * commission, whose site needs no materials either), the [BuildSite] and its ledger made, the Supply Barrel and stakes set
     * out, and the foreman sent. The verdict says what to bring and where.
     */
    private fun start(level: ServerLevel, city: CharterCity, template: ArchTemplate, origin: BlockPos, facing: Direction, creative: Boolean): CivicLegitimacy.Verdict {
        CivicArchitecture.checkEra(city, template)?.let { return CivicLegitimacy.Verdict(false, it) }
        if (city.buildSites.size >= OrganicGrowth.MAX_SITES) {
            return CivicLegitimacy.Verdict(false, Component.translatable("message.guildmark.empire.build.queue_full"))
        }
        if (!creative && city.treasury < template.labourFee) {
            return CivicLegitimacy.Verdict(
                false,
                Component.translatable("message.guildmark.empire.build.need_treasury", template.label, template.labourFee, city.treasury),
            )
        }
        val ground = CivicArchitecture.checkSiteFootprint(level, city, origin, template, facing)
        if (!ground.ok) {
            // Show where: a puff over whatever is in the way
            ground.conflict?.let { level.sendParticles(ParticleTypes.ANGRY_VILLAGER, it.x + 0.5, it.y + 1.2, it.z + 0.5, 6, 0.3, 0.3, 0.3, 0.0) }
            return CivicLegitimacy.Verdict(false, ground.message)
        }

        if (!creative) city.treasury -= template.labourFee
        val id = city.nextBuildId++
        val bp = CivicArchitecture.blueprint(level, origin, facing, template, CivicArchitecture.seedFor(city.id, id))
        city.buildSites.add(BuildSite(id, template, origin, facing, 0, bp.size, VillageBoards.day(level)))
        Empires.get(level).changed()
        val ledger = BuildStockpile.setupWorksite(level, city, id, template, origin, facing, template.width, template.depth, creative, bp.occupied)

        // The foreman: one of the town's own, whose work is the lot (CityStreetLife finds them by it)
        LivingCityBridge.spawnTownsperson(level, city, foremanSpot(level, ledger), TownRole.SMITH, work = origin)
        level.playSound(null, origin, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1.0f, 0.9f)

        if (creative) {
            // Nothing to bring: the builders lay the foundation at once
            val message = Component.translatable("message.guildmark.empire.build.started", template.label, city.name, 0)
                .append(" ").append(Component.translatable("message.guildmark.empire.stockpile.free_creative"))
            return CivicLegitimacy.Verdict(true, message)
        }
        val message = Component.translatable(
            "message.guildmark.empire.stockpile.started", template.label, city.name, template.labourFee, BuildStockpile.unitsLine(ledger.required),
        )
        if (BuildStockpile.hasBarrel(level, ledger)) {
            val b = ledger.barrelPos
            message.append(" ").append(Component.translatable("message.guildmark.empire.stockpile.barrel_placed", b.x, b.y, b.z))
        }
        return CivicLegitimacy.Verdict(true, message)
    }

    /** Open ground beside the worksite's corner for the foreman to stand on: never the barrel or a stake. */
    private fun foremanSpot(level: ServerLevel, ledger: SiteLedger): BlockPos {
        val o = ledger.origin
        val keep = ledger.keepOut.toSet()
        for ((dx, dz) in listOf(-1 to -2, -2 to -1, 0 to -2, -2 to 0, -1 to -1)) {
            val spot = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos(o.x + dx, o.y, o.z + dz))
            if (spot !in keep && spot.below() !in keep && kotlin.math.abs(spot.y - o.y) <= 3) return spot
        }
        return o.offset(-1, 0, -1)
    }

    /** Server tick: every loaded construction site lays its next courses as its materials allow. */
    fun tick(server: MinecraftServer) {
        if (server.tickCount % TICK_EVERY != 2 || !Empire.enabled()) return
        val level = server.overworld()
        val store = Empires.peek(level) ?: return
        var dirty = false
        for (city in store.cities) {
            if (city.buildSites.isEmpty()) continue
            val finished = ArrayList<Pair<BuildSite, Blueprint>>()
            for (site in city.buildSites) {
                if (!level.isLoaded(site.origin)) continue
                val bp = CivicArchitecture.blueprint(level, site.origin, site.facing, site.template, CivicArchitecture.seedFor(city.id, site.id))
                var ledger = BuildStockpile.ledger(level, city.id, site.id)
                if (ledger == null) {
                    // Begun before the Supply Barrels: its labour was paid in full then, so it needs nothing more, and it starts over
                    // on the new drawing
                    ledger = BuildStockpile.setupWorksite(
                        level, city, site.id, site.template, site.origin, site.facing, site.template.width, site.template.depth, true, bp.occupied,
                    )
                    site.stepIndex = 0
                    dirty = true
                }
                if (site.totalSteps != bp.size) {
                    site.totalSteps = bp.size
                    dirty = true
                }
                // The gate draws from the barrel itself when short (BuildStockpile.consumeForStep), and says what it waits on
                var missing: MaterialKind? = null
                val r = CivicArchitecture.advance(level, bp, site.stepIndex, BLOCKS_PER_PULSE, ledger.keepOut) { i ->
                    missing = BuildStockpile.consumeForStep(level, ledger, bp.curve, i)
                    missing == null
                }
                if (r.next != site.stepIndex) {
                    site.stepIndex = r.next
                    dirty = true
                }
                val waitingOn = if (r.waiting) missing?.id else null
                val barrel = ledger.barrelPos.takeIf { waitingOn != null && BuildStockpile.hasBarrel(level, ledger) }
                CityStreetLife.reportSupplyWait(city.id, site.id, waitingOn, barrel)
                // A gap left for something a player keeps (the barrel and stakes are the site's own, and kept clear on purpose)
                r.blocked?.takeIf { it !in ledger.keepOut }?.let { b ->
                    level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
                        Component.translatable("message.guildmark.empire.stockpile.blocked", b.x, b.y, b.z).withStyle(ChatFormatting.GRAY),
                    )
                }
                r.toppedAt?.let { CivicArchitecture.celebrateTopping(level, it, site.template, city) }
                if (site.stepIndex >= bp.size) finished.add(site to bp)
            }
            for ((done, bp) in finished) {
                city.buildSites.remove(done)
                completeSite(level, city, done, bp)
                dirty = true
            }
        }
        if (dirty) store.changed()
    }

    /**
     * [site] is finished: its building becomes a protected plot of [bp]'s whole extent, the townsfolk it houses move in as the
     * town's own residents (one of its trade where the drawing houses nobody), the worksite is taken down, the street gathers to
     * cheer, and the census counts the town again so its new beds and stations are its people's at once.
     */
    private fun completeSite(level: ServerLevel, city: CharterCity, site: BuildSite, bp: Blueprint) {
        val t = site.template
        val centerPos = site.origin.offset(site.spanX / 2, 0, site.spanZ / 2)
        val plot = RecognizedPlot(
            id = city.nextPlotId,
            name = "${city.name} ${t.label.string} #${city.nextPlotId}",
            role = t.role,
            minPos = bp.minPos,
            maxPos = bp.maxPos,
            anchor = centerPos,
            surveyedDay = VillageBoards.day(level),
            protectedPlot = true,
        )
        city.nextPlotId++
        city.plots.add(plot)
        val folk = CivicArchitecture.spawnResidents(level, bp, city).ifEmpty {
            listOfNotNull(LivingCityBridge.spawnTownsperson(level, city, centerPos, t.role.workerRole, work = centerPos)?.uuid)
        }
        plot.workerUuid = folk.firstOrNull()
        CivicArchitecture.releaseAnimals(level, bp)

        BuildStockpile.ledger(level, city.id, site.id)?.let { BuildStockpile.cleanupWorksite(level, it, 1.0, bp.toppingPos) }
        CityStreetLife.reportSupplyWait(city.id, site.id, null, null)
        CityStreetLife.triggerToppingOut(level, city, centerPos, t.label)
        LivingCityBridge.triggerRecount(level, city.bellPos, city.founder)
        LivingCityBridge.noteChronicle(level, city.bellPos, LivingCityBridge.NOTE_BUILT, t.label.string)

        level.playSound(null, centerPos, SoundEvents.VILLAGER_CELEBRATE, SoundSource.BLOCKS, 0.9f, 1.0f)
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, centerPos.x + 0.5, centerPos.y + 2.0, centerPos.z + 0.5, 20, 2.0, 1.0, 2.0, 0.05)
        level.server.playerList.getPlayer(city.founder)?.sendSystemMessage(
            Component.translatable("message.guildmark.empire.build.finished", t.label, city.name).withStyle(ChatFormatting.GOLD),
        )
    }
}
