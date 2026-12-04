package io.github.vaspyyy.guildmark.empire

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.guild.TownControl
import io.github.vaspyyy.guildmark.registry.ModItems
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level

/**
 * Player commands (`/empire ...`) and op/test commands (`/guildmark empire ...`) for the Empire Spine.
 */
object EmpireCommand {
    fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
        // ---- Player-facing /empire suite ----
        dispatcher.register(
            Commands.literal("empire")
                .executes { status(it.source) }
                .then(Commands.literal("status").executes { status(it.source) })
                .then(Commands.literal("paths").executes { paths(it.source) })
                .then(
                    Commands.literal("petition")
                        .then(
                            Commands.argument("name", StringArgumentType.string())
                                .executes { petition(it.source, StringArgumentType.getString(it, "name"), null) }
                                .then(
                                    Commands.argument("path", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(CharterPath.entries.map { it.id }, b) }
                                        .executes {
                                            petition(
                                                it.source,
                                                StringArgumentType.getString(it, "name"),
                                                CharterPath.byId(StringArgumentType.getString(it, "path")),
                                            )
                                        },
                                ),
                        ),
                )
                .then(
                    Commands.literal("plot")
                        .then(
                            Commands.literal("survey")
                                .executes { surveyPlot(it.source, "", null) }
                                .then(
                                    Commands.argument("name", StringArgumentType.string())
                                        .executes { surveyPlot(it.source, StringArgumentType.getString(it, "name"), null) }
                                        .then(
                                            Commands.argument("role", StringArgumentType.word())
                                                .suggests { _, b -> SharedSuggestionProvider.suggest(PlotRole.entries.map { it.id }, b) }
                                                .executes {
                                                    surveyPlot(
                                                        it.source,
                                                        StringArgumentType.getString(it, "name"),
                                                        PlotRole.byId(StringArgumentType.getString(it, "role")),
                                                    )
                                                },
                                        ),
                                ),
                        )
                        .then(Commands.literal("list").executes { listPlots(it.source) })
                        .then(
                            Commands.literal("remove")
                                .then(
                                    Commands.argument("id", IntegerArgumentType.integer(1))
                                        .executes { removePlot(it.source, IntegerArgumentType.getInteger(it, "id")) },
                                ),
                        ),
                )
                .then(
                    Commands.literal("district")
                        .then(
                            Commands.literal("add")
                                .then(
                                    Commands.argument("kind", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(DistrictKind.entries.map { it.id }, b) }
                                        .executes { addDistrict(it.source, StringArgumentType.getString(it, "kind"), 20) }
                                        .then(
                                            Commands.argument("radius", IntegerArgumentType.integer(8, 48))
                                                .executes {
                                                    addDistrict(
                                                        it.source,
                                                        StringArgumentType.getString(it, "kind"),
                                                        IntegerArgumentType.getInteger(it, "radius"),
                                                    )
                                                },
                                        ),
                                ),
                        )
                        .then(Commands.literal("list").executes { listDistricts(it.source) }),
                )
                .then(
                    Commands.literal("law")
                        .then(Commands.literal("list").executes { listLaws(it.source) })
                        .then(
                            Commands.literal("enact")
                                .then(
                                    Commands.argument("law", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(CivicLaw.entries.map { it.id }, b) }
                                        .executes { setLaw(it.source, StringArgumentType.getString(it, "law"), true) },
                                ),
                        )
                        .then(
                            Commands.literal("repeal")
                                .then(
                                    Commands.argument("law", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(CivicLaw.entries.map { it.id }, b) }
                                        .executes { setLaw(it.source, StringArgumentType.getString(it, "law"), false) },
                                ),
                        ),
                )
                .then(
                    Commands.literal("steward")
                        .then(
                            Commands.literal("appoint")
                                .then(
                                    Commands.argument("name", StringArgumentType.string())
                                        .then(
                                            Commands.argument("office", StringArgumentType.word())
                                                .suggests { _, b -> SharedSuggestionProvider.suggest(StewardOffice.entries.map { it.id }, b) }
                                                .executes {
                                                    appointSteward(
                                                        it.source,
                                                        StringArgumentType.getString(it, "name"),
                                                        StringArgumentType.getString(it, "office"),
                                                    )
                                                },
                                        ),
                                ),
                        ),
                )
                .then(
                    Commands.literal("treasury")
                        .executes { showTreasury(it.source) }
                        .then(
                            Commands.literal("deposit")
                                .then(
                                    Commands.argument("amount", IntegerArgumentType.integer(1, 10000))
                                        .executes { depositTreasury(it.source, IntegerArgumentType.getInteger(it, "amount")) },
                                ),
                        )
                        .then(
                            Commands.literal("withdraw")
                                .then(
                                    Commands.argument("amount", IntegerArgumentType.integer(1, 10000))
                                        .executes { withdrawTreasury(it.source, IntegerArgumentType.getInteger(it, "amount")) },
                                ),
                        ),
                )
                .then(Commands.literal("elevate").executes { elevate(it.source) })
                .then(Commands.literal("era").executes { advanceEra(it.source) })
                .then(Commands.literal("aether").executes { inspectAether(it.source) })
                .then(Commands.literal("ley").executes { inspectLey(it.source) })
                .then(
                    Commands.literal("rail")
                        .then(Commands.literal("list").executes { listRail(it.source) })
                        .then(
                            Commands.literal("link")
                                .then(
                                    Commands.argument("station", StringArgumentType.string())
                                        .executes { linkRail(it.source, StringArgumentType.getString(it, "station")) },
                                ),
                        ),
                )
                .then(
                    Commands.literal("diplomacy")
                        .executes { diplomacyStatus(it.source) }
                        .then(Commands.literal("status").executes { diplomacyStatus(it.source) })
                        .then(
                            Commands.literal("treaty")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { dipTreaty(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        )
                        .then(
                            Commands.literal("alliance")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { dipAlliance(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        )
                        .then(
                            Commands.literal("tribute")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .then(
                                            Commands.argument("marks", IntegerArgumentType.integer(10, 500))
                                                .executes {
                                                    dipTribute(
                                                        it.source,
                                                        StringArgumentType.getString(it, "power"),
                                                        IntegerArgumentType.getInteger(it, "marks"),
                                                    )
                                                },
                                        ),
                                ),
                        )
                        .then(
                            Commands.literal("embargo")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { dipEmbargo(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        )
                        .then(
                            Commands.literal("import")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { dipImport(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        ),
                )
                .then(
                    Commands.literal("war")
                        .executes { openWarTable(it.source) }
                        .then(Commands.literal("table").executes { openWarTable(it.source) })
                        .then(
                            Commands.literal("declare")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { warDeclare(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        )
                        .then(
                            Commands.literal("peace")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { warPeace(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        )
                        .then(
                            Commands.literal("raise")
                                .then(
                                    Commands.argument("regiment", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RegimentKind.entries.map { it.id }, b) }
                                        .executes { warRaise(it.source, StringArgumentType.getString(it, "regiment")) },
                                ),
                        )
                        .then(
                            Commands.literal("assault")
                                .then(
                                    Commands.argument("power", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.war.RivalDoctrine.entries.map { it.id }, b) }
                                        .executes { warAssault(it.source, StringArgumentType.getString(it, "power")) },
                                ),
                        )
                        .then(Commands.literal("repair").executes { warRepair(it.source) }),
                )
                .then(
                    Commands.literal("abyss")
                        .executes { abyssStatus(it.source) }
                        .then(Commands.literal("status").executes { abyssStatus(it.source) })
                        .then(
                            Commands.literal("delve")
                                .then(
                                    Commands.argument("layer", IntegerArgumentType.integer(1, 5))
                                        .executes { abyssDelve(it.source, IntegerArgumentType.getInteger(it, "layer")) },
                                ),
                        )
                        .then(
                            Commands.literal("fob")
                                .then(
                                    Commands.argument("layer", IntegerArgumentType.integer(1, 5))
                                        .executes { abyssFob(it.source, IntegerArgumentType.getInteger(it, "layer")) },
                                ),
                        )
                        .then(
                            Commands.literal("dispatch")
                                .then(
                                    Commands.argument("layer", IntegerArgumentType.integer(1, 5))
                                        .executes { abyssDispatch(it.source, IntegerArgumentType.getInteger(it, "layer")) },
                                ),
                        )
                        .then(Commands.literal("collect").executes { abyssCollect(it.source) }),
                )
                .then(
                    Commands.literal("frontier")
                        .then(
                            Commands.literal("dispatch")
                                .executes { frontierDispatch(it.source, 1) }
                                .then(
                                    Commands.argument("tier", IntegerArgumentType.integer(1, 3))
                                        .executes { frontierDispatch(it.source, IntegerArgumentType.getInteger(it, "tier")) },
                                ),
                        ),
                )
                .then(
                    Commands.literal("wonder")
                        .executes { wonderStatus(it.source) }
                        .then(Commands.literal("status").executes { wonderStatus(it.source) })
                        .then(
                            Commands.literal("build")
                                .then(
                                    Commands.argument("kind", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(io.github.vaspyyy.guildmark.wonder.WonderKind.entries.map { it.id }, b) }
                                        .executes { wonderBuild(it.source, StringArgumentType.getString(it, "kind")) },
                                ),
                        ),
                )
                .then(
                    Commands.literal("rift")
                        .executes { riftList(it.source) }
                        .then(Commands.literal("list").executes { riftList(it.source) })
                        .then(
                            Commands.literal("link")
                                .then(
                                    Commands.argument("gate", StringArgumentType.string())
                                        .executes { riftLink(it.source, StringArgumentType.getString(it, "gate")) },
                                ),
                        ),
                )
                .then(Commands.literal("grid").executes { gridStatus(it.source) })
                .then(
                    Commands.literal("crisis")
                        .executes { crisisStatus(it.source) }
                        .then(Commands.literal("status").executes { crisisStatus(it.source) })
                        .then(Commands.literal("trigger").executes { crisisTrigger(it.source) })
                        .then(Commands.literal("rally").executes { crisisRally(it.source) }),
                )
                .then(Commands.literal("ledger").executes { openLedger(it.source) })
                .then(Commands.literal("soil").executes { inspectSoil(it.source) })
                .then(Commands.literal("deliver").executes { deliver(it.source) })
                .then(
                    Commands.literal("build")
                        .then(Commands.literal("cancel").executes { cancelBuild(it.source) })
                        .then(
                            Commands.argument("template", StringArgumentType.word())
                                .suggests { _, b -> SharedSuggestionProvider.suggest(ArchTemplate.entries.map { it.id }, b) }
                                .executes { commissionBuild(it.source, StringArgumentType.getString(it, "template")) },
                        ),
                ),
        )

        // ---- Op/testing /guildmark empire suite ----
        dispatcher.register(
            Commands.literal("guildmark")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(
                    Commands.literal("empire")
                        .then(
                            Commands.literal("grant")
                                .then(
                                    Commands.argument("name", StringArgumentType.string())
                                        .executes { opGrant(it.source, StringArgumentType.getString(it, "name")) },
                                ),
                        )
                        .then(Commands.literal("approve").executes { opApprove(it.source) })
                        .then(Commands.literal("morning").executes { opMorning(it.source) })
                        .then(Commands.literal("tickday").executes { opTickDay(it.source) })
                        .then(
                            Commands.literal("settier")
                                .then(
                                    Commands.argument("tier", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(CityTier.entries.map { it.id }, b) }
                                        .executes { opSetTier(it.source, StringArgumentType.getString(it, "tier")) },
                                ),
                        )
                        .then(
                            Commands.literal("setera")
                                .then(
                                    Commands.argument("era", StringArgumentType.word())
                                        .suggests { _, b -> SharedSuggestionProvider.suggest(Era.entries.map { it.id }, b) }
                                        .executes { opSetEra(it.source, StringArgumentType.getString(it, "era")) },
                                ),
                        )
                        .then(
                            Commands.literal("aether")
                                .then(
                                    Commands.argument("delta", IntegerArgumentType.integer(-100, 100))
                                        .executes { opAddAether(it.source, IntegerArgumentType.getInteger(it, "delta")) },
                                ),
                        ),
                ),
        )
    }

    private fun activeCity(player: ServerPlayer): CharterCity? {
        val level = player.level()
        val store = Empires.peek(level) ?: return null
        return store.at(player.blockPosition()) ?: store.ownedBy(player.uuid).firstOrNull()
    }

    private fun status(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val level = source.level
        val store = Empires.peek(level)
        val here = store?.at(player.blockPosition())
        val owned = store?.ownedBy(player.uuid) ?: listOf()
        val pending = store?.applicationsOf(player.uuid) ?: listOf()

        if (here == null && owned.isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.guildmark.empire.no_cities").withStyle(ChatFormatting.GOLD))
            for (app in pending) {
                player.sendSystemMessage(
                    Component.translatable("message.guildmark.empire.pending_line", app.proposedName, app.path.label, app.reviewReadyDay)
                        .withStyle(ChatFormatting.YELLOW),
                )
            }
            return paths(source)
        }

        val city = here ?: owned.first()
        player.sendSystemMessage(
            Component.translatable("message.guildmark.empire.header", city.name, city.tier.label, city.era.label)
                .withStyle(ChatFormatting.GOLD),
        )
        player.sendSystemMessage(
            Component.translatable(
                "message.guildmark.empire.stats",
                city.founderName, city.tier.founderTitle, city.treasury, city.dailyTaxIncome,
                city.morale, city.prosperity, city.populationCapacity(),
            ).withStyle(ChatFormatting.GRAY),
        )
        player.sendSystemMessage(
            Component.translatable(
                "message.guildmark.empire.counts",
                city.plots.size, city.districts.size, city.activeLaws.size, city.stewards.size, city.radius,
            ).withStyle(ChatFormatting.GRAY),
        )
        if (city.activeLaws.isNotEmpty()) {
            val names = city.activeLaws.joinToString(", ") { it.label.string }
            player.sendSystemMessage(Component.translatable("message.guildmark.empire.laws_active", names).withStyle(ChatFormatting.AQUA))
        }
        if (city.stewards.isNotEmpty()) {
            val names = city.stewards.joinToString(", ") { "${it.name} (${it.office.label.string})" }
            player.sendSystemMessage(Component.translatable("message.guildmark.empire.stewards_active", names).withStyle(ChatFormatting.GREEN))
        }
        // How the city really stands: its bell's folk and beds, its larder and stores, its times, the Aether and the works' wants
        val waiting = BuildStockpile.missingSummary(level, city.id)
        val pulse = LivingCityBridge.samplePulse(level, city, city.bellPos)
            .copy(waitingBuildMaterials = waiting.isNotEmpty(), waitingSummary = waiting)
        for (line in LivingCityBridge.pulseLines(pulse)) player.sendSystemMessage(line.copy().withStyle(ChatFormatting.GRAY))
        return 1
    }

    private fun paths(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val level = source.level
        player.sendSystemMessage(
            Component.translatable("message.guildmark.empire.paths_header", CivicLegitimacy.CHARTER_FEE)
                .withStyle(ChatFormatting.GOLD),
        )
        for (p in CivicLegitimacy.evaluate(level, player)) {
            val mark = if (p.qualified) Component.literal("[OK] ").withStyle(ChatFormatting.GREEN)
            else Component.literal("[..] ").withStyle(ChatFormatting.DARK_GRAY)
            player.sendSystemMessage(mark.append(p.path.label.copy().withStyle(ChatFormatting.YELLOW)).append(": ").append(p.summary))
        }
        val site = CivicLegitimacy.findSite(level, player)
        val siteLine = if (site != null) {
            Component.translatable("message.guildmark.empire.site_ready", site.origin.id).withStyle(ChatFormatting.GREEN)
        } else {
            Component.translatable("message.guildmark.empire.site_missing").withStyle(ChatFormatting.GRAY)
        }
        player.sendSystemMessage(siteLine)
        return 1
    }

    private fun petition(source: CommandSourceStack, name: String, path: CharterPath?): Int {
        val player = source.playerOrException
        val verdict = CivicLegitimacy.petition(source.level, player, name, path)
        if (verdict.ok) {
            source.sendSuccess({ verdict.message.copy().withStyle(ChatFormatting.GOLD) }, false)
            return 1
        }
        source.sendFailure(verdict.message)
        return 0
    }

    private fun surveyPlot(source: CommandSourceStack, name: String, role: PlotRole?): Int {
        val player = source.playerOrException
        val result = PlotSurveyor.survey(source.level, player, name, role)
        if (result.ok) {
            source.sendSuccess({ result.message.copy().withStyle(ChatFormatting.GREEN) }, false)
            return 1
        }
        source.sendFailure(result.message)
        return 0
    }

    private fun listPlots(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.plots.isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.guildmark.empire.plots_empty", city.name).withStyle(ChatFormatting.GRAY))
            return 1
        }
        player.sendSystemMessage(Component.translatable("message.guildmark.empire.plots_header", city.name, city.plots.size).withStyle(ChatFormatting.GOLD))
        for (p in city.plots) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.empire.plot_line", p.id, p.name, p.role.label, p.role.dailyMarks)
                    .withStyle(ChatFormatting.GRAY),
            )
        }
        return 1
    }

    private fun removePlot(source: CommandSourceStack, id: Int): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null || (city.founder != player.uuid && !player.isCreative)) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (!city.plots.removeIf { it.id == id }) {
            source.sendFailure(Component.translatable("message.guildmark.empire.plot_not_found", id))
            return 0
        }
        Empires.get(source.level).changed()
        source.sendSuccess({ Component.translatable("message.guildmark.empire.plot_removed", id) }, false)
        return 1
    }

    private fun addDistrict(source: CommandSourceStack, kindId: String, radius: Int): Int {
        val player = source.playerOrException
        val kind = DistrictKind.byId(kindId)
        if (kind == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.bad_district", kindId))
            return 0
        }
        val city = Empires.cityAt(source.level, player.blockPosition())
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.founder != player.uuid && !player.isCreative) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_founder", city.name))
            return 0
        }
        if (city.era.ordinal < kind.minEra.ordinal) {
            source.sendFailure(Component.translatable("message.guildmark.empire.district_era", kind.label, kind.minEra.label))
            return 0
        }
        val pos = player.blockPosition()
        val zone = DistrictZone(
            id = city.nextDistrictId++,
            kind = kind,
            minX = pos.x - radius,
            minZ = pos.z - radius,
            maxX = pos.x + radius,
            maxZ = pos.z + radius,
            createdDay = VillageBoards.day(source.level),
        )
        city.districts.add(zone)
        Empires.get(source.level).changed()
        source.sendSuccess({ Component.translatable("message.guildmark.empire.district_added", kind.label, city.name, radius).withStyle(ChatFormatting.GOLD) }, false)
        return 1
    }

    private fun listDistricts(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        player.sendSystemMessage(Component.translatable("message.guildmark.empire.districts_header", city.name, city.districts.size).withStyle(ChatFormatting.GOLD))
        for (d in city.districts) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.empire.district_line", d.id, d.kind.label, d.minX, d.minZ, d.maxX, d.maxZ)
                    .withStyle(ChatFormatting.GRAY),
            )
        }
        return 1
    }

    private fun listLaws(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        player.sendSystemMessage(Component.translatable("message.guildmark.empire.laws_header").withStyle(ChatFormatting.GOLD))
        for (law in CivicLaw.entries) {
            val active = city?.activeLaws?.contains(law) == true
            val tag = if (active) Component.literal("[ACTIVE] ").withStyle(ChatFormatting.GREEN)
            else Component.literal("[ ] ").withStyle(ChatFormatting.DARK_GRAY)
            player.sendSystemMessage(tag.append(law.label.copy().withStyle(ChatFormatting.YELLOW)).append(" — ").append(law.description))
        }
        return 1
    }

    private fun setLaw(source: CommandSourceStack, lawId: String, enact: Boolean): Int {
        val player = source.playerOrException
        val law = CivicLaw.byId(lawId)
        if (law == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.bad_law", lawId))
            return 0
        }
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.founder != player.uuid && !player.isCreative) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_founder", city.name))
            return 0
        }
        val changed = if (enact) city.activeLaws.add(law) else city.activeLaws.remove(law)
        if (!changed) {
            source.sendFailure(Component.translatable("message.guildmark.empire.law_unchanged", law.label))
            return 0
        }
        city.lastDecreeDay = VillageBoards.day(source.level)
        city.lastDecreeId = law.id
        Empires.get(source.level).changed()
        LivingCityBridge.noteLaw(source.level, city.bellPos, law, enact)
        val key = if (enact) "message.guildmark.empire.law_enacted" else "message.guildmark.empire.law_repealed"
        source.sendSuccess({ Component.translatable(key, law.label, city.name).withStyle(ChatFormatting.GOLD) }, false)
        return 1
    }

    private fun appointSteward(source: CommandSourceStack, name: String, officeId: String): Int {
        val player = source.playerOrException
        val office = StewardOffice.byId(officeId)
        if (office == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.bad_office", officeId))
            return 0
        }
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.founder != player.uuid && !player.isCreative) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_founder", city.name))
            return 0
        }
        city.stewards.removeIf { it.office == office }
        city.stewards.add(StewardRec(name.trim(), office, VillageBoards.day(source.level)))
        Empires.get(source.level).changed()
        source.sendSuccess({ Component.translatable("message.guildmark.empire.steward_appointed", name.trim(), office.label, city.name).withStyle(ChatFormatting.GREEN) }, false)
        return 1
    }

    private fun showTreasury(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        player.sendSystemMessage(
            Component.translatable("message.guildmark.empire.treasury", city.name, city.treasury, city.dailyTaxIncome)
                .withStyle(ChatFormatting.GOLD),
        )
        return 1
    }

    private fun depositTreasury(source: CommandSourceStack, amount: Int): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null || (city.founder != player.uuid && !player.isCreative)) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        val held = TownControl.marks(player)
        if (!player.isCreative && held < amount) {
            source.sendFailure(Component.translatable("message.guildmark.empire.need_marks", amount, held))
            return 0
        }
        if (!player.isCreative) TownControl.pay(player, amount)
        city.treasury += amount
        Empires.get(source.level).changed()
        source.sendSuccess({ Component.translatable("message.guildmark.empire.treasury_deposited", amount, city.name, city.treasury).withStyle(ChatFormatting.GOLD) }, false)
        return 1
    }

    private fun withdrawTreasury(source: CommandSourceStack, amount: Int): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null || (city.founder != player.uuid && !player.isCreative)) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.treasury < amount) {
            source.sendFailure(Component.translatable("message.guildmark.empire.treasury_short", city.treasury))
            return 0
        }
        city.treasury -= amount
        Empires.get(source.level).changed()
        var remaining = amount
        while (remaining > 0) {
            val stackSize = remaining.coerceAtMost(64)
            val stack = ItemStack(ModItems.GUILD_MARK.get(), stackSize)
            player.inventory.placeItemBackInInventory(stack, net.minecraft.util.Prediction.SERVER_ONLY)
            remaining -= stackSize
        }
        source.sendSuccess({ Component.translatable("message.guildmark.empire.treasury_withdrawn", amount, city.name, city.treasury).withStyle(ChatFormatting.GOLD) }, false)
        return 1
    }

    private fun elevate(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.founder != player.uuid && !player.isCreative) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_founder", city.name))
            return 0
        }
        val verdict = EmpireSim.elevate(source.level, player, city)
        if (verdict.ok) {
            source.sendSuccess({ verdict.message.copy().withStyle(ChatFormatting.GOLD) }, false)
            return 1
        }
        source.sendFailure(verdict.message)
        return 0
    }

    private fun openLedger(source: CommandSourceStack): Int {
        EmpirePayloads.openLedger(source.playerOrException)
        return 1
    }

    private fun inspectSoil(source: CommandSourceStack): Int {
        val player = source.playerOrException
        DeepFarming.sendSoilReport(source.level, player, player.blockPosition())
        return 1
    }

    /**
     * `/empire deliver`: beside a worksite that still wants materials, hands over what the player carries for it; anywhere else in
     * the city, gives the town's real market the stack in their hand.
     */
    private fun deliver(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val level = source.level
        val city = Empires.cityAt(level, player.blockPosition())
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        val site = BuildStockpile.openNear(level, city.id, player.blockPosition(), DELIVER_REACH)
        if (site != null) {
            player.sendSystemMessage(BuildStockpile.depositFromPlayer(level, player, site))
            return 1
        }
        val verdict = CityStockpile.depositHeldItemToMarket(level, player, city, city.bellPos)
        if (!verdict.ok) {
            source.sendFailure(verdict.message)
            return 0
        }
        source.sendSuccess({ verdict.message.copy().withStyle(ChatFormatting.GOLD) }, false)
        return 1
    }

    /** How near a worksite's barrel (or corner) `/empire deliver` hands over building materials rather than market goods. */
    private const val DELIVER_REACH = 16.0

    private fun commissionBuild(source: CommandSourceStack, templateId: String): Int {
        val player = source.playerOrException
        val tmpl = ArchTemplate.byId(templateId)
        if (tmpl == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.build.unknown", templateId))
            return 0
        }
        val verdict = CivicBuilder.commission(source.level, player, tmpl)
        if (verdict.ok) {
            source.sendSuccess({ verdict.message.copy().withStyle(ChatFormatting.GOLD) }, false)
            return 1
        }
        source.sendFailure(verdict.message)
        return 0
    }

    private fun cancelBuild(source: CommandSourceStack): Int {
        val verdict = CivicBuilder.cancel(source.level, source.playerOrException)
        if (!verdict.ok) {
            source.sendFailure(verdict.message)
            return 0
        }
        source.sendSuccess({ verdict.message.copy().withStyle(ChatFormatting.GOLD) }, false)
        return 1
    }

    // ---- Op helpers ----

    private fun opGrant(source: CommandSourceStack, name: String): Int {
        val player = source.playerOrException
        val level = source.level
        if (level.dimension() != Level.OVERWORLD) {
            source.sendFailure(Component.translatable("message.guildmark.empire.overworld_only"))
            return 0
        }
        val city = CivicLegitimacy.grantDirect(level, player, name)
        source.sendSuccess({ Component.translatable("message.guildmark.empire.granted", city.name, city.tier.label).withStyle(ChatFormatting.GOLD) }, true)
        return 1
    }

    private fun opApprove(source: CommandSourceStack): Int {
        val level = source.level
        val store = Empires.peek(level)
        val pending = store?.applications?.toList().orEmpty()
        if (pending.isEmpty()) {
            source.sendFailure(Component.translatable("message.guildmark.empire.no_pending"))
            return 0
        }
        for (app in pending) CivicLegitimacy.approve(level, app)
        source.sendSuccess({ Component.translatable("message.guildmark.empire.approved_count", pending.size) }, true)
        return pending.size
    }

    private fun opMorning(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player)
        if (city == null) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        EmpireSim.triggerMorning(source.level, player, city)
        return 1
    }

    private fun opTickDay(source: CommandSourceStack): Int {
        val level = source.level
        val store = Empires.peek(level)
        if (store == null || store.cities.isEmpty()) {
            source.sendFailure(Component.translatable("message.guildmark.empire.no_cities"))
            return 0
        }
        val today = VillageBoards.day(level)
        for (city in store.cities) {
            EmpireSim.tickCityDay(level, city, today)
        }
        store.changed()
        source.sendSuccess({ Component.translatable("message.guildmark.empire.ticked_day", store.cities.size) }, true)
        return store.cities.size
    }

    private fun opSetTier(source: CommandSourceStack, tierId: String): Int {
        val player = source.playerOrException
        val city = activeCity(player) ?: run {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        val tier = CityTier.byId(tierId)
        city.tier = tier
        Empires.get(source.level).changed()
        LivingCityBridge.syncZoneSafely(source.level, city, city.bellPos)
        source.sendSuccess({ Component.translatable("message.guildmark.empire.elevated", city.name, tier.label, tier.founderTitle, tier.radius).withStyle(ChatFormatting.GOLD) }, true)
        return 1
    }

    private fun opSetEra(source: CommandSourceStack, eraId: String): Int {
        val player = source.playerOrException
        val city = activeCity(player) ?: run {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        val era = Era.byId(eraId)
        city.era = era
        Empires.get(source.level).changed()
        source.sendSuccess({ Component.translatable("message.guildmark.empire.era_set", city.name, era.label).withStyle(ChatFormatting.GOLD) }, true)
        return 1
    }

    private fun advanceEra(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player) ?: run {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        if (city.founder != player.uuid && !player.isCreative) {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_founder", city.name))
            return 0
        }
        val v = EmpireSim.advanceEra(source.level, player, city)
        if (v.ok) {
            source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false)
            return 1
        }
        source.sendFailure(v.message)
        return 0
    }

    private fun inspectAether(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val level = source.level
        val pos = player.blockPosition()
        val strain = io.github.vaspyyy.guildmark.aether.AetherData.strainAt(level, pos)
        val tier = io.github.vaspyyy.guildmark.aether.AetherTier.of(strain)
        val containment = io.github.vaspyyy.guildmark.aether.AetherData.peek(level)?.containmentAt(pos) ?: 0
        player.sendSystemMessage(
            Component.translatable("message.guildmark.aether.report", tier.label, strain.toInt(), containment)
                .withColor(tier.color),
        )
        return 1
    }

    private fun opAddAether(source: CommandSourceStack, delta: Int): Int {
        val player = source.playerOrException
        val cell = io.github.vaspyyy.guildmark.aether.AetherData.get(source.level).addStrain(player.blockPosition(), delta.toDouble())
        source.sendSuccess(
            { Component.translatable("message.guildmark.aether.set", cell.tier.label, cell.strain.toInt()).withColor(cell.tier.color) },
            true,
        )
        return 1
    }

    private fun inspectLey(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val level = source.level
        val pos = player.blockPosition()
        val strength = io.github.vaspyyy.guildmark.aether.LeyLines.strength(level, pos)
        val nexus = io.github.vaspyyy.guildmark.aether.LeyLines.nearestNexus(level, pos)
        val dist = io.github.vaspyyy.guildmark.aether.LeyLines.dist2D(pos, nexus).toInt()
        val dir = io.github.vaspyyy.guildmark.aether.LeyLines.cardinalDirection(pos, nexus)
        player.sendSystemMessage(
            Component.translatable("message.guildmark.aether.ley_reading", strength, dist, dir)
                .withStyle(ChatFormatting.LIGHT_PURPLE),
        )
        return 1
    }

    private fun listRail(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val rail = io.github.vaspyyy.guildmark.industry.RailNetworkData.peek(source.level)
        if (rail == null || rail.stations.isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.guildmark.industry.rail.none").withStyle(ChatFormatting.GRAY))
            return 1
        }
        player.sendSystemMessage(
            Component.translatable("message.guildmark.industry.rail.header", rail.stations.size, rail.lines.size)
                .withStyle(ChatFormatting.GOLD),
        )
        for (st in rail.stations) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.industry.rail.station_line", st.name, st.pos.x, st.pos.z, rail.linesOf(st.id).size)
                    .withStyle(ChatFormatting.GRAY),
            )
        }
        return 1
    }

    private fun linkRail(source: CommandSourceStack, stationName: String): Int {
        val player = source.playerOrException
        val v = io.github.vaspyyy.guildmark.industry.RailSim.linkCommand(source.level, player, stationName)
        if (v.ok) {
            source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false)
            return 1
        }
        source.sendFailure(v.message)
        return 0
    }

    private fun diplomacyStatus(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val dip = io.github.vaspyyy.guildmark.war.DiplomacyData.get(source.level)
        player.sendSystemMessage(Component.translatable("message.guildmark.war.header").withStyle(ChatFormatting.GOLD))
        for (p in dip.powers) {
            player.sendSystemMessage(
                Component.translatable(
                    "message.guildmark.war.power_line",
                    p.displayName, p.stance.label, p.relation, p.era.label, p.provinces, p.militaryPower, p.doctrine.specialty,
                ).withStyle(ChatFormatting.GRAY),
            )
        }
        return 1
    }

    private fun parsePower(source: CommandSourceStack, id: String): io.github.vaspyyy.guildmark.war.RivalDoctrine? {
        val doc = io.github.vaspyyy.guildmark.war.RivalDoctrine.byId(id)
        if (doc == null) source.sendFailure(Component.translatable("message.guildmark.war.bad_power", id))
        return doc
    }

    private fun dipTreaty(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.DiplomacySim.signTradePact(source.level, source.playerOrException, doc)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun dipAlliance(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.DiplomacySim.formAlliance(source.level, source.playerOrException, doc)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun dipTribute(source: CommandSourceStack, powerId: String, marks: Int): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.DiplomacySim.sendTribute(source.level, source.playerOrException, doc, marks)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GREEN) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun dipEmbargo(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.DiplomacySim.declareEmbargo(source.level, doc)
        source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.RED) }, false)
        return 1
    }

    private fun dipImport(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.DiplomacySim.importSpecialty(source.level, source.playerOrException, doc)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun openWarTable(source: CommandSourceStack): Int {
        io.github.vaspyyy.guildmark.war.WarPayloads.openWarTable(source.playerOrException)
        return 1
    }

    private fun warDeclare(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.WarSim.declareWar(source.level, source.playerOrException, doc)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.RED) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun warPeace(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.WarSim.offerPeace(source.level, source.playerOrException, doc)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GREEN) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun warRaise(source: CommandSourceStack, regId: String): Int {
        val kind = io.github.vaspyyy.guildmark.war.RegimentKind.byId(regId)
        if (kind == null) {
            source.sendFailure(Component.translatable("message.guildmark.war.bad_regiment", regId))
            return 0
        }
        val v = io.github.vaspyyy.guildmark.war.WarSim.raiseRegiment(source.level, source.playerOrException, kind)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun warAssault(source: CommandSourceStack, powerId: String): Int {
        val doc = parsePower(source, powerId) ?: return 0
        val v = io.github.vaspyyy.guildmark.war.WarSim.materializeBattle(source.level, source.playerOrException, doc)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun warRepair(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val city = activeCity(player) ?: run {
            source.sendFailure(Component.translatable("message.guildmark.empire.not_in_city"))
            return 0
        }
        val v = io.github.vaspyyy.guildmark.war.WarSim.startRepair(source.level, city)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GREEN) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun abyssStatus(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val data = io.github.vaspyyy.guildmark.abyss.AbyssData.peek(source.level)
        player.sendSystemMessage(
            Component.translatable(
                "message.guildmark.abyss.status",
                data?.unlockedLayer ?: 1, data?.fobs?.size ?: 0,
            ).withStyle(ChatFormatting.LIGHT_PURPLE),
        )
        return 1
    }

    private fun abyssDelve(source: CommandSourceStack, layer: Int): Int {
        val player = source.playerOrException
        val v = io.github.vaspyyy.guildmark.abyss.AbyssSim.delve(source.level, player, player.blockPosition(), layer)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.LIGHT_PURPLE) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun abyssFob(source: CommandSourceStack, layer: Int): Int {
        val player = source.playerOrException
        val v = io.github.vaspyyy.guildmark.abyss.AbyssSim.establishFob(source.level, player, layer)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun abyssDispatch(source: CommandSourceStack, layer: Int): Int {
        val player = source.playerOrException
        val v = io.github.vaspyyy.guildmark.abyss.AbyssSim.dispatchCompany(source.level, player, layer)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.LIGHT_PURPLE) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun abyssCollect(source: CommandSourceStack): Int {
        val got = io.github.vaspyyy.guildmark.abyss.AbyssSim.collectHoist(source.level, source.playerOrException)
        if (got == 0) {
            source.sendFailure(Component.translatable("message.guildmark.abyss.hoist_empty"))
            return 0
        }
        return got
    }

    private fun frontierDispatch(source: CommandSourceStack, tier: Int): Int {
        val v = io.github.vaspyyy.guildmark.industry.SkySim.dispatchFrontier(source.level, source.playerOrException, tier)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.AQUA) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun wonderStatus(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val data = io.github.vaspyyy.guildmark.wonder.WonderData.peek(source.level)
        if (data == null || data.wonders.isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.guildmark.wonder.none").withStyle(ChatFormatting.GOLD))
            for (k in io.github.vaspyyy.guildmark.wonder.WonderKind.entries) {
                player.sendSystemMessage(
                    Component.translatable("message.guildmark.wonder.catalog_line", k.label, k.costMarks, k.gridPower, k.summary)
                        .withStyle(ChatFormatting.GRAY),
                )
            }
            return 1
        }
        player.sendSystemMessage(
            Component.translatable("message.guildmark.wonder.header", data.wonders.size, data.totalGridPower())
                .withStyle(ChatFormatting.GOLD),
        )
        for (w in data.wonders) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.wonder.line", w.kind.label, w.cityName, w.percent, w.anchor.x, w.anchor.z)
                    .withStyle(if (w.completed) ChatFormatting.GOLD else ChatFormatting.AQUA),
            )
        }
        return 1
    }

    private fun wonderBuild(source: CommandSourceStack, kindId: String): Int {
        val player = source.playerOrException
        val kind = io.github.vaspyyy.guildmark.wonder.WonderKind.tryById(kindId)
        if (kind == null) {
            source.sendFailure(Component.translatable("message.guildmark.wonder.bad_kind", kindId))
            return 0
        }
        val v = io.github.vaspyyy.guildmark.wonder.WonderSim.commissionWonder(source.level, player, player.blockPosition(), kind)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun riftList(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val data = io.github.vaspyyy.guildmark.wonder.WonderData.peek(source.level)
        if (data == null || data.gates.isEmpty()) {
            player.sendSystemMessage(Component.translatable("message.guildmark.wonder.rift.none").withStyle(ChatFormatting.GRAY))
            return 1
        }
        player.sendSystemMessage(Component.translatable("message.guildmark.wonder.rift.header", data.gates.size).withStyle(ChatFormatting.LIGHT_PURPLE))
        for (g in data.gates) {
            val linked = data.gateById(g.linkedGateId)?.name ?: "Unlinked"
            player.sendSystemMessage(
                Component.translatable("message.guildmark.wonder.rift.line", g.name, g.pos.x, g.pos.z, linked)
                    .withStyle(ChatFormatting.GRAY),
            )
        }
        return 1
    }

    private fun riftLink(source: CommandSourceStack, gateName: String): Int {
        val v = io.github.vaspyyy.guildmark.wonder.WonderSim.linkGate(source.level, source.playerOrException, gateName)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.LIGHT_PURPLE) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun gridStatus(source: CommandSourceStack): Int {
        io.github.vaspyyy.guildmark.wonder.WonderSim.sendGridReport(source.level, source.playerOrException)
        return 1
    }

    private fun crisisStatus(source: CommandSourceStack): Int {
        val player = source.playerOrException
        val c = io.github.vaspyyy.guildmark.wonder.WonderData.peek(source.level)?.crisis
        if (c == null || !c.active) {
            player.sendSystemMessage(
                Component.translatable("message.guildmark.wonder.crisis.calm", c?.victories ?: 0)
                    .withStyle(ChatFormatting.GREEN),
            )
            return 1
        }
        player.sendSystemMessage(
            Component.translatable("message.guildmark.wonder.crisis.active_line", c.phase, c.targetCityName, c.progress)
                .withStyle(ChatFormatting.DARK_PURPLE),
        )
        return 1
    }

    private fun crisisTrigger(source: CommandSourceStack): Int {
        val v = io.github.vaspyyy.guildmark.wonder.WonderSim.triggerCrisis(source.level, source.playerOrException)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.DARK_PURPLE) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }

    private fun crisisRally(source: CommandSourceStack): Int {
        val v = io.github.vaspyyy.guildmark.wonder.WonderSim.rallyDefenders(source.level, source.playerOrException)
        if (v.ok) source.sendSuccess({ v.message.copy().withStyle(ChatFormatting.GOLD) }, false) else source.sendFailure(v.message)
        return if (v.ok) 1 else 0
    }
}
