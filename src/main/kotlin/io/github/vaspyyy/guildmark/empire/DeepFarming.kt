package io.github.vaspyyy.guildmark.empire

import com.mojang.serialization.Codec
import com.mojang.serialization.codecs.RecordCodecBuilder
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.block.VillageBoards
import io.github.vaspyyy.guildmark.progression.Skill
import io.github.vaspyyy.guildmark.progression.Skills
import io.github.vaspyyy.guildmark.village.live.keptField
import io.github.vaspyyy.guildmark.village.live.keptList
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CropBlock
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.level.BlockDropsEvent
import net.neoforged.neoforge.event.level.block.CropGrowEvent
import java.util.function.Supplier

/**
 * Deepened Farming & Rural Estate Economy (docs/empire-vision.md, Slice 1B).
 *
 * Makes the farmer's life genuinely rich and rewarding alongside Guildmark's existing Seasons:
 * - **Chunk Soil Fertility (0..100, default 70):** Tracked per overworld chunk in `guildmark:soil`.
 * - **Crop Rotation:** Harvesting a different mature crop than the chunk's previous crop restores
 *   +8 fertility and grants bonus Farming XP; monoculture slowly trims fertility (-3, floored at 30).
 * - **Fallow Recovery & Rich Mulch:** Rested chunks recover +2 fertility per elapsed in-game day;
 *   [RichMulchItem] restores +20 fertility on demand.
 * - **Irrigation & Estate Synergy:** Crops near water, in an `AGRICULTURAL` city district, or near
 *   a recognized `GRANARY`/`FARMHOUSE` gain bonus growth stages and bountiful extra drops.
 * - **Estate Surplus:** Bountiful harvests inside a [CharterCity] feed real surplus Marks into the
 *   city treasury so a thriving agricultural estate visibly funds your growing town.
 */
object DeepFarming {
    const val DEFAULT_FERTILITY = 70
    const val MIN_FERTILITY = 30
    const val MAX_FERTILITY = 100
    const val BOUNTIFUL_THRESHOLD = 80
    const val ROTATION_BONUS = 8
    const val MONOCULTURE_DRAIN = 3
    const val MULCH_BOOST = 20

    data class SoilRec(
        val chunkKey: Long,
        var fertility: Int = DEFAULT_FERTILITY,
        var lastCrop: String = "",
        var lastDay: Long = 0L,
        var harvests: Int = 0,
    ) {
        companion object {
            val CODEC: Codec<SoilRec> = RecordCodecBuilder.create { i ->
                i.group(
                    Codec.LONG.fieldOf("chunk").forGetter(SoilRec::chunkKey),
                    Codec.INT.optionalFieldOf("fertility", DEFAULT_FERTILITY).forGetter(SoilRec::fertility),
                    Codec.STRING.optionalFieldOf("last_crop", "").forGetter(SoilRec::lastCrop),
                    Codec.LONG.optionalFieldOf("last_day", 0L).forGetter(SoilRec::lastDay),
                    Codec.INT.optionalFieldOf("harvests", 0).forGetter(SoilRec::harvests),
                ).apply(i) { key, fert, crop, day, harv ->
                    SoilRec(key, fert.coerceIn(MIN_FERTILITY, MAX_FERTILITY), crop, day, harv.coerceAtLeast(0))
                }
            }
        }
    }

    class SoilData(val chunks: MutableMap<Long, SoilRec> = HashMap()) : SavedData() {
        fun of(chunkKey: Long, today: Long): SoilRec {
            val rec = chunks.getOrPut(chunkKey) {
                setDirty()
                SoilRec(chunkKey, DEFAULT_FERTILITY, "", today, 0)
            }
            recoverFallow(rec, today)
            return rec
        }

        fun peek(chunkKey: Long, today: Long): SoilRec {
            val rec = chunks[chunkKey] ?: return SoilRec(chunkKey, DEFAULT_FERTILITY, "", today, 0)
            recoverFallow(rec, today)
            return rec
        }

        private fun recoverFallow(rec: SoilRec, today: Long) {
            val elapsed = (today - rec.lastDay).coerceIn(0L, 14L)
            if (elapsed > 0 && rec.fertility < DEFAULT_FERTILITY) {
                rec.fertility = (rec.fertility + (elapsed * 2).toInt()).coerceAtMost(DEFAULT_FERTILITY)
                rec.lastDay = today
                setDirty()
            }
        }

        fun changed() = setDirty()

        companion object {
            private val CODEC: Codec<SoilData> = RecordCodecBuilder.create { i ->
                i.group(
                    keptList(SoilRec.CODEC).keptField("chunks") { listOf() }.forGetter { it.chunks.values.toList() },
                ).apply(i) { list -> SoilData(list.associateBy { it.chunkKey }.toMutableMap()) }
            }

            private val TYPE = SavedDataType(
                Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "soil"),
                Supplier { SoilData() },
                CODEC,
            )

            fun get(level: ServerLevel): SoilData = level.server.overworld().dataStorage.computeIfAbsent(TYPE)
            fun peek(level: ServerLevel): SoilData? = level.server.overworld().dataStorage.get(TYPE)
        }
    }

    fun register() {
        val bus = NeoForge.EVENT_BUS
        bus.addListener(CropGrowEvent.Post::class.java, ::onCropGrow)
        bus.addListener(BlockDropsEvent::class.java, ::onHarvest)
    }

    private fun chunkKey(pos: BlockPos): Long =
        ((pos.x shr 4).toLong() and 0xFFFFFFFFL) or (((pos.z shr 4).toLong() and 0xFFFFFFFFL) shl 32)

    /** Enriches the soil of the chunk at [pos] by [MULCH_BOOST] fertility. */
    fun applyMulch(level: ServerLevel, player: ServerPlayer, pos: BlockPos): Boolean {
        if (level.dimension() != Level.OVERWORLD) return false
        val today = VillageBoards.day(level)
        val key = chunkKey(pos)
        val store = SoilData.get(level)
        val rec = store.of(key, today)
        if (rec.fertility >= MAX_FERTILITY) {
            player.sendOverlayMessage(Component.translatable("message.guildmark.empire.soil.already_rich").withStyle(ChatFormatting.GREEN))
            return false
        }
        rec.fertility = (rec.fertility + MULCH_BOOST).coerceAtMost(MAX_FERTILITY)
        rec.lastDay = today
        store.changed()
        Skills.gain(player, Skill.FARMING, 6.0)
        player.sendOverlayMessage(
            Component.translatable("message.guildmark.empire.soil.mulched", rec.fertility).withStyle(ChatFormatting.GREEN),
        )
        return true
    }

    /** Sends a detailed Soil & Estate report for the chunk at [pos] to [player]. */
    fun sendSoilReport(level: ServerLevel, player: ServerPlayer, pos: BlockPos) {
        val today = VillageBoards.day(level)
        val key = chunkKey(pos)
        val rec = SoilData.peek(level)?.peek(key, today) ?: SoilRec(key, DEFAULT_FERTILITY, "", today, 0)
        val irrigated = isIrrigated(level, pos)
        val estateBonus = estateFarmBonus(level, pos)
        val tierKey = when {
            rec.fertility >= 85 -> "empire.guildmark.soil.rich"
            rec.fertility >= 65 -> "empire.guildmark.soil.fertile"
            rec.fertility >= 45 -> "empire.guildmark.soil.worked"
            else -> "empire.guildmark.soil.tired"
        }
        val lastCropText = rec.lastCrop.substringAfter(':').ifEmpty { "none" }
        player.sendOverlayMessage(
            Component.translatable(
                "message.guildmark.empire.soil.report",
                Component.translatable(tierKey), rec.fertility, lastCropText,
                if (irrigated) Component.translatable("empire.guildmark.soil.irrigated") else Component.translatable("empire.guildmark.soil.dry"),
                estateBonus,
            ).withStyle(ChatFormatting.GREEN),
        )
    }

    /** Extra growth stage chance for fertile, irrigated, or estate-supported crops. */
    private fun onCropGrow(event: CropGrowEvent.Post) {
        val level = event.level as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val state = event.state
        val crop = state.block as? CropBlock ?: return
        val age = crop.getAge(state)
        if (age >= crop.maxAge) return

        val pos = event.pos
        val today = VillageBoards.day(level)
        val fertility = SoilData.peek(level)?.peek(chunkKey(pos), today)?.fertility ?: DEFAULT_FERTILITY
        var bonusChance = 0.0
        if (fertility >= BOUNTIFUL_THRESHOLD) bonusChance += 0.22
        else if (fertility >= 65) bonusChance += 0.08
        if (isIrrigated(level, pos)) bonusChance += 0.10
        if (estateFarmBonus(level, pos) > 0) bonusChance += 0.15

        if (bonusChance > 0.0 && level.random.nextDouble() < bonusChance) {
            level.setBlock(pos, crop.getStateForAge((age + 1).coerceAtMost(crop.maxAge)), 2)
        }
    }

    /** Handles crop rotation, fertility shifts, bountiful extra yields, and city estate surplus on harvest. */
    private fun onHarvest(event: BlockDropsEvent) {
        val level = event.level as? ServerLevel ?: return
        if (level.dimension() != Level.OVERWORLD || !Empire.enabled()) return
        val player = event.breaker as? ServerPlayer ?: return
        val state = event.state
        val crop = state.block as? CropBlock ?: return
        if (!crop.isMaxAge(state)) return

        val pos = event.pos
        val cropId = BuiltInRegistries.BLOCK.getKey(crop).toString()
        val today = VillageBoards.day(level)
        val store = SoilData.get(level)
        val rec = store.of(chunkKey(pos), today)
        val rotated = rec.lastCrop.isNotEmpty() && rec.lastCrop != cropId

        if (rotated) {
            rec.fertility = (rec.fertility + ROTATION_BONUS).coerceAtMost(MAX_FERTILITY)
            Skills.gain(player, Skill.FARMING, 8.0)
            player.sendOverlayMessage(
                Component.translatable("message.guildmark.empire.soil.rotated", rec.fertility).withStyle(ChatFormatting.GREEN),
            )
        } else if (rec.lastCrop == cropId) {
            rec.fertility = (rec.fertility - MONOCULTURE_DRAIN).coerceAtLeast(MIN_FERTILITY)
        }
        rec.lastCrop = cropId
        rec.lastDay = today
        rec.harvests++
        store.changed()

        // Bountiful harvest when soil is rich or supported by an Agricultural District / Granary
        val estateBonus = estateFarmBonus(level, pos)
        val effectiveFertility = (rec.fertility + estateBonus * 5).coerceAtMost(100)
        if (effectiveFertility >= BOUNTIFUL_THRESHOLD && event.drops.isNotEmpty()) {
            val extraChance = 0.35 + ((effectiveFertility - BOUNTIFUL_THRESHOLD) / 40.0)
            if (level.random.nextDouble() < extraChance) {
                val sample = event.drops.first().item
                if (!sample.isEmpty) {
                    val bonusCount = if (effectiveFertility >= 95) 2 else 1
                    val bonusStack = ItemStack(sample.item, bonusCount)
                    event.drops.add(ItemEntity(level, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, bonusStack))
                    Skills.gain(player, Skill.FARMING, 4.0)
                    level.playSound(null, pos, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.25f, 1.4f)

                    // Feed real Estate Surplus directly into an enclosing CharterCity treasury
                    val city = Empires.cityAt(level, pos)
                    if (city != null && level.random.nextInt(4) == 0) {
                        city.treasury += 1
                        Empires.get(level).changed()
                    }
                }
            }
        }
    }

    /** True if water is within 5 horizontal blocks of [pos]. */
    fun isIrrigated(level: ServerLevel, pos: BlockPos): Boolean {
        val m = BlockPos.MutableBlockPos()
        for (dx in -4..4) {
            for (dz in -4..4) {
                for (dy in -1..0) {
                    m.set(pos.x + dx, pos.y + dy, pos.z + dz)
                    if (level.getFluidState(m).isSource) return true
                }
            }
        }
        return false
    }

    /** Returns an estate bonus score (0..4) when [pos] lies in an agricultural ward or near granaries/farmhouses. */
    fun estateFarmBonus(level: ServerLevel, pos: BlockPos): Int {
        val city = Empires.cityAt(level, pos) ?: return 0
        var score = 0
        if (city.districts.any { it.kind == DistrictKind.AGRICULTURAL && it.contains(pos.x, pos.z) }) score += 2
        val farmPlots = city.plots.count { it.role == PlotRole.GRANARY || it.role == PlotRole.FARMHOUSE }
        score += farmPlots.coerceAtMost(2)
        return score
    }
}
