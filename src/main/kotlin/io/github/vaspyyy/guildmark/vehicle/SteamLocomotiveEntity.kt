package io.github.vaspyyy.guildmark.vehicle

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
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
import net.minecraft.tags.BlockTags
import net.minecraft.util.Mth
import net.minecraft.util.Prediction
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.damagesource.DamageSource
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
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseRailBlock
import net.minecraft.world.level.block.state.properties.RailShape
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

/**
 * The Era III Steam-Ley Locomotive: a steel boiler on six drive wheels with a brass smokestack, a cowcatcher and an open
 * engineer's cab whose firebox burns with captured Ley-light.
 *
 * On vanilla rails it runs along the track, block to block (straights, curves and slopes up and down), slowing for curves
 * and for the end of the line ahead of it, and whistling when it pulls away. Off the rails it can only crawl slowly, and it
 * climbs back onto the first rail it rolls over. Whoever boards first drives it (forward opens the regulator, back brakes
 * and then reverses, left and right steer it while crawling, jump blows the whistle, sprint opens the Ley boost); a second
 * rider stands beside them in the cab. Driving works on the server from the driver's keys, as the cog's helm does.
 *
 * Three blows from a player (or one crouching blow from its owner) pack it back into its kit.
 */
class SteamLocomotiveEntity(type: EntityType<out SteamLocomotiveEntity>, level: Level) : VehicleEntity(type, level) {
    /** Who assembled it: they (or an operator) can pack it away with one crouching blow. */
    var owner: UUID? = null

    // ---- On the track, on the server ----

    /** The rail it is on (null: off the rails, crawling), the end of that rail it came in by, and blocks along it from that end. */
    private var railPos: BlockPos? = null
    private var fromEnd: Direction = Direction.NORTH
    private var along = 0.0

    /** Blocks a tick along its own facing (below 0 it is backing up). */
    private var velocity = 0.0
    /** Blocks a tick of fall while off the rails. */
    private var fall = 0.0

    private var whistleCooldown = 0
    private var jumpHeld = false
    private var hits = 0
    private var hitMemory = 0

    // ---- What the clients see (with last tick's) ----

    /** Radians the drive wheels have turned. */
    var wheelSpin = 0f; private set
    var wheelSpinO = 0f; private set

    /** 0 to 1: how brightly the firebox burns (it flares with the regulator open), and a flicker. */
    var firebox = 0.5f; private set
    var fireboxO = 0.5f; private set

    private var chuff = 0

    init {
        blocksBuilding = true
    }

    // ---- Synced values ----

    /** Blocks a tick along its facing, as the server drives it. */
    val speed: Float get() = entityData.get(DATA_SPEED)

    /** Whether it is on the rails. */
    val onRails: Boolean get() = entityData.get(DATA_ON_RAILS)

    /** Whether the Ley boost is open. */
    val boosting: Boolean get() = entityData.get(DATA_BOOST)

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(DATA_SPEED, 0f)
        builder.define(DATA_ON_RAILS, false)
        builder.define(DATA_BOOST, false)
    }

    override fun createInterpolationHandler(): InterpolationHandler = LinearInterpolationHandler.create(this, 3)

    // ---- Being a vehicle ----

    override fun getDropItem(): Item = EmpireVehicles.LOCOMOTIVE_KIT.get()
    override fun getPickResult(): ItemStack = ItemStack(EmpireVehicles.LOCOMOTIVE_KIT.get())
    override fun isPickable(): Boolean = !isRemoved
    override fun isPushable(): Boolean = false
    override fun canBeCollidedWith(other: Entity?): Boolean = false
    override fun causeFallDamage(fallDistance: Double, damageModifier: Float, damageSource: DamageSource): Boolean = false
    override fun skipAttackInteraction(attacker: Entity): Boolean = hasPassenger(attacker)

    override fun canAddPassenger(passenger: Entity): Boolean =
        passengers.size < MAX_PASSENGERS && passenger is LivingEntity && passenger !is SteamLocomotiveEntity

    /** The driver: whoever boarded first, if they're a player. */
    val driver: Player? get() = firstPassenger as? Player

    override fun addPassenger(passenger: Entity) {
        super.addPassenger(passenger)
        if (level().isClientSide || passenger !is ServerPlayer) return
        if (passengers.firstOrNull() === passenger) {
            passenger.sendOverlayMessage(
                Component.translatable(
                    "message.guildmark.vehicle.locomotive_helm",
                    EmpireVehicles.key("key.forward"), EmpireVehicles.key("key.back"), EmpireVehicles.key("key.jump"),
                    EmpireVehicles.key("key.sprint"), EmpireVehicles.key("key.sneak"),
                ),
            )
        } else {
            passenger.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.locomotive_passenger", EmpireVehicles.key("key.sneak")))
        }
    }

    override fun positionRider(passenger: Entity, moveFunction: MoveFunction) {
        val index = passengers.indexOf(passenger)
        if (index < 0) return
        val sx = if (passengers.size < 2) 0.0 else if (index == 0) SEAT_SIDE else -SEAT_SIDE
        val at = localToWorld(sx, SEAT_Y, CAB_Z)
        val seat = passenger.getVehicleAttachmentPoint(this)
        moveFunction.accept(passenger, at.x - seat.x, at.y - seat.y, at.z - seat.z)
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

    /** Off to the side of the cab, on whichever side has room: the driver's side first. */
    override fun getDismountLocationForPassenger(passenger: LivingEntity): Vec3 {
        val level = level()
        val side = if (passengers.indexOf(passenger) == 1) -1.0 else 1.0
        for (reach in doubleArrayOf(1.2, 1.8, 2.5)) {
            for (s in doubleArrayOf(side, -side)) {
                for (dz in doubleArrayOf(CAB_Z, 0.0, 1.0)) {
                    val at = localToWorld(s * reach, 0.0, dz)
                    val base = BlockPos.containing(at.x, y + 1.0, at.z)
                    for (dy in 0..3) {
                        val pos = base.below(dy)
                        val floor = level.getBlockFloorHeight(pos)
                        if (!DismountHelper.isBlockFloorValid(floor)) continue
                        val spot = Vec3(at.x, pos.y + floor, at.z)
                        if (DismountHelper.canDismountTo(level, spot, passenger, Pose.STANDING)) return spot
                    }
                }
            }
        }
        return super.getDismountLocationForPassenger(passenger)
    }

    /** A point in the locomotive's own frame ([sx] to the right, [sy] up, [sz] forward) in the world, as it is now (slopes ignored). */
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
        if (whistleCooldown > 0) whistleCooldown--
        if (hitMemory > 0 && --hitMemory == 0) hits = 0
        val pilot = driver as? ServerPlayer
        val input = pilot?.lastClientInput ?: Input.EMPTY
        if (input.jump() && !jumpHeld && whistleCooldown == 0) whistle(level)
        jumpHeld = input.jump()
        val boost = pilot != null && input.sprint() && input.forward() && railPos != null
        if (boost != boosting) entityData.set(DATA_BOOST, boost)

        if (railPos == null) {
            // Rolled onto a rail? Climb on
            findRailNear(level, blockPosition(), 0)?.let { mountRail(level, it, yRot) }
        }
        if (railPos != null) runOnRails(level, pilot, input, boost) else crawl(level, pilot, input)

        if (abs(velocity) < 1.0e-4) velocity = 0.0
        val speedNow = velocity.toFloat()
        if (abs(speedNow - speed) > 0.005f || (speedNow == 0f && speed != 0f)) entityData.set(DATA_SPEED, speedNow)
        if ((railPos != null) != onRails) entityData.set(DATA_ON_RAILS, railPos != null)
        if (abs(velocity) > 0.25) shoveAside(level)
    }

    /** Driving on the track: the regulator, the brake, the slowing for curves and the buffers ahead, then moving along it. */
    private fun runOnRails(level: ServerLevel, pilot: ServerPlayer?, input: Input, boost: Boolean) {
        val wasStill = abs(velocity) < 0.01
        val shape = railShape(level, railPos!!)
        // The curve or the end of the line coming up, in the way it's moving
        val clear = clearAhead(level, velocity >= 0.0)
        val top = when {
            shape == null -> CRAWL
            shape.isSlope -> SLOPE_SPEED
            boost -> BOOST_SPEED
            else -> MAX_SPEED
        }
        if (pilot != null && input.forward() && !input.backward()) {
            if (wasStill && velocity >= 0.0 && whistleCooldown == 0 && (clear.first > 1.0 || !clear.second)) whistle(level)
            velocity = if (velocity < 0.0) velocity + BRAKE else minOf(top, velocity + if (boost) BOOST_ACCEL else ACCEL)
        } else if (pilot != null && input.backward() && !input.forward()) {
            velocity = if (velocity > 0.0) maxOf(0.0, velocity - BRAKE) else maxOf(-REVERSE_SPEED, velocity - ACCEL)
        } else {
            // Coasting: it runs on a long way before it stops
            velocity = if (velocity > 0.0) maxOf(0.0, velocity - COAST) else minOf(0.0, velocity + COAST)
        }
        // Slow for the curve or the end of the line coming up
        val allowed = minOf(top, CURVE_SPEED + clear.first * CURVE_RUNUP, if (clear.second) clear.first * STOP_RUNUP + 0.02 else Double.MAX_VALUE)
        if (abs(velocity) > allowed) velocity = Mth.sign(velocity) * maxOf(allowed, abs(velocity) - BRAKE * 1.5)

        if (velocity != 0.0) {
            val wanted = abs(velocity)
            val moved = if (velocity > 0.0) walk(level, wanted) else backwards { walk(level, wanted) }
            if (railPos == null) return
            // At the buffers: stopped dead
            if (moved < wanted - 1.0e-6) velocity = 0.0
        }
        placeOnTrack(level, false)
    }

    /** Off the rails: it crawls where it's pointed and steers slowly, falling as anything does. */
    private fun crawl(level: ServerLevel, pilot: ServerPlayer?, input: Input) {
        val ahead = if (pilot == null) 0 else (if (input.forward()) 1 else 0) - (if (input.backward()) 1 else 0)
        val turn = if (pilot == null) 0 else (if (input.right()) 1 else 0) - (if (input.left()) 1 else 0)
        val target = ahead * CRAWL
        velocity += (target - velocity) * 0.1
        if (turn != 0 && abs(velocity) > 0.005) yRot += turn * CRAWL_TURN * Mth.sign(velocity).toFloat()
        xRot = EmpireVehicles.approach(xRot, 0f, 4f)
        fall = if (onGround()) 0.0 else maxOf(fall - 0.08, -1.5)
        deltaMovement = Vec3(EmpireVehicles.forwardX(yRot) * velocity, fall, EmpireVehicles.forwardZ(yRot) * velocity)
        move(MoverType.SELF, deltaMovement)
        if (horizontalCollision) velocity *= 0.5
        if (onGround()) fall = 0.0
    }

    /** Puts it where it is along its rail and turns it to the track (smoothly, unless [snap]). */
    private fun placeOnTrack(level: Level, snap: Boolean) {
        val pos = railPos ?: return
        val shape = railShape(level, pos) ?: return derail()
        // The rail under it was reshaped (a curve laid, say): put back on it facing as near the way it did as can be
        val toEnd = otherEnd(shape, fromEnd) ?: run {
            mountRail(level, pos, yRot)
            return
        }
        val a = endPoint(pos, shape, fromEnd)
        val b = endPoint(pos, shape, toEnd)
        val len = a.distanceTo(b)
        val f = (along / len).coerceIn(0.0, 1.0)
        setPos(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, a.z + (b.z - a.z) * f)
        deltaMovement = Vec3.ZERO
        fall = 0.0
        val dx = (b.x - a.x) / len
        val dy = (b.y - a.y) / len
        val dz = (b.z - a.z) / len
        val yawTo = (atan2(-dx, dz) * Mth.RAD_TO_DEG).toFloat()
        val pitchTo = (-asin(dy.coerceIn(-1.0, 1.0)) * Mth.RAD_TO_DEG).toFloat()
        if (snap) {
            yRot = yawTo
            xRot = pitchTo
        } else {
            val step = TURN_STEP + abs(velocity).toFloat() * TURN_PER_SPEED
            yRot += Mth.clamp(Mth.wrapDegrees(yawTo - yRot), -step, step)
            xRot = EmpireVehicles.approach(xRot, pitchTo, PITCH_STEP)
        }
        resetFallDistance()
    }

    /**
     * Sets it on the rail at [pos], facing along the track the way nearest [yaw], halfway along that rail. False when
     * there's no rail there.
     */
    fun mountRail(level: Level, pos: BlockPos, yaw: Float): Boolean {
        val shape = railShape(level, pos) ?: return false
        val (e0, e1) = ends(shape)
        val fx = EmpireVehicles.forwardX(yaw)
        val fz = EmpireVehicles.forwardZ(yaw)
        // Facing the end its nose points most toward
        val score0 = e0.stepX * fx + e0.stepZ * fz
        val score1 = e1.stepX * fx + e1.stepZ * fz
        val toEnd = if (score0 >= score1) e0 else e1
        railPos = pos.immutable()
        fromEnd = if (toEnd == e0) e1 else e0
        // Where along it lies nearest where it is now
        val a = endPoint(pos, shape, fromEnd)
        val b = endPoint(pos, shape, toEnd)
        val len = a.distanceTo(b)
        val ab = b.subtract(a)
        along = ((position().subtract(a).dot(ab)) / len).coerceIn(0.0, len)
        velocity = velocity.coerceIn(-REVERSE_SPEED, MAX_SPEED)
        placeOnTrack(level, true)
        if (!level.isClientSide) entityData.set(DATA_ON_RAILS, true)
        return true
    }

    private fun derail() {
        railPos = null
        velocity *= 0.3
        (driver as? ServerPlayer)?.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.derailed"))
    }

    /**
     * Runs [dist] blocks on toward the end it faces, rail to rail. Returns how far it got: less when the track ends (or is
     * broken) before it, where it stops at the last rail's end.
     */
    private fun walk(level: Level, dist: Double): Double {
        var left = dist
        var moved = 0.0
        repeat(MAX_RAILS_PER_TICK) {
            val pos = railPos ?: return moved
            val shape = railShape(level, pos) ?: run { derail(); return moved }
            val toEnd = otherEnd(shape, fromEnd) ?: run { mountRail(level, pos, yRot); return moved }
            val len = segmentLength(pos, shape, fromEnd, toEnd)
            if (along + left <= len) {
                along += left
                return moved + left
            }
            val step = len - along
            moved += step
            left -= step
            val next = nextRail(level, pos, shape, toEnd)
            if (next == null) {
                along = len
                return moved
            }
            railPos = next
            fromEnd = toEnd.opposite
            along = 0.0
        }
        return moved
    }

    /** Does [block] with the locomotive turned end for end on the track (its facing is put back afterwards). */
    private inline fun backwards(block: () -> Double): Double {
        val level = level()
        turnOnTrack(level)
        val moved = block()
        turnOnTrack(level)
        return moved
    }

    /** Swaps the end it came in by for the one it's heading to, keeping its place. */
    private fun turnOnTrack(level: Level) {
        val pos = railPos ?: return
        val shape = railShape(level, pos) ?: return
        val toEnd = otherEnd(shape, fromEnd) ?: return
        val len = segmentLength(pos, shape, fromEnd, toEnd)
        fromEnd = toEnd
        along = (len - along).coerceIn(0.0, len)
    }

    /**
     * Blocks of track clear ahead (in the direction it's moving: [forward] or backing up) before a curve or the end of the
     * line, up to [LOOKAHEAD]; and whether what's there is the end of the line.
     */
    private fun clearAhead(level: Level, forward: Boolean): Pair<Double, Boolean> {
        var pos = railPos ?: return 0.0 to true
        var shape = railShape(level, pos) ?: return 0.0 to true
        var from = fromEnd
        var to = otherEnd(shape, from) ?: return 0.0 to true
        var distance = segmentLength(pos, shape, from, to) - along
        if (!forward) {
            val t = from
            from = to
            to = t
            distance = along
        }
        if (isCurve(shape)) return 0.0 to false
        repeat(LOOKAHEAD) {
            val next = nextRail(level, pos, shape, to) ?: return distance to true
            val nextShape = railShape(level, next) ?: return distance to true
            if (isCurve(nextShape)) return distance to false
            from = to.opposite
            to = otherEnd(nextShape, from) ?: return distance to true
            pos = next
            shape = nextShape
            distance += segmentLength(pos, shape, from, to)
            if (distance >= LOOKAHEAD) return distance to false
        }
        return distance to false
    }

    /** Living things on the track in front of it are shoved aside, the way a cowcatcher does. */
    private fun shoveAside(level: ServerLevel) {
        val fx = EmpireVehicles.forwardX(yRot) * Mth.sign(velocity)
        val fz = EmpireVehicles.forwardZ(yRot) * Mth.sign(velocity)
        val box = boundingBox.move(fx * 1.2, 0.0, fz * 1.2).inflate(0.2, 0.0, 0.2)
        for (entity in level.getEntities(this, box) { it is LivingEntity && !it.isPassenger && !hasPassenger(it) }) {
            val away = entity.position().subtract(position())
            val side = EmpireVehicles.rightX(yRot) * away.x + EmpireVehicles.rightZ(yRot) * away.z
            val push = if (side >= 0.0) 1.0 else -1.0
            entity.push(EmpireVehicles.rightX(yRot) * push * 0.6 + fx * abs(velocity) * 0.5, 0.25, EmpireVehicles.rightZ(yRot) * push * 0.6 + fz * abs(velocity) * 0.5)
        }
    }

    private fun clientTick(level: Level) {
        val v = speed
        wheelSpinO = wheelSpin
        wheelSpin = (wheelSpin + v / WHEEL_RADIUS) % TWO_PI
        if (wheelSpin < 0f) wheelSpin += TWO_PI
        fireboxO = firebox
        val burn = (0.45f + abs(v) * 0.5f + (if (boosting) 0.25f else 0f)).coerceAtMost(1f)
        firebox += (burn + (random.nextFloat() - 0.5f) * 0.12f - firebox) * 0.25f

        val moving = abs(v)
        val fx = EmpireVehicles.forwardX(yRot)
        val fz = EmpireVehicles.forwardZ(yRot)
        // Smoke from the stack: a lazy plume standing, a thick rolling one at speed
        val stack = localToWorld(0.0, STACK_Y, STACK_Z)
        val every = if (moving > 0.05f) maxOf(1, (4 - moving * 4f).toInt()) else 7
        if (tickCount % every == 0) {
            level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, stack.x, stack.y, stack.z, -fx * moving * 0.3, 0.06 + moving * 0.04, -fz * moving * 0.3)
        }
        if (moving > 0.05f && random.nextInt(3) == 0) {
            level.addParticle(ParticleTypes.CLOUD, stack.x, stack.y + 0.2, stack.z, -fx * moving * 0.5, 0.05, -fz * moving * 0.5)
        }
        // The Ley firebox: purple motes drifting out of the cab, and sparks thrown when it's worked hard
        val fire = localToWorld(0.0, FIRE_Y, FIRE_Z)
        if (random.nextInt(if (moving > 0.05f) 2 else 5) == 0) {
            level.addParticle(ParticleTypes.PORTAL, fire.x, fire.y, fire.z, (random.nextDouble() - 0.5) * 0.6, random.nextDouble() * 0.3, (random.nextDouble() - 0.5) * 0.6)
        }
        if ((moving > 0.5f || boosting) && random.nextInt(if (boosting) 1 else 3) == 0) {
            val side = if (random.nextBoolean()) 0.55 else -0.55
            val spark = localToWorld(side, 0.15, (random.nextDouble() - 0.5) * 1.6)
            level.addParticle(ParticleTypes.END_ROD, spark.x, spark.y, spark.z, -fx * 0.08, 0.04, -fz * 0.08)
        }
        // Steam hissing from the cylinders as it pulls away, and the chuff of the exhaust in time with the wheels
        if (moving in 0.02f..0.35f && random.nextInt(2) == 0) {
            val cyl = localToWorld(if (random.nextBoolean()) 0.45 else -0.45, 0.35, CYLINDER_Z)
            level.addParticle(ParticleTypes.CLOUD, cyl.x, cyl.y, cyl.z, 0.0, 0.01, 0.0)
        }
        if (moving > 0.02f && onRails) {
            chuff++
            val gap = maxOf(3, (16 - moving * 14f).toInt())
            if (chuff >= gap) {
                chuff = 0
                level.playLocalSound(stack.x, stack.y, stack.z, SoundEvents.GENERIC_EXTINGUISH_FIRE, SoundSource.NEUTRAL, 0.12f + moving * 0.1f, 1.7f + random.nextFloat() * 0.2f, false)
            }
        }
    }

    // ---- Sounds ----

    /** The brass whistle: a bright chime over a high flute note, and a puff of steam from the cab. */
    fun whistle(level: ServerLevel) {
        whistleCooldown = WHISTLE_COOLDOWN
        val at = localToWorld(0.0, STACK_Y - 0.4, 0.3)
        level.playSound(null, at.x, at.y, at.z, SoundEvents.NOTE_BLOCK_FLUTE.value(), SoundSource.NEUTRAL, 1.6f, 1.5f)
        level.playSound(null, at.x, at.y, at.z, SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.NEUTRAL, 1.2f, 1.26f)
        level.playSound(null, at.x, at.y, at.z, SoundEvents.BELL_BLOCK, SoundSource.NEUTRAL, 0.5f, 1.8f)
        level.sendParticles(ParticleTypes.CLOUD, at.x, at.y + 0.3, at.z, 8, 0.1, 0.2, 0.1, 0.03)
    }

    // ---- Clicked on ----

    override fun interact(player: Player, hand: InteractionHand, location: Vec3): InteractionResult {
        val stack = player.getItemInHand(hand)
        if (stack.`is`(Items.NAME_TAG) && stack.has(DataComponents.CUSTOM_NAME)) {
            if (!level().isClientSide) {
                customName = stack.hoverName
                if (!player.abilities.instabuild) stack.shrink(1)
                (level() as? ServerLevel)?.let { whistle(it) }
            }
            return InteractionResult.SUCCESS
        }
        if (player.isSecondaryUseActive) {
            // A crouching click blows the whistle
            (level() as? ServerLevel)?.let { if (whistleCooldown == 0) whistle(it) }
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
            shudder(level)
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
        shudder(level)
        this.damage = this.damage + damage * 10f
        if (this.damage > MAX_DAMAGE) dismantle(level, null)
        return true
    }

    private fun shudder(level: ServerLevel) {
        setHurtDir(-hurtDir)
        setHurtTime(10)
        markHurt()
        level.playSound(null, x, y + 0.7, z, SoundEvents.METAL_HIT, SoundSource.NEUTRAL, 1f, 0.8f + random.nextFloat() * 0.3f)
    }

    /** Packs it into its kit (named as it was): handed to [player] when they did it, else dropped on the spot. */
    fun dismantle(level: ServerLevel, player: Player?) {
        if (isRemoved) return
        ejectPassengers()
        level.sendParticles(ParticleTypes.CLOUD, x, y + 1.0, z, 30, 0.8, 0.6, 1.2, 0.05)
        level.sendParticles(ParticleTypes.PORTAL, x, y + 0.8, z, 40, 0.6, 0.4, 0.9, 0.3)
        level.playSound(null, x, y + 0.8, z, SoundEvents.ANVIL_PLACE, SoundSource.NEUTRAL, 0.5f, 1.4f)
        val kit = EmpireVehicles.kitFor(EmpireVehicles.LOCOMOTIVE_KIT.get(), customName)
        if (player != null) {
            player.inventory.placeItemBackInInventory(kit, Prediction.SERVER_ONLY)
            player.sendOverlayMessage(Component.translatable("message.guildmark.vehicle.locomotive_dismantled"))
        } else if (level.gameRules.get(GameRules.ENTITY_DROPS)) {
            spawnAtLocation(level, kit)
        }
        discard()
    }

    // ---- Saved ----

    override fun addAdditionalSaveData(output: ValueOutput) {
        owner?.let { output.store("owner", UUIDUtil.CODEC, it) }
        railPos?.let { output.store("rail", BlockPos.CODEC, it) }
        output.putInt("from_end", fromEnd.get2DDataValue())
        output.putDouble("along", along)
        output.putDouble("velocity", velocity)
        output.putFloat("damage", damage)
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        owner = input.read("owner", UUIDUtil.CODEC).orElse(null)
        railPos = input.read("rail", BlockPos.CODEC).orElse(null)
        fromEnd = Direction.from2DDataValue(input.getIntOr("from_end", Direction.NORTH.get2DDataValue()))
        along = input.getDoubleOr("along", 0.0)
        velocity = input.getDoubleOr("velocity", 0.0)
        damage = input.getFloatOr("damage", 0f)
    }

    companion object {
        private val DATA_SPEED: EntityDataAccessor<Float> = SynchedEntityData.defineId(SteamLocomotiveEntity::class.java, EntityDataSerializers.FLOAT)
        private val DATA_ON_RAILS: EntityDataAccessor<Boolean> = SynchedEntityData.defineId(SteamLocomotiveEntity::class.java, EntityDataSerializers.BOOLEAN)
        private val DATA_BOOST: EntityDataAccessor<Boolean> = SynchedEntityData.defineId(SteamLocomotiveEntity::class.java, EntityDataSerializers.BOOLEAN)

        const val MAX_PASSENGERS = 2

        /** Blocks a tick: flat out, with the Ley boost open, on a slope, through a curve, backing up, and crawling off the rails. */
        const val MAX_SPEED = 1.1
        const val BOOST_SPEED = 1.5
        const val SLOPE_SPEED = 0.7
        const val CURVE_SPEED = 0.45
        const val REVERSE_SPEED = 0.3
        const val CRAWL = 0.06
        /** Blocks a tick gained each tick with the regulator open (and boosted), lost braking and coasting. */
        private const val ACCEL = 0.012
        private const val BOOST_ACCEL = 0.02
        private const val BRAKE = 0.035
        private const val COAST = 0.003
        /** Blocks a tick more allowed for each clear block before a curve, and before the end of the line. */
        private const val CURVE_RUNUP = 0.06
        private const val STOP_RUNUP = 0.07
        /** Blocks of track looked down for curves and buffers. */
        private const val LOOKAHEAD = 16
        private const val MAX_RAILS_PER_TICK = 8
        /** Degrees a tick it turns to the track (more the faster it goes), its pitch on slopes, and its steering off the rails. */
        private const val TURN_STEP = 9f
        private const val TURN_PER_SPEED = 30f
        private const val PITCH_STEP = 6f
        private const val CRAWL_TURN = 2.5f

        /** Blocks above a rail's block its wheels run at. */
        const val RAIL_Y = 0.0625

        /** Where the cab's riders stand, the smokestack's top, the firebox and the cylinders, in blocks from its middle. */
        private const val SEAT_Y = 0.62
        private const val SEAT_SIDE = 0.22
        private const val CAB_Z = -0.8
        private const val STACK_Y = 2.45
        private const val STACK_Z = 0.81
        private const val FIRE_Y = 0.95
        private const val FIRE_Z = -0.5
        private const val CYLINDER_Z = 0.94
        /** Blocks: the drive wheels' radius. */
        private const val WHEEL_RADIUS = 0.3125f

        private const val WHISTLE_COOLDOWN = 40
        const val HITS_TO_DISMANTLE = 3
        private const val HIT_MEMORY = 100
        private const val MAX_DAMAGE = 80f
        private const val TWO_PI = (Math.PI * 2).toFloat()

        // ---- Rails ----

        /** Whether there's a vanilla (or modded) rail at [pos]. */
        fun isRail(level: BlockGetter, pos: BlockPos): Boolean {
            val state = level.getBlockState(pos)
            return state.block is BaseRailBlock || state.`is`(BlockTags.RAILS)
        }

        /** The shape of the rail at [pos], or null if there's none. */
        fun railShape(level: BlockGetter, pos: BlockPos): RailShape? {
            val state = level.getBlockState(pos)
            val block = state.block as? BaseRailBlock ?: return null
            return state.getValue(block.shapeProperty)
        }

        /** The rail nearest [pos] within [radius] blocks (itself, then the block under it, then outward). */
        fun findRailNear(level: BlockGetter, pos: BlockPos, radius: Int): BlockPos? {
            if (railShape(level, pos) != null) return pos
            if (railShape(level, pos.below()) != null) return pos.below()
            if (railShape(level, pos.above()) != null && radius > 0) return pos.above()
            var best: BlockPos? = null
            var bestD = Int.MAX_VALUE
            for (dx in -radius..radius) for (dy in -radius..radius) for (dz in -radius..radius) {
                val d = dx * dx + dy * dy + dz * dz
                if (d >= bestD) continue
                val at = pos.offset(dx, dy, dz)
                if (railShape(level, at) != null) {
                    best = at
                    bestD = d
                }
            }
            return best
        }

        /** The two ends of a rail of [shape] (a sloped rail's high end second). */
        fun ends(shape: RailShape): Pair<Direction, Direction> = when (shape) {
            RailShape.NORTH_SOUTH -> Direction.NORTH to Direction.SOUTH
            RailShape.EAST_WEST -> Direction.WEST to Direction.EAST
            RailShape.ASCENDING_EAST -> Direction.WEST to Direction.EAST
            RailShape.ASCENDING_WEST -> Direction.EAST to Direction.WEST
            RailShape.ASCENDING_NORTH -> Direction.SOUTH to Direction.NORTH
            RailShape.ASCENDING_SOUTH -> Direction.NORTH to Direction.SOUTH
            RailShape.SOUTH_EAST -> Direction.SOUTH to Direction.EAST
            RailShape.SOUTH_WEST -> Direction.SOUTH to Direction.WEST
            RailShape.NORTH_WEST -> Direction.NORTH to Direction.WEST
            RailShape.NORTH_EAST -> Direction.NORTH to Direction.EAST
        }

        /** The end a sloped rail rises toward, or null for a level one. */
        fun highEnd(shape: RailShape): Direction? = when (shape) {
            RailShape.ASCENDING_EAST -> Direction.EAST
            RailShape.ASCENDING_WEST -> Direction.WEST
            RailShape.ASCENDING_NORTH -> Direction.NORTH
            RailShape.ASCENDING_SOUTH -> Direction.SOUTH
            else -> null
        }

        fun isCurve(shape: RailShape): Boolean = when (shape) {
            RailShape.SOUTH_EAST, RailShape.SOUTH_WEST, RailShape.NORTH_WEST, RailShape.NORTH_EAST -> true
            else -> false
        }

        /** The end of a rail of [shape] across from [end], or null if [end] isn't one of its ends. */
        fun otherEnd(shape: RailShape, end: Direction): Direction? {
            val (a, b) = ends(shape)
            return when (end) {
                a -> b
                b -> a
                else -> null
            }
        }

        /** Where the wheels run at [end] of the rail at [pos]: the middle of that edge, a block up at a slope's high end. */
        fun endPoint(pos: BlockPos, shape: RailShape, end: Direction): Vec3 = Vec3(
            pos.x + 0.5 + end.stepX * 0.5,
            pos.y + RAIL_Y + if (highEnd(shape) == end) 1.0 else 0.0,
            pos.z + 0.5 + end.stepZ * 0.5,
        )

        fun segmentLength(pos: BlockPos, shape: RailShape, from: Direction, to: Direction): Double =
            endPoint(pos, shape, from).distanceTo(endPoint(pos, shape, to))

        /**
         * The rail the track runs on to past [toEnd] of the rail of [shape] at [pos], if it's laid so the two join: the
         * neighbour on that side (a block up past a slope's high end), or the one a block down when the track slopes down.
         */
        fun nextRail(level: BlockGetter, pos: BlockPos, shape: RailShape, toEnd: Direction): BlockPos? {
            val rising = highEnd(shape) == toEnd
            val level0 = if (rising) pos.relative(toEnd).above() else pos.relative(toEnd)
            val back = toEnd.opposite
            railShape(level, level0)?.let { s ->
                // It must join on this side, and not rise toward us from this level
                if (otherEnd(s, back) != null && highEnd(s) != back) return level0
            }
            if (!rising) {
                val down = level0.below()
                railShape(level, down)?.let { s ->
                    // A slope falling away: its high end faces us
                    if (highEnd(s) == back) return down
                }
            }
            return null
        }

    }
}
