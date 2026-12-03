package io.github.vaspyyy.guildmark.entity

import io.github.vaspyyy.guildmark.faction.SwornKnight
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.DifficultyInstance
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.SpawnGroupData
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.goal.FloatGoal
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal
import net.minecraft.world.entity.ai.goal.MoveTowardsRestrictionGoal
import net.minecraft.world.entity.ai.goal.MoveTowardsTargetGoal
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal
import net.minecraft.world.entity.animal.golem.AbstractGolem
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.Level
import net.minecraft.world.level.ServerLevelAccessor
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.AABB

/**
 * A Consecrated Civic Ward-Golem: a city's brass-and-steel sentinel. It walks a patrol round the spot it was raised on
 * (its home, [PATROL_RADIUS] blocks), and goes for hostile creatures ([Enemy]) that come near; never a player, a
 * townsperson, a guild member or any other friend, whoever strikes it. Its fists hit like an iron golem's, and when
 * foes crowd it, or one stands close, it raises both fists and brings them down in a golden Ward-Slam: every foe within
 * [SLAM_RADIUS] blocks is struck and thrown, a ring of light runs out over the ground and the city hears an anvil's
 * chime. It mends slowly on its own.
 */
class WardGolemEntity(type: EntityType<out WardGolemEntity>, level: Level) : AbstractGolem(type, level) {
    /** The move it's making, as the clients see it ([SLAM], [PUNCH] or 0). */
    val move = EmpireMove()
    val moveId: Int get() = if (level().isClientSide) move.clientId else move.id

    /** The city it keeps (shown in its name), and where it was raised. */
    var cityName: String = ""
        private set
    var home: BlockPos? = null
        private set

    private var slamCooldown = 40

    init {
        xpReward = 0
    }

    /** Raises it to keep [pos] (and the city [city], if named). */
    fun keep(pos: BlockPos, city: String?) {
        home = pos
        setHomeTo(pos, PATROL_RADIUS)
        cityName = city?.trim().orEmpty()
        if (cityName.isNotEmpty()) {
            customName = Component.translatable("entity.guildmark.ward_golem.of", cityName).withStyle(ChatFormatting.GOLD)
        }
    }

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(MOVE, 0)
    }

    override fun onSyncedDataUpdated(accessor: EntityDataAccessor<*>) {
        super.onSyncedDataUpdated(accessor)
        if (MOVE == accessor && level().isClientSide) move.seen(entityData.get(MOVE), tickCount)
    }

    override fun registerGoals() {
        goalSelector.addGoal(0, FloatGoal(this))
        goalSelector.addGoal(1, HoldStillGoal { move.id == SLAM })
        goalSelector.addGoal(2, MeleeAttackGoal(this, 1.0, true))
        goalSelector.addGoal(3, MoveTowardsTargetGoal(this, 0.9, 32f))
        goalSelector.addGoal(4, MoveTowardsRestrictionGoal(this, 0.8))
        goalSelector.addGoal(5, WaterAvoidingRandomStrollGoal(this, 0.6))
        goalSelector.addGoal(7, LookAtPlayerGoal(this, Player::class.java, 8f))
        goalSelector.addGoal(8, RandomLookAroundGoal(this))
        targetSelector.addGoal(2, NearestAttackableTargetGoal(this, Mob::class.java, 5, false, false) { target, _ -> isFoe(target) })
    }

    override fun finalizeSpawn(level: ServerLevelAccessor, difficulty: DifficultyInstance, spawnReason: EntitySpawnReason, groupData: SpawnGroupData?): SpawnGroupData? {
        val data = super.finalizeSpawn(level, difficulty, spawnReason, groupData)
        if (home == null) keep(blockPosition(), null)
        return data
    }

    // ---- Who it fights ----

    /** A hostile creature: never a player, a townsperson, a sworn knight (who may be an ally), a creeper or a golem. */
    fun isFoe(target: LivingEntity): Boolean =
        target.isAlive && target is Enemy && target !is Creeper && target !is SwornKnight && target !is AbstractGolem

    override fun canAttack(target: LivingEntity): Boolean = isFoe(target) && super.canAttack(target)

    override fun setTarget(target: LivingEntity?) {
        super.setTarget(if (target != null && !isFoe(target)) null else target)
    }

    override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean {
        val hurt = super.hurtServer(level, source, amount)
        // Struck by a foe: that one is next. Struck by anyone else: it bears it.
        val by = source.entity
        if (hurt && by is LivingEntity && by !== this && isFoe(by) && (target == null || random.nextInt(3) == 0)) target = by
        return hurt
    }

    override fun doPush(entity: Entity) {
        if (entity is LivingEntity && isFoe(entity) && random.nextInt(20) == 0) target = entity
        super.doPush(entity)
    }

    // ---- Every tick ----

    override fun customServerAiStep(level: ServerLevel) {
        super.customServerAiStep(level)
        move.tick()
        if (slamCooldown > 0) slamCooldown--
        // It mends slowly, faster when nothing threatens its city
        if (tickCount % (if (target == null) 40 else 100) == 0 && health < maxHealth) heal(1f)

        when (move.id) {
            SLAM -> slam(level)
            PUNCH -> if (move.ticks >= PUNCH_TICKS) entityData.set(MOVE, move.stop())
            else -> {
                val target = target
                if (target != null && slamCooldown <= 0 && onGround()) {
                    val crowd = foesWithin(level, SLAM_RADIUS - 0.5).size
                    if (crowd >= 2 || (distanceToSqr(target) < 3.2 * 3.2 && random.nextInt(4) == 0)) {
                        entityData.set(MOVE, move.start(SLAM))
                        navigation.stop()
                        playSound(SoundEvents.IRON_GOLEM_REPAIR, 1.2f, 0.7f)
                    }
                }
            }
        }
    }

    /** The Ward-Slam: fists up for [SLAM_HIT] ticks, down on the ground, then the light runs out. */
    private fun slam(level: ServerLevel) {
        val t = move.ticks
        navigation.stop()
        target?.let { lookControl.setLookAt(it, 30f, 30f) }
        if (t < SLAM_HIT && t % 3 == 0) {
            level.sendParticles(ParticleTypes.END_ROD, x, y + 2.9, z, 2, 0.5, 0.2, 0.5, 0.01)
        }
        if (t == SLAM_HIT) {
            val source = damageSources().mobAttack(this)
            val damage = (getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.8).toFloat()
            for (foe in foesWithin(level, SLAM_RADIUS)) {
                if (foe.hurtServer(level, source, damage)) {
                    EmpireFx.shove(foe, x, z, 1.2, 0.5, source, damage)
                }
            }
            level.playSound(null, x, y, z, SoundEvents.ANVIL_LAND, SoundSource.NEUTRAL, 1.4f, 1.55f)
            level.playSound(null, x, y, z, SoundEvents.BELL_BLOCK, SoundSource.NEUTRAL, 0.9f, 1.3f)
            level.playSound(null, x, y, z, SoundEvents.IRON_GOLEM_ATTACK, SoundSource.NEUTRAL, 1.2f, 0.6f)
            val ground: BlockState = level.getBlockState(BlockPos.containing(x, y - 0.5, z))
            if (!ground.isAir) level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, ground), x, y + 0.1, z, 60, 1.4, 0.1, 1.4, 0.15)
            level.sendParticles(ParticleTypes.CLOUD, x, y + 0.2, z, 24, 1.2, 0.05, 1.2, 0.05)
        }
        if (t in SLAM_HIT..SLAM_HIT + 6) {
            val r = 0.8 + (t - SLAM_HIT) * (SLAM_RADIUS - 0.8) / 6.0
            EmpireFx.ring(level, x, y + 0.15, z, r, ParticleTypes.END_ROD, 0.04, 0.02)
            if (t % 2 == 0) EmpireFx.ring(level, x, y + 0.1, z, r * 0.6, ParticleTypes.WAX_ON, 0.1, 0.0)
        }
        if (t >= SLAM_TICKS) {
            entityData.set(MOVE, move.stop())
            slamCooldown = SLAM_COOLDOWN
        }
    }

    private fun foesWithin(level: ServerLevel, radius: Double): List<LivingEntity> =
        level.getEntitiesOfClass(LivingEntity::class.java, AABB(x - radius, y - 1.5, z - radius, x + radius, y + 3.0, z + radius)) {
            it !== this && isFoe(it) && EmpireFx.flat(it, x, z) <= radius
        }

    override fun doHurtTarget(level: ServerLevel, target: Entity): Boolean {
        if (move.id == 0) entityData.set(MOVE, move.start(PUNCH))
        val hurt = super.doHurtTarget(level, target)
        if (hurt && target is LivingEntity) {
            val resist = target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE).coerceIn(0.0, 1.0)
            target.deltaMovement = target.deltaMovement.add(0.0, 0.4 * (1.0 - resist), 0.0)
        }
        playSound(SoundEvents.IRON_GOLEM_ATTACK, 1f, 1f)
        return hurt
    }

    // ---- Sounds ----

    override fun getHurtSound(source: DamageSource): SoundEvent = SoundEvents.IRON_GOLEM_HURT
    override fun getDeathSound(): SoundEvent = SoundEvents.IRON_GOLEM_DEATH

    override fun playStepSound(pos: BlockPos, state: BlockState) {
        playSound(SoundEvents.IRON_GOLEM_STEP, 1f, 0.85f)
    }

    // ---- Saving ----

    override fun addAdditionalSaveData(output: ValueOutput) {
        super.addAdditionalSaveData(output)
        home?.let { output.store("ward_home", BlockPos.CODEC, it) }
        output.putString("ward_city", cityName)
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        super.readAdditionalSaveData(input)
        cityName = input.getStringOr("ward_city", "")
        input.read("ward_home", BlockPos.CODEC).ifPresent {
            home = it
            setHomeTo(it, PATROL_RADIUS)
        }
    }

    companion object {
        private val MOVE: EntityDataAccessor<Int> = SynchedEntityData.defineId(WardGolemEntity::class.java, EntityDataSerializers.INT)

        const val SLAM = 1
        const val PUNCH = 2
        /** Ticks the Ward-Slam takes, and the one its fists meet the ground on (the client's pose is timed to them). */
        const val SLAM_TICKS = 30
        const val SLAM_HIT = 14
        const val PUNCH_TICKS = 10
        const val SLAM_RADIUS = 4.5
        private const val SLAM_COOLDOWN = 110
        /** Blocks round its home it patrols. */
        const val PATROL_RADIUS = 24

        fun createAttributes(): AttributeSupplier.Builder = Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 160.0)
            .add(Attributes.MOVEMENT_SPEED, 0.26)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
            .add(Attributes.ATTACK_DAMAGE, 14.0)
            .add(Attributes.ARMOR, 10.0)
            .add(Attributes.ARMOR_TOUGHNESS, 4.0)
            .add(Attributes.FOLLOW_RANGE, 32.0)
            .add(Attributes.STEP_HEIGHT, 1.0)
    }
}
