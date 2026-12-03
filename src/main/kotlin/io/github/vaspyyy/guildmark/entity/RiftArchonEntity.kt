package io.github.vaspyyy.guildmark.entity

import io.github.vaspyyy.guildmark.loot.Rarity
import io.github.vaspyyy.guildmark.loot.Relics
import io.github.vaspyyy.guildmark.registry.ModItems
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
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
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.SpawnGroupData
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The Archon of the Fractured Rift, Era V's final boss at the height of a Convergence Crisis: a levitating sovereign
 * in an armoured robe with a crowned void for a face, twin conduit staves, a halo and four crystal wings orbiting it.
 * It never touches the ground: it hovers [HOVER] blocks over the floor, bobbing, and circles whoever it fights at a
 * distance. Its moves:
 *
 *  - **Conduit Lance**: a bolt of light from a staff at its target, often, from afar.
 *  - **Rift-Blink**: when someone closes in (or strikes it, or gets far away) it bursts into portal light and
 *    reappears a few blocks off beside its target.
 *  - **Radial Rift-Surge**: it stops, rises, gathers the rift for a long moment and lets it go: a ring of force runs
 *    out [SURGE_RADIUS] blocks; everyone it passes is struck, thrown and lifted off their feet.
 *
 * At half health it is enraged: a surge at once, and every move comes round faster after.
 */
class RiftArchonEntity(type: EntityType<out RiftArchonEntity>, level: Level) : Monster(type, level) {
    val move = EmpireMove()
    val moveId: Int get() = if (level().isClientSide) move.clientId else move.id

    /** Spawned by a system that keeps its bossbar and pays its reward (WonderSim); otherwise it runs its own. */
    var managed = false

    /** Where it materialized; it drifts back over it when nobody is left to fight. */
    var home: BlockPos? = null

    private var enraged = false
    private var blinkCooldown = 40
    private var surgeCooldown = 100
    private var lanceCooldown = 30
    private val surgeHit = HashSet<Int>()
    private var bossBar: ServerBossEvent? = null

    init {
        xpReward = 400
        setNoGravity(true)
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
        goalSelector.addGoal(8, RandomLookAroundGoal(this))
        targetSelector.addGoal(1, HurtByTargetGoal(this))
        targetSelector.addGoal(2, NearestAttackableTargetGoal(this, Player::class.java, false))
        targetSelector.addGoal(3, NearestAttackableTargetGoal(this, AbstractGolem::class.java, false))
    }

    override fun finalizeSpawn(level: ServerLevelAccessor, difficulty: DifficultyInstance, spawnReason: EntitySpawnReason, groupData: SpawnGroupData?): SpawnGroupData? {
        val data = super.finalizeSpawn(level, difficulty, spawnReason, groupData)
        if (home == null) home = blockPosition()
        setPersistenceRequired()
        return data
    }

    private val pace: Float get() = if (enraged) 0.65f else 1f

    // ---- Every tick ----

    override fun customServerAiStep(level: ServerLevel) {
        super.customServerAiStep(level)
        move.tick()
        if (blinkCooldown > 0) blinkCooldown--
        if (surgeCooldown > 0) surgeCooldown--
        if (lanceCooldown > 0) lanceCooldown--
        if (!managed) {
            val bar = bossBar ?: ServerBossEvent(Mth.createInsecureUUID(random), displayName, BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.PROGRESS)
                .also { bossBar = it }
            if (tickCount % 10 == 0) EmpireFx.syncBar(bar, this, level, BAR_RANGE)
        }
        if (!isNoGravity) setNoGravity(true)
        if (tickCount % 4 == 0) level.sendParticles(ParticleTypes.REVERSE_PORTAL, x, y + 0.2, z, 2, 0.4, 0.1, 0.4, 0.01)

        // Half its strength gone: the rift takes it over
        if (!enraged && health <= maxHealth * 0.5f) {
            enraged = true
            level.playSound(null, x, y, z, SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 2f, 0.6f)
            EmpireFx.burst(level, position().add(0.0, 1.8, 0.0), ParticleTypes.REVERSE_PORTAL, 120, 1.5, 0.3)
            surgeCooldown = 0
            if (move.id != SURGE) startMove(SURGE)
        }

        hover(level)
        when (move.id) {
            BLINK -> blink(level)
            SURGE -> surge(level)
            LANCE -> lance(level)
            else -> chooseMove(level)
        }
    }

    private fun startMove(id: Int) {
        entityData.set(MOVE, move.start(id))
        surgeHit.clear()
    }

    private fun endMove() {
        entityData.set(MOVE, move.stop())
    }

    /** Hovering: over the floor at [HOVER] blocks, circling its target (or over its home), turned to face it. */
    private fun hover(level: ServerLevel) {
        val target = target?.takeIf { it.isAlive }
        val anchor: Vec3 = when {
            target != null -> {
                val angle = atan2(z - target.z, x - target.x) + 0.015
                Vec3(target.x + cos(angle) * ORBIT, target.y + HOVER, target.z + sin(angle) * ORBIT)
            }
            home != null -> Vec3(home!!.x + 0.5, home!!.y + HOVER, home!!.z + 0.5)
            else -> position()
        }
        val floor = floorBelow(level)
        val bob = sin(tickCount * 0.05) * 0.4
        val want = Vec3(anchor.x, max(anchor.y, floor + HOVER) + bob + if (move.id == SURGE && move.ticks < SURGE_AT) 1.2 else 0.0, anchor.z)
        val d = want.subtract(position())
        val len = d.length()
        val speed = when (move.id) {
            SURGE -> 0.08
            LANCE -> 0.12
            else -> getAttributeValue(Attributes.FLYING_SPEED) * 0.55
        }
        val steer = if (len > 0.05) d.scale(min(speed, len * 0.15) / len) else Vec3.ZERO
        deltaMovement = deltaMovement.scale(0.75).add(steer.scale(0.6))
        if (target != null) {
            lookControl.setLookAt(target, 30f, 30f)
            val yaw = (Mth.atan2(target.z - z, target.x - x) * Mth.RAD_TO_DEG).toFloat() - 90f
            yRot = Mth.rotLerp(0.3f, yRot, yaw)
            yBodyRot = yRot
        }
    }

    /** The top of the floor under it, or [HOVER] below it if there's none within 20 blocks. */
    private fun floorBelow(level: ServerLevel): Double {
        val m = BlockPos.MutableBlockPos(blockX, blockY, blockZ)
        for (i in 0..20) {
            m.setY(blockY - i)
            if (!level.getBlockState(m).getCollisionShape(level, m).isEmpty) return m.y + 1.0
        }
        return y - HOVER
    }

    private fun chooseMove(level: ServerLevel) {
        val target = target?.takeIf { it.isAlive } ?: return
        val distance = distanceTo(target).toDouble()
        val crowded = level.getEntitiesOfClass(Player::class.java, boundingBox.inflate(3.0, 2.0, 3.0)) { EmpireFx.fairGame(it) }.isNotEmpty()
        when {
            blinkCooldown <= 0 && (crowded || distance > 22.0) -> startMove(BLINK)
            surgeCooldown <= 0 && victimsWithin(level, SURGE_RADIUS - 1.0).isNotEmpty() -> {
                startMove(SURGE)
                level.playSound(null, x, y, z, SoundEvents.BEACON_POWER_SELECT, SoundSource.HOSTILE, 2f, 0.6f)
            }
            lanceCooldown <= 0 && distance < 28.0 && hasLineOfSight(target) -> startMove(LANCE)
        }
    }

    /** Rift-Blink: gone in a burst of portal light at once, back [BLINK_AT] ticks later beside its target. */
    private fun blink(level: ServerLevel) {
        val t = move.ticks
        if (t == 0) {
            level.playSound(null, x, y, z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.HOSTILE, 1.6f, 0.6f)
            EmpireFx.burst(level, position().add(0.0, 1.8, 0.0), ParticleTypes.PORTAL, 80, 0.9, 0.6)
        }
        if (t == BLINK_AT) {
            val spot = blinkSpot(level)
            if (spot != null) {
                EmpireFx.burst(level, position().add(0.0, 1.8, 0.0), ParticleTypes.REVERSE_PORTAL, 40, 0.7, 0.2)
                teleportTo(spot.x, spot.y, spot.z)
                deltaMovement = Vec3.ZERO
                level.playSound(null, spot.x, spot.y, spot.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.HOSTILE, 1.6f, 0.8f)
                EmpireFx.burst(level, spot.add(0.0, 1.8, 0.0), ParticleTypes.PORTAL, 80, 0.9, 0.6)
                EmpireFx.ring(level, spot.x, spot.y + 0.3, spot.z, 1.6, ParticleTypes.END_ROD, 0.05, 0.03)
            }
        }
        if (t >= BLINK_TICKS) {
            endMove()
            blinkCooldown = (BLINK_COOLDOWN * pace).toInt()
        }
    }

    /** A free spot 5 to 9 blocks from its target (or from itself), a few blocks up, with room for it. */
    private fun blinkSpot(level: ServerLevel): Vec3? {
        val centre = target?.position() ?: position()
        repeat(16) {
            val a = random.nextDouble() * Math.PI * 2
            val r = 5.0 + random.nextDouble() * 4.0
            val at = Vec3(centre.x + cos(a) * r, centre.y + 2.0 + random.nextDouble() * 2.5, centre.z + sin(a) * r)
            val box = boundingBox.move(at.x - x, at.y - y, at.z - z)
            if (level.noCollision(this, box) && !level.containsAnyLiquid(box)) return at
        }
        return null
    }

    /** Radial Rift-Surge: it rises and gathers for [SURGE_AT] ticks, then the ring runs out. */
    private fun surge(level: ServerLevel) {
        val t = move.ticks
        val floor = floorBelow(level)
        if (t < SURGE_AT) {
            val r = 3.5 - t * 0.1
            for (i in 0 until 3) {
                val a = (t * 0.45) + i * (Math.PI * 2 / 3)
                level.sendParticles(ParticleTypes.REVERSE_PORTAL, x + cos(a) * r, y + 1.8, z + sin(a) * r, 2, 0.1, 0.4, 0.1, 0.02)
            }
            if (t % 3 == 0) level.sendParticles(ParticleTypes.ENCHANT, x, y + 2.4, z, 12, 1.2, 1.2, 1.2, 0.6)
            if (t == SURGE_AT / 2) level.playSound(null, x, y, z, SoundEvents.EVOKER_PREPARE_ATTACK, SoundSource.HOSTILE, 2f, 0.6f)
        }
        if (t == SURGE_AT) {
            level.playSound(null, x, y, z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1.6f, 1.5f)
            level.playSound(null, x, y, z, SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.HOSTILE, 2f, 0.7f)
            EmpireFx.burst(level, position().add(0.0, 1.8, 0.0), ParticleTypes.END_ROD, 60, 0.6, 0.35)
        }
        if (t in SURGE_AT..SURGE_AT + SURGE_SPREAD) {
            val step = (SURGE_RADIUS - 1.0) / SURGE_SPREAD
            val r = 1.0 + (t - SURGE_AT) * step
            val inner = (r - step).coerceAtLeast(0.0)
            EmpireFx.ring(level, x, floor + 0.25, z, r, ParticleTypes.REVERSE_PORTAL, 0.06, 0.02)
            EmpireFx.ring(level, x, floor + 0.15, z, r, ParticleTypes.WITCH, 0.08, 0.0)
            if (t % 2 == 0) EmpireFx.ring(level, x, y + 1.0, z, r * 0.8, ParticleTypes.END_ROD, 0.05, 0.01)
            val source = damageSources().indirectMagic(this, this)
            val damage = (getAttributeValue(Attributes.ATTACK_DAMAGE) * 1.2).toFloat()
            for (victim in victimsWithin(level, r + 0.6)) {
                if (victim.id in surgeHit || EmpireFx.flat(victim, x, z) < inner - 0.6) continue
                surgeHit.add(victim.id)
                if (victim.hurtServer(level, source, damage)) {
                    EmpireFx.shove(victim, x, z, 1.3, 0.55, source, damage)
                    victim.addEffect(MobEffectInstance(MobEffects.LEVITATION, 25, 0))
                    level.sendParticles(ParticleTypes.PORTAL, victim.x, victim.y + 1.0, victim.z, 20, 0.3, 0.5, 0.3, 0.4)
                }
            }
        }
        if (t >= SURGE_TICKS) {
            endMove()
            surgeCooldown = (SURGE_COOLDOWN * pace).toInt()
        }
    }

    /** Conduit Lance: a staff raised for [LANCE_AT] ticks, then a bolt of light at its target. */
    private fun lance(level: ServerLevel) {
        val t = move.ticks
        val target = target
        val look = Vec3.directionFromRotation(0f, yBodyRot)
        val side = Vec3(-look.z, 0.0, look.x)
        val tip = position().add(look.scale(0.6)).add(side.scale(if (t % 2 == 0) -0.9 else 0.9)).add(0.0, 3.2, 0.0)
        if (t < LANCE_AT && t % 2 == 0) level.sendParticles(ParticleTypes.ELECTRIC_SPARK, tip.x, tip.y, tip.z, 3, 0.1, 0.1, 0.1, 0.05)
        if (t == LANCE_AT && target != null && target.isAlive && hasLineOfSight(target)) {
            val to = target.position().add(0.0, target.bbHeight * 0.6, 0.0)
            EmpireFx.line(level, tip, to, ParticleTypes.END_ROD, 0.4)
            EmpireFx.line(level, tip, to, ParticleTypes.ELECTRIC_SPARK, 0.8)
            level.playSound(null, x, y, z, SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.HOSTILE, 1.4f, 1.6f)
            level.playSound(null, target.x, target.y, target.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.HOSTILE, 1.4f, 1.4f)
            val damage = (getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.6).toFloat()
            target.hurtServer(level, damageSources().indirectMagic(this, this), damage)
        }
        if (t >= LANCE_TICKS) {
            endMove()
            lanceCooldown = (LANCE_COOLDOWN * pace).toInt()
        }
    }

    /** Whom its surge strikes: fair-game players, golems and whatever it's fighting. */
    private fun victim(e: LivingEntity): Boolean = EmpireFx.fairGame(e) || e is AbstractGolem || e === target

    private fun victimsWithin(level: ServerLevel, radius: Double): List<LivingEntity> {
        val floor = floorBelow(level)
        return level.getEntitiesOfClass(LivingEntity::class.java, AABB(x - radius, floor - 2.0, z - radius, x + radius, y + 3.0, z + radius)) {
            it !== this && victim(it) && EmpireFx.flat(it, x, z) <= radius
        }
    }

    // ---- Damage and death ----

    override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float): Boolean {
        val hurt = super.hurtServer(level, source, amount)
        // Struck up close, it often blinks away
        val by = source.entity
        if (hurt && isAlive && move.id == 0 && blinkCooldown <= 0 && by is LivingEntity && by.distanceToSqr(this) < 5.0 * 5.0 && random.nextFloat() < 0.4f) {
            startMove(BLINK)
        }
        return hurt
    }

    override fun causeFallDamage(fallDistance: Double, damageModifier: Float, damageSource: DamageSource): Boolean = false

    override fun die(source: DamageSource) {
        super.die(source)
        bossBar?.removeAllPlayers()
        val level = level() as? ServerLevel ?: return
        level.playSound(null, x, y, z, SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 2f, 0.5f)
        EmpireFx.burst(level, position().add(0.0, 1.8, 0.0), ParticleTypes.REVERSE_PORTAL, 160, 1.4, 0.4)
        EmpireFx.burst(level, position().add(0.0, 1.8, 0.0), ParticleTypes.END_ROD, 60, 1.0, 0.25)
    }

    override fun dropCustomDeathLoot(level: ServerLevel, source: DamageSource, killedByPlayer: Boolean) {
        super.dropCustomDeathLoot(level, source, killedByPlayer)
        if (managed) return
        spawnAtLocation(level, ItemStack(ModItems.GUILD_MARK.get(), 40))
        spawnAtLocation(level, Relics.roll(level, 6, Rarity.RARE))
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

    override fun getAmbientSound(): SoundEvent = SoundEvents.BEACON_AMBIENT
    override fun getHurtSound(source: DamageSource): SoundEvent = SoundEvents.EVOKER_HURT
    override fun getDeathSound(): SoundEvent = SoundEvents.EVOKER_DEATH
    override fun getSoundVolume(): Float = 1.6f
    override fun getVoicePitch(): Float = 0.6f

    override fun playStepSound(pos: BlockPos, state: BlockState) {}

    // ---- Saving ----

    override fun addAdditionalSaveData(output: ValueOutput) {
        super.addAdditionalSaveData(output)
        output.putBoolean("archon_managed", managed)
        home?.let { output.store("archon_home", BlockPos.CODEC, it) }
    }

    override fun readAdditionalSaveData(input: ValueInput) {
        super.readAdditionalSaveData(input)
        managed = input.getBooleanOr("archon_managed", false)
        home = input.read("archon_home", BlockPos.CODEC).orElse(null)
        enraged = health <= maxHealth * 0.5f
        setNoGravity(true)
    }

    companion object {
        private val MOVE: EntityDataAccessor<Int> = SynchedEntityData.defineId(RiftArchonEntity::class.java, EntityDataSerializers.INT)

        const val BLINK = 1
        const val SURGE = 2
        const val LANCE = 3
        /** Timings the client's poses follow. */
        const val BLINK_TICKS = 14
        const val BLINK_AT = 5
        const val SURGE_TICKS = 50
        const val SURGE_AT = 24
        const val SURGE_SPREAD = 12
        const val LANCE_TICKS = 20
        const val LANCE_AT = 10
        const val SURGE_RADIUS = 11.0
        /** Blocks it hovers over the floor, and keeps from its target. */
        const val HOVER = 3.0
        private const val ORBIT = 7.0
        private const val BLINK_COOLDOWN = 70
        private const val SURGE_COOLDOWN = 150
        private const val LANCE_COOLDOWN = 45
        private const val BAR_RANGE = 64.0

        fun createAttributes(): AttributeSupplier.Builder = Monster.createMonsterAttributes()
            .add(Attributes.MAX_HEALTH, 420.0)
            .add(Attributes.ATTACK_DAMAGE, 14.0)
            .add(Attributes.ARMOR, 12.0)
            .add(Attributes.ARMOR_TOUGHNESS, 6.0)
            .add(Attributes.MOVEMENT_SPEED, 0.3)
            .add(Attributes.FLYING_SPEED, 0.6)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
            .add(Attributes.FOLLOW_RANGE, 64.0)
    }
}
