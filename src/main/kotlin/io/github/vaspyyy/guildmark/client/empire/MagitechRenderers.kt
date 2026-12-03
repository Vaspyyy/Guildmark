package io.github.vaspyyy.guildmark.client.empire

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import io.github.vaspyyy.guildmark.Guildmark
import io.github.vaspyyy.guildmark.aether.LeyTapBlockEntity
import io.github.vaspyyy.guildmark.aether.WardPylonBlockEntity
import io.github.vaspyyy.guildmark.industry.FoundryCoreBlockEntity
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState
import net.minecraft.client.renderer.feature.ModelFeatureRenderer
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.PI

class MagitechRenderState : BlockEntityRenderState() {
    var time: Float = 0f
    var seed: Float = 0f
}

private object MagitechFx {
    val GLOW_TEX: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "textures/effect/magitech_glow.png")
    val BEAM_TEX: Identifier = Identifier.fromNamespaceAndPath(Guildmark.MOD_ID, "textures/effect/magitech_beam.png")
    val GLOW_TYPE: RenderType = RenderTypes.eyes(GLOW_TEX)
    val BEAM_TYPE: RenderType = RenderTypes.eyes(BEAM_TEX)

    fun v(buf: VertexConsumer, pose: PoseStack.Pose, x: Float, y: Float, z: Float, u: Float, v: Float, color: Int) {
        buf.addVertex(pose, x, y, z)
            .setColor(color)
            .setUv(u, v)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(LightCoordsUtil.FULL_BRIGHT)
            .setNormal(pose, 0f, 1f, 0f)
    }

    /** Camera-facing glowing billboard orb. */
    fun drawBillboard(
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        camera: CameraRenderState,
        yOffset: Float,
        halfSize: Float,
        color: Int,
    ) {
        poseStack.pushPose()
        poseStack.translate(0.5f, yOffset, 0.5f)
        poseStack.rotate(camera.orientation)
        collector.order(1).submitCustomGeometry(poseStack, GLOW_TYPE) { pose, buf ->
            v(buf, pose, -halfSize, -halfSize, 0f, 0f, 1f, color)
            v(buf, pose, halfSize, -halfSize, 0f, 1f, 1f, color)
            v(buf, pose, halfSize, halfSize, 0f, 1f, 0f, color)
            v(buf, pose, -halfSize, halfSize, 0f, 0f, 0f, color)
            v(buf, pose, -halfSize, halfSize, 0f, 0f, 0f, color)
            v(buf, pose, halfSize, halfSize, 0f, 1f, 0f, color)
            v(buf, pose, halfSize, -halfSize, 0f, 1f, 1f, color)
            v(buf, pose, -halfSize, -halfSize, 0f, 0f, 1f, color)
        }
        poseStack.popPose()
    }

    /** Rotating floating 3D diamond crystal built from crossed glowing quads. */
    fun drawCrystal(
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        yOffset: Float,
        spinDeg: Float,
        radius: Float,
        height: Float,
        color: Int,
    ) {
        poseStack.pushPose()
        poseStack.translate(0.5f, yOffset, 0.5f)
        poseStack.rotateDegrees(Axis.YP, spinDeg)
        collector.order(1).submitCustomGeometry(poseStack, GLOW_TYPE) { pose, buf ->
            for (plane in 0 until 2) {
                val r = radius
                val h = height
                if (plane == 0) {
                    quadDoubleSided(buf, pose, -r, 0f, 0f, 0f, -h, 0f, r, 0f, 0f, 0f, h, 0f, color)
                } else {
                    quadDoubleSided(buf, pose, 0f, 0f, -r, 0f, -h, 0f, 0f, 0f, r, 0f, h, 0f, color)
                }
            }
        }
        poseStack.popPose()
    }

    /** Vertical shimmering sky-beam (crossed glowing planes rising [height] blocks upward). */
    fun drawSkyBeam(
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        yStart: Float,
        height: Float,
        halfWidth: Float,
        spinDeg: Float,
        color: Int,
    ) {
        poseStack.pushPose()
        poseStack.translate(0.5f, yStart, 0.5f)
        poseStack.rotateDegrees(Axis.YP, spinDeg)
        collector.order(1).submitCustomGeometry(poseStack, BEAM_TYPE) { pose, buf ->
            quadDoubleSided(buf, pose, -halfWidth, 0f, 0f, halfWidth, 0f, 0f, halfWidth, height, 0f, -halfWidth, height, 0f, color)
            quadDoubleSided(buf, pose, 0f, 0f, -halfWidth, 0f, 0f, halfWidth, 0f, height, halfWidth, 0f, height, -halfWidth, color)
        }
        poseStack.popPose()
    }

    /** Segmented, double-sided orbital ribbon in a tilted plane. */
    fun drawRing(poseStack: PoseStack, collector: SubmitNodeCollector, y: Float, spin: Float, tilt: Float, radius: Float, color: Int) {
        poseStack.pushPose()
        poseStack.translate(0.5f, y, 0.5f)
        poseStack.rotateDegrees(Axis.YP, spin)
        poseStack.rotateDegrees(Axis.XP, tilt)
        collector.order(1).submitCustomGeometry(poseStack, GLOW_TYPE) { pose, buf ->
            for (i in 0 until 24) {
                val a = (i * 2.0 * PI / 24).toFloat()
                val b = ((i + 0.78) * 2.0 * PI / 24).toFloat()
                val inner = radius - 0.035f
                quadDoubleSided(buf, pose,
                    cos(a)*inner, 0f, sin(a)*inner, cos(a)*radius, 0f, sin(a)*radius,
                    cos(b)*radius, 0f, sin(b)*radius, cos(b)*inner, 0f, sin(b)*inner, color)
            }
        }
        poseStack.popPose()
    }

    private fun quadDoubleSided(
        buf: VertexConsumer,
        pose: PoseStack.Pose,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        color: Int,
    ) {
        v(buf, pose, x0, y0, z0, 0f, 1f, color)
        v(buf, pose, x1, y1, z1, 1f, 1f, color)
        v(buf, pose, x2, y2, z2, 1f, 0f, color)
        v(buf, pose, x3, y3, z3, 0f, 0f, color)

        v(buf, pose, x3, y3, z3, 0f, 0f, color)
        v(buf, pose, x2, y2, z2, 1f, 0f, color)
        v(buf, pose, x1, y1, z1, 1f, 1f, color)
        v(buf, pose, x0, y0, z0, 0f, 1f, color)
    }
}

/**
 * Prayer Ward Pylon 3D Renderer:
 * Floating, bobbing golden Wardfire crystal prism + warm pulsing containment halo
 * hovering above every Ward Pylon to visually signal Aether protection.
 */
class WardPylonRenderer(@Suppress("UNUSED_PARAMETER") context: BlockEntityRendererProvider.Context) :
    BlockEntityRenderer<WardPylonBlockEntity, MagitechRenderState> {

    override fun createRenderState(): MagitechRenderState = MagitechRenderState()

    override fun extractRenderState(
        be: WardPylonBlockEntity,
        state: MagitechRenderState,
        partialTicks: Float,
        cameraPosition: Vec3,
        breakProgress: ModelFeatureRenderer.CrumblingOverlay?,
    ) {
        BlockEntityRenderState.extractBase(be, state, breakProgress)
        val lvl = be.level ?: return
        state.time = (lvl.gameTime % 96_000L).toFloat() + partialTicks
        state.seed = ((be.blockPos.x * 31 + be.blockPos.z * 17) and 0xFF).toFloat()
    }

    override fun submit(state: MagitechRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        val t = state.time + state.seed
        val bob = 1.48f + 0.14f * sin(t * 0.08f)
        val pulse = 0.85f + 0.15f * sin(t * 0.13f)
        val goldCore = ARGB.color(235, (255 * pulse).toInt(), (222 * pulse).toInt(), (110 * pulse).toInt())
        val halo = ARGB.color(145, (255 * pulse).toInt(), (205 * pulse).toInt(), (85 * pulse).toInt())
        MagitechFx.drawRing(poseStack, collector, bob, t * 2f, 0f, 0.48f, goldCore)
        MagitechFx.drawCrystal(poseStack, collector, bob, t * 2.2f, 0.24f, 0.36f, goldCore)
        MagitechFx.drawBillboard(poseStack, collector, camera, bob, 0.58f * pulse, halo)
    }

    override fun getRenderBoundingBox(be: WardPylonBlockEntity): AABB = AABB(be.blockPos).expandTowards(0.0, 2.5, 0.0).inflate(0.8)
}

/**
 * Era III Ley-Tap Spire 3D Renderer:
 * Projects a towering 28-block violet-magenta Ley-Line sky-beam upward from every Ley-Tap Spire
 * plus an orbiting arcane crystal focus — unmistakable across your city skyline!
 */
class LeyTapRenderer(@Suppress("UNUSED_PARAMETER") context: BlockEntityRendererProvider.Context) :
    BlockEntityRenderer<LeyTapBlockEntity, MagitechRenderState> {

    override fun createRenderState(): MagitechRenderState = MagitechRenderState()

    override fun extractRenderState(
        be: LeyTapBlockEntity,
        state: MagitechRenderState,
        partialTicks: Float,
        cameraPosition: Vec3,
        breakProgress: ModelFeatureRenderer.CrumblingOverlay?,
    ) {
        BlockEntityRenderState.extractBase(be, state, breakProgress)
        val lvl = be.level ?: return
        state.time = (lvl.gameTime % 96_000L).toFloat() + partialTicks
        state.seed = ((be.blockPos.x * 19 + be.blockPos.z * 43) and 0xFF).toFloat()
    }

    override fun submit(state: MagitechRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        val t = state.time + state.seed
        val bob = 1.55f + 0.12f * sin(t * 0.09f)
        val pulse = 0.82f + 0.18f * sin(t * 0.11f)
        val beamCol = ARGB.color(130, (190 * pulse).toInt(), (95 * pulse).toInt(), (255 * pulse).toInt())
        val coreCol = ARGB.color(230, (225 * pulse).toInt(), (155 * pulse).toInt(), 255)
        MagitechFx.drawSkyBeam(poseStack, collector, 1.0f, 28.0f, 0.30f * pulse, t * 1.1f, beamCol)
        MagitechFx.drawSkyBeam(poseStack, collector, 1.0f, 28.0f, 0.075f, -t * 0.8f, coreCol)
        MagitechFx.drawRing(poseStack, collector, bob, t * 2.4f, 35f, 0.52f, coreCol)
        MagitechFx.drawRing(poseStack, collector, bob, -t * 2.0f, -40f, 0.62f, beamCol)
        MagitechFx.drawCrystal(poseStack, collector, bob, -t * 3.0f, 0.26f, 0.40f, coreCol)
        MagitechFx.drawBillboard(poseStack, collector, camera, bob, 0.65f * pulse, beamCol)
    }

    override fun getRenderBoundingBox(be: LeyTapBlockEntity): AABB = AABB(be.blockPos).expandTowards(0.0, 30.0, 0.0).inflate(1.2)

    override fun shouldRenderOffScreen(): Boolean = true
}

/**
 * Era II Civic Blast Foundry Core 3D Renderer:
 * Soft pulsing molten-ember heart flare hovering above active Foundry Cores so players can
 * spot their magitech foundries glowing through workshops at dusk.
 */
class FoundryCoreRenderer(@Suppress("UNUSED_PARAMETER") context: BlockEntityRendererProvider.Context) :
    BlockEntityRenderer<FoundryCoreBlockEntity, MagitechRenderState> {

    override fun createRenderState(): MagitechRenderState = MagitechRenderState()

    override fun extractRenderState(
        be: FoundryCoreBlockEntity,
        state: MagitechRenderState,
        partialTicks: Float,
        cameraPosition: Vec3,
        breakProgress: ModelFeatureRenderer.CrumblingOverlay?,
    ) {
        BlockEntityRenderState.extractBase(be, state, breakProgress)
        val lvl = be.level ?: return
        state.time = (lvl.gameTime % 96_000L).toFloat() + partialTicks
        state.seed = ((be.blockPos.x * 13 + be.blockPos.z * 29) and 0xFF).toFloat()
    }

    override fun submit(state: MagitechRenderState, poseStack: PoseStack, collector: SubmitNodeCollector, camera: CameraRenderState) {
        val t = state.time + state.seed
        val pulse = 0.80f + 0.20f * sin(t * 0.14f)
        val ember = ARGB.color(160, (255 * pulse).toInt(), (135 * pulse).toInt(), (45 * pulse).toInt())
        MagitechFx.drawRing(poseStack, collector, 1.28f, t * 3f, 20f, 0.48f, ARGB.color(230, 255, 202, 70))
        MagitechFx.drawBillboard(poseStack, collector, camera, 1.28f, 0.52f * pulse, ember)
    }

    override fun getRenderBoundingBox(be: FoundryCoreBlockEntity): AABB = AABB(be.blockPos).expandTowards(0.0, 2.0, 0.0).inflate(0.8)
}
