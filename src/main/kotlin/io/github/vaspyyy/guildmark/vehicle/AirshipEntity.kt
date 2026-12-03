package io.github.vaspyyy.guildmark.vehicle

import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.util.Prediction
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.InterpolationHandler
import net.minecraft.world.entity.LinearInterpolationHandler
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Input
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.vehicle.DismountHelper
import net.minecraft.world.entity.vehicle.VehicleEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * The Imperial Airship: a wooden-and-brass hull hung under a striped gasbag, pushed by a rear propeller and two side
 * turbines. It flies wherever its driver steers it and hovers, bobbing gently on its buoyancy, when nobody does.
 *
 * Whoever boards first takes the helm, a second rider sits at the bow. The driver's keys work it on the server (the same
 * way the cog's helm does, from [ServerPlayer.getLastClientInput]): forward and back thrust it ahead or astern, left and
 * right turn it, jump climbs and sprint sinks; thrusting while looking up climbs and looking down glides it gently down.
 * It never falls and never takes fall damage, and anyone stepping off in mid-air floats down on slow falling.
 *
 * Three blows from a player (or one crouching blow from its owner) pack it back into its kit.
 */
class AirshipEntity(type: EntityType<out AirshipEntity>, level: Level) : VehicleEntity(type, level) {
    /** Who launched it: they (or an operator) can pack it away with one crouching blow. */
    var owner: UUID? = null

    // ---- Flying, on the server ----

    /** Blocks a tick ahead (below 0 astern), blocks a tick up, and degrees a tick turning (above 0 to starboard). */
    private var speed = 0.0
    private var climb = 0.0
    private var yawRate = 0f

    /** Blows taken from players lately, and the ticks before they are forgotten. */
    private var hits = 0
    private var hitMemory = 0
    private var humCooldown = 0

    // ---- What the clients see, worked out on their side (with last tick's) ----

    /** Radians the rear propeller and the turbine fans have turned. */
    var propSpin = 0f; private set
    var propSpinO = 0f; private set
    var fanSpin = 0f; private set
    var fanSpinO = 0f; private set

    /** Degrees banked into a turn (above 0 the port side down), and degrees nose up as it climbs. */
    var bank = 0f; private set
    var bankO = 0f; private set
    var tilt = 0f; private set
    var tiltO = 0f; private set

    /** Degrees the tail rudder is put over (above 0 to starboard). */
    var rudder = 0f; private set
    var rudderO = 0f; private set

    init {
        isNoGravity = true
        noPhysics = false
        blocksBuilding = true
    }

    // ---- Synced values ----

    /** How hard it is driven, -1 full astern to 1 full ahead. */
    val thrust: Float get() = entityData.get(DATA_THRUST)

    /** Which way the helm is put over: -1 to port, 0, 1 to starboard. */
    val helm: Int get() = entityData.get(DATA_HELM).toInt()

    /** Blocks a tick it is climbing (below 0 sinking). */
    val lift: Float get() = entityData.get(DATA_LIFT)

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(DATA_THRUST, 0f)
        builder.define(DATA_HELM, 0.toByte())
        builder.define(DATA_LIFT, 0f)
    }

    override fun createInterpolationHandler(): InterpolationHandler = LinearInterpolationHandler.create(this, 3)

    // ---- Being a vehicle ----

    override fun getDropItem(): Item = EmpireVehicles.AIRSHIP_KIT.get()
    override fun getPickResult(): ItemStack = ItemStack(EmpireVehicles.AIRSHIP_KIT.get())
    override fun isPickable(): Boolean = !isRemoved
    override fun isPushable(): Boolean = false
    override fun canBeCollidedWith(other: Entity?): Boolean = false
    override fun causeFallDamage(fallDistance: Double, damageModifier: Float, damageSource: DamageSource): Boolean = false
    override fun skipAttackInteraction(attacker: Entity): Boolean = hasPassenger(attacker)

    override fun canAddPassenger(passenger: Entity): Boolean =
        passengers.size < MAX_PASSENGERS && passenger is LivingEntity && passenger !is AirshipEntity

    /** The driver: whoever sits at the helm (the first aboard), if they're a player. */
    val driver: Player? get() = firstPassenger as? Player

    override fun addPassenger(passenger: Entity) {
        super.addPassenger(passenger)
        val level = level() as? ServerLevel ?: return
        if (passenger is ServerPlayer) {
            if (passengers.firstOrNull() === passenger) {
                passenger.sendOverlayMessage(
                    Component.translatable(
                        "message.guildmark.vehicle.airship_helm",
                        EmpireVehicles.key("key.forward"), EmpireVehicles.key("key.back"), EmpireVehicles.key("key.left"),
                        EmpireVehicles.key("key.right"), EmpireVehicles.key("key.jump"), EmpireVehicles.key("key.sprint"),
                        EmpireVehicles.key("key.sneak"),
                    ),
                )
                chime(level)
            } else {
                passenger.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.airship_passenger", EmpireVehicles.key("key.sneak")))
            }
        }
    }

    override fun removePassenger(passenger: Entity) {
        super.removePassenger(passenger)
        if (level().isClientSide || passenger !is LivingEntity) return
        // Stepping off in mid-air: they float down instead of falling, for as long as the drop needs
        passenger.resetFallDistance()
        val drop = heightAboveGround()
        if (drop > SAFE_DROP) {
            val ticks = (drop * 2.5 + 60.0).toInt().coerceAtMost(2400)
            passenger.addEffect(MobEffectInstance(MobEffects.SLOW_FALLING, ticks, 0, false, false, true))
        }
    }

    /** Blocks from its keel down to the first solid block or liquid below (up to [GROUND_SCAN]). */
    private fun heightAboveGround(): Double {
        val level = level()
        val cursor = BlockPos.MutableBlockPos(Mth.floor(x), Mth.floor(y), Mth.floor(z))
        for (dy in 0..GROUND_SCAN) {
            val state = level.getBlockState(cursor)
            if (!state.isAir && (!state.getCollisionShape(level, cursor).isEmpty || !state.fluidState.isEmpty)) {
                return (y - (cursor.y + 1)).coerceAtLeast(0.0)
            }
            cursor.move(0, -1, 0)
        }
        return GROUND_SCAN.toDouble()
    }

    override fun positionRider(passenger: Entity, moveFunction: MoveFunction) {
        val index = passengers.indexOf(passenger)
        if (index < 0) return
        val at = localToWorld(0.0, SEAT_Y, if (index == 0) DRIVER_Z else PASSENGER_Z)
        val seat = passenger.getVehicleAttachmentPoint(this)
        moveFunction.accept(passenger, at.x - seat.x, at.y - seat.y, at.z - seat.z)
        // Everyone aboard turns with the ship, still free to look about
        val turned = Mth.wrapDegrees(yRot - yRotO)
        if (passenger.isLocalInstanceAuthoritative && turned != 0f) {
            passenger.yRot = passenger.yRot + turned
            passenger.yHeadRot = passenger.yHeadRot + turned
        }
        passenger.setYBodyRot(yRot)
        if (passenger is Mob) {
            passenger.yRot = yRot
            passenger.clampHeadRotationToBody()
        }
    }

    /**
     * Somewhere to step off to: solid ground beside the hull a few blocks down at most, or failing that the air beside
     * it (the rider then floats down, see [removePassenger]).
     */
    override fun getDismountLocationForPassenger(passenger: LivingEntity): Vec3 {
        val level = level()
        val side = if (passengers.indexOf(passenger) == 1) -1.0 else 1.0
        for (reach in doubleArrayOf(2.0, 2.8, 3.6)) {
            for (s in doubleArrayOf(side, -side)) {
                for (dz in doubleArrayOf(0.0, 1.2, -1.2)) {
                    val at = localToWorld(s * reach, 0.0, dz)
                    val base = BlockPos.containing(at.x, y + 1.0, at.z)
                    for (dy in 0..4) {
                        val pos = base.below(dy)
                        val floor = level.getBlockFloorHeight(pos)
                        if (!DismountHelper.isBlockFloorValid(floor)) continue
                        val spot = Vec3(at.x, pos.y + floor, at.z)
                        if (DismountHelper.canDismountTo(level, spot, passenger, Pose.STANDING)) return spot
                    }
                }
            }
        }
        val air = localToWorld(side * 2.2, 0.2, 0.0)
        return Vec3(air.x, air.y, air.z)
    }

    // ---- Where things are on it ----

    /** A point in the airship's own frame ([sx] to starboard, [sy] up, [sz] forward) in the world, as it is now. */
    fun localToWorld(sx: Double, sy: Double, sz: Double): Vec3 = Vec3(
        x + EmpireVehicles.rightX(yRot) * sx + EmpireVehicles.forwardX(yRot) * sz,
        y + sy,
        z + EmpireVehicles.rightZ(yRot) * sx + EmpireVehicles.forwardZ(yRot) * sz,
    )

    // ---- Ticking ----

    override fun tick() {
        if (hurtTime > 0) setHurtTime(hurtTime - 1)
        super.tick()
        val level = level()
        if (level is ServerLevel) serverTick(level) else clientTick(level)
    }

    private fun serverTick(level: ServerLevel) {
        if (hitMemory > 0 && --hitMemory == 0) hits = 0
        if (humCooldown > 0) humCooldown--
        val pilot = driver as? ServerPlayer
        val input = pilot?.lastClientInput ?: Input.EMPTY
        val ahead = (if (input.forward()) 1 else 0) - (if (input.backward()) 1 else 0)
        val turn = (if (input.right()) 1 else 0) - (if (input.left()) 1 else 0)

        // Thrust: it gathers way slowly and loses it a little quicker
        val target = when {
            ahead > 0 -> CRUISE
            ahead < 0 -> -ASTERN
            else -> 0.0
        }
        speed += (target - speed) * (if (abs(target) > abs(speed)) ACCEL else DRAG)
        if (abs(speed) < 1.0e-4) speed = 0.0

        // The helm: it swings round quickest hovering, a little slower at speed
        val pace = min(1.0, abs(speed) / CRUISE).toFloat()
        val turnTarget = turn * (TURN_HOVER - (TURN_HOVER - TURN_CRUISE) * pace)
        yawRate += (turnTarget - yawRate) * 0.2f
        if (abs(yawRate) < 1.0e-3f) yawRate = 0f

        // Up and down: jump climbs, sprint sinks; thrusting, it climbs where its driver looks up and glides down gently where they look down
        var climbTarget = 0.0
        if (input.jump()) climbTarget += CLIMB
        if (input.sprint()) climbTarget -= SINK
        if (pilot != null && ahead != 0) {
            val pitch = pilot.xRot
            if (abs(pitch) > PITCH_DEADZONE) {
                val along = -sin(pitch * Mth.DEG_TO_RAD) * abs(speed) * LOOK_CLIMB
                climbTarget += if (along < 0.0) along * 0.5 else along
            }
        }
        // Idle, it rides its buoyancy in a slow swell
        if (climbTarget == 0.0) climbTarget = sin(tickCount * BOB_RATE) * BOB_LIFT
        // Pushing into a hillside lifts it over; it never climbs out of the world
        if (horizontalCollision && abs(speed) > 0.05) climbTarget = maxOf(climbTarget, 0.22)
        if (isInWater) climbTarget = maxOf(climbTarget, 0.15)
        climbTarget = climbTarget.coerceIn(-SINK, CLIMB)
        if (y > level.maxY - CEILING_MARGIN) climbTarget = minOf(climbTarget, 0.0)
        climb += (climbTarget - climb) * 0.12

        val yawNew = yRot + yawRate
        yRot = yawNew
        deltaMovement = Vec3(EmpireVehicles.forwardX(yawNew) * speed, climb, EmpireVehicles.forwardZ(yawNew) * speed)
        move(MoverType.SELF, deltaMovement)
        if (horizontalCollision) speed *= 0.6
        if (verticalCollision) climb = 0.0
        resetFallDistance()

        // Synced for the propeller, the rudder, the bank and the exhaust (only when it changes enough to show)
        val thrustNow = (speed / CRUISE).toFloat()
        if (abs(thrustNow - thrust) > 0.01f || (thrustNow == 0f && thrust != 0f)) entityData.set(DATA_THRUST, thrustNow)
        if (turn != helm) entityData.set(DATA_HELM, turn.toByte())
        val liftNow = climb.toFloat()
        if (abs(liftNow - lift) > 0.005f) entityData.set(DATA_LIFT, liftNow)

        // A soft magitech hum while it's driven
        if (pilot != null && abs(speed) > 0.1 && humCooldown == 0) {
            humCooldown = 70
            level.playSound(null, x, y + 1.5, z, SoundEvents.BEACON_AMBIENT, SoundSource.NEUTRAL, 0.35f, 1.4f + abs(thrustNow) * 0.4f)
        }
    }

    private fun clientTick(level: Level) {
        val drive = thrust
        propSpinO = propSpin
        fanSpinO = fanSpin
        propSpin = (propSpin + 0.18f + abs(drive) * 1.05f) % TWO_PI
        fanSpin = (fanSpin + 0.3f + abs(drive) * 1.4f) % TWO_PI
        rudderO = rudder
        rudder = EmpireVehicles.approach(rudder, helm * RUDDER_DEGREES, 3f)
        bankO = bank
        tiltO = tilt
        val turning = Mth.wrapDegrees(yRot - yRotO)
        bank += ((-turning * (2.2f + abs(drive) * 3.5f)).coerceIn(-14f, 14f) - bank) * 0.12f
        tilt += ((lift * 28f).coerceIn(-9f, 9f) - tilt) * 0.1f

        // Turbine exhaust: cloud pouring out astern of both turbines while driven, a wisp now and then idling, and Ley sparks
        val back = -0.06 - abs(drive) * 0.12
        val fx = EmpireVehicles.forwardX(yRot)
        val fz = EmpireVehicles.forwardZ(yRot)
        for (side in doubleArrayOf(-1.0, 1.0)) {
            val at = localToWorld(side * TURBINE_X, TURBINE_Y, NOZZLE_Z)
            if (abs(drive) > 0.05f || tickCount % 12 == 0) {
                level.addParticle(ParticleTypes.CLOUD, at.x, at.y, at.z, fx * back + (random.nextDouble() - 0.5) * 0.02, 0.01, fz * back + (random.nextDouble() - 0.5) * 0.02)
            }
            if (abs(drive) > 0.3f && random.nextInt(3) == 0) {
                level.addParticle(ParticleTypes.END_ROD, at.x, at.y, at.z, fx * back * 0.5, (random.nextDouble() - 0.5) * 0.03, fz * back * 0.5)
            }
        }
        // The Ley crystal amidships sheds a mote now and then
        if (tickCount % 9 == 0) {
            val core = localToWorld(0.0, 1.05, CRYSTAL_Z)
            level.addParticle(ParticleTypes.END_ROD, core.x, core.y, core.z, 0.0, 0.02, 0.0)
        }
    }

    // ---- Sounds ----

    /** The ship's bell: a bell and a high chime together. */
    fun chime(level: ServerLevel) {
        level.playSound(null, x, y + 1.5, z, SoundEvents.BELL_BLOCK, SoundSource.NEUTRAL, 0.9f, 1.3f)
        level.playSound(null, x, y + 1.5, z, SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.NEUTRAL, 1.0f, 1.2f)
    }

    // ---- Clicked on ----

    override fun interact(player: Player, hand: InteractionHand, location: Vec3): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (stack.`is`(Items.NAME_TAG) && stack.has(DataComponents.CUSTOM_NAME)) {
            if (!level().isClientSide) {
                customName = stack.hoverName
                if (!player.abilities.instabuild) stack.shrink(1)
                (level() as? ServerLevel)?.let { chime(it) }
            }
            return InteractionResult.SUCCESS
        }
        if (player.isSecondaryUseActive) {
            // A crouching click rings its bell
            (level() as? ServerLevel)?.let { chime(it) }
            return InteractionResult.SUCCESS
        }
        if (hasPassenger(player)) return InteractionResult.PASS
        if (!canAddPassenger(player)) {
            if (!level().isClientSide) player.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.full"))
            return InteractionResult.PASS
        }
        if (!level().isClientSide) player.startRiding(this)
        return InteractionResult.SUCCESS
    }

    // ---- Struck ----

    override fun hurtServer(level: ServerLevel, source: DamageSource, damage: Float): Boolean {
        if (isRemoved || isInvulnerableToBase(source)) return false
        val attacker = source.entity
        if (attacker is Player && source.directEntity === attacker) {
            if (hasPassenger(attacker)) return false
            shudder(level, SoundEvents.WOOD_HIT)
            val owned = EmpireVehicles.mayDismantle(owner, attacker)
            if ((attacker.isShiftKeyDown || attacker.abilities.instabuild) && owned) {
                dismantle(level, attacker)
                return true
            }
            hits++
            hitMemory = HIT_MEMORY
            if (hits >= HITS_TO_DISMANTLE) {
                dismantle(level, attacker)
            } else {
                attacker.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.dismantle_hint", HITS_TO_DISMANTLE - hits))
            }
            return true
        }
        // Arrows, fire, monsters and blasts wear its hull down; worn through, it comes apart into its kit
        shudder(level, SoundEvents.WOOD_HIT)
        this.damage = this.damage + damage * 10f
        if (this.damage > MAX_DAMAGE) dismantle(level, null)
        return true
    }

    private fun shudder(level: ServerLevel, sound: net.minecraft.sounds.SoundEvent) {
        setHurtDir(-hurtDir)
        setHurtTime(10)
        markHurt()
        level.playSound(null, x, y + 0.8, z, sound, SoundSource.NEUTRAL, 1f, 0.8f + random.nextFloat() * 0.3f)
    }

    /**
     * Packs it back into its kit (named as it was): handed to [player] when they did it, else dropped where it hung.
     * Everyone aboard is let off first (floating down, see [removePassenger]).
     */
    fun dismantle(level: ServerLevel, player: Player?) {
        if (isRemoved) return
        ejectPassengers()
        level.sendParticles(ParticleTypes.CLOUD, x, y + 1.2, z, 50, 1.6, 0.8, 2.2, 0.05)
        level.sendParticles(ParticleTypes.END_ROD, x, y + 2.5, z, 16, 1.2, 1.0, 1.6, 0.03)
        level.playSound(null, x, y + 1.0, z, SoundEvents.ARMOR_EQUIP_GENERIC.value(), SoundSource.NEUTRAL, 1f, 0.8f)
        chime(level)
        val kit = EmpireVehicles.kitFor(EmpireVehicles.AIRSHIP_KIT.get(), customName)
        if (player != null) {
            player.inventory.placeItemBackInInventory(kit, Prediction.SERVER_ONLY)
            player.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.airship_dismantled"))
        } else if (level.gameRules.get(GameRules.ENTITY_DROPS)) {
            spawnAtLocation(level, kit)
        }
        discard()
    }

    // ---- Saved ----

    override fun addAdditionalSaveData(output: ValueOutput) {
        owner?.let { output.store("owner", UUIDUtil.CODEC, it) }
        output.putFloat("damage", damage)
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        owner = input.read("owner", UUIDUtil.CODEC).orElse(null)
        damage = input.getFloatOr("damage", 0f)
    }

    companion object {
        private val DATA_THRUST: EntityDataAccessor<Float> = SynchedEntityData.defineId(AirshipEntity::class.java, EntityDataSerializers.FLOAT)
        private val DATA_HELM: EntityDataAccessor<Byte> = SynchedEntityData.defineId(AirshipEntity::class.java, EntityDataSerializers.BYTE)
        private val DATA_LIFT: EntityDataAccessor<Float> = SynchedEntityData.defineId(AirshipEntity::class.java, EntityDataSerializers.FLOAT)

        const val MAX_PASSENGERS = 2

        /** Blocks a tick at full speed ahead, and astern. */
        const val CRUISE = 0.75
        const val ASTERN = 0.25
        /** How quickly it gathers way, and loses it with nothing driving it. */
        private const val ACCEL = 0.025
        private const val DRAG = 0.04
        /** Degrees a tick it turns with the helm hard over: hovering, and at full speed. */
        private const val TURN_HOVER = 3.2f
        private const val TURN_CRUISE = 2.2f
        /** Blocks a tick it climbs on jump and sinks on sprint; and how much of its speed looking up turns into climb. */
        private const val CLIMB = 0.32
        private const val SINK = 0.26
        private const val LOOK_CLIMB = 0.85
        /** Degrees of look up or down that do nothing, so a level gaze keeps it level. */
        private const val PITCH_DEADZONE = 12f
        /** The idle swell: radians a tick, and blocks a tick of lift at its height. */
        private const val BOB_RATE = 0.07f
        private const val BOB_LIFT = 0.012
        /** It stays this many blocks under the top of the world. */
        private const val CEILING_MARGIN = 6

        /** Where its riders sit and its turbines and crystal are, in blocks from its middle at its keel. */
        private const val SEAT_Y = 0.65
        private const val DRIVER_Z = -0.85
        private const val PASSENGER_Z = 0.7
        private const val TURBINE_X = 1.125
        private const val TURBINE_Y = 1.5
        private const val NOZZLE_Z = -0.95
        private const val CRYSTAL_Z = -0.12

        /** Blocks of clear air its gasbag needs above its hull to be launched. */
        const val GASBAG_CLEARANCE = 3.5

        /** Degrees the rudder swings over. */
        private const val RUDDER_DEGREES = 25f

        /** Blows from a player that pack it away, and the ticks they are remembered. Hull wear from anything else that breaks it. */
        const val HITS_TO_DISMANTLE = 3
        private const val HIT_MEMORY = 100
        private const val MAX_DAMAGE = 80f

        /** A rider stepping off higher than this floats down. */
        private const val SAFE_DROP = 2.5
        private const val GROUND_SCAN = 384

        private const val TWO_PI = (Math.PI * 2).toFloat()
    }
}
