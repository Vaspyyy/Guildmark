package io.github.vaspyyy.guildmark.entity

import io.github.vaspyyy.guildmark.loot.Relics
import io.github.vaspyyy.guildmark.registry.ModItems
import io.github.vaspyyy.guildmark.war.RivalDoctrine
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.BossEvent
import net.minecraft.world.DifficultyInstance
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.SpawnGroupData
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.goal.FloatGoal
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal
import net.minecraft.world.entity.animal.golem.AbstractGolem
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.ServerLevelAccessor
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sqrt

/**
 * A rival power's Marshal: an armoured warlord in its doctrine's livery ([doctrine], synced: 0 Iron Hounds, 1 Scarlet
 * Ledger, 2 Gilded Stag, 3 Ashen Crows), a halberd in one hand, a tower shield on the other arm and the doctrine's
 * war-banner on its back. It fights with the halberd up close and has two signature moves:
 *
 *  - **War-Cry**: it plants itself, raises the halberd and sounds the horn; every hostile creature within
 *    [RALLY_RADIUS] blocks (itself too) gains Strength and Speed, and its doctrine's own gift (Iron Hounds steel
 *    themselves, the Scarlet Ledger's troops run faster still, the Gilded Stag's gain golden hearts, the Ashen Crows
 *    hit harder still).
 *  - **Shield-Rush**: from a few blocks off it crouches behind the shield, then charges in a straight line, battering
 *    and throwing whoever stands in the way; it stops short against a wall.
 *
 * Each doctrine also shapes the Marshal itself: the Hounds' is better armoured, the Ledger's quicker, the Stag's
 * hardier and the Crows' harder hitting.
 */
class RivalMarshalEntity(type: EntityType<out RivalMarshalEntity>, level: Level) : Monster(type, level) {
    val move = EmpireMove()
    val moveId: Int get() = if (level().isClientSide) move.clientId else move.id

    /** The doctrine's index in [RivalDoctrine]'s order. */
    val doctrine: Int get() = entityData.get(DOCTRINE).toInt().coerceIn(0, 3)

    /** Spawned by a system that keeps its bossbar and pays its bounty (WarSim); otherwise it runs its own. */
    var managed = false

    private var warCryCooldown = 80
    private var rushCooldown = 60
    private var rushDir: Vec3 = Vec3.ZERO
    private val rushHit = HashSet<Int>()
    private var bossBar: ServerBossEvent? = null

    init {
        xpReward = 60
    }

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(MOVE, 0)
        builder.define(DOCTRINE, 0)
    }

    override fun onSyncedDataUpdated(accessor: EntityDataAccessor<*>) {
        super.onSyncedDataUpdated(accessor)
        if (MOVE == accessor && level().isClientSide) move.seen(entityData.get(MOVE), tickCount)
    }

    /** Puts it in doctrine [index]'s livery; [fresh] (when spawned, not when loaded) also shapes its body and heals it. */
    fun setDoctrine(index: Int, fresh: Boolean) {
        val d = index.coerceIn(0, 3)
        entityData.set(DOCTRINE, d.toByte())
        if (!fresh) return
        getAttribute(Attributes.ARMOR)?.baseValue = BASE_ARMOR + if (d == 0) 6.0 else 0.0
        getAttribute(Attributes.MOVEMENT_SPEED)?.baseValue = BASE_SPEED + if (d == 1) 0.04 else 0.0
        getAttribute(Attributes.MAX_HEALTH)?.baseValue = BASE_HEALTH + if (d == 2) 60.0 else 0.0
        getAttribute(Attributes.ATTACK_DAMAGE)?.baseValue = BASE_DAMAGE + if (d == 3) 3.0 else 0.0
        health = maxHealth
    }

    /** The rival power whose Marshal it is, without the article ("Iron Hounds"). */
    fun powerName(): Component =
        Component.literal(RivalDoctrine.entries.getOrNull(doctrine)?.guild?.displayName?.removePrefix("The ") ?: "?")

    override fun registerGoals() {
        goalSelector.addGoal(0, FloatGoal(this))
        goalSelector.addGoal(1, HoldStillGoal { move.id == WAR_CRY || move.id == RUSH })
        goalSelector.addGoal(2, MeleeAttackGoal(this, 1.15, false))
        goalSelector.addGoal(5, WaterAvoidingRandomStrollGoal(this, 0.8))
        goalSelector.addGoal(6, LookAtPlayerGoal(this, Player::class.java, 10f))
        goalSelector.addGoal(7, RandomLookAroundGoal(this))
        targetSelector.addGoal(1, HurtByTargetGoal(this).setAlertOthers())
        targetSelector.addGoal(2, NearestAttackableTargetGoal(this, Player::class.java, true))
        targetSelector.addGoal(3, NearestAttackableTargetGoal(this, AbstractGolem::class.java, true))
    }

    override fun finalizeSpawn(level: ServerLevelAccessor, difficulty: DifficultyInstance, spawnReason: EntitySpawnReason, groupData: SpawnGroupData?): SpawnGroupData? {
        val data = super.finalizeSpawn(level, difficulty, spawnReason, groupData)
        setDoctrine(random.nextInt(4), fresh = true)
        setPersistenceRequired()
        return data
    }

    // ---- Every tick ----

    override fun customServerAiStep(level: ServerLevel) {
        super.customServerAiStep(level)
        move.tick()
        if (warCryCooldown > 0) warCryCooldown--
        if (rushCooldown > 0) rushCooldown--
        if (!managed) {
            val bar = bossBar ?: ServerBossEvent(Mth.createInsecureUUID(random), displayName, BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10)
                .also { bossBar = it }
            if (tickCount % 10 == 0) EmpireFx.syncBar(bar, this, level, BAR_RANGE)
        }

        when (move.id) {
            WAR_CRY -> warCry(level)
            RUSH -> rush(level)
            SWING -> if (move.ticks >= SWING_TICKS) entityData.set(MOVE, move.stop())
            else -> chooseMove()
        }
    }

    private fun chooseMove() {
        val target = target ?: return
        if (!target.isAlive) return
        val distance = distanceTo(target).toDouble()
        val hurt = health < maxHealth * 0.7f
        if (warCryCooldown <= 0 && (hurt || random.nextInt(60) == 0)) {
            entityData.set(MOVE, move.start(WAR_CRY))
            navigation.stop()
            return
        }
        if (rushCooldown <= 0 && distance in 5.0..14.0 && onGround() && hasLineOfSight(target)) {
            entityData.set(MOVE, move.start(RUSH))
            navigation.stop()
            rushHit.clear()
            playSound(SoundEvents.SHIELD_BLOCK.value(), 1.2f, 0.7f)
        }
    }

    /** War-Cry: braced for [CRY_AT] ticks, then the horn and the rally. */
    private fun warCry(level: ServerLevel) {
        val t = move.ticks
        navigation.stop()
        if (t == 2) playSound(SoundEvents.VINDICATOR_AMBIENT, 1.4f, 0.7f)
        if (t == CRY_AT) {
            level.playSound(null, x, y, z, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 1.6f, 1.1f)
            level.playSound(null, x, y, z, SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 1.2f, 1.3f)
            EmpireFx.ring(level, x, y + 0.2, z, 2.0, ParticleTypes.FLAME, 0.05, 0.02)
            EmpireFx.ring(level, x, y + 0.2, z, RALLY_RADIUS * 0.5, ParticleTypes.ANGRY_VILLAGER, 0.2, 0.0)
            val box = AABB(x - RALLY_RADIUS, y - 4.0, z - RALLY_RADIUS, x + RALLY_RADIUS, y + 4.0, z + RALLY_RADIUS)
            for (ally in level.getEntitiesOfClass(Monster::class.java, box) { it.isAlive && it.distanceToSqr(this) <= RALLY_RADIUS * RALLY_RADIUS }) {
                ally.addEffect(MobEffectInstance(MobEffects.STRENGTH, RALLY_TICKS, if (doctrine == 3) 1 else 0))
                ally.addEffect(MobEffectInstance(MobEffects.SPEED, RALLY_TICKS, if (doctrine == 1) 1 else 0))
                when (doctrine) {
                    0 -> ally.addEffect(MobEffectInstance(MobEffects.RESISTANCE, RALLY_TICKS, 0))
                    2 -> ally.addEffect(MobEffectInstance(MobEffects.ABSORPTION, RALLY_TICKS, 1))
                }
                level.sendParticles(ParticleTypes.ANGRY_VILLAGER, ally.x, ally.y + ally.bbHeight + 0.3, ally.z, 2, 0.3, 0.1, 0.3, 0.0)
            }
        }
        if (t in CRY_AT..CRY_AT + 10 && t % 2 == 0) {
            level.sendParticles(ParticleTypes.FLAME, x, y + 2.6, z, 4, 0.3, 0.6, 0.3, 0.02)
        }
        if (t >= CRY_TICKS) {
            entityData.set(MOVE, move.stop())
            warCryCooldown = WAR_CRY_COOLDOWN
        }
    }

    /** Shield-Rush: crouched behind the shield for [RUSH_AT] ticks, then the charge, until [RUSH_END] or a wall. */
    private fun rush(level: ServerLevel) {
        val t = move.ticks
        val target = target
        if (t < RUSH_AT) {
            navigation.stop()
            if (target != null) {
                lookControl.setLookAt(target, 60f, 30f)
                val dx = target.x - x
                val dz = target.z - z
                yRot = (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG).toFloat() - 90f
                yBodyRot = yRot
                yHeadRot = yRot
            }
            if (t % 2 == 0) level.sendParticles(ParticleTypes.CRIT, x, y + 0.1, z, 3, 0.4, 0.05, 0.4, 0.05)
            return
        }
        if (t == RUSH_AT) {
            val aim = target?.position()?.subtract(position()) ?: Vec3.directionFromRotation(0f, yRot)
            val flat = sqrt(aim.x * aim.x + aim.z * aim.z)
            rushDir = if (flat > 1.0E-3) Vec3(aim.x / flat, 0.0, aim.z / flat) else Vec3.directionFromRotation(0f, yRot)
            level.playSound(null, x, y, z, SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 1.0f, 1.5f)
        }
        if (t <= RUSH_END) {
            deltaMovement = Vec3(rushDir.x * RUSH_SPEED, deltaMovement.y, rushDir.z * RUSH_SPEED)
            level.sendParticles(ParticleTypes.CLOUD, x, y + 0.2, z, 2, 0.3, 0.05, 0.3, 0.01)
            if (t % 3 == 0) playSound(SoundEvents.RAVAGER_STEP, 0.9f, 1.4f)
            val source = damageSources().mobAttack(this)
            val damage = (getAttributeValue(Attributes.ATTACK_DAMAGE) * 1.3).toFloat()
            val box = boundingBox.inflate(0.7, 0.2, 0.7).move(rushDir.x * 0.6, 0.0, rushDir.z * 0.6)
            for (victim in level.getEntitiesOfClass(LivingEntity::class.java, box) { it !== this && it.id !in rushHit && fairTarget(it) }) {
                rushHit.add(victim.id)
                if (victim.hurtServer(level, source, damage)) {
                    EmpireFx.shove(victim, x - rushDir.x, z - rushDir.z, 1.4, 0.45, source, damage)
                    level.playSound(null, victim.x, victim.y, victim.z, SoundEvents.PLAYER_ATTACK_KNOCKBACK, SoundSource.HOSTILE, 1.2f, 0.8f)
                    level.sendParticles(ParticleTypes.CRIT, victim.x, victim.y + 1.0, victim.z, 12, 0.3, 0.4, 0.3, 0.2)
                }
            }
            // Against a wall the charge stops dead, with a clang
            if (horizontalCollision && t > RUSH_AT + 2) {
                level.playSound(null, x, y, z, SoundEvents.ANVIL_LAND, SoundSource.HOSTILE, 0.8f, 0.6f)
                level.sendParticles(ParticleTypes.CRIT, x + rushDir.x, y + 1.0, z + rushDir.z, 20, 0.4, 0.5, 0.4, 0.2)
                finishRush()
            }
            return
        }
        deltaMovement = deltaMovement.multiply(0.5, 1.0, 0.5)
        if (t >= RUSH_TICKS) finishRush()
    }

    private fun finishRush() {
        entityData.set(MOVE, move.stop())
        rushCooldown = RUSH_COOLDOWN
        rushDir = Vec3.ZERO
    }

    /** Whom its charge batters: fair-game players, golems and whatever it's fighting. */
    private fun fairTarget(e: LivingEntity): Boolean = EmpireFx.fairGame(e) || e is AbstractGolem || e === target

    override fun doHurtTarget(level: ServerLevel, target: Entity): Boolean {
        if (move.id == 0) entityData.set(MOVE, move.start(SWING))
        return super.doHurtTarget(level, target)
    }

    // ---- Damage and death ----

    override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean {
        // Mid-charge, the shield takes the brunt of what comes from the front
        val by = source.entity
        val blocked = move.id == RUSH && by != null && by.position().subtract(position()).normalize().dot(rushDir) > 0.5
        return super.hurtServer(level, source, if (blocked) amount * 0.4f else amount)
    }

    override fun die(source: DamageSource) {
        super.die(source)
        bossBar?.removeAllPlayers()
    }

    override fun dropCustomDeathLoot(level: ServerLevel, source: DamageSource, killedByPlayer: Boolean) {
        super.dropCustomDeathLoot(level, source, killedByPlayer)
        if (managed) return
        spawnAtLocation(level, ItemStack(ModItems.GUILD_MARK.get(), 12))
        spawnAtLocation(level, Relics.roll(level, 3))
    }

    override fun startSeenByPlayer(player: ServerPlayer) {
        super.startSeenByPlayer(player)
        if (!managed && isAlive && player.distanceToSqr(this) < BAR_RANGE * BAR_RANGE) bossBar?.addPlayer(player)
    }

    override fun stopSeenByPlayer(player: ServerPlayer) {
        super.stopSeenByPlayer(player)
        bossBar?.removePlayer(player)
    }

    override fun removeWhenFarAway(distSqr: Double): Boolean = false

    // ---- Sounds ----

    override fun getAmbientSound(): SoundEvent = SoundEvents.VINDICATOR_AMBIENT
    override fun getHurtSound(source: DamageSource): SoundEvent = SoundEvents.VINDICATOR_HURT
    override fun getDeathSound(): SoundEvent = SoundEvents.VINDICATOR_DEATH
    override fun getVoicePitch(): Float = 0.75f

    override fun playStepSound(pos: BlockPos, state: BlockState) {
        playSound(SoundEvents.NETHERITE_BLOCK_STEP, 0.6f, 0.8f)
    }

    // ---- Saving ----

    override fun addAdditionalSaveData(output: ValueOutput) {
        super.addAdditionalSaveData(output)
        output.putInt("marshal_doctrine", doctrine)
        output.putBoolean("marshal_managed", managed)
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        super.readAdditionalSaveData(input)
        setDoctrine(input.getIntOr("marshal_doctrine", 0), fresh = false)
        managed = input.getBooleanOr("marshal_managed", false)
    }

    companion object {
        private val MOVE: EntityDataAccessor<Int> = SynchedEntityData.defineId(RivalMarshalEntity::class.java, EntityDataSerializers.INT)
        private val DOCTRINE: EntityDataAccessor<Byte> = SynchedEntityData.defineId(RivalMarshalEntity::class.java, EntityDataSerializers.BYTE)

        const val WAR_CRY = 1
        const val RUSH = 2
        const val SWING = 3
        /** Timings the client's poses follow. */
        const val CRY_TICKS = 40
        const val CRY_AT = 14
        const val RUSH_TICKS = 34
        const val RUSH_AT = 12
        const val RUSH_END = 26
        const val SWING_TICKS = 12
        const val RALLY_RADIUS = 14.0
        private const val RALLY_TICKS = 200
        private const val RUSH_SPEED = 0.85
        private const val WAR_CRY_COOLDOWN = 300
        private const val RUSH_COOLDOWN = 120
        private const val BAR_RANGE = 40.0

        private const val BASE_HEALTH = 180.0
        private const val BASE_DAMAGE = 9.0
        private const val BASE_ARMOR = 12.0
        private const val BASE_SPEED = 0.27

        fun createAttributes(): AttributeSupplier.Builder = Monster.createMonsterAttributes()
            .add(Attributes.MAX_HEALTH, BASE_HEALTH)
            .add(Attributes.ATTACK_DAMAGE, BASE_DAMAGE)
            .add(Attributes.ARMOR, BASE_ARMOR)
            .add(Attributes.ARMOR_TOUGHNESS, 3.0)
            .add(Attributes.MOVEMENT_SPEED, BASE_SPEED)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.8)
            .add(Attributes.FOLLOW_RANGE, 40.0)
            .add(Attributes.STEP_HEIGHT, 1.0)
    }
}
