package io.github.vaspyyy.guildmark.empire

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.client.ClientHooks
import io.github.vaspyyy.guildmark.guild.TownControl
import io.github.vaspyyy.guildmark.registry.ModItems
import net.minecraft.ChatFormatting
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Prediction
import net.minecraft.world.item.ItemStack
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext

/** Snapshot sent from server to client when opening or refreshing the Imperial Charter Ledger screen. */
data class OpenEmpireLedgerPayload(
    val hasCity: Boolean,
    val cityName: String,
    val tierId: String,
    val eraId: String,
    val founderName: String,
    val isFounder: Boolean,
    val inCityBounds: Boolean,
    val treasury: Int,
    val dailyTax: Int,
    val morale: Int,
    val prosperity: Int,
    val housing: Int,
    val plotCount: Int,
    val districtCount: Int,
    val activeLawIds: List<String>,
    val activeBuilds: List<BuildSnapshot>,
    val paths: List<PathSnapshot>,
    val siteReady: Boolean,
    val pendingName: String,
    val carriedMarks: Int,
    val feedback: Component,
    val living: LivingSnapshot = LivingSnapshot.NONE,
) : CustomPacketPayload {

    /**
     * A site going up: its [templateId], "Bakery: Walls (45%)" ([progress]), the material it waits on ([waitingFor], a [MaterialKind]
     * id, "" for none) and what it still [needs] (empty once everything is in, or for a creative site).
     */
    data class BuildSnapshot(val templateId: String, val progress: Component, val waitingFor: String, val needs: Component)
    data class PathSnapshot(val pathId: String, val qualified: Boolean, val summary: Component)

    /** The city's real pulse ([LivingCityBridge.CityPulse]) as the ledger shows it, and what its works still wait for. */
    data class LivingSnapshot(
        val bellLinked: Boolean,
        val residents: Int,
        val realBeds: Int,
        val fortuneState: String,
        val fortuneScore: Int,
        val foodStock: Int,
        val foodTarget: Int,
        val rationing: Boolean,
        val breadStock: Int,
        val aleStock: Int,
        val candleStock: Int,
        val coalStock: Int,
        val ironStock: Int,
        val aetherStrain: Int,
        val moodReasonKey: String,
        val missingBuildSummary: String,
    ) {
        companion object {
            val NONE = LivingSnapshot(false, 0, 0, "steady", 0, 0, 0, false, 0, 0, 0, 0, 0, 0, LivingCityBridge.REASON_STEADY, "")

            fun of(pulse: LivingCityBridge.CityPulse, missingBuildSummary: String) = LivingSnapshot(
                pulse.linkedVillage, pulse.livingResidents, pulse.realBeds, pulse.fortuneState, pulse.fortuneScore, pulse.foodStock,
                pulse.foodTarget, pulse.rationing, pulse.breadStock, pulse.aleStock, pulse.candleStock, pulse.coalStock, pulse.ironStock,
                pulse.aetherStrain, pulse.moodReasonKey, missingBuildSummary,
            )

            fun write(buf: RegistryFriendlyByteBuf, s: LivingSnapshot) {
                buf.writeBoolean(s.bellLinked)
                for (n in intArrayOf(s.residents, s.realBeds)) buf.writeVarInt(n)
                buf.writeUtf(s.fortuneState)
                buf.writeVarInt(s.fortuneScore)
                buf.writeVarInt(s.foodStock)
                buf.writeVarInt(s.foodTarget)
                buf.writeBoolean(s.rationing)
                for (n in intArrayOf(s.breadStock, s.aleStock, s.candleStock, s.coalStock, s.ironStock, s.aetherStrain)) buf.writeVarInt(n)
                buf.writeUtf(s.moodReasonKey)
                buf.writeUtf(s.missingBuildSummary)
            }

            fun read(buf: RegistryFriendlyByteBuf) = LivingSnapshot(
                buf.readBoolean(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(), buf.readUtf(),
            )
        }
    }

    override fun type(): CustomPacketPayload.Type<OpenEmpireLedgerPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<OpenEmpireLedgerPayload> =
            CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "open_empire_ledger"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, OpenEmpireLedgerPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeBoolean(p.hasCity)
                buf.writeUtf(p.cityName)
                buf.writeUtf(p.tierId)
                buf.writeUtf(p.eraId)
                buf.writeUtf(p.founderName)
                buf.writeBoolean(p.isFounder)
                buf.writeBoolean(p.inCityBounds)
                buf.writeVarInt(p.treasury)
                buf.writeVarInt(p.dailyTax)
                buf.writeVarInt(p.morale)
                buf.writeVarInt(p.prosperity)
                buf.writeVarInt(p.housing)
                buf.writeVarInt(p.plotCount)
                buf.writeVarInt(p.districtCount)
                buf.writeVarInt(p.activeLawIds.size)
                for (id in p.activeLawIds) buf.writeUtf(id)
                buf.writeVarInt(p.activeBuilds.size)
                for (b in p.activeBuilds) {
                    buf.writeUtf(b.templateId)
                    ComponentSerialization.STREAM_CODEC.encode(buf, b.progress)
                    buf.writeUtf(b.waitingFor)
                    ComponentSerialization.STREAM_CODEC.encode(buf, b.needs)
                }
                buf.writeVarInt(p.paths.size)
                for (path in p.paths) {
                    buf.writeUtf(path.pathId)
                    buf.writeBoolean(path.qualified)
                    ComponentSerialization.STREAM_CODEC.encode(buf, path.summary)
                }
                buf.writeBoolean(p.siteReady)
                buf.writeUtf(p.pendingName)
                buf.writeVarInt(p.carriedMarks)
                ComponentSerialization.STREAM_CODEC.encode(buf, p.feedback)
                LivingSnapshot.write(buf, p.living)
            },
            { buf ->
                val hasCity = buf.readBoolean()
                val cityName = buf.readUtf()
                val tierId = buf.readUtf()
                val eraId = buf.readUtf()
                val founderName = buf.readUtf()
                val isFounder = buf.readBoolean()
                val inCityBounds = buf.readBoolean()
                val treasury = buf.readVarInt()
                val dailyTax = buf.readVarInt()
                val morale = buf.readVarInt()
                val prosperity = buf.readVarInt()
                val housing = buf.readVarInt()
                val plotCount = buf.readVarInt()
                val districtCount = buf.readVarInt()
                val laws = List(buf.readVarInt().coerceIn(0, 64)) { buf.readUtf() }
                val builds = List(buf.readVarInt().coerceIn(0, 32)) {
                    BuildSnapshot(
                        buf.readUtf(), ComponentSerialization.STREAM_CODEC.decode(buf), buf.readUtf(), ComponentSerialization.STREAM_CODEC.decode(buf),
                    )
                }
                val paths = List(buf.readVarInt().coerceIn(0, 16)) {
                    PathSnapshot(buf.readUtf(), buf.readBoolean(), ComponentSerialization.STREAM_CODEC.decode(buf))
                }
                val siteReady = buf.readBoolean()
                val pendingName = buf.readUtf()
                val carriedMarks = buf.readVarInt()
                val feedback = ComponentSerialization.STREAM_CODEC.decode(buf)
                val living = LivingSnapshot.read(buf)
                OpenEmpireLedgerPayload(
                    hasCity, cityName, tierId, eraId, founderName, isFounder, inCityBounds,
                    treasury, dailyTax, morale, prosperity, housing, plotCount, districtCount,
                    laws, builds, paths, siteReady, pendingName, carriedMarks, feedback, living,
                )
            },
        )

        fun handle(payload: OpenEmpireLedgerPayload, context: IPayloadContext) {
            ClientHooks.openEmpireLedger(payload)
        }
    }
}

/** Client-to-server action sent from buttons inside the Imperial Charter Ledger screen. */
data class EmpireActionPayload(val action: String, val arg: String = "") : CustomPacketPayload {
    override fun type(): CustomPacketPayload.Type<EmpireActionPayload> = TYPE

    companion object {
        val TYPE: CustomPacketPayload.Type<EmpireActionPayload> =
            CustomPacketPayload.Type(Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "empire_action"))

        val STREAM_CODEC: StreamCodec<RegistryFriendlyByteBuf, EmpireActionPayload> = StreamCodec.of(
            { buf, p ->
                buf.writeUtf(p.action)
                buf.writeUtf(p.arg)
            },
            { buf -> EmpireActionPayload(buf.readUtf(), buf.readUtf()) },
        )

        fun handle(payload: EmpireActionPayload, context: IPayloadContext) {
            val player = context.player() as? ServerPlayer ?: return
            EmpirePayloads.handleAction(player, payload.action, payload.arg)
        }
    }
}

object EmpirePayloads {
    fun register(event: RegisterPayloadHandlersEvent) {
        event.registrar("1")
            .playToClient(OpenEmpireLedgerPayload.TYPE, OpenEmpireLedgerPayload.STREAM_CODEC, OpenEmpireLedgerPayload::handle)
            .playToServer(EmpireActionPayload.TYPE, EmpireActionPayload.STREAM_CODEC, EmpireActionPayload::handle)
    }

    /** Sends the live ledger snapshot to [player], opening or refreshing the GUI screen. */
    fun openLedger(player: ServerPlayer, feedback: Component = Component.empty()) {
        val level = player.level()
        val store = Empires.peek(level)
        val standingCity = store?.at(player.blockPosition())
        val city = standingCity ?: store?.ownedBy(player.uuid)?.firstOrNull()
        val pending = store?.applicationsOf(player.uuid)?.firstOrNull()?.proposedName ?: ""
        val paths = CivicLegitimacy.evaluate(level, player).map {
            OpenEmpireLedgerPayload.PathSnapshot(it.path.id, it.qualified, it.summary)
        }
        val siteReady = CivicLegitimacy.findSite(level, player) != null
        val carried = TownControl.marks(player)

        val payload = if (city != null) {
            OpenEmpireLedgerPayload(
                hasCity = true,
                cityName = city.name,
                tierId = city.tier.id,
                eraId = city.era.id,
                founderName = city.founderName,
                isFounder = city.founder == player.uuid || player.isCreative,
                inCityBounds = standingCity?.id == city.id,
                treasury = city.treasury,
                dailyTax = city.dailyTaxIncome,
                morale = city.morale,
                prosperity = city.prosperity,
                housing = city.populationCapacity(),
                plotCount = city.plots.size,
                districtCount = city.districts.size,
                activeLawIds = city.activeLaws.map { it.id },
                activeBuilds = city.buildSites.map { buildSnapshot(level, city, it) },
                paths = paths,
                siteReady = siteReady,
                pendingName = pending,
                carriedMarks = carried,
                feedback = feedback,
                living = OpenEmpireLedgerPayload.LivingSnapshot.of(
                    LivingCityBridge.samplePulse(level, city, city.bellPos), BuildStockpile.missingSummary(level, city.id),
                ),
            )
        } else {
            OpenEmpireLedgerPayload(
                hasCity = false,
                cityName = "",
                tierId = CityTier.OUTPOST.id,
                eraId = Era.CHARTER.id,
                founderName = player.name.string,
                isFounder = false,
                inCityBounds = false,
                treasury = 0,
                dailyTax = 0,
                morale = 0,
                prosperity = 0,
                housing = 0,
                plotCount = 0,
                districtCount = 0,
                activeLawIds = listOf(),
                activeBuilds = listOf(),
                paths = paths,
                siteReady = siteReady,
                pendingName = pending,
                carriedMarks = carried,
                feedback = feedback,
            )
        }
        PacketDistributor.sendToPlayer(player, payload)
    }

    /** [site] as the Works tab shows it: its stage and progress, what its builders wait on and what it still needs. */
    private fun buildSnapshot(level: ServerLevel, city: CharterCity, site: BuildSite): OpenEmpireLedgerPayload.BuildSnapshot {
        val bp = CivicArchitecture.blueprint(level, site.origin, site.facing, site.template, CivicArchitecture.seedFor(city.id, site.id))
        val ledger = BuildStockpile.ledger(level, city.id, site.id)
        return OpenEmpireLedgerPayload.BuildSnapshot(
            site.template.id,
            CivicArchitecture.progressLine(bp, site.stepIndex),
            ledger?.pausedMissing.orEmpty(),
            ledger?.takeIf { !it.complete }?.let { BuildStockpile.describeNeeds(it) } ?: Component.empty(),
        )
    }

    fun handleAction(player: ServerPlayer, action: String, arg: String) {
        val level = player.level()
        val feedback: Component = when (action) {
            "petition" -> {
                val v = CivicLegitimacy.petition(level, player, arg, null)
                v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
            }
            "elevate" -> {
                val city = activeCity(player)
                if (city == null || (city.founder != player.uuid && !player.isCreative)) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else {
                    val v = EmpireSim.elevate(level, player, city)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            "advance_era" -> {
                // The ledger's Advance Era button: the same milestones and treasury cost as /empire era advance
                val city = activeCity(player)
                if (city == null) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else if (city.founder != player.uuid && !player.isCreative) {
                    Component.translatable("message.guildmark.empire.not_founder", city.name).withStyle(ChatFormatting.DARK_RED)
                } else {
                    val v = EmpireSim.advanceEra(level, player, city)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            "toggle_law" -> {
                val city = activeCity(player)
                val law = CivicLaw.byId(arg)
                if (city == null || law == null || (city.founder != player.uuid && !player.isCreative)) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else {
                    val enacted = if (city.activeLaws.contains(law)) {
                        city.activeLaws.remove(law)
                        false
                    } else {
                        city.activeLaws.add(law)
                        true
                    }
                    city.lastDecreeDay = VillageBoards.day(level)
                    city.lastDecreeId = law.id
                    Empires.get(level).changed()
                    LivingCityBridge.noteLaw(level, city.bellPos, law, enacted)
                    val key = if (enacted) "message.guildmark.empire.law_enacted" else "message.guildmark.empire.law_repealed"
                    Component.translatable(key, law.label, city.name).withStyle(ChatFormatting.DARK_GREEN)
                }
            }
            "district" -> {
                val city = Empires.cityAt(level, player.blockPosition())
                val kind = DistrictKind.byId(arg)
                if (city == null || kind == null) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else if (city.founder != player.uuid && !player.isCreative) {
                    Component.translatable("message.guildmark.empire.not_founder", city.name).withStyle(ChatFormatting.DARK_RED)
                } else if (city.era.ordinal < kind.minEra.ordinal) {
                    Component.translatable("message.guildmark.empire.district_era", kind.label, kind.minEra.label).withStyle(ChatFormatting.DARK_RED)
                } else {
                    val pos = player.blockPosition()
                    val r = 20
                    city.districts.add(DistrictZone(city.nextDistrictId++, kind, pos.x - r, pos.z - r, pos.x + r, pos.z + r, VillageBoards.day(level)))
                    Empires.get(level).changed()
                    Component.translatable("message.guildmark.empire.district_added", kind.label, city.name, r).withStyle(ChatFormatting.DARK_GREEN)
                }
            }
            "deposit" -> {
                val amount = arg.toIntOrNull()?.coerceIn(1, 1000) ?: 10
                val city = activeCity(player)
                val held = TownControl.marks(player)
                if (city == null || (city.founder != player.uuid && !player.isCreative)) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else if (!player.isCreative && held < amount) {
                    Component.translatable("message.guildmark.empire.need_marks", amount, held).withStyle(ChatFormatting.DARK_RED)
                } else {
                    if (!player.isCreative) TownControl.pay(player, amount)
                    city.treasury += amount
                    Empires.get(level).changed()
                    Component.translatable("message.guildmark.empire.treasury_deposited", amount, city.name, city.treasury).withStyle(ChatFormatting.DARK_GREEN)
                }
            }
            "withdraw" -> {
                val amount = arg.toIntOrNull()?.coerceIn(1, 1000) ?: 10
                val city = activeCity(player)
                if (city == null || (city.founder != player.uuid && !player.isCreative)) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else if (city.treasury < amount) {
                    Component.translatable("message.guildmark.empire.treasury_short", city.treasury).withStyle(ChatFormatting.DARK_RED)
                } else {
                    city.treasury -= amount
                    Empires.get(level).changed()
                    var left = amount
                    while (left > 0) {
                        val n = left.coerceAtMost(64)
                        player.inventory.placeItemBackInInventory(ItemStack(ModItems.GUILD_MARK.get(), n), Prediction.SERVER_ONLY)
                        left -= n
                    }
                    Component.translatable("message.guildmark.empire.treasury_withdrawn", amount, city.name, city.treasury).withStyle(ChatFormatting.DARK_GREEN)
                }
            }
            "build" -> {
                val tmpl = ArchTemplate.byId(arg)
                if (tmpl == null) {
                    Component.translatable("message.guildmark.empire.build.unknown", arg).withStyle(ChatFormatting.DARK_RED)
                } else {
                    val v = CivicBuilder.commission(level, player, tmpl)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            "deliver" -> {
                // The Works tab's Deliver Supplies: what the player carries for the nearest site that still wants anything
                val city = Empires.cityAt(level, player.blockPosition())
                val ledger = city?.let { BuildStockpile.openNear(level, it.id, player.blockPosition()) }
                when {
                    city == null -> Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                    ledger == null -> Component.translatable("message.guildmark.empire.living.deliver.no_site", city.name).withStyle(ChatFormatting.DARK_RED)
                    else -> BuildStockpile.depositFromPlayer(level, player, ledger)
                }
            }
            "deliver_goods" -> {
                // The Overview's Deliver Held Goods: the stack in hand to the town's real market
                val city = Empires.cityAt(level, player.blockPosition())
                if (city == null) {
                    Component.translatable("message.guildmark.empire.not_in_city").withStyle(ChatFormatting.DARK_RED)
                } else {
                    val v = CityStockpile.depositHeldItemToMarket(level, player, city, city.bellPos)
                    v.message.copy().withStyle(if (v.ok) ChatFormatting.DARK_GREEN else ChatFormatting.DARK_RED)
                }
            }
            else -> Component.empty()
        }
        openLedger(player, feedback)
    }

    private fun activeCity(player: ServerPlayer): CharterCity? {
        val store = Empires.peek(player.level()) ?: return null
        return store.at(player.blockPosition()) ?: store.ownedBy(player.uuid).firstOrNull()
    }
}
