package io.github.vaspyyy.guildmark.entity

import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.war.RivalDoctrine
import net.minecraft.ChatFormatting
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ai.goal.Goal
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent
import net.neoforged.neoforge.registries.DeferredHolder
import net.neoforged.neoforge.registries.DeferredRegister
import java.util.EnumSet
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Empire's four bespoke creatures, with their own registry: the Civic Ward-Golem ([WardGolemEntity]), a rival
 * power's Marshal ([RivalMarshalEntity]), an Abyss Layer Warden ([AbyssWardenEntity]) and the Archon of the Fractured
 * Rift ([RiftArchonEntity]). The mod's main class only calls [register]; the client half is
 * client/entity/EmpireEntityClient.kt. The spawn helpers are how the Empire's systems (the Golem Fabricator, the
 * War-Table, the Abyss and the Convergence Crisis) put one in the world.
 *
 * A boss spawned [managed] (the default for the helpers) leaves its bossbar and its reward to the system that spawned
 * it, which keeps both already; one summoned by hand (/summon) runs its own bossbar and drops its own spoils.
 */
object EmpireEntities {
    val ENTITIES: DeferredRegister<EntityType<*>> = DeferredRegister.create(Registries.ENTITY_TYPE, Guildmark.MOD_ID)

    /** A Consecrated Civic Ward-Golem: a city's brass-and-steel protector, near three blocks tall. */
    val WARD_GOLEM: DeferredHolder<EntityType<*>, EntityType<WardGolemEntity>> = ENTITIES.register("ward_golem") { ->
        EntityType.Builder.of(::WardGolemEntity, MobCategory.MISC)
            .sized(1.4f, 2.8f)
            .eyeHeight(2.45f)
            .noLootTable()
            .clientTrackingRange(10)
            .build(key("ward_golem"))
    }

    /** A rival power's Marshal: an armoured warlord with a halberd, a tower shield and its doctrine's war-banner. */
    val RIVAL_MARSHAL: DeferredHolder<EntityType<*>, EntityType<RivalMarshalEntity>> = ENTITIES.register("rival_marshal") { ->
        EntityType.Builder.of(::RivalMarshalEntity, MobCategory.MONSTER)
            .sized(0.9f, 2.45f)
            .eyeHeight(2.1f)
            .noLootTable()
            .clientTrackingRange(10)
            .build(key("rival_marshal"))
    }

    /** A Stratified Abyss Layer Warden: a hunched deepslate colossus near four blocks tall. */
    val ABYSS_WARDEN: DeferredHolder<EntityType<*>, EntityType<AbyssWardenEntity>> = ENTITIES.register("abyss_warden") { ->
        EntityType.Builder.of(::AbyssWardenEntity, MobCategory.MONSTER)
            .sized(2.0f, 3.8f)
            .eyeHeight(3.2f)
            .fireImmune()
            .noLootTable()
            .clientTrackingRange(10)
            .build(key("abyss_warden"))
    }

    /** The Archon of the Fractured Rift: Era V's levitating final boss. It moves every tick, so it's sent every tick. */
    val RIFT_ARCHON: DeferredHolder<EntityType<*>, EntityType<RiftArchonEntity>> = ENTITIES.register("rift_archon") { ->
        EntityType.Builder.of(::RiftArchonEntity, MobCategory.MONSTER)
            .sized(1.6f, 3.6f)
            .eyeHeight(3.0f)
            .fireImmune()
            .noLootTable()
            .clientTrackingRange(12)
            .updateInterval(1)
            .build(key("rift_archon"))
    }

    fun register(modBus: IEventBus) {
        ENTITIES.register(modBus)
        modBus.addListener(EntityAttributeCreationEvent::class.java) { event ->
            event.put(WARD_GOLEM.get(), WardGolemEntity.createAttributes().build())
            event.put(RIVAL_MARSHAL.get(), RivalMarshalEntity.createAttributes().build())
            event.put(ABYSS_WARDEN.get(), AbyssWardenEntity.createAttributes().build())
            event.put(RIFT_ARCHON.get(), RiftArchonEntity.createAttributes().build())
        }
    }

    // ---- Spawning ----

    /**
     * A Ward-Golem standing on [pos], keeping watch over the city around it (it patrols within
     * [WardGolemEntity.PATROL_RADIUS] blocks of [pos]); named for [cityName] when one is given. Null if it couldn't be made.
     */
    fun spawnWardGolem(level: ServerLevel, pos: BlockPos, cityName: String?, yaw: Float = 0f): WardGolemEntity? {
        val golem = WARD_GOLEM.get().create(level, EntitySpawnReason.EVENT) ?: return null
        golem.snapTo(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5, yaw, 0f)
        golem.yHeadRot = yaw
        golem.yBodyRot = yaw
        golem.keep(pos, cityName)
        level.addFreshEntity(golem)
        return golem
    }

    /**
     * A rival power's Marshal on [pos], in doctrine [doctrineIndex]'s livery (0 Iron Hounds, 1 Scarlet Ledger, 2 Gilded
     * Stag, 3 Ashen Crows: [RivalDoctrine]'s order), named [displayName] (or "<power> Marshal", "Iron Hounds Marshal",
     * when null or blank).
     */
    fun spawnRivalMarshal(level: ServerLevel, pos: BlockPos, doctrineIndex: Int, displayName: String?, managed: Boolean = true): RivalMarshalEntity? {
        val marshal = RIVAL_MARSHAL.get().create(level, EntitySpawnReason.EVENT) ?: return null
        marshal.snapTo(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5, level.random.nextFloat() * 360f, 0f)
        marshal.setDoctrine(doctrineIndex, fresh = true)
        marshal.managed = managed
        marshal.customName = if (displayName.isNullOrBlank()) {
            Component.translatable("entity.guildmark.rival_marshal.titled", marshal.powerName()).withStyle(ChatFormatting.RED)
        } else {
            Component.literal(displayName).withStyle(ChatFormatting.RED)
        }
        marshal.isCustomNameVisible = true
        marshal.setPersistenceRequired()
        level.addFreshEntity(marshal)
        return marshal
    }

    /** [spawnRivalMarshal] for a [RivalDoctrine]. */
    fun spawnRivalMarshal(level: ServerLevel, pos: BlockPos, doctrine: RivalDoctrine, displayName: String?, managed: Boolean = true): RivalMarshalEntity? =
        spawnRivalMarshal(level, pos, doctrine.ordinal, displayName, managed)

    /** The Warden of Abyss layer [layer] (1..5) on [pos]: its health, blows, bolts and slams grow with the layer. */
    fun spawnAbyssWarden(level: ServerLevel, pos: BlockPos, layer: Int, managed: Boolean = true): AbyssWardenEntity? {
        val warden = ABYSS_WARDEN.get().create(level, EntitySpawnReason.EVENT) ?: return null
        warden.snapTo(pos.x + 0.5, pos.y.toDouble(), pos.z + 0.5, level.random.nextFloat() * 360f, 0f)
        warden.setLayer(layer, fresh = true)
        warden.managed = managed
        warden.customName = Component.translatable("entity.guildmark.abyss_warden", warden.layer).withStyle(ChatFormatting.LIGHT_PURPLE)
        warden.isCustomNameVisible = true
        warden.home = pos
        warden.setPersistenceRequired()
        level.addFreshEntity(warden)
        return warden
    }

    /** The Archon of the Fractured Rift, materializing a few blocks above [pos]. */
    fun spawnRiftArchon(level: ServerLevel, pos: BlockPos, managed: Boolean = true): RiftArchonEntity? {
        val archon = RIFT_ARCHON.get().create(level, EntitySpawnReason.EVENT) ?: return null
        archon.snapTo(pos.x + 0.5, pos.y + RiftArchonEntity.HOVER, pos.z + 0.5, level.random.nextFloat() * 360f, 0f)
        archon.managed = managed
        archon.customName = Component.translatable("entity.guildmark.rift_archon").withStyle(ChatFormatting.DARK_PURPLE)
        archon.isCustomNameVisible = true
        archon.home = pos
        archon.setPersistenceRequired()
        level.addFreshEntity(archon)
        EmpireFx.burst(level, archon.position().add(0.0, 1.8, 0.0), ParticleTypes.REVERSE_PORTAL, 90, 1.2)
        return archon
    }

    private fun key(name: String): ResourceKey<EntityType<*>> =
        ResourceKey.create(Registries.ENTITY_TYPE, Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, name))
}

/**
 * What the four creatures share: the move each is making, kept in synced entity data as `(serial shl 8) or move` so
 * the clients see a move begin even when the same one follows itself; and a clock for how far into it they are.
 */
class EmpireMove {
    /** The move under way (0 none) and the ticks it has run, on the server. */
    var id = 0
        private set
    var ticks = 0
        private set
    private var serial = 0

    /** Where the clients' clock started for the move they last saw. */
    var clientStart = 0
    var clientId = 0
        private set

    /** Starts [move] and returns the value to put in the synced data. */
    fun start(move: Int): Int {
        id = move
        ticks = 0
        serial = (serial + 1) and 0xFFFFFF
        return (serial shl 8) or (move and 0xFF)
    }

    /** Ends the move under way and returns the value to put in the synced data. */
    fun stop(): Int = start(0).also { id = 0 }

    fun tick() {
        if (id != 0) ticks++
    }

    /** On the clients: the synced [value] arrived at [tickCount]. */
    fun seen(value: Int, tickCount: Int) {
        clientId = value and 0xFF
        clientStart = tickCount
    }

    /** On the clients: ticks into the move they see. */
    fun clientTime(tickCount: Int, partialTicks: Float): Float = (tickCount - clientStart) + partialTicks
}

/**
 * Holds a creature to its signature move: while [holding] says so, this goal owns its movement, looking and jumping,
 * so its melee and wandering goals can't walk it off mid-slam or steer its charge.
 */
class HoldStillGoal(private val holding: () -> Boolean) : Goal() {
    init {
        setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK, Goal.Flag.JUMP))
    }

    override fun canUse(): Boolean = holding()
    override fun canContinueToUse(): Boolean = holding()
    override fun requiresUpdateEveryTick(): Boolean = true
}

/** Particles, rings and shoves the four creatures' moves are made of. */
object EmpireFx {
    /** A flat ring of [particle] of [radius] round ([x], [y], [z]). */
    fun ring(level: ServerLevel, x: Double, y: Double, z: Double, radius: Double, particle: ParticleOptions, spread: Double = 0.05, speed: Double = 0.01) {
        val points = max(10, (radius * 9).toInt())
        for (i in 0 until points) {
            val a = i * Math.PI * 2 / points
            level.sendParticles(particle, x + cos(a) * radius, y, z + sin(a) * radius, 1, spread, 0.04, spread, speed)
        }
    }

    /** A burst of [count] [particle] round [at]. */
    fun burst(level: ServerLevel, at: Vec3, particle: ParticleOptions, count: Int, spread: Double, speed: Double = 0.08) {
        level.sendParticles(particle, at.x, at.y, at.z, count, spread, spread, spread, speed)
    }

    /** A line of [particle] from [from] to [to], one every [step] blocks. */
    fun line(level: ServerLevel, from: Vec3, to: Vec3, particle: ParticleOptions, step: Double = 0.35) {
        val d = to.subtract(from)
        val n = max(1, (d.length() / step).toInt())
        for (i in 0..n) {
            val p = from.add(d.scale(i / n.toDouble()))
            level.sendParticles(particle, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0)
        }
    }

    /**
     * Throws [victim] away from ([fromX], [fromZ]) with [power] and up by [lift], both less for knockback resistance,
     * as a blow from [source] for [damage] would (the knockback event sees it).
     */
    fun shove(victim: LivingEntity, fromX: Double, fromZ: Double, power: Double, lift: Double, source: DamageSource, damage: Float) {
        var dx = fromX - victim.x
        var dz = fromZ - victim.z
        if (dx * dx + dz * dz < 1.0E-4) {
            dx = victim.getRandom().nextDouble() - 0.5
            dz = victim.getRandom().nextDouble() - 0.5
        }
        victim.knockback(power, dx, dz, source, damage)
        val resist = victim.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE).coerceIn(0.0, 1.0)
        if (lift > 0.0 && resist < 1.0) {
            val v = victim.deltaMovement
            victim.deltaMovement = Vec3(v.x, max(v.y, lift * (1.0 - resist)), v.z)
        }
        victim.needsSync = true
    }

    /** Horizontal distance between [a] and the point ([x], [z]). */
    fun flat(a: Entity, x: Double, z: Double): Double {
        val dx = a.x - x
        val dz = a.z - z
        return sqrt(dx * dx + dz * dz)
    }

    /** Players who are fair game: alive, not spectating, not in creative. */
    fun fairGame(e: Entity): Boolean = e is Player && e.isAlive && !e.isSpectator && !e.isCreative

    /** Keeps a hand-summoned boss's bossbar showing to the players within [range] blocks of [boss], and its health. */
    fun syncBar(bar: ServerBossEvent, boss: LivingEntity, level: ServerLevel, range: Double) {
        bar.progress = (boss.health / boss.maxHealth).coerceIn(0f, 1f)
        val near = level.players().filter { it.isAlive && !it.isSpectator && it.distanceToSqr(boss) < range * range }
        for (p in bar.players.toList()) if (p !in near) bar.removePlayer(p)
        for (p in near) if (p is ServerPlayer && p !in bar.players) bar.addPlayer(p)
    }
}
