package io.github.vaspyyy.guildmark.client.vehicle

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import io.github.vaspyyy.guildmark.vehicle.AirshipEntity
import io.github.vaspyyy.guildmark.vehicle.EmpireVehicles
import io.github.vaspyyy.guildmark.vehicle.SteamLocomotiveEntity
import net.minecraft.client.model.EntityModel
import net.minecraft.client.model.geom.ModelLayerLocation
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.model.geom.PartPose
import net.minecraft.client.model.geom.builders.CubeListBuilder
import net.minecraft.client.model.geom.builders.LayerDefinition
import net.minecraft.client.model.geom.builders.MeshDefinition
import net.minecraft.client.model.geom.builders.PartDefinition
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.EntityRenderer
import net.minecraft.client.renderer.entity.EntityRendererProvider
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.phys.AABB
import net.neoforged.bus.api.IEventBus
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent
import net.neoforged.neoforge.client.event.EntityRenderersEvent
import net.neoforged.neoforge.common.NeoForge
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The client half of the Empire's vehicles: the Imperial Airship's and the Steam-Ley Locomotive's models and renderers,
 * and the camera standing back far enough to take a vehicle in when its rider looks on from behind.
 *
 * Both models are drawn bow toward -z in pixels (16 to a block) from the vehicle's feet, y down, its right (starboard)
 * side at -x: the renderer flips the pose stack by scale(-1, -1, 1) as for any entity model. Each textured box is one
 * `part(...)` call on one line, which art/scripts/empire_vehicles_art.py reads to paint the textures to match: change a
 * box here, then run the script (`python3 -B art/scripts/empire_vehicles_art.py`). The glowing bits (the airship's Ley
 * crystal, turbine cores and lanterns, the locomotive's firebox window, Ley core and headlamp) are a second, small model
 * on the same texture, drawn at full brightness.
 */
object EmpireVehicleClient {
    fun register(modBus: IEventBus) {
        modBus.addListener(EntityRenderersEvent.RegisterLayerDefinitions::class.java) { event ->
            event.registerLayerDefinition(AirshipModel.LAYER, AirshipModel::createBodyLayer)
            event.registerLayerDefinition(AirshipModel.GLOW_LAYER, AirshipModel::createGlowLayer)
            event.registerLayerDefinition(SteamLocomotiveModel.LAYER, SteamLocomotiveModel::createBodyLayer)
            event.registerLayerDefinition(SteamLocomotiveModel.GLOW_LAYER, SteamLocomotiveModel::createGlowLayer)
        }
        modBus.addListener(EntityRenderersEvent.RegisterRenderers::class.java) { event ->
            event.registerEntityRenderer(EmpireVehicles.AIRSHIP.get(), ::AirshipRenderer)
            event.registerEntityRenderer(EmpireVehicles.STEAM_LOCOMOTIVE.get(), ::SteamLocomotiveRenderer)
        }
        // Looking on from behind, aboard, the camera stands back far enough to take in the vehicle
        NeoForge.EVENT_BUS.addListener(CalculateDetachedCameraDistanceEvent::class.java) { event ->
            when (event.camera.entity()?.vehicle) {
                is AirshipEntity -> event.distance = max(event.distance, AIRSHIP_CAMERA)
                is SteamLocomotiveEntity -> event.distance = max(event.distance, LOCOMOTIVE_CAMERA)
                else -> {}
            }
        }
    }

    /** Blocks the camera stands back from an airship's and a locomotive's rider, looking on from behind or ahead. */
    private const val AIRSHIP_CAMERA = 10f
    private const val LOCOMOTIVE_CAMERA = 6f
}

// ---- Render states ----

/** What the airship's model needs to pose it. */
class AirshipRenderState : EntityRenderState() {
    /** Degrees: which way it heads (Minecraft yaw: 0 faces south, 90 west). */
    var yaw = 0f

    /** Radians the rear propeller and the turbine fans have turned. */
    var propSpin = 0f
    var fanSpin = 0f

    /** Degrees the tail rudder is over (above 0, its trailing edge to starboard). */
    var rudder = 0f

    /** Degrees banked into a turn (above 0 the port side down) and nose up as it climbs. */
    var bank = 0f
    var tilt = 0f

    /** Ticks left of the shudder when it's struck, and which way it rocks. */
    var hurtTime = 0f
    var hurtDir = 1
}

/** What the locomotive's model needs to pose it. */
class SteamLocomotiveRenderState : EntityRenderState() {
    /** Degrees: which way it faces, and degrees nose up on a slope. */
    var yaw = 0f
    var pitch = 0f

    /** Radians the drive wheels have turned. */
    var wheelSpin = 0f

    /** 0 to 1: how brightly the Ley firebox burns. */
    var firebox = 0.5f

    var hurtTime = 0f
    var hurtDir = 1
}

// ---- Models ----

private const val R90 = (Math.PI / 2).toFloat()
private const val R45 = (Math.PI / 4).toFloat()
private const val TWO_PI = (Math.PI * 2).toFloat()

/** One textured box as a named part. Keep each call on one line: art/scripts/empire_vehicles_art.py reads them. */
private fun PartDefinition.part(name: String, u: Int, v: Int, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, pose: PartPose): PartDefinition =
    addOrReplaceChild(name, CubeListBuilder.create().texOffs(u, v).addBox(x, y, z, w, h, d), pose)

/** An empty part that others hang from, to turn them together. */
private fun PartDefinition.group(name: String, pose: PartPose): PartDefinition = addOrReplaceChild(name, CubeListBuilder.create(), pose)

private fun pose(x: Float, y: Float, z: Float, xr: Float = 0f, yr: Float = 0f, zr: Float = 0f, sx: Float = 1f, sy: Float = sx, sz: Float = sx): PartPose =
    PartPose(x, y, z, xr, yr, zr, sx, sy, sz)

/**
 * The pose of a rod whose box runs along its own y and is [rest] pixels long: turned to run from (x0, y0, z0) to
 * (x1, y1, z1), stretched to reach, and [thick] times as thick.
 */
private fun rod(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, rest: Float, thick: Float = 1f): PartPose {
    val dx = x1 - x0
    val dy = y1 - y0
    val dz = z1 - z0
    val length = sqrt(dx * dx + dy * dy + dz * dz)
    return PartPose((x0 + x1) / 2f, (y0 + y1) / 2f, (z0 + z1) / 2f, asin(dz / length), 0f, atan2(-dx, dy), thick, length / rest, thick)
}

/** The angle part of the way from [from] to [to], turning the short way round (for spins kept within a turn). */
private fun spinLerp(partial: Float, from: Float, to: Float): Float {
    var delta = (to - from) % TWO_PI
    if (delta > Math.PI) delta -= TWO_PI
    if (delta < -Math.PI) delta += TWO_PI
    return from + delta * partial
}

/** The glowing parts of a vehicle: no animation, drawn at full brightness over the main model on the same texture. */
class VehicleGlowModel(root: ModelPart) : EntityModel<EntityRenderState>(root, RenderTypes::entityCutout)

/**
 * The Imperial Airship: a sculpted wooden hull with a brass keel, gunwales and bowsprit, a ship's wheel and a Ley crystal
 * on its deck; two brass turbines on pylons at its sides with spinning fans; a striped imperial gasbag on four struts
 * above it, with tail fins and a swinging rudder; and a four-bladed propeller turning astern. The gasbag and the hull are
 * built from small boxes scaled up, to fit the 128x64 texture.
 */
class AirshipModel(root: ModelPart) : EntityModel<AirshipRenderState>(root, RenderTypes::entityCutout) {
    private val propeller = root.getChild("propeller")
    private val fanS = root.getChild("fan_s")
    private val fanP = root.getChild("fan_p")
    private val rudder = root.getChild("rudder")

    override fun setupAnim(state: AirshipRenderState) {
        super.setupAnim(state)
        propeller.zRot = state.propSpin
        fanS.zRot = state.fanSpin
        fanP.zRot = -state.fanSpin
        rudder.yRot = -state.rudder * Mth.DEG_TO_RAD
    }

    companion object {
        val LAYER = ModelLayerLocation(EmpireVehicles.id(EmpireVehicles.AIRSHIP_ID), "main")
        val GLOW_LAYER = ModelLayerLocation(EmpireVehicles.id(EmpireVehicles.AIRSHIP_ID), "glow")

        fun createBodyLayer(): LayerDefinition = createAirshipLayer()
        fun createGlowLayer(): LayerDefinition = createAirshipGlowLayer()
    }
}

private fun createAirshipLayer(): LayerDefinition {
    val mesh = MeshDefinition()
    val root = mesh.root
    // The hull: its bottom, the brass keel, the flared sides, the bow closing to its stem, the transom, the deck and the gunwales
    root.part("hull_base", 48, 0, -5f, -12f, -1.5f, 10f, 24f, 3f, pose(0f, -5f, 0f, xr = R90, sx = 2f))
    root.part("keel", 74, 0, -1f, -7f, -1f, 2f, 14f, 2f, pose(0f, -1f, 0f, xr = R90, sx = 2f, sy = 4f, sz = 1f))
    root.part("hull_side_s", 0, 36, -0.5f, -6.5f, -3.5f, 1f, 13f, 7f, pose(-10.5f, -13f, 0f, xr = R90, zr = -0.2f, sx = 2f, sy = 4f, sz = 2f))
    root.part("hull_side_p", 0, 36, -0.5f, -6.5f, -3.5f, 1f, 13f, 7f, pose(10.5f, -13f, 0f, xr = R90, zr = 0.2f, sx = 2f, sy = 4f, sz = 2f))
    root.part("bow_s", 0, 36, -0.5f, -6.5f, -3.5f, 1f, 13f, 7f, pose(-5.25f, -13f, -36.3f, xr = R90, yr = -0.48f, sx = 2f, sy = 1.75f, sz = 2f))
    root.part("bow_p", 0, 36, -0.5f, -6.5f, -3.5f, 1f, 13f, 7f, pose(5.25f, -13f, -36.3f, xr = R90, yr = 0.48f, sx = 2f, sy = 1.75f, sz = 2f))
    root.part("bow_floor", 16, 36, -4f, -1f, -4f, 8f, 2f, 8f, pose(0f, -5f, -28f, yr = R45, sx = 1.5f, sy = 3f, sz = 1.5f))
    root.part("bow_deck", 16, 36, -4f, -1f, -4f, 8f, 2f, 8f, pose(0f, -9f, -30f, yr = R45, sx = 1.55f, sy = 1f, sz = 1.55f))
    root.part("stem", 74, 0, -1f, -7f, -1f, 2f, 14f, 2f, pose(0f, -11f, -45f, xr = 0.25f, sx = 1.5f, sy = 1f, sz = 1.5f))
    root.part("stern", 16, 46, -6f, -4f, -1f, 12f, 8f, 2f, pose(0f, -13f, 25f, sx = 1.9f, sy = 1.75f, sz = 1f))
    root.part("deck", 48, 27, -5f, -6f, -0.5f, 10f, 12f, 1f, pose(0f, -9f, 0f, xr = R90, sx = 2f, sy = 4f, sz = 2f))
    root.part("rail_s", 74, 0, -0.5f, -6.5f, -0.5f, 1f, 13f, 1f, pose(-12f, -20.6f, 0f, xr = R90, sx = 2f, sy = 4f, sz = 2f))
    root.part("rail_p", 74, 0, -0.5f, -6.5f, -0.5f, 1f, 13f, 1f, pose(12f, -20.6f, 0f, xr = R90, sx = 2f, sy = 4f, sz = 2f))
    root.part("rail_stern", 74, 0, -0.5f, -6.5f, -0.5f, 1f, 13f, 1f, pose(0f, -20.6f, 25f, xr = R90, yr = R90, sx = 2f, sy = 1.8f, sz = 2f))
    root.part("bowsprit", 98, 16, -1f, -9f, -1f, 2f, 18f, 2f, rod(0f, -14f, -44f, 0f, -24f, -60f, 18f))
    // On deck: the ship's wheel before the helmsman, and the Ley crystal's brass cradle amidships
    root.part("helm_post", 74, 0, -1f, -3f, -1f, 2f, 6f, 2f, pose(0f, -13f, 10.5f))
    root.part("helm_wheel", 48, 50, -4f, -4f, -0.5f, 8f, 8f, 1f, pose(0f, -19f, 9.5f))
    root.part("crystal_cradle", 74, 0, -2f, -1f, -2f, 4f, 2f, 4f, pose(0f, -11f, 2f, yr = R45))
    // The gasbag: a scaled-up core rounded off by four caps, nose and tail cones with gilt tips, and a brass keel beam under it
    root.part("env_core", 0, 0, -6f, -12f, -6f, 12f, 24f, 12f, pose(0f, -64f, 0f, xr = R90, sx = 3.2f, sy = 3.6f, sz = 3.2f))
    root.part("env_cap_top", 106, 18, -3f, -10f, -1f, 6f, 20f, 2f, pose(0f, -84.7f, 0f, xr = R90, sx = 4f, sy = 4f, sz = 1.5f))
    root.part("env_cap_bottom", 106, 18, -3f, -10f, -1f, 6f, 20f, 2f, pose(0f, -43.3f, 0f, xr = R90, sx = 4f, sy = 4f, sz = 1.5f))
    root.part("env_cap_s", 106, 18, -3f, -10f, -1f, 6f, 20f, 2f, pose(-20.7f, -64f, 0f, xr = R90, zr = R90, sx = 4f, sy = 4f, sz = 1.5f))
    root.part("env_cap_p", 106, 18, -3f, -10f, -1f, 6f, 20f, 2f, pose(20.7f, -64f, 0f, xr = R90, zr = R90, sx = 4f, sy = 4f, sz = 1.5f))
    root.part("env_nose", 48, 40, -3f, -2f, -3f, 6f, 4f, 6f, pose(0f, -64f, -45.6f, xr = R90, sx = 4.3f, sy = 1.2f, sz = 4.3f))
    root.part("env_tail", 48, 40, -3f, -2f, -3f, 6f, 4f, 6f, pose(0f, -64f, 45.6f, xr = R90, sx = 4.3f, sy = 1.2f, sz = 4.3f))
    root.part("env_tip_n", 88, 36, -2f, -1f, -2f, 4f, 2f, 4f, pose(0f, -64f, -49.5f, xr = R90, sx = 3f, sy = 1.5f, sz = 3f))
    root.part("env_tip_t", 88, 36, -2f, -1f, -2f, 4f, 2f, 4f, pose(0f, -64f, 49.5f, xr = R90, sx = 3f, sy = 1.5f, sz = 3f))
    root.part("env_keel", 74, 0, -1f, -5f, -1f, 2f, 10f, 2f, pose(0f, -40.3f, 0f, xr = R90, sx = 2f, sy = 7f, sz = 1.5f))
    // Four rigging struts from the gunwales up to the keel beam
    root.part("strut_fs", 74, 0, -0.5f, -5.5f, -0.5f, 1f, 11f, 1f, rod(-11.5f, -21f, -15f, -1.5f, -39.5f, -19f, 11f, 1.5f))
    root.part("strut_fp", 74, 0, -0.5f, -5.5f, -0.5f, 1f, 11f, 1f, rod(11.5f, -21f, -15f, 1.5f, -39.5f, -19f, 11f, 1.5f))
    root.part("strut_as", 74, 0, -0.5f, -5.5f, -0.5f, 1f, 11f, 1f, rod(-11.5f, -21f, 15f, -1.5f, -39.5f, 19f, 11f, 1.5f))
    root.part("strut_ap", 74, 0, -0.5f, -5.5f, -0.5f, 1f, 11f, 1f, rod(11.5f, -21f, 15f, 1.5f, -39.5f, 19f, 11f, 1.5f))
    // The twin side turbines: body, intake ring, exhaust nozzle, two pylons each, and a fan spinning in the intake
    root.part("turbine_s", 74, 16, -3f, -7f, -3f, 6f, 14f, 6f, pose(-18f, -24f, 4f, xr = R90))
    root.part("turbine_p", 74, 16, -3f, -7f, -3f, 6f, 14f, 6f, pose(18f, -24f, 4f, xr = R90))
    root.part("ring_s", 74, 0, -4f, -1f, -4f, 8f, 2f, 8f, pose(-18f, -24f, -3.5f, xr = R90))
    root.part("ring_p", 74, 0, -4f, -1f, -4f, 8f, 2f, 8f, pose(18f, -24f, -3.5f, xr = R90))
    root.part("nozzle_s", 72, 36, -2f, -1.5f, -2f, 4f, 3f, 4f, pose(-18f, -24f, 12.5f, xr = R90))
    root.part("nozzle_p", 72, 36, -2f, -1.5f, -2f, 4f, 3f, 4f, pose(18f, -24f, 12.5f, xr = R90))
    root.part("pylon_sf", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, rod(-11.5f, -20.6f, 0f, -15.5f, -24f, 0f, 6f, 1.5f))
    root.part("pylon_sa", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, rod(-11.5f, -20.6f, 8f, -15.5f, -24f, 8f, 6f, 1.5f))
    root.part("pylon_pf", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, rod(11.5f, -20.6f, 0f, 15.5f, -24f, 0f, 6f, 1.5f))
    root.part("pylon_pa", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, rod(11.5f, -20.6f, 8f, 15.5f, -24f, 8f, 6f, 1.5f))
    val fanS = root.group("fan_s", pose(-18f, -24f, -4f))
    fanS.part("fan_s_x", 74, 0, -3f, -0.5f, -0.5f, 6f, 1f, 1f, pose(0f, 0f, 0f))
    fanS.part("fan_s_y", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, pose(0f, 0f, 0f))
    val fanP = root.group("fan_p", pose(18f, -24f, -4f))
    fanP.part("fan_p_x", 74, 0, -3f, -0.5f, -0.5f, 6f, 1f, 1f, pose(0f, 0f, 0f))
    fanP.part("fan_p_y", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, pose(0f, 0f, 0f))
    // The rear propeller on its shaft over the transom: a hub and four twisted blades, turning together
    root.part("prop_shaft", 74, 0, -1f, -4f, -1f, 2f, 8f, 2f, pose(0f, -24f, 32f, xr = R90, sx = 1f, sy = 1.5f, sz = 1f))
    root.part("prop_mount", 74, 0, -0.5f, -3f, -0.5f, 1f, 6f, 1f, rod(0f, -20.6f, 26f, 0f, -24f, 28f, 6f, 1.5f))
    val propeller = root.group("propeller", pose(0f, -24f, 40f))
    propeller.part("prop_hub", 74, 0, -1.5f, -1.5f, -2f, 3f, 3f, 4f, pose(0f, 0f, 0f))
    propeller.part("prop_blade_1", 104, 40, -1.5f, -11f, -0.5f, 3f, 10f, 1f, pose(0f, 0f, 0f, yr = 0.35f, zr = 0f))
    propeller.part("prop_blade_2", 104, 40, -1.5f, -11f, -0.5f, 3f, 10f, 1f, pose(0f, 0f, 0f, yr = 0.35f, zr = R90))
    propeller.part("prop_blade_3", 104, 40, -1.5f, -11f, -0.5f, 3f, 10f, 1f, pose(0f, 0f, 0f, yr = 0.35f, zr = R90 * 2f))
    propeller.part("prop_blade_4", 104, 40, -1.5f, -11f, -0.5f, 3f, 10f, 1f, pose(0f, 0f, 0f, yr = 0.35f, zr = R90 * 3f))
    // The tail: a fin on top, stabilisers to either side, and the rudder hung under the gasbag, swinging about its leading edge
    root.part("fin_top", 106, 0, -0.5f, -5f, -4f, 1f, 10f, 8f, pose(0f, -86f, 38f, sx = 2f, sy = 1.6f, sz = 2f))
    root.part("fin_s", 106, 0, -0.5f, -5f, -4f, 1f, 10f, 8f, pose(-27f, -64f, 38f, zr = R90, sx = 2f, sy = 1.6f, sz = 2f))
    root.part("fin_p", 106, 0, -0.5f, -5f, -4f, 1f, 10f, 8f, pose(27f, -64f, 38f, zr = R90, sx = 2f, sy = 1.6f, sz = 2f))
    val rudder = root.group("rudder", pose(0f, -36f, 24f))
    rudder.part("rudder_fin", 106, 0, -0.5f, -5f, 0f, 1f, 10f, 8f, pose(0f, 0f, 0f, sx = 2f, sy = 1.2f, sz = 1.75f))
    return LayerDefinition.create(mesh, 128, 64)
}

private fun createAirshipGlowLayer(): LayerDefinition {
    val mesh = MeshDefinition()
    val root = mesh.root
    root.part("glow_crystal", 112, 40, -1.5f, -3f, -1.5f, 3f, 6f, 3f, pose(0f, -14f, 2f, yr = R45))
    root.part("glow_core_s", 112, 40, -1f, -1f, -0.5f, 2f, 2f, 1f, pose(-18f, -24f, 14.3f))
    root.part("glow_core_p", 112, 40, -1f, -1f, -0.5f, 2f, 2f, 1f, pose(18f, -24f, 14.3f))
    root.part("glow_lantern_s", 72, 43, -1f, -1.5f, -1f, 2f, 3f, 2f, pose(-11f, -23.5f, 24.5f))
    root.part("glow_lantern_p", 72, 43, -1f, -1.5f, -1f, 2f, 3f, 2f, pose(11f, -23.5f, 24.5f))
    root.part("glow_lantern_bow", 72, 43, -1f, -1.5f, -1f, 2f, 3f, 2f, pose(0f, -25.5f, -59.5f))
    return LayerDefinition.create(mesh, 128, 64)
}

/**
 * The Steam-Ley Locomotive: a riveted steel boiler (rounded off by three caps) on a dark frame, a tall flared brass
 * smokestack and a steam dome, a smokebox door and headlamp at the front over a buffer beam and an angled cowcatcher,
 * steam cylinders, six drive wheels with their coupling rods and two pony wheels, and an open engineer's cab: low crimson
 * walls, a backhead with the glowing purple Ley firebox window, four brass pillars and a roof. A Ley core crystal rides on
 * the boiler. The wheels turn with its speed and the coupling rods ride round on their cranks, a quarter turn apart side
 * to side.
 */
class SteamLocomotiveModel(root: ModelPart) : EntityModel<SteamLocomotiveRenderState>(root, RenderTypes::entityCutout) {
    private val wheels = listOf("wheel_s1", "wheel_s2", "wheel_s3", "wheel_p1", "wheel_p2", "wheel_p3").map(root::getChild)
    private val ponies = listOf("pony_s", "pony_p").map(root::getChild)
    private val rodS = root.getChild("rod_s")
    private val rodP = root.getChild("rod_p")

    override fun setupAnim(state: SteamLocomotiveRenderState) {
        super.setupAnim(state)
        val spin = state.wheelSpin
        for (wheel in wheels) wheel.xRot = spin
        for (pony in ponies) pony.xRot = spin * PONY_RATIO
        crank(rodS, spin)
        crank(rodP, spin + R90)
    }

    /** Rides a coupling rod round on the drive wheels' crank pins, [angle] round from the top. */
    private fun crank(rod: ModelPart, angle: Float) {
        rod.y = ROD_Y - CRANK * cos(angle)
        rod.z = ROD_Z - CRANK * sin(angle)
    }

    companion object {
        val LAYER = ModelLayerLocation(EmpireVehicles.id(EmpireVehicles.STEAM_LOCOMOTIVE_ID), "main")
        val GLOW_LAYER = ModelLayerLocation(EmpireVehicles.id(EmpireVehicles.STEAM_LOCOMOTIVE_ID), "glow")

        /** Where the coupling rods hang at rest, and the crank pins' radius, in pixels; and how much faster the small pony wheels turn. */
        private const val ROD_Y = -5f
        private const val ROD_Z = 3f
        private const val CRANK = 2.5f
        private const val PONY_RATIO = 5f / 3.5f

        fun createBodyLayer(): LayerDefinition = createLocomotiveLayer()
        fun createGlowLayer(): LayerDefinition = createLocomotiveGlowLayer()
    }
}

private fun createLocomotiveLayer(): LayerDefinition {
    val mesh = MeshDefinition()
    val root = mesh.root
    // Frame, boiler and its caps, the smokebox door
    root.part("frame", 0, 18, -3.5f, -10f, -1.5f, 7f, 20f, 3f, pose(0f, -9.5f, -1f, xr = R90, sx = 2f, sy = 2.1f, sz = 1f))
    root.part("boiler", 0, 0, -3f, -6f, -3f, 6f, 12f, 6f, pose(0f, -17f, -6f, xr = R90, sx = 2f))
    root.part("boiler_top", 44, 24, -2f, -6f, -0.5f, 4f, 12f, 1f, pose(0f, -23.75f, -6f, xr = R90, sx = 2f, sy = 2f, sz = 1.5f))
    root.part("boiler_s", 44, 24, -2f, -6f, -0.5f, 4f, 12f, 1f, pose(-6.75f, -17f, -6f, xr = R90, zr = R90, sx = 2f, sy = 2f, sz = 1.5f))
    root.part("boiler_p", 44, 24, -2f, -6f, -0.5f, 4f, 12f, 1f, pose(6.75f, -17f, -6f, xr = R90, zr = R90, sx = 2f, sy = 2f, sz = 1.5f))
    root.part("smokebox_door", 32, 48, -3f, -3f, -0.5f, 6f, 6f, 1f, pose(0f, -17f, -18.5f, sx = 1.5f, sy = 1.5f, sz = 1f))
    // The tall flared smokestack, its rim, and the steam dome
    root.part("stack", 20, 27, -1.5f, -6f, -1.5f, 3f, 12f, 3f, pose(0f, -29f, -13f, sx = 1.3f, sy = 1f, sz = 1.3f))
    root.part("stack_flare", 46, 0, -2f, -1.5f, -2f, 4f, 3f, 4f, pose(0f, -36.5f, -13f, sx = 1.4f, sy = 1f, sz = 1.4f))
    root.part("stack_rim", 46, 0, -2f, -1.5f, -2f, 4f, 3f, 4f, pose(0f, -38.4f, -13f, sx = 1.9f, sy = 0.27f, sz = 1.9f))
    root.part("dome", 46, 0, -2f, -1.5f, -2f, 4f, 3f, 4f, pose(0f, -25.5f, -3f, sx = 1.25f, sy = 1f, sz = 1.25f))
    // The front: buffer beam and buffers, the V of the cowcatcher, the steam cylinders
    root.part("buffer_beam", 0, 50, -4f, -1f, -1f, 8f, 2f, 2f, pose(0f, -9.5f, -21f, sx = 1.75f, sy = 1.5f, sz = 1f))
    root.part("buffer_s", 46, 0, -1f, -1f, -1f, 2f, 2f, 2f, pose(-4.5f, -9.5f, -23f))
    root.part("buffer_p", 46, 0, -1f, -1f, -1f, 2f, 2f, 2f, pose(4.5f, -9.5f, -23f))
    root.part("cowcatcher_s", 16, 42, -3f, -1.5f, -0.5f, 6f, 3f, 1f, pose(-3f, -3.5f, -22.5f, xr = -0.7f, yr = 0.45f, sx = 1.1f, sy = 2f, sz = 1.5f))
    root.part("cowcatcher_p", 16, 42, -3f, -1.5f, -0.5f, 6f, 3f, 1f, pose(3f, -3.5f, -22.5f, xr = -0.7f, yr = -0.45f, sx = 1.1f, sy = 2f, sz = 1.5f))
    root.part("cylinder_s", 32, 27, -1.5f, -3f, -1.5f, 3f, 6f, 3f, pose(-5.5f, -7f, -15f, xr = R90))
    root.part("cylinder_p", 32, 27, -1.5f, -3f, -1.5f, 3f, 6f, 3f, pose(5.5f, -7f, -15f, xr = R90))
    // The open cab: low walls to the sides and back, the backhead before the driver, four pillars, the roof and the whistle
    root.part("cab_wall_s", 54, 24, -0.5f, -3.5f, -2f, 1f, 7f, 4f, pose(-6.5f, -14.5f, 13f, xr = R90, sx = 1f, sy = 2f, sz = 1.75f))
    root.part("cab_wall_p", 54, 24, -0.5f, -3.5f, -2f, 1f, 7f, 4f, pose(6.5f, -14.5f, 13f, xr = R90, sx = 1f, sy = 2f, sz = 1.75f))
    root.part("cab_back", 54, 24, -0.5f, -3.5f, -2f, 1f, 7f, 4f, pose(0f, -14.5f, 19.5f, xr = R90, yr = R90, sx = 1f, sy = 2f, sz = 1.75f))
    root.part("cab_front", 0, 41, -3.5f, -4f, -0.5f, 7f, 8f, 1f, pose(0f, -19f, 6.5f, sx = 2f, sy = 2f, sz = 1f))
    root.part("pillar_fs", 46, 0, -0.5f, -7.5f, -0.5f, 1f, 15f, 1f, pose(-6.5f, -27f, 7.5f, sy = 1.2f, sx = 1f, sz = 1f))
    root.part("pillar_fp", 46, 0, -0.5f, -7.5f, -0.5f, 1f, 15f, 1f, pose(6.5f, -27f, 7.5f, sy = 1.2f, sx = 1f, sz = 1f))
    root.part("pillar_as", 46, 0, -0.5f, -7.5f, -0.5f, 1f, 15f, 1f, pose(-6.5f, -27f, 19.5f, sy = 1.2f, sx = 1f, sz = 1f))
    root.part("pillar_ap", 46, 0, -0.5f, -7.5f, -0.5f, 1f, 15f, 1f, pose(6.5f, -27f, 19.5f, sy = 1.2f, sx = 1f, sz = 1f))
    root.part("roof", 20, 20, -3f, -0.5f, -3f, 6f, 1f, 6f, pose(0f, -36.75f, 13.5f, sx = 2.8f, sy = 1.5f, sz = 2.8f))
    root.part("whistle", 46, 0, -0.5f, -1.5f, -0.5f, 1f, 3f, 1f, pose(0f, -28.5f, 5.5f))
    // Running gear: three drive wheels a side with a coupling rod, and a small pony wheel ahead of them
    root.part("wheel_s1", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(-7.5f, -5f, -8f))
    root.part("wheel_s2", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(-7.5f, -5f, 3f))
    root.part("wheel_s3", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(-7.5f, -5f, 14f))
    root.part("wheel_p1", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(7.5f, -5f, -8f))
    root.part("wheel_p2", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(7.5f, -5f, 3f))
    root.part("wheel_p3", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(7.5f, -5f, 14f))
    root.part("pony_s", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(-7.5f, -3.5f, -17f, sx = 1f, sy = 0.7f, sz = 0.7f))
    root.part("pony_p", 24, 0, -0.5f, -5f, -5f, 1f, 10f, 10f, pose(7.5f, -3.5f, -17f, sx = 1f, sy = 0.7f, sz = 0.7f))
    root.part("rod_s", 46, 0, -0.5f, -11f, -0.5f, 1f, 22f, 1f, pose(-8.5f, -5f, 3f, xr = R90))
    root.part("rod_p", 46, 0, -0.5f, -11f, -0.5f, 1f, 22f, 1f, pose(8.5f, -5f, 3f, xr = R90))
    return LayerDefinition.create(mesh, 64, 64)
}

private fun createLocomotiveGlowLayer(): LayerDefinition {
    val mesh = MeshDefinition()
    val root = mesh.root
    root.part("glow_ley_core", 46, 37, -1.5f, -2.5f, -1.5f, 3f, 5f, 3f, pose(0f, -27f, 2f, yr = R45))
    root.part("glow_firebox", 46, 37, -2f, -1.5f, -0.5f, 4f, 3f, 1f, pose(0f, -16f, 7.3f, sx = 1.5f, sy = 1.5f, sz = 1f))
    root.part("glow_headlamp", 32, 43, -1.5f, -1.5f, -1f, 3f, 3f, 2f, pose(0f, -25.5f, -16.5f))
    return LayerDefinition.create(mesh, 64, 64)
}

// ---- Renderers ----

/**
 * The airship: banked into its turns and tilted as it climbs (both about its deck, so its riders stay put), rocked when
 * struck. Its glowing parts are drawn again at full brightness.
 */
class AirshipRenderer(context: EntityRendererProvider.Context) : EntityRenderer<AirshipEntity, AirshipRenderState>(context) {
    private val model = AirshipModel(context.bakeLayer(AirshipModel.LAYER))
    private val glow = VehicleGlowModel(context.bakeLayer(AirshipModel.GLOW_LAYER))

    init {
        shadowRadius = 0f
    }

    override fun createRenderState(): AirshipRenderState = AirshipRenderState()

    override fun extractRenderState(entity: AirshipEntity, state: AirshipRenderState, partialTicks: Float) {
        super.extractRenderState(entity, state, partialTicks)
        state.yaw = entity.getYRot(partialTicks)
        state.propSpin = spinLerp(partialTicks, entity.propSpinO, entity.propSpin)
        state.fanSpin = spinLerp(partialTicks, entity.fanSpinO, entity.fanSpin)
        state.rudder = Mth.lerp(partialTicks, entity.rudderO, entity.rudder)
        state.bank = Mth.lerp(partialTicks, entity.bankO, entity.bank)
        state.tilt = Mth.lerp(partialTicks, entity.tiltO, entity.tilt)
        state.hurtTime = entity.hurtTime - partialTicks
        state.hurtDir = entity.hurtDir
    }

    override fun submit(state: AirshipRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        poseStack.pushPose()
        poseStack.rotateDegrees(Axis.YP, 180f - state.yaw)
        // Leaned about the deck, where its riders sit
        poseStack.translate(0f, PIVOT_Y, 0f)
        poseStack.rotateDegrees(Axis.XP, state.tilt)
        val hurt = if (state.hurtTime > 0f) sin(state.hurtTime) * state.hurtTime * HURT_ROCK * state.hurtDir else 0f
        poseStack.rotateDegrees(Axis.ZP, state.bank + hurt)
        poseStack.translate(0f, -PIVOT_Y, 0f)
        poseStack.scale(-1f, -1f, 1f)
        collector.submitModel(model, state, poseStack, TEXTURE, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor)
        collector.submitModel(glow, state, poseStack, TEXTURE, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, state.outlineColor)
        poseStack.popPose()
        super.submit(state, poseStack, collector, camera)
    }

    // Its box is only its hull: the gasbag towers far above it, the bowsprit and the propeller reach past it
    override fun getBoundingBoxForCulling(entity: AirshipEntity, partialTicks: Float): AABB {
        val box = super.getBoundingBoxForCulling(entity, partialTicks)
        return AABB(box.minX - REACH, box.minY - 0.3, box.minZ - REACH, box.maxX + REACH, box.minY + HEIGHT, box.maxZ + REACH)
    }

    companion object {
        private val TEXTURE: Identifier = EmpireVehicles.id("textures/entity/empire/airship.png")
        private const val PIVOT_Y = 0.65f
        private const val HURT_ROCK = 0.25f
        private const val REACH = 3.0
        private const val HEIGHT = 6.6
    }
}

/**
 * The locomotive: turned to the track and pitched on slopes, rocked when struck. Its firebox, Ley core and headlamp are
 * drawn again at full brightness, flickering with the fire.
 */
class SteamLocomotiveRenderer(context: EntityRendererProvider.Context) : EntityRenderer<SteamLocomotiveEntity, SteamLocomotiveRenderState>(context) {
    private val model = SteamLocomotiveModel(context.bakeLayer(SteamLocomotiveModel.LAYER))
    private val glow = VehicleGlowModel(context.bakeLayer(SteamLocomotiveModel.GLOW_LAYER))

    init {
        shadowRadius = 0.7f
    }

    override fun createRenderState(): SteamLocomotiveRenderState = SteamLocomotiveRenderState()

    override fun extractRenderState(entity: SteamLocomotiveEntity, state: SteamLocomotiveRenderState, partialTicks: Float) {
        super.extractRenderState(entity, state, partialTicks)
        state.yaw = entity.getYRot(partialTicks)
        state.pitch = -Mth.lerp(partialTicks, entity.xRotO, entity.xRot)
        state.wheelSpin = spinLerp(partialTicks, entity.wheelSpinO, entity.wheelSpin)
        state.firebox = Mth.lerp(partialTicks, entity.fireboxO, entity.firebox)
        state.hurtTime = entity.hurtTime - partialTicks
        state.hurtDir = entity.hurtDir
    }

    override fun submit(state: SteamLocomotiveRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        poseStack.pushPose()
        poseStack.rotateDegrees(Axis.YP, 180f - state.yaw)
        poseStack.rotateDegrees(Axis.XP, state.pitch)
        val hurt = if (state.hurtTime > 0f) sin(state.hurtTime) * state.hurtTime * HURT_ROCK * state.hurtDir else 0f
        poseStack.rotateDegrees(Axis.ZP, hurt)
        poseStack.scale(-1f, -1f, 1f)
        collector.submitModel(model, state, poseStack, TEXTURE, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor)
        val heat = (180 + 75 * state.firebox.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        collector.submitModel(
            glow, state, poseStack, glow.renderType(TEXTURE), LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
            ARGB.color(255, heat, heat, heat), null, state.outlineColor,
        )
        poseStack.popPose()
        super.submit(state, poseStack, collector, camera)
    }

    override fun getBoundingBoxForCulling(entity: SteamLocomotiveEntity, partialTicks: Float): AABB =
        super.getBoundingBoxForCulling(entity, partialTicks).inflate(1.2, 1.0, 1.2)

    companion object {
        private val TEXTURE: Identifier = EmpireVehicles.id("textures/entity/empire/steam_locomotive.png")
        private const val HURT_ROCK = 0.2f
    }
}
