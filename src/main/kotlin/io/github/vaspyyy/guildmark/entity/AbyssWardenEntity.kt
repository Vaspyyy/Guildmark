package io.github.vaspyyy.guildmark.entity

import io.github.vaspyyy.guildmark.loot.Relics
import io.github.vaspyyy.guildmark.registry.ModItems
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.BlockParticleOption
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

/**
 * A Stratified Abyss Layer Warden: a hunched, horned colossus of deepslate and voidstone with a hollow ribcage round a
 * burning soul core and two massive club arms. It guards one layer of the Abyss ([layer], synced, 1..5); the deeper the
 * layer, the more health it has and the harder its clubs, bolts and slams land, and the renderer burns its core in that
 * layer's colour. Besides its clubs it has two signature moves:
 *
 *  - **Soul-Flame Ground Slam**: it raises both clubs and drives them into the ground; everyone within reach is struck,
 *    thrown up and set alight with soul fire as a ring of flame runs out over the floor.
 *  - **Void-Bolt**: from range it gathers the void in its fist and hurls a shockwave bolt that flies straight (dodge
 *    it), bursting on the first creature or wall it meets; whoever it strikes is thrown back and left darkened and slow.
 */
class AbyssWardenEntity(type: EntityType<out AbyssWardenEntity>, level: Level) : Monster(type, level) {
    val move = EmpireMove()
    val moveId: Int get() = if (level().isClientSide) move.clientId else move.id

    /** The Abyss layer it guards, 1..5. */
    val layer: Int get() = entityData.get(LAYER).toInt().coerceIn(1, 5)

    /** Spawned by a system that keeps its bossbar and pays its reward (AbyssSim); otherwise it runs its own. */
    var managed = false

    /** Where it stands guard; it walks back when nothing is left to fight. */
    var home: BlockPos? = null

    private var slamCooldown = 60
    private var boltCooldown = 40
    private var bossBar: ServerBossEvent? = null

    /** Void-Bolts in flight: where each is and where it's going (blocks a tick), and its ticks left. */
    private class Bolt(var pos: Vec3, val step: Vec3, var life: Int)

    private val bolts = ArrayList<Bolt>()

    init {
        xpReward = 80
    }

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(MOVE, 0)
        builder.define(LAYER, 1)
    }

    override fun onSyncedDataUpdated(accessor: EntityDataAccessor<*>) {
        super.onSyncedDataUpdated(accessor)
        if (MOVE == accessor && level().isClientSide) move.seen(entityData.get(MOVE), tickCount)
    }

    /** Makes it the Warden of layer [depth] (1..5); [fresh] (when spawned, not when loaded) also scales its body and heals it. */
    fun setLayer(depth: Int, fresh: Boolean) {
        val l = depth.coerceIn(1, 5)
        entityData.set(LAYER, l.toByte())
        xpReward = 50 + 30 * l
        if (!fresh) return
        getAttribute(Attributes.MAX_HEALTH)?.baseValue = BASE_HEALTH + 90.0 * (l - 1)
        getAttribute(Attributes.ATTACK_DAMAGE)?.baseValue = BASE_DAMAGE + 3.5 * (l - 1)
        getAttribute(Attributes.ARMOR)?.baseValue = BASE_ARMOR + 1.5 * (l - 1)
        health = maxHealth
    }

    /** Its type's name carries its layer ("Abyssal Layer 3 Warden"), in death messages and the like. */
    override fun getTypeName(): Component = Component.translatable("entity.guildmark.abyss_warden", layer)

    private val slamRadius: Double get() = 5.0 + 0.5 * (layer - 1)
    private val boltDamage: Float get() = 8f + 3f * (layer - 1)

    override fun registerGoals() {
        goalSelector.addGoal(0, FloatGoal(this))
        goalSelector.addGoal(1, HoldStillGoal { move.id == SLAM || move.id == BOLT })
        goalSelector.addGoal(2, MeleeAttackGoal(this, 1.0, true))
        goalSelector.addGoal(5, WaterAvoidingRandomStrollGoal(this, 0.6))
        goalSelector.addGoal(6, LookAtPlayerGoal(this, Player::class.java, 14f))
        goalSelector.addGoal(7, RandomLookAroundGoal(this))
        targetSelector.addGoal(1, HurtByTargetGoal(this))
        targetSelector.addGoal(2, NearestAttackableTargetGoal(this, Player::class.java, true))
        targetSelector.addGoal(3, NearestAttackableTargetGoal(this, AbstractGolem::class.java, true))
    }

    override fun finalizeSpawn(level: ServerLevelAccessor, difficulty: DifficultyInstance, spawnReason: EntitySpawnReason, groupData: SpawnGroupData?): SpawnGroupData? {
        val data = super.finalizeSpawn(level, difficulty, spawnReason, groupData)
        if (home == null) home = blockPosition()
        setLayer(layer, fresh = true)
        setPersistenceRequired()
        return data
    }

    // ---- Every tick ----

    override fun customServerAiStep(level: ServerLevel) {
        super.customServerAiStep(level)
        move.tick()
        if (slamCooldown > 0) slamCooldown--
        if (boltCooldown > 0) boltCooldown--
        if (!managed) {
            val bar = bossBar ?: ServerBossEvent(Mth.createInsecureUUID(random), displayName, BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.NOTCHED_6)
                .also { bossBar = it }
            if (tickCount % 10 == 0) EmpireFx.syncBar(bar, this, level, BAR_RANGE)
        }
        if (tickCount % 6 == 0) level.sendParticles(ParticleTypes.SOUL, x, y + 2.6, z, 1, 0.4, 0.3, 0.4, 0.01)
        flyBolts(level)

        when (move.id) {
            SLAM -> slam(level)
            BOLT -> bolt(level)
            SWING -> if (move.ticks >= SWING_TICKS) entityData.set(MOVE, move.stop())
            else -> chooseMove()
        }
        // Nothing to fight and far from its post: it walks back
        val home = home
        if (target == null && home != null && move.id == 0 && tickCount % 40 == 0 &&
            distanceToSqr(home.x + 0.5, home.y.toDouble(), home.z + 0.5) > 12.0 * 12.0
        ) {
            navigation.moveTo(home.x + 0.5, home.y.toDouble(), home.z + 0.5, 0.8)
        }
    }

    private fun chooseMove() {
        val target = target ?: return
        if (!target.isAlive) return
        val distance = distanceTo(target).toDouble()
        if (slamCooldown <= 0 && onGround() && (distance < slamRadius - 0.8 || victimsWithin(level() as ServerLevel, slamRadius).size >= 2)) {
            entityData.set(MOVE, move.start(SLAM))
            navigation.stop()
            playSound(SoundEvents.WARDEN_ROAR, 1.6f, 0.55f)
            return
        }
        if (boltCooldown <= 0 && distance in 6.0..28.0 && hasLineOfSight(target)) {
            entityData.set(MOVE, move.start(BOLT))
            navigation.stop()
            playSound(SoundEvents.WARDEN_SONIC_CHARGE, 1.5f, 0.8f)
        }
    }

    /** The Soul-Flame Ground Slam: clubs up for [SLAM_HIT] ticks, into the ground, then the flame runs out. */
    private fun slam(level: ServerLevel) {
        val t = move.ticks
        navigation.stop()
        target?.let { lookControl.setLookAt(it, 30f, 30f) }
        if (t < SLAM_HIT && t % 2 == 0) {
            level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, x, y + 3.6, z, 3, 1.0, 0.3, 1.0, 0.01)
            level.sendParticles(ParticleTypes.SOUL, x, y + 0.5, z, 2, 1.5, 0.2, 1.5, 0.02)
        }
        if (t == SLAM_HIT) {
            val source = damageSources().mobAttack(this)
            val damage = (getAttributeValue(Attributes.ATTACK_DAMAGE) * 1.1).toFloat()
            for (victim in victimsWithin(level, slamRadius)) {
                if (victim.hurtServer(level, source, damage)) {
                    EmpireFx.shove(victim, x, z, 1.0, 0.6, source, damage)
                    victim.igniteForSeconds(3f + layer * 0.5f)
                }
            }
            level.playSound(null, x, y, z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1.4f, 0.55f)
            level.playSound(null, x, y, z, SoundEvents.WARDEN_ATTACK_IMPACT, SoundSource.HOSTILE, 1.6f, 0.6f)
            val ground: BlockState = level.getBlockState(BlockPos.containing(x, y - 0.5, z))
            if (!ground.isAir) level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, ground), x, y + 0.1, z, 90, 2.0, 0.1, 2.0, 0.2)
            level.sendParticles(ParticleTypes.LARGE_SMOKE, x, y + 0.3, z, 30, 1.6, 0.1, 1.6, 0.03)
        }
        if (t in SLAM_HIT..SLAM_HIT + 8) {
            val r = 1.0 + (t - SLAM_HIT) * (slamRadius - 1.0) / 8.0
            EmpireFx.ring(level, x, y + 0.15, z, r, ParticleTypes.SOUL_FIRE_FLAME, 0.08, 0.02)
            if (t % 2 == 0) EmpireFx.ring(level, x, y + 0.1, z, r, ParticleTypes.SCULK_SOUL, 0.1, 0.01)
        }
        if (t >= SLAM_TICKS) {
            entityData.set(MOVE, move.stop())
            slamCooldown = (SLAM_COOLDOWN - layer * 8).coerceAtLeast(50)
        }
    }

    /** The Void-Bolt: the void gathers in its fist for [BOLT_AT] ticks, then flies. */
    private fun bolt(level: ServerLevel) {
        val t = move.ticks
        navigation.stop()
        val target = target
        target?.let { lookControl.setLookAt(it, 30f, 30f) }
        val fist = fist()
        if (t < BOLT_AT) {
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, fist.x, fist.y, fist.z, 4, 0.6, 0.6, 0.6, 0.05)
            if (t % 3 == 0) level.sendParticles(ParticleTypes.SCULK_SOUL, fist.x, fist.y, fist.z, 1, 0.1, 0.1, 0.1, 0.01)
        }
        if (t == BOLT_AT) {
            val aim = (target?.eyePosition ?: fist.add(Vec3.directionFromRotation(0f, yRot).scale(10.0))).subtract(fist)
            if (aim.lengthSqr() > 1.0E-4) {
                bolts.add(Bolt(fist, aim.normalize().scale(BOLT_SPEED), BOLT_LIFE))
                level.playSound(null, x, y, z, SoundEvents.WARDEN_SONIC_BOOM, SoundSource.HOSTILE, 1.6f, 1.35f)
                level.sendParticles(ParticleTypes.SONIC_BOOM, fist.x, fist.y, fist.z, 1, 0.0, 0.0, 0.0, 0.0)
            }
        }
        if (t >= BOLT_TICKS) {
            entityData.set(MOVE, move.stop())
            boltCooldown = (BOLT_COOLDOWN - layer * 6).coerceAtLeast(45)
        }
    }

    /** Where its right fist is, about: out in front at chest height as it casts. */
    private fun fist(): Vec3 {
        val look = Vec3.directionFromRotation(0f, yBodyRot)
        val side = Vec3(-look.z, 0.0, look.x)
        return position().add(look.scale(1.6)).add(side.scale(-0.9)).add(0.0, 2.3, 0.0)
    }

    private fun flyBolts(level: ServerLevel) {
        if (bolts.isEmpty()) return
        val iter = bolts.iterator()
        while (iter.hasNext()) {
            val b = iter.next()
            var burst = false
            // Two half steps a tick, so it can't skip through a thin wall or a small creature
            for (half in 0 until 2) {
                b.pos = b.pos.add(b.step.scale(0.5))
                val bp = BlockPos.containing(b.pos)
                if (!level.getBlockState(bp).getCollisionShape(level, bp).isEmpty) {
                    burst = true
                    break
                }
                val struck = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(b.pos, 1.4, 1.4, 1.4)) { e -> e !== this && victim(e) }
                    .firstOrNull()
                if (struck != null) {
                    val source = damageSources().indirectMagic(this, this)
                    if (struck.hurtServer(level, source, boltDamage)) {
                        EmpireFx.shove(struck, b.pos.x - b.step.x, b.pos.z - b.step.z, 1.3, 0.35, source, boltDamage)
                        struck.addEffect(MobEffectInstance(MobEffects.DARKNESS, 70, 0))
                        struck.addEffect(MobEffectInstance(MobEffects.SLOWNESS, 60, 1))
                    }
                    burst = true
                    break
                }
            }
            level.sendParticles(ParticleTypes.REVERSE_PORTAL, b.pos.x, b.pos.y, b.pos.z, 6, 0.15, 0.15, 0.15, 0.02)
            level.sendParticles(ParticleTypes.SCULK_SOUL, b.pos.x, b.pos.y, b.pos.z, 1, 0.05, 0.05, 0.05, 0.0)
            if (b.life % 3 == 0) level.sendParticles(ParticleTypes.SONIC_BOOM, b.pos.x, b.pos.y, b.pos.z, 1, 0.0, 0.0, 0.0, 0.0)
            if (burst || --b.life <= 0) {
                shockwave(level, b.pos)
                iter.remove()
            }
        }
    }

    /** The bolt bursting: a little shockwave that jolts whoever stands close. */
    private fun shockwave(level: ServerLevel, at: Vec3) {
        level.playSound(null, at.x, at.y, at.z, SoundEvents.WARDEN_ATTACK_IMPACT, SoundSource.HOSTILE, 1.2f, 1.4f)
        level.sendParticles(ParticleTypes.EXPLOSION, at.x, at.y, at.z, 1, 0.0, 0.0, 0.0, 0.0)
        level.sendParticles(ParticleTypes.REVERSE_PORTAL, at.x, at.y, at.z, 40, 0.6, 0.6, 0.6, 0.2)
        val source = damageSources().indirectMagic(this, this)
        for (e in level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, 5.0, 5.0, 5.0)) { e -> e !== this && victim(e) && e.distanceToSqr(at) < 2.5 * 2.5 }) {
            if (e.hurtServer(level, source, boltDamage * 0.35f)) EmpireFx.shove(e, at.x, at.z, 0.6, 0.25, source, boltDamage * 0.35f)
        }
    }

    /** Whom its slams and bolts strike: fair-game players, golems and whatever it's fighting. */
    private fun victim(e: LivingEntity): Boolean = EmpireFx.fairGame(e) || e is AbstractGolem || e === target

    private fun victimsWithin(level: ServerLevel, radius: Double): List<LivingEntity> =
        level.getEntitiesOfClass(LivingEntity::class.java, AABB(x - radius, y - 2.0, z - radius, x + radius, y + 3.5, z + radius)) {
            it !== this && victim(it) && EmpireFx.flat(it, x, z) <= radius
        }

    override fun doHurtTarget(level: ServerLevel, target: Entity): Boolean {
        if (move.id == 0) entityData.set(MOVE, move.start(SWING))
        val hurt = super.doHurtTarget(level, target)
        if (hurt && target is LivingEntity) {
            val resist = target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE).coerceIn(0.0, 1.0)
            target.deltaMovement = target.deltaMovement.add(0.0, 0.35 * (1.0 - resist), 0.0)
        }
        return hurt
    }

    // ---- Damage and death ----

    override fun die(source: DamageSource) {
        super.die(source)
        bossBar?.removeAllPlayers()
        bolts.clear()
        (level() as? ServerLevel)?.sendParticles(ParticleTypes.SOUL, x, y + 2.0, z, 60, 1.0, 1.5, 1.0, 0.06)
    }

    override fun dropCustomDeathLoot(level: ServerLevel, source: DamageSource, killedByPlayer: Boolean) {
        super.dropCustomDeathLoot(level, source, killedByPlayer)
        if (managed) return
        spawnAtLocation(level, ItemStack(ModItems.GUILD_MARK.get(), 8 + 4 * layer))
        spawnAtLocation(level, Relics.roll(level, 2 + layer))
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

    override fun getAmbientSound(): SoundEvent = SoundEvents.WARDEN_AMBIENT
    override fun getHurtSound(source: DamageSource): SoundEvent = SoundEvents.WARDEN_HURT
    override fun getDeathSound(): SoundEvent = SoundEvents.WARDEN_DEATH
    override fun getSoundVolume(): Float = 1.6f
    override fun getVoicePitch(): Float = 0.7f

    override fun playStepSound(pos: BlockPos, state: BlockState) {
        playSound(SoundEvents.WARDEN_STEP, 1.2f, 0.7f)
    }

    // ---- Saving ----

    override fun addAdditionalSaveData(output: ValueOutput) {
        super.addAdditionalSaveData(output)
        output.putInt("warden_layer", layer)
        output.putBoolean("warden_managed", managed)
        home?.let { output.store("warden_home", BlockPos.CODEC, it) }
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        super.readAdditionalSaveData(input)
        setLayer(input.getIntOr("warden_layer", 1), fresh = false)
        managed = input.getBooleanOr("warden_managed", false)
        home = input.read("warden_home", BlockPos.CODEC).orElse(null)
    }

    companion object {
        private val MOVE: EntityDataAccessor<Int> = SynchedEntityData.defineId(AbyssWardenEntity::class.java, EntityDataSerializers.INT)
        private val LAYER: EntityDataAccessor<Byte> = SynchedEntityData.defineId(AbyssWardenEntity::class.java, EntityDataSerializers.BYTE)

        const val SLAM = 1
        const val BOLT = 2
        const val SWING = 3
        /** Timings the client's poses follow. */
        const val SLAM_TICKS = 40
        const val SLAM_HIT = 20
        const val BOLT_TICKS = 30
        const val BOLT_AT = 16
        const val SWING_TICKS = 14
        private const val BOLT_SPEED = 1.1
        private const val BOLT_LIFE = 30
        private const val SLAM_COOLDOWN = 110
        private const val BOLT_COOLDOWN = 80
        private const val BAR_RANGE = 48.0

        private const val BASE_HEALTH = 200.0
        private const val BASE_DAMAGE = 12.0
        private const val BASE_ARMOR = 14.0

        fun createAttributes(): AttributeSupplier.Builder = Monster.createMonsterAttributes()
            .add(Attributes.MAX_HEALTH, BASE_HEALTH)
            .add(Attributes.ATTACK_DAMAGE, BASE_DAMAGE)
            .add(Attributes.ARMOR, BASE_ARMOR)
            .add(Attributes.ARMOR_TOUGHNESS, 6.0)
            .add(Attributes.MOVEMENT_SPEED, 0.22)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
            .add(Attributes.FOLLOW_RANGE, 48.0)
            .add(Attributes.STEP_HEIGHT, 1.5)
    }
}
