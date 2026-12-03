package io.github.vaspyyy.guildmark.vehicle

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.empire.MachinePayloads
import io.github.vaspyyy.guildmark.registry.ModCreativeTabs
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Rarity
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.TooltipDisplay
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.gameevent.GameEvent
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredItem
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.function.Consumer
import java.util.function.UnaryOperator
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Empire's rideable vehicles: the Era IV [AirshipEntity] (a steerable flying ship under a striped gasbag) and the
 * Era III [SteamLocomotiveEntity] (a Steam-Ley engine that runs along vanilla rails). Each packs into a kit item that is
 * placed to build it again; the kits, their textures, models, recipes and recipe-book advancements come from
 * art/scripts/empire_vehicles_art.py, their words from art/lang/empire_vehicles.json.
 *
 * Both vehicles are driven on the server from their driver's own keys ([ServerPlayer.getLastClientInput]) and look, the
 * way the cog is, so no steering packet is needed.
 */
object EmpireVehicles {
    const val AIRSHIP_ID = "airship"
    const val STEAM_LOCOMOTIVE_ID = "steam_locomotive"
    const val AIRSHIP_KIT_ID = "airship_kit"
    const val LOCOMOTIVE_KIT_ID = "locomotive_kit"

    val ENTITIES: DeferredRegister<EntityType<*>> = DeferredRegister.create(Registries.ENTITY_TYPE, Guildmark.MOD_ID)
    val ITEMS: DeferredRegister.Items = DeferredRegister.createItems(Guildmark.MOD_ID)

    val AIRSHIP: DeferredHolder<EntityType<*>, EntityType<AirshipEntity>> = ENTITIES.register(AIRSHIP_ID) { ->
        EntityType.Builder.of(::AirshipEntity, MobCategory.MISC)
            .sized(2.6f, 2.2f)
            .clientTrackingRange(16)
            .updateInterval(1)
            .fireImmune()
            .build(ResourceKey.create(Registries.ENTITY_TYPE, id(AIRSHIP_ID)))
    }

    val STEAM_LOCOMOTIVE: DeferredHolder<EntityType<*>, EntityType<SteamLocomotiveEntity>> = ENTITIES.register(STEAM_LOCOMOTIVE_ID) { ->
        EntityType.Builder.of(::SteamLocomotiveEntity, MobCategory.MISC)
            .sized(1.3f, 1.4f)
            .clientTrackingRange(12)
            .updateInterval(1)
            .build(ResourceKey.create(Registries.ENTITY_TYPE, id(STEAM_LOCOMOTIVE_ID)))
    }

    val AIRSHIP_KIT: DeferredItem<AirshipKitItem> = ITEMS.registerItem(
        AIRSHIP_KIT_ID,
        ::AirshipKitItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.RARE).fireResistant() },
    )

    val LOCOMOTIVE_KIT: DeferredItem<LocomotiveKitItem> = ITEMS.registerItem(
        LOCOMOTIVE_KIT_ID,
        ::LocomotiveKitItem,
        UnaryOperator<Item.Properties> { it.stacksTo(1).rarity(Rarity.UNCOMMON) },
    )

    fun register(modBus: IEventBus) {
        ENTITIES.register(modBus)
        ITEMS.register(modBus)
        modBus.addListener(BuildCreativeModeTabContentsEvent::class.java) { event ->
            if (event.tabKey != ModCreativeTabs.MAIN.key) return@addListener
            event.accept(AIRSHIP_KIT.get())
            event.accept(LOCOMOTIVE_KIT.get())
        }
        // The Sky-Dock console's "Launch Rideable Airship" button: an airship rises over the dock with its player at the
        // helm. Survival pays for it with an Airship Kit from the pack (its name carries over); creative launches free.
        MachinePayloads.launchAirshipHook = { level, player, pos -> launchFromDock(level, player, pos) }
    }

    /** The Sky-Dock launch: uses one [AIRSHIP_KIT] from [player]'s pack unless creative, and only once the ship is up. */
    fun launchFromDock(level: ServerLevel, player: ServerPlayer, pos: BlockPos) {
        val inv = player.inventory
        val slot = (0 until inv.containerSize).firstOrNull { inv.getItem(it).`is`(AIRSHIP_KIT.get()) }
        if (slot == null && !player.isCreative) {
            player.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.need_kit").withStyle(ChatFormatting.RED))
            return
        }
        val ship = spawnAirshipAt(level, pos, player)
        if (ship == null) {
            player.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.no_room"))
            return
        }
        if (slot != null) {
            val kit = inv.getItem(slot)
            kit.get(DataComponents.CUSTOM_NAME)?.let { ship.customName = it }
            if (!player.isCreative) {
                kit.shrink(1)
                inv.setChanged()
            }
        }
    }

    fun id(name: String): Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, name)

    // ---- Spawning ----

    /**
     * Launches an airship a little above [pos], in the first spot from 1 to 12 blocks up where its hull and the space
     * under its gasbag are clear, facing the way [owner] looks. A burst of cloud and a bell chime mark it. With [board]
     * (the default) [owner] is put aboard at the helm. Returns the airship, or null when there was no room.
     */
    fun spawnAirshipAt(level: ServerLevel, pos: BlockPos, owner: ServerPlayer?, board: Boolean = true): AirshipEntity? {
        val ship = AIRSHIP.get().create(level, EntitySpawnReason.SPAWN_ITEM_USE) ?: return null
        val yaw = owner?.yRot ?: 0f
        var placed = false
        for (up in 1..12) {
            ship.snapTo(pos.x + 0.5, (pos.y + up).toDouble(), pos.z + 0.5, yaw, 0f)
            val room = ship.boundingBox.expandTowards(0.0, AirshipEntity.GASBAG_CLEARANCE, 0.0)
            if (level.noCollision(ship, room, true)) {
                placed = true
                break
            }
        }
        if (!placed) return null
        ship.owner = owner?.uuid
        level.addFreshEntity(ship)
        level.gameEvent(owner, GameEvent.ENTITY_PLACE, ship.position())
        level.sendParticles(ParticleTypes.CLOUD, ship.x, ship.y + 1.0, ship.z, 60, 1.6, 0.8, 2.2, 0.06)
        level.sendParticles(ParticleTypes.END_ROD, ship.x, ship.y + 2.5, ship.z, 24, 1.2, 1.2, 1.8, 0.04)
        ship.chime(level)
        owner?.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.airship_summoned"))
        if (board && owner != null && !owner.isPassenger) owner.startRiding(ship)
        return ship
    }

    /**
     * Assembles a Steam-Ley locomotive on the rail at [pos] (or the nearest rail within two blocks of it), facing along the
     * track the way [owner] looks; with no rail near, it is set down on top of [pos] and crawls until it finds one. Smoke
     * and the brass whistle mark it. With [board] (the default) [owner] is put in the cab. Returns the locomotive, or null
     * when there was no room.
     */
    fun spawnLocomotiveAt(level: ServerLevel, pos: BlockPos, owner: ServerPlayer?, board: Boolean = true): SteamLocomotiveEntity? {
        val loco = STEAM_LOCOMOTIVE.get().create(level, EntitySpawnReason.SPAWN_ITEM_USE) ?: return null
        val yaw = owner?.yRot ?: 0f
        val rail = SteamLocomotiveEntity.findRailNear(level, pos, 2)
        if (rail != null) {
            loco.snapTo(rail.x + 0.5, rail.y + SteamLocomotiveEntity.RAIL_Y, rail.z + 0.5, yaw, 0f)
            if (!loco.mountRail(level, rail, yaw)) return null
        } else {
            val top = pos.above()
            loco.snapTo(top.x + 0.5, top.y.toDouble(), top.z + 0.5, yaw, 0f)
            if (!level.noCollision(loco, loco.boundingBox)) return null
        }
        loco.owner = owner?.uuid
        level.addFreshEntity(loco)
        level.gameEvent(owner, GameEvent.ENTITY_PLACE, loco.position())
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, loco.x, loco.y + 2.2, loco.z, 6, 0.2, 0.2, 0.2, 0.02)
        level.sendParticles(ParticleTypes.PORTAL, loco.x, loco.y + 0.8, loco.z, 40, 0.6, 0.4, 0.6, 0.4)
        loco.whistle(level)
        owner?.sendOverlayMessage(
            Component.translatable(if (rail != null) "message.guildmark.vehicle.locomotive_summoned" else "message.guildmark.vehicle.no_rail"),
        )
        if (board && owner != null && !owner.isPassenger) owner.startRiding(loco)
        return loco
    }

    // ---- Shared helpers ----

    /** Minecraft yaw: 0 faces south (+z), 90 west (-x). Forward and the right hand (starboard) for a yaw. */
    fun forwardX(yaw: Float): Double = -sin(yaw * Mth.DEG_TO_RAD).toDouble()
    fun forwardZ(yaw: Float): Double = cos(yaw * Mth.DEG_TO_RAD).toDouble()
    fun rightX(yaw: Float): Double = -cos(yaw * Mth.DEG_TO_RAD).toDouble()
    fun rightZ(yaw: Float): Double = -sin(yaw * Mth.DEG_TO_RAD).toDouble()

    fun approach(from: Float, to: Float, step: Float): Float =
        if (from < to) kotlin.math.min(to, from + step) else kotlin.math.max(to, from - step)

    /** The keybind of [name] shown gold, for the controls lines told on boarding. */
    fun key(name: String): Component = Component.keybind(name).withStyle(ChatFormatting.GOLD)

    /** Whether [player] may pack away a vehicle owned by [owner]: its owner, anyone when it has none, creative players and operators. */
    fun mayDismantle(owner: java.util.UUID?, player: Player): Boolean =
        owner == null || owner == player.uuid || player.abilities.instabuild ||
            (player as? ServerPlayer)?.let { it.level().server.playerList.isOp(it.nameAndId()) } == true

    /** A kit for a vehicle, carrying its name. */
    fun kitFor(item: Item, name: Component?): ItemStack {
        val stack = ItemStack(item)
        name?.let { stack.set(DataComponents.CUSTOM_NAME, it) }
        return stack
    }

    /** The horizontal direction nearest a yaw. */
    fun facing(yaw: Float): Direction = Direction.fromYRot(yaw.toDouble())
}

/** A packed airship. Used on a block, it is launched a little above it, facing the way you look. */
class AirshipKitItem(properties: Properties) : Item(properties) {
    override fun useOn(context: UseOnContext): InteractionResult {
        val level = context.level
        if (level !is ServerLevel) return InteractionResult.SUCCESS
        val player = context.player
        val ship = EmpireVehicles.spawnAirshipAt(level, context.clickedPos, player as? ServerPlayer, board = false)
        if (ship == null) {
            player?.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.no_room"))
            return InteractionResult.FAIL
        }
        context.itemInHand.get(DataComponents.CUSTOM_NAME)?.let { ship.customName = it }
        if (player == null) ship.owner = null
        context.itemInHand.consume(1, player)
        return InteractionResult.SUCCESS
    }

    override fun appendHoverText(stack: ItemStack, context: TooltipContext, display: TooltipDisplay, adder: Consumer<Component>, flag: TooltipFlag) {
        adder.accept(Component.translatable("tooltip.guildmark.empire.era4").withStyle(ChatFormatting.LIGHT_PURPLE))
        adder.accept(Component.translatable("tooltip.guildmark.empire.airship_kit").withStyle(ChatFormatting.GRAY))
        adder.accept(Component.translatable("item.guildmark.airship_kit.tip").withStyle(ChatFormatting.DARK_GRAY))
    }
}

/** A packed locomotive. Used on a rail (or a block beside one), it is assembled on the track; anywhere else it crawls. */
class LocomotiveKitItem(properties: Properties) : Item(properties) {
    override fun useOn(context: UseOnContext): InteractionResult {
        val level = context.level
        if (level !is ServerLevel) return InteractionResult.SUCCESS
        val player = context.player
        // A rail clicked is used as it is; a block clicked looks for a rail on top of it first
        val clicked = context.clickedPos
        val pos = if (SteamLocomotiveEntity.isRail(level, clicked)) clicked else clicked.above()
        val loco = EmpireVehicles.spawnLocomotiveAt(level, pos, player as? ServerPlayer, board = false)
        if (loco == null) {
            player?.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.no_room"))
            return InteractionResult.FAIL
        }
        context.itemInHand.get(DataComponents.CUSTOM_NAME)?.let { loco.customName = it }
        if (player == null) loco.owner = null
        context.itemInHand.consume(1, player)
        return InteractionResult.SUCCESS
    }

    override fun appendHoverText(stack: ItemStack, context: TooltipContext, display: TooltipDisplay, adder: Consumer<Component>, flag: TooltipFlag) {
        adder.accept(Component.translatable("tooltip.guildmark.empire.era3").withStyle(ChatFormatting.AQUA))
        adder.accept(Component.translatable("tooltip.guildmark.empire.locomotive_kit").withStyle(ChatFormatting.GRAY))
        adder.accept(Component.translatable("item.guildmark.locomotive_kit.tip").withStyle(ChatFormatting.DARK_GRAY))
    }
}
