package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.entity.ExplosionMagicEntity;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;

import java.util.List;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ExplosionMagicWorldRenderer {
    private static final int CYLINDER_SEGMENTS = 160;
    private static final int SKY_DISC_SEGMENTS = 72;
    private static final int SEMI_RING_SEGMENTS = 40;
    private static final int SPHERE_LATITUDE_SEGMENTS = 20;
    private static final int SPHERE_LONGITUDE_SEGMENTS = 40;
    private static final int SIGIL_QUAD_COUNT = 26;
    private static final int WAITING_SIGIL_CYCLE_TICKS = 44;
    private static final float WAITING_SIGIL_CYCLE_SPEED = 1.0F / WAITING_SIGIL_CYCLE_TICKS;
    private static final double CHARGE_SKY_QUERY_RADIUS = 320.0D;
    private static final float CHARGE_SKY_EFFECT_RADIUS = 280.0F;
    private static final float POST_IMPACT_RENDER_RADIUS = ExplosionMagicEntity.SHOCKWAVE_RADIUS * 3.20F;
    private static final float POST_IMPACT_GROUND_RADIUS = ExplosionMagicEntity.SHOCKWAVE_RADIUS * 1.60F;

    private ExplosionMagicWorldRenderer() {
    }

    @SubscribeEvent
    public static void renderExplosionMagic(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }

        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            renderChargeSkyMask(event, minecraft);
            return;
        }

        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            return;
        }

        ShaderInstance circleShader = ExplosionMagicCircleShaderRegistry.getShader();
        ShaderInstance beamShader = SkyBeamShaderRegistry.getShader();
        ShaderInstance ringShader = SkyRingShaderRegistry.getShader();
        if (circleShader == null || beamShader == null || ringShader == null) {
            return;
        }

        Vec3 cameraPos = event.getCamera().getPosition();
        double queryRange = Math.max(256.0D, minecraft.options.getEffectiveRenderDistance() * 16.0D + 192.0D);
        List<ExplosionMagicEntity> explosions = minecraft.level.getEntitiesOfClass(
                ExplosionMagicEntity.class,
                new AABB(cameraPos, cameraPos).inflate(queryRange),
                entity -> entity.isAlive() && event.getFrustum().isVisible(entity.getBoundingBox().inflate(
                        POST_IMPACT_RENDER_RADIUS, 2400.0D, POST_IMPACT_RENDER_RADIUS))
        );

        if (explosions.isEmpty()) {
            return;
        }

        PoseStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushPose();
        modelViewStack.setIdentity();
        modelViewStack.mulPoseMatrix(event.getPoseStack().last().pose());
        RenderSystem.applyModelViewMatrix();

        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        for (ExplosionMagicEntity explosion : explosions) {
            renderExplosion(circleShader, beamShader, ringShader, explosion, cameraPos, event.getPartialTick(), event.getCamera());
        }

        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        modelViewStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderChargeSkyMask(RenderLevelStageEvent event, Minecraft minecraft) {
        float partialTick = event.getPartialTick();
        Vec3 cameraPos = event.getCamera().getPosition();
        List<ExplosionMagicEntity> chargingExplosions = minecraft.level.getEntitiesOfClass(
                ExplosionMagicEntity.class,
                new AABB(cameraPos, cameraPos).inflate(CHARGE_SKY_QUERY_RADIUS),
                entity -> entity.isAlive() && entity.isBeforeImpact(partialTick) && entity.getPostDarken(partialTick) > 0.001F
        );

        ChargeSkyMaskState skyMask = buildChargeSkyMaskState(chargingExplosions, cameraPos, partialTick);
        if (skyMask == null || skyMask.intensity() <= 0.001F) {
            return;
        }

        PoseStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushPose();
        modelViewStack.setIdentity();
        modelViewStack.mulPoseMatrix(event.getPoseStack().last().pose());
        RenderSystem.applyModelViewMatrix();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        float time = (minecraft.level.getGameTime() + partialTick) * 0.045F;
        float pulse = 0.94F + 0.06F * Mth.sin(time * 2.8F);
        float intensity = skyMask.intensity();
        double offsetX = skyMask.offsetX();
        double offsetZ = skyMask.offsetZ();
        double swayX = Mth.sin(time * 1.6F) * intensity * 16.0F;
        double swayZ = Mth.cos(time * 1.2F + 1.3F) * intensity * 16.0F;
        double skyX = (offsetX + swayX) * 0.035D;
        double skyZ = (offsetZ + swayZ) * 0.035D;
        final int gradientLayers = 24;
        for (int layer = 0; layer < gradientLayers; layer++) {
            float t = layer / (float) (gradientLayers - 1);
            float eased = smooth01(t);
            float reverse = 1.0F - eased;
            float radius = Mth.lerp(eased, 4360.0F, 1180.0F) * (0.96F + pulse * 0.04F);
            double layerY = Mth.lerp(eased, 800.0D, 226.0D) + intensity * Mth.lerp(eased, 32.0D, 10.0D);
            double layerX = skyX * Mth.lerp(eased, 1.0D, 0.16D);
            double layerZ = skyZ * Mth.lerp(eased, 1.0D, 0.16D);
            float centerRed = Mth.lerp(eased, 0.10F, 0.30F);
            float centerGreen = Mth.lerp(eased, 0.01F, 0.05F);
            float centerBlue = Mth.lerp(eased, 0.05F, 0.04F);
            float edgeRed = Mth.lerp(eased, 0.06F, 0.15F);
            float edgeGreen = Mth.lerp(eased, 0.00F, 0.02F);
            float edgeBlue = Mth.lerp(eased, 0.03F, 0.02F);
            float centerAlpha = intensity * (0.008F + reverse * 0.010F);
            float edgeAlpha = intensity * (0.0025F + reverse * 0.0050F);

            renderSkyDisc(modelViewStack, layerX, layerY, layerZ,
                    radius,
                    centerRed, centerGreen, centerBlue, centerAlpha,
                    edgeRed, edgeGreen, edgeBlue, edgeAlpha);
        }

        float hazeRadius = Mth.lerp(intensity, 1880.0F, 2380.0F);
        renderSkyDisc(modelViewStack, skyX * 0.10D, 286.0D + intensity * 12.0D, skyZ * 0.10D,
                hazeRadius,
                0.18F, 0.03F, 0.05F, intensity * 0.018F,
                0.10F, 0.01F, 0.03F, intensity * 0.010F);

        float coreRadius = Mth.lerp(intensity, 980.0F, 1320.0F) * pulse;
        renderSkyDisc(modelViewStack, skyX * 0.12D, 210.0D + intensity * 10.0D, skyZ * 0.12D,
                coreRadius,
                0.30F, 0.06F, 0.05F, intensity * 0.022F,
                0.18F, 0.02F, 0.02F, intensity * 0.010F);

        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        modelViewStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static ChargeSkyMaskState buildChargeSkyMaskState(List<ExplosionMagicEntity> chargingExplosions,
                                                              Vec3 cameraPos, float partialTick) {
        if (chargingExplosions.isEmpty()) {
            return null;
        }

        float strongest = 0.0F;
        float combined = 0.0F;
        Vec3 weightedDirection = Vec3.ZERO;

        for (ExplosionMagicEntity explosion : chargingExplosions) {
            float distance = (float) cameraPos.distanceTo(explosion.position());
            float distanceFade = smooth01(1.0F - Mth.clamp(distance / CHARGE_SKY_EFFECT_RADIUS, 0.0F, 1.0F));
            if (distanceFade <= 0.0F) {
                continue;
            }

            float charge = explosion.getChargeProgress(partialTick);
            float earlyCharge = smooth01(Mth.clamp((charge - 0.08F) / 0.92F, 0.0F, 1.0F));
            float midCharge = smooth01(Mth.clamp((charge - 0.32F) / 0.68F, 0.0F, 1.0F));
            float lateCharge = smooth01(Mth.clamp((charge - 0.68F) / 0.32F, 0.0F, 1.0F));
            float sigil = explosion.getSigilBurstProgress(partialTick);
            float ritualStrength = Mth.clamp(earlyCharge * 0.26F + midCharge * 0.34F + lateCharge * 0.40F + sigil * 0.30F, 0.0F, 1.0F);
            float contribution = explosion.getPostDarken(partialTick)
                    * (0.40F + ritualStrength * 0.80F)
                    * (0.34F + distanceFade * 0.66F)
                    * (float) Math.pow(distanceFade, 0.58D);
            if (contribution <= 0.001F) {
                continue;
            }

            strongest = Math.max(strongest, contribution);
            combined += contribution;

            Vec3 horizontal = explosion.position().subtract(cameraPos).multiply(1.0D, 0.0D, 1.0D);
            if (horizontal.lengthSqr() > 1.0E-4D) {
                weightedDirection = weightedDirection.add(horizontal.normalize().scale(contribution));
            }
        }

        float intensity = Mth.clamp(strongest * 1.55F + combined * 0.62F, 0.0F, 1.0F);
        if (intensity <= 0.001F) {
            return null;
        }

        float offsetX = 0.0F;
        float offsetZ = 0.0F;
        double directionLengthSqr = weightedDirection.x * weightedDirection.x + weightedDirection.z * weightedDirection.z;
        if (directionLengthSqr > 1.0E-4D) {
            Vec3 normalizedDirection = weightedDirection.normalize();
            float shift = Mth.lerp(intensity, 60.0F, 192.0F);
            offsetX = (float) (normalizedDirection.x * shift);
            offsetZ = (float) (normalizedDirection.z * shift);
        }

        return new ChargeSkyMaskState(intensity, offsetX, offsetZ);
    }

    private record ChargeSkyMaskState(float intensity, float offsetX, float offsetZ) {
    }

    @SubscribeEvent
    public static void applyCameraShake(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        List<ExplosionMagicEntity> nearbyExplosions = minecraft.level.getEntitiesOfClass(
                ExplosionMagicEntity.class,
                new AABB(cameraPos, cameraPos).inflate(ExplosionMagicEntity.CAMERA_SHAKE_RADIUS),
                entity -> entity.isAlive() && entity.getCameraShakeAmount((float) event.getPartialTick()) > 0.001F
        );

        if (nearbyExplosions.isEmpty()) {
            return;
        }

        float time = (player.tickCount + (float) event.getPartialTick()) * 0.44F;
        float yaw = event.getYaw();
        float pitch = event.getPitch();
        float roll = event.getRoll();

        for (ExplosionMagicEntity explosion : nearbyExplosions) {
            float distance = (float) cameraPos.distanceTo(explosion.position());
            float distanceFade = 1.0F - Mth.clamp(distance / ExplosionMagicEntity.CAMERA_SHAKE_RADIUS, 0.0F, 1.0F);
            float amplitude = distanceFade * distanceFade * explosion.getCameraShakeAmount((float) event.getPartialTick()) * 1.9F;
            float seed = explosion.getId() * 0.83F;
            yaw += Mth.sin(time * 1.7F + seed) * amplitude * 1.25F;
            pitch += Mth.cos(time * 2.4F + seed * 1.2F) * amplitude * 1.05F;
            roll += Mth.sin(time * 3.1F + seed * 1.9F) * amplitude * 2.05F;
        }

        event.setYaw(yaw);
        event.setPitch(pitch);
        event.setRoll(roll);
    }

    private static void renderExplosion(ShaderInstance circleShader, ShaderInstance beamShader, ShaderInstance ringShader,
                                        ExplosionMagicEntity explosion, Vec3 cameraPos, float partialTick, Camera camera) {
        float time = explosion.tickCount + partialTick;
        double x = getRenderCoord(explosion.xOld, explosion.getX(), explosion.tickCount, partialTick) - cameraPos.x;
        double y = getRenderCoord(explosion.yOld, explosion.getY(), explosion.tickCount, partialTick) - cameraPos.y;
        double z = getRenderCoord(explosion.zOld, explosion.getZ(), explosion.tickCount, partialTick) - cameraPos.z;

        float charge = explosion.getChargeProgress(partialTick);
        float sigil = explosion.getSigilBurstProgress(partialTick);
        float blast = explosion.getBlastProgress(partialTick);
        float flash = explosion.getBlastFlash(partialTick);
        float aftermath = explosion.getAftermathProgress(partialTick);

        PoseStack poseStack = RenderSystem.getModelViewStack();

        if (explosion.isBeforeImpact(partialTick)) {
            float chargeCurve = easeOutCubic(charge);
            float groundCurve = Mth.clamp(easeOutBack(Mth.clamp(charge * 1.04F, 0.0F, 1.0F)), 0.0F, 1.06F);
            float pulse = 0.84F + 0.16F * Mth.sin(time * 0.18F);
            float beamRadius = Mth.lerp(chargeCurve, 0.16F, 1.48F) * (1.0F + sigil * 0.12F);
            float beamIntensity = 0.45F + charge * 0.72F + sigil * 0.34F;
            float reveal = Mth.lerp(chargeCurve, 0.08F, 1.0F);
            float groundOuter = Mth.lerp(groundCurve, 4.2F, 25.5F);

            RenderSystem.depthMask(true);
            renderMagicCircle(circleShader, poseStack, x, y + 0.03D, z,
                    groundOuter, groundOuter * 0.28F, 0.95F + charge * 0.30F, (0.72F + charge * 0.52F) * pulse,
                    sigil * 0.60F, time * 0.040F,
                    0.94F, 0.16F, 0.08F, 0.24F + charge * 0.12F);
            renderRing(ringShader, poseStack, x, y + 0.05D, z,
                    groundOuter * 1.10F, groundOuter * 0.78F, groundOuter * 0.11F,
                    0.68F + charge * 0.36F,
                    1.00F, 0.52F, 0.12F, 0.10F + charge * 0.08F);

            renderBeam(beamShader, poseStack, x, y, z, 0.0F,
                    beamRadius, 1950.0F, beamRadius * Mth.lerp(charge, 0.18F, 0.09F),
                    beamIntensity * pulse, reveal,
                    0.98F, 0.20F, 0.10F, 0.16F);
            renderBeam(beamShader, poseStack, x, y, z, 0.0F,
                    beamRadius * 0.24F, 1950.0F, beamRadius * 0.05F,
                    (0.95F + charge * 0.70F + sigil * 0.40F) * pulse, reveal,
                    1.00F, 0.84F, 0.48F, 0.12F);

            renderFloatingMagicCircles(circleShader, ringShader, poseStack, explosion, x, y, z, charge, sigil, time);

            if (explosion.isWaitingRelease() || sigil > 0.0F) {
                float starProgress = explosion.isWaitingRelease()
                        ? Mth.frac((time - ExplosionMagicEntity.CHARGE_DURATION_TICKS) * WAITING_SIGIL_CYCLE_SPEED)
                        : sigil;
                renderChargeCompleteSigils(ringShader, poseStack, explosion, camera, x, y, z, starProgress, time);
            }
        }

        if (blast > 0.0F || aftermath > 0.0F) {
            renderPostImpactEffects(circleShader, ringShader, poseStack, camera, explosion, x, y, z, blast, aftermath, flash, time);
        }
    }

    private static void renderFloatingMagicCircles(ShaderInstance circleShader, ShaderInstance ringShader, PoseStack poseStack,
                                                   ExplosionMagicEntity explosion, double x, double y, double z,
                                                   float charge, float sigil, float time) {
        float[] thresholds = {0.03F, 0.08F, 0.14F, 0.22F, 0.34F, 0.48F, 0.62F, 0.76F, 0.88F};
        float[] baseHeights = {30.0F, 37.0F, 45.0F, 54.0F, 66.0F, 80.0F, 96.0F, 114.0F, 134.0F};
        float[] sizeSteps = {2.0F, 2.0F, 3.0F, 4.0F, 7.0F, 5.0F, 9.0F, 8.0F, 6.0F};

        double[] quadY = new double[sizeSteps.length];
        float[] outerRadiusValues = new float[sizeSteps.length];
        float[] innerRadiusValues = new float[sizeSteps.length];
        float[] softnessValues = new float[sizeSteps.length];
        float[] intensityValues = new float[sizeSteps.length];
        float[] collapseValues = new float[sizeSteps.length];
        float[] timeValues = new float[sizeSteps.length];
        float[] unfoldValues = new float[sizeSteps.length];
        float[] halfGapValues = new float[sizeSteps.length];
        float[] redValues = new float[sizeSteps.length];
        float[] greenValues = new float[sizeSteps.length];
        float[] blueValues = new float[sizeSteps.length];
        float[] alphaValues = new float[sizeSteps.length];
        float[] ringOuterValues = new float[sizeSteps.length];
        float[] ringInnerValues = new float[sizeSteps.length];
        float[] ringSoftnessValues = new float[sizeSteps.length];
        float[] ringIntensityValues = new float[sizeSteps.length];
        float[] ringAlphaValues = new float[sizeSteps.length];
        float[] secondaryRingOuterValues = new float[sizeSteps.length];
        float[] secondaryRingInnerValues = new float[sizeSteps.length];
        float[] secondaryRingSoftnessValues = new float[sizeSteps.length];
        float[] secondaryRingIntensityValues = new float[sizeSteps.length];
        float[] secondaryRingAlphaValues = new float[sizeSteps.length];
        float[] semiRingOuterValues = new float[sizeSteps.length];
        float[] semiRingInnerValues = new float[sizeSteps.length];
        float[] semiRingSoftnessValues = new float[sizeSteps.length];
        float[] semiRingIntensityValues = new float[sizeSteps.length];
        float[] semiRingAlphaValues = new float[sizeSteps.length];
        float[] semiRingStartValues = new float[sizeSteps.length];
        int[] styleValues = new int[sizeSteps.length];
        double[] distSqValues = new double[sizeSteps.length];
        int renderCount = 0;

        for (int i = 0; i < sizeSteps.length; i++) {
            float phase = Mth.clamp((charge - thresholds[i]) / (1.0F - thresholds[i]), 0.0F, 1.0F);
            if (phase <= 0.001F) {
                continue;
            }

            float appear = easeOutCubic(phase);
            float overshoot = Mth.clamp(easeOutBack(Mth.clamp(phase / 0.92F, 0.0F, 1.0F)), 0.0F, 1.10F);
            float lift = easeInOutSine(phase);
            float bloom = Mth.sin(phase * Mth.PI) * (1.0F - phase) * 0.24F;
            float random = getRandomUnit(explosion.getUUID(), 0x5A17B41DL + i * 971L);
            float height = baseHeights[i]
                    + bloom * (0.30F + i * 0.09F)
                    + Mth.sin(time * 0.05F + i * 1.7F) * (0.08F + appear * 0.08F)
                    + sigil * 0.75F;
            float outerRadius = (3.15F * sizeSteps[i] + random * 1.05F) * (0.08F + overshoot * 0.92F);
            float innerRadius = outerRadius
                    * (0.18F + getRandomUnit(explosion.getUUID(), 0x7C4F201DL + i * 313L) * 0.12F)
                    * (0.56F + lift * 0.44F);
            float sizeNormalized = Mth.clamp((sizeSteps[i] - 2.0F) / 7.0F, 0.0F, 1.0F);
            int styleGroup = sizeSteps[i] <= 3.0F ? 0 : (sizeSteps[i] <= 6.0F ? 1 : 2);
            float unfold = styleGroup == 0
                    ? 1.0F
                    : styleGroup == 1
                    ? easeInOutSine(Mth.clamp(phase / 0.76F, 0.0F, 1.0F))
                    : Mth.clamp(0.24F + easeInOutSine(Mth.clamp(phase / 0.72F, 0.0F, 1.0F)) * 0.76F, 0.0F, 1.0F);
            float alpha = (0.045F + appear * 0.130F + sizeNormalized * 0.045F) * (0.96F + bloom * 0.30F);
            float intensity = 0.64F + appear * 0.44F + sigil * 0.32F + bloom * 0.18F + sizeNormalized * 0.18F;
            float red = Mth.lerp(sizeNormalized, 0.42F, 0.96F);
            float green = Mth.lerp(sizeNormalized, 0.01F, 0.08F);
            float blue = Mth.lerp(sizeNormalized, 0.02F, 0.06F);
            double layerY = y + height;

            quadY[renderCount] = layerY;
            outerRadiusValues[renderCount] = outerRadius;
            innerRadiusValues[renderCount] = innerRadius;
            softnessValues[renderCount] = 0.40F + i * 0.05F + (1.0F - phase) * 0.06F + styleGroup * 0.08F;
            intensityValues[renderCount] = intensity * (styleGroup == 2 ? 1.10F : 1.0F);
            collapseValues[renderCount] = 0.10F + sizeNormalized * 0.26F + sigil * (0.18F + i * 0.06F) + bloom * 0.08F;
            float rotationSpeed = Mth.lerp(sizeNormalized, 0.082F, 0.022F);
            timeValues[renderCount] = time * rotationSpeed * (i % 2 == 0 ? 1.0F : -1.0F) + bloom * 0.18F;
            unfoldValues[renderCount] = unfold;
            halfGapValues[renderCount] = styleGroup == 0 ? 0.0F : outerRadius * (1.0F - unfold) * (styleGroup == 1 ? 0.028F : 0.040F);
            redValues[renderCount] = red;
            greenValues[renderCount] = green;
            blueValues[renderCount] = blue;
            alphaValues[renderCount] = alpha;
            ringOuterValues[renderCount] = outerRadius * (styleGroup == 2 ? 1.05F : 1.02F);
            ringInnerValues[renderCount] = outerRadius * (styleGroup == 0 ? 0.68F : 0.74F);
            ringSoftnessValues[renderCount] = outerRadius * (0.06F + (1.0F - phase) * 0.02F + styleGroup * 0.01F);
            ringIntensityValues[renderCount] = (0.34F + appear * 0.22F + bloom * 0.06F + sizeNormalized * 0.12F) * Math.max(unfold, 0.45F);
            ringAlphaValues[renderCount] = alpha * (styleGroup == 0 ? 0.24F : 0.22F) * Math.max(unfold, 0.52F);
            secondaryRingOuterValues[renderCount] = outerRadius * (1.12F + sizeNormalized * 0.06F);
            secondaryRingInnerValues[renderCount] = outerRadius * (styleGroup == 1 ? 0.90F : 0.84F);
            secondaryRingSoftnessValues[renderCount] = outerRadius * 0.08F;
            secondaryRingIntensityValues[renderCount] = 0.24F + sizeNormalized * 0.20F;
            secondaryRingAlphaValues[renderCount] = styleGroup == 0 ? 0.0F : alpha * (styleGroup == 1 ? 0.10F : 0.14F);
            semiRingOuterValues[renderCount] = outerRadius * 1.20F;
            semiRingInnerValues[renderCount] = outerRadius * 0.78F;
            semiRingSoftnessValues[renderCount] = Math.max(0.8F, outerRadius * 0.07F);
            semiRingIntensityValues[renderCount] = 0.44F + sizeNormalized * 0.30F;
            semiRingAlphaValues[renderCount] = styleGroup == 2 ? alpha * 0.12F : 0.0F;
            semiRingStartValues[renderCount] = getRandomAngle(explosion.getUUID(), 0x63A9E41DL + i * 29L)
                    + time * Mth.lerp(sizeNormalized, 0.020F, 0.006F);
            styleValues[renderCount] = styleGroup;
            distSqValues[renderCount] = x * x + layerY * layerY + z * z;
            renderCount++;
        }

        int[] order = sortIndicesByDistanceDescending(distSqValues, renderCount);
        for (int orderIndex = 0; orderIndex < renderCount; orderIndex++) {
            int idx = order[orderIndex];
            if (styleValues[idx] == 0) {
                renderMagicCircle(circleShader, poseStack, x, quadY[idx], z,
                        outerRadiusValues[idx], innerRadiusValues[idx], softnessValues[idx], intensityValues[idx],
                        collapseValues[idx], timeValues[idx],
                        redValues[idx], greenValues[idx], blueValues[idx], alphaValues[idx]);
            } else {
                renderSplitMagicCircle(circleShader, poseStack, x, quadY[idx], z,
                        outerRadiusValues[idx], innerRadiusValues[idx], softnessValues[idx], intensityValues[idx],
                        collapseValues[idx], timeValues[idx], unfoldValues[idx], halfGapValues[idx],
                        redValues[idx], greenValues[idx], blueValues[idx], alphaValues[idx]);
            }
            renderRing(ringShader, poseStack, x, quadY[idx] + 0.05D, z,
                    ringOuterValues[idx], ringInnerValues[idx], ringSoftnessValues[idx],
                    ringIntensityValues[idx],
                    redValues[idx], greenValues[idx], blueValues[idx], ringAlphaValues[idx]);
            if (secondaryRingAlphaValues[idx] > 0.001F) {
                renderRing(ringShader, poseStack, x, quadY[idx] + 0.08D, z,
                        secondaryRingOuterValues[idx], secondaryRingInnerValues[idx], secondaryRingSoftnessValues[idx],
                        secondaryRingIntensityValues[idx],
                        redValues[idx], greenValues[idx], blueValues[idx], secondaryRingAlphaValues[idx]);
            }
            if (semiRingAlphaValues[idx] > 0.001F) {
                renderSemiRing(ringShader, poseStack, x, quadY[idx] + 0.12D, z,
                        semiRingOuterValues[idx], semiRingInnerValues[idx], semiRingSoftnessValues[idx], semiRingIntensityValues[idx],
                        semiRingStartValues[idx],
                        redValues[idx], greenValues[idx], blueValues[idx], semiRingAlphaValues[idx]);
                renderSemiRing(ringShader, poseStack, x, quadY[idx] + 0.12D, z,
                        semiRingOuterValues[idx] * 0.94F, semiRingInnerValues[idx] * 0.92F, semiRingSoftnessValues[idx], semiRingIntensityValues[idx] * 0.92F,
                        semiRingStartValues[idx] + Mth.PI,
                        0.98F, 0.12F, 0.08F, semiRingAlphaValues[idx] * 0.85F);
            }
        }
    }

    private static void renderChargeCompleteSigils(ShaderInstance ringShader, PoseStack poseStack,
                                                   ExplosionMagicEntity explosion, Camera camera,
                                                   double x, double y, double z, float sigilProgress, float time) {
        boolean waitingRelease = explosion.isWaitingRelease();
        float waitingTime = Math.max(time - ExplosionMagicEntity.CHARGE_DURATION_TICKS, 0.0F);
        double[] quadXValues = new double[SIGIL_QUAD_COUNT];
        double[] quadYValues = new double[SIGIL_QUAD_COUNT];
        double[] quadZValues = new double[SIGIL_QUAD_COUNT];
        float[] scaleValues = new float[SIGIL_QUAD_COUNT];
        float[] rotationValues = new float[SIGIL_QUAD_COUNT];
        float[] redValues = new float[SIGIL_QUAD_COUNT];
        float[] greenValues = new float[SIGIL_QUAD_COUNT];
        float[] blueValues = new float[SIGIL_QUAD_COUNT];
        float[] visibilityValues = new float[SIGIL_QUAD_COUNT];
        float[] shockOuterValues = new float[SIGIL_QUAD_COUNT];
        float[] shockInnerValues = new float[SIGIL_QUAD_COUNT];
        float[] shockSoftnessValues = new float[SIGIL_QUAD_COUNT];
        float[] shockIntensityValues = new float[SIGIL_QUAD_COUNT];
        float[] shockStartAngleValues = new float[SIGIL_QUAD_COUNT];
        float[] shockAlphaValues = new float[SIGIL_QUAD_COUNT];
        double[] distSqValues = new double[SIGIL_QUAD_COUNT];
        int renderCount = 0;

        for (int i = 0; i < SIGIL_QUAD_COUNT; i++) {
            long indexSalt = 0x6A09E667F3BCC909L * (i + 1L);
            float local;
            long cycleSalt;
            if (waitingRelease) {
                float phaseOffset = getRandomUnit(explosion.getUUID(), indexSalt ^ 0x13579BDFL);
                float speedScale = Mth.lerp(getRandomUnit(explosion.getUUID(), indexSalt ^ 0x2468ACE1L), 1.08F, 1.54F);
                float spawnClock = waitingTime * WAITING_SIGIL_CYCLE_SPEED * speedScale - phaseOffset;
                if (spawnClock <= 0.0F) {
                    continue;
                }
                int individualCycle = Math.max(Mth.floor(spawnClock), 0);
                local = Mth.frac(spawnClock);
                cycleSalt = 0x61C8864680B583EBL * (individualCycle + 1L) ^ indexSalt;
            } else {
                float delay = getRandomUnit(explosion.getUUID(), indexSalt ^ 0x5A17B41DL) * 0.22F;
                local = Mth.clamp((sigilProgress - delay) / Math.max(1.0F - delay, 0.0001F), 0.0F, 1.0F);
                cycleSalt = indexSalt;
            }
            if (local <= 0.0F) {
                continue;
            }

            float motion = fastInFastOutSlowMiddle(local);
            float entryPop = easeOutBack(Mth.clamp(local / 0.15F, 0.0F, 1.0F));
            float shrink = smooth01(Mth.clamp((local - 0.84F) / 0.16F, 0.0F, 1.0F));
            float visibility = quickInQuickOutWindow(local);
            if (visibility <= 0.003F) {
                continue;
            }

            float baseOffsetX = Mth.lerp(getRandomUnit(explosion.getUUID(), cycleSalt ^ 0x5C7D113FL), -31.0F, 31.0F);
            float baseOffsetZ = Mth.lerp(getRandomUnit(explosion.getUUID(), cycleSalt ^ 0x42BEE73DL), -31.0F, 31.0F);
            float randomHeight = 12.0F + getRandomUnit(explosion.getUUID(), cycleSalt ^ 0xA34BC91DL) * 34.0F;
            float driftAngle = getRandomAngle(explosion.getUUID(), cycleSalt ^ 0x9AF134D1L);
            float drift = local * (1.20F + getRandomUnit(explosion.getUUID(), cycleSalt ^ 0x22C0A59DL) * 9.0F);
            double quadX = x + baseOffsetX + Mth.cos(driftAngle) * drift;
            double quadY = y + randomHeight + local * 2.2F;
            double quadZ = z + baseOffsetZ + Mth.sin(driftAngle) * drift;

            float baseScale = 1.2F + getRandomUnit(explosion.getUUID(), cycleSalt ^ 0x63AD2411L) * 3.6F;
            float scale = baseScale * (0.18F + motion * 1.55F) * entryPop * (1.0F - shrink * 0.58F);
            float rotationDirection = getRandomUnit(explosion.getUUID(), cycleSalt ^ 0x8B1D2E39L) < 0.5F ? -1.0F : 1.0F;
            float rotation = rotationDirection * Mth.PI * (0.10F + motion * 0.90F);

            int rgb = Mth.hsvToRgb(getRandomUnit(explosion.getUUID(), cycleSalt ^ 0xC14263F1L),
                    0.60F + getRandomUnit(explosion.getUUID(), cycleSalt ^ 0x3F27A1D7L) * 0.30F,
                    1.0F);
            float red = ((rgb >> 16) & 255) / 255.0F;
            float green = ((rgb >> 8) & 255) / 255.0F;
            float blue = (rgb & 255) / 255.0F;

            float shockCenterRadius = baseScale * (0.08F + motion * 0.66F);
            float shockWidth = baseScale * (0.08F + visibility * 0.12F) * (0.18F + motion * 0.42F);
            float shockOuter = shockCenterRadius + shockWidth * 0.5F;
            float shockInner = Math.max(shockCenterRadius - shockWidth * 0.5F, 0.0F);
            float shockFade = 1.0F - smooth01(Mth.clamp(local, 0.0F, 1.0F));
            float shockAlpha = 0.26F * visibility * (0.52F + shockFade * 0.48F) * (1.0F - shrink * 0.20F);
            quadXValues[renderCount] = quadX;
            quadYValues[renderCount] = quadY;
            quadZValues[renderCount] = quadZ;
            scaleValues[renderCount] = scale;
            rotationValues[renderCount] = rotation;
            redValues[renderCount] = red;
            greenValues[renderCount] = green;
            blueValues[renderCount] = blue;
            visibilityValues[renderCount] = visibility;
            shockOuterValues[renderCount] = shockOuter;
            shockInnerValues[renderCount] = shockInner;
            shockSoftnessValues[renderCount] = Math.max(baseScale * 0.06F, 0.04F);
            shockIntensityValues[renderCount] = 0.78F * visibility * (1.0F - local * 0.10F);
            shockStartAngleValues[renderCount] = driftAngle - (Mth.PI * 0.5F);
            shockAlphaValues[renderCount] = shockAlpha;
            distSqValues[renderCount] = quadX * quadX + quadY * quadY + quadZ * quadZ;
            renderCount++;
        }

        int[] order = sortIndicesByDistanceDescending(distSqValues, renderCount);
        for (int orderIndex = 0; orderIndex < renderCount; orderIndex++) {
            int idx = order[orderIndex];
            float outlineRed = Mth.clamp(redValues[idx] * 0.72F + 0.28F, 0.0F, 1.0F);
            float outlineGreen = Mth.clamp(greenValues[idx] * 0.72F + 0.24F, 0.0F, 1.0F);
            float outlineBlue = Mth.clamp(blueValues[idx] * 0.78F + 0.18F, 0.0F, 1.0F);
            renderBillboardArc(poseStack, camera, quadXValues[idx], quadYValues[idx], quadZValues[idx],
                    shockOuterValues[idx], shockInnerValues[idx], shockStartAngleValues[idx],
                    redValues[idx], greenValues[idx], blueValues[idx], shockAlphaValues[idx]);
            renderBillboardArc(poseStack, camera, quadXValues[idx], quadYValues[idx], quadZValues[idx],
                    shockOuterValues[idx] * 0.93F, Math.max(shockInnerValues[idx] * 0.96F, shockInnerValues[idx] - 0.05F),
                    shockStartAngleValues[idx],
                    1.0F, 0.96F, 0.82F, shockAlphaValues[idx] * 0.80F);
            renderBillboardQuad(poseStack, camera, quadXValues[idx], quadYValues[idx], quadZValues[idx],
                    scaleValues[idx] * 1.10F, scaleValues[idx] * 1.10F, rotationValues[idx],
                    outlineRed, outlineGreen, outlineBlue,
                    Mth.clamp(visibilityValues[idx] * 0.22F + 0.04F, 0.0F, 0.30F));
            renderBillboardQuad(poseStack, camera, quadXValues[idx], quadYValues[idx], quadZValues[idx],
                    scaleValues[idx], scaleValues[idx], rotationValues[idx],
                    redValues[idx], greenValues[idx], blueValues[idx],
                    Mth.clamp(visibilityValues[idx] * 1.05F, 0.0F, 1.0F));
            renderBillboardQuad(poseStack, camera, quadXValues[idx], quadYValues[idx], quadZValues[idx],
                    scaleValues[idx] * 0.52F, scaleValues[idx] * 0.52F, rotationValues[idx],
                    1.0F, 0.98F, 0.90F, visibilityValues[idx] * 0.16F);
        }
    }

    private static void renderMagicCircle(ShaderInstance shader, PoseStack poseStack,
                                          double x, double y, double z,
                                          float outerRadius, float innerRadius, float softness, float intensity,
                                          float collapse, float time,
                                          float red, float green, float blue, float alpha) {
        renderMagicCircle(shader, poseStack, x, y, z, outerRadius, innerRadius, softness, intensity,
                collapse, time, 0.0F, 1.0F, 0.0F, red, green, blue, alpha);
    }

    private static void renderSplitMagicCircle(ShaderInstance shader, PoseStack poseStack,
                                               double x, double y, double z,
                                               float outerRadius, float innerRadius, float softness, float intensity,
                                               float collapse, float time, float unfoldProgress, float halfGap,
                                               float red, float green, float blue, float alpha) {
        float open = Mth.clamp(unfoldProgress, 0.0F, 1.0F);
        renderMagicCircle(shader, poseStack, x, y, z, outerRadius, innerRadius, softness, intensity,
                collapse, time, 1.0F, open, halfGap, red, green, blue, alpha);
        renderMagicCircle(shader, poseStack, x, y, z, outerRadius, innerRadius, softness, intensity,
                collapse, time, -1.0F, open, halfGap, red, green, blue, alpha);
    }

    private static void renderMagicCircle(ShaderInstance shader, PoseStack poseStack,
                                          double x, double y, double z,
                                          float outerRadius, float innerRadius, float softness, float intensity,
                                          float collapse, float time, float halfMask, float unfoldProgress, float halfGap,
                                          float red, float green, float blue, float alpha) {
        float clampedSoftness = Math.max(softness, 0.02F);
        float clampedInner = Math.max(innerRadius, 0.0F);
        float clampedOuter = Math.max(outerRadius, clampedInner + clampedSoftness);

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.defaultBlendFunc();

        if (shader.getUniform("OuterRadius") != null) {
            shader.getUniform("OuterRadius").set(clampedOuter);
        }
        if (shader.getUniform("InnerRadius") != null) {
            shader.getUniform("InnerRadius").set(clampedInner);
        }
        if (shader.getUniform("Softness") != null) {
            shader.getUniform("Softness").set(clampedSoftness);
        }
        if (shader.getUniform("Intensity") != null) {
            shader.getUniform("Intensity").set(intensity);
        }
        if (shader.getUniform("Collapse") != null) {
            shader.getUniform("Collapse").set(collapse);
        }
        if (shader.getUniform("Time") != null) {
            shader.getUniform("Time").set(time);
        }
        if (shader.getUniform("HalfMask") != null) {
            shader.getUniform("HalfMask").set(halfMask);
        }
        if (shader.getUniform("UnfoldProgress") != null) {
            shader.getUniform("UnfoldProgress").set(unfoldProgress);
        }
        if (shader.getUniform("HalfGap") != null) {
            shader.getUniform("HalfGap").set(halfGap);
        }

        float size = clampedOuter + clampedSoftness * 1.5F;
        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        addGroundQuad(bufferBuilder, size, red, green, blue, alpha);
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderBeam(ShaderInstance shader, PoseStack poseStack,
                                   double x, double y, double z, float yOffset,
                                   float beamRadius, float beamHeight, float coreRadius, float intensity, float revealFraction,
                                   float red, float green, float blue, float alpha) {
        poseStack.pushPose();
        poseStack.translate(x, y + yOffset, z);
        RenderSystem.applyModelViewMatrix();

        if (shader.getUniform("Time") != null && Minecraft.getInstance().level != null) {
            shader.getUniform("Time").set((float) (Minecraft.getInstance().level.getGameTime() % 24000L));
        }
        if (shader.getUniform("BeamHeight") != null) {
            shader.getUniform("BeamHeight").set(beamHeight);
        }
        if (shader.getUniform("BeamRadius") != null) {
            shader.getUniform("BeamRadius").set(beamRadius);
        }
        if (shader.getUniform("CoreRadius") != null) {
            shader.getUniform("CoreRadius").set(coreRadius);
        }
        if (shader.getUniform("Intensity") != null) {
            shader.getUniform("Intensity").set(intensity);
        }
        if (shader.getUniform("RevealFraction") != null) {
            shader.getUniform("RevealFraction").set(revealFraction);
        }

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addCylinder(bufferBuilder, beamRadius, beamHeight, red, green, blue, alpha);
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderExplosionSphere(PoseStack poseStack,
                                              double x, double y, double z,
                                              float radius,
                                              float red, float green, float blue, float alpha) {
        if (radius <= 0.001F || alpha <= 0.001F) {
            return;
        }

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        poseStack.scale(radius, radius, radius);
        RenderSystem.applyModelViewMatrix();

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addSphere(bufferBuilder, red, green, blue, alpha);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderSkyEllipsoid(PoseStack poseStack,
                                           double x, double y, double z,
                                           float radiusX, float radiusY, float radiusZ,
                                           float red, float green, float blue, float alpha) {
        if (radiusX <= 0.01F || radiusY <= 0.01F || radiusZ <= 0.01F || alpha <= 0.001F) {
            return;
        }

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        poseStack.scale(radiusX, radiusY, radiusZ);
        RenderSystem.applyModelViewMatrix();

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addSphere(bufferBuilder, red, green, blue, alpha);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderSkyDisc(PoseStack poseStack,
                                      double x, double y, double z,
                                      float radius,
                                      float centerRed, float centerGreen, float centerBlue, float centerAlpha,
                                      float edgeRed, float edgeGreen, float edgeBlue, float edgeAlpha) {
        if (radius <= 0.01F || (centerAlpha <= 0.001F && edgeAlpha <= 0.001F)) {
            return;
        }

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        RenderSystem.applyModelViewMatrix();

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addSkyDisc(bufferBuilder, radius,
                centerRed, centerGreen, centerBlue, centerAlpha,
                edgeRed, edgeGreen, edgeBlue, edgeAlpha);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderPostImpactEffects(ShaderInstance circleShader, ShaderInstance ringShader, PoseStack poseStack,
                                                Camera camera, ExplosionMagicEntity explosion,
                                                double x, double y, double z,
                                                float blast, float aftermath, float flash, float time) {
        float blastPhase = blast > 0.0F ? blast : 1.0F;
        float dissolve = aftermath > 0.0F ? smooth01(Mth.clamp((aftermath - 0.58F) / 0.42F, 0.0F, 1.0F)) : 0.0F;
        float aftermathFade = aftermath > 0.0F ? (1.0F - smooth01(aftermath)) * (1.0F - dissolve) : 1.0F;
        float postVisibility = 1.0F - dissolve;
        if (postVisibility <= 0.001F) {
            return;
        }
        float shockwaveProgress = blast > 0.0F ? easeOutCubic(blast) : 1.0F;
        float shockwaveRadius = Mth.lerp(shockwaveProgress, 8.0F, POST_IMPACT_RENDER_RADIUS) * (1.0F + dissolve * 0.10F);
        float shockwaveThickness = Mth.lerp(shockwaveProgress, 5.6F, 14.2F);
        float shockwaveAlpha = blast > 0.0F
                ? (0.72F + flash * 0.24F) * (1.0F - smooth01(Mth.clamp((blast - 0.32F) / 0.68F, 0.0F, 1.0F)))
                : 0.22F * aftermathFade;
        shockwaveAlpha *= postVisibility * postVisibility;

        float groundFlashRadius = Mth.lerp(shockwaveProgress, 7.0F, POST_IMPACT_GROUND_RADIUS) * (1.0F + dissolve * 0.03F);
        float groundFlashAlpha = (0.26F + flash * 0.18F) * aftermathFade * postVisibility;
        float scorchAlpha = aftermath > 0.0F ? 0.16F * aftermathFade * postVisibility : 0.0F;

        if (groundFlashAlpha > 0.001F) {
            RenderSystem.depthMask(true);
            renderMagicCircle(circleShader, poseStack, x, y + 0.03D, z,
                    groundFlashRadius, Math.max(groundFlashRadius - shockwaveThickness * 1.8F, 0.0F), 1.6F,
                    1.5F + flash * 0.7F, 1.0F, time * 0.16F,
                    1.00F, 0.62F, 0.14F, groundFlashAlpha);
            renderRing(ringShader, poseStack, x, y + 0.05D, z,
                    groundFlashRadius * 0.92F, Math.max(groundFlashRadius * 0.92F - shockwaveThickness * 1.15F, 0.0F), 2.1F,
                    1.2F + flash * 0.4F,
                    1.00F, 0.78F, 0.28F, Math.min(0.42F, shockwaveAlpha * 0.55F));
            if (scorchAlpha > 0.001F) {
                float scorchRadius = Mth.lerp(aftermath, POST_IMPACT_GROUND_RADIUS * 0.72F, POST_IMPACT_GROUND_RADIUS * 1.02F) * (1.0F + dissolve * 0.05F);
                renderMagicCircle(circleShader, poseStack, x, y + 0.02D, z,
                        scorchRadius, Math.max(scorchRadius * 0.34F, 5.0F), 1.28F,
                        0.54F, 0.25F, time * 0.03F,
                        0.40F, 0.08F, 0.04F, scorchAlpha);
            }
            RenderSystem.depthMask(false);
        }

        renderShockwaveWavefront(poseStack, camera, explosion, x, y, z,
                shockwaveRadius, shockwaveThickness, blastPhase, flash, shockwaveAlpha);
        renderCoreFlash(poseStack, x, y, z, blast, Mth.clamp(aftermath + dissolve * 0.35F, 0.0F, 1.0F), flash);
        renderMushroomCloud(poseStack, camera, explosion, x, y, z,
                blast, aftermath, flash, time, aftermathFade * postVisibility);
    }

    private static void renderShockwaveWavefront(PoseStack poseStack, Camera camera, ExplosionMagicEntity explosion,
                                                 double x, double y, double z,
                                                 float radius, float thickness, float progress, float flash, float alpha) {
        if (radius <= 0.01F || alpha <= 0.001F) {
            return;
        }

        float pulse = 1.0F + Mth.sin(progress * Mth.TWO_PI * 1.8F) * 0.05F;
        float brightOuter = radius * pulse;
        float midLayer = Math.max(radius - thickness * 0.34F, 0.0F);
        float innerLayer = Math.max(radius - thickness * 0.72F, 0.0F);
        float coreLayer = Math.max(radius - thickness * 0.96F, 0.0F);

        renderExplosionSphere(poseStack, x, y, z,
                brightOuter + thickness * 0.10F,
                1.00F, 0.68F, 0.22F, alpha * 0.30F);
        renderExplosionSphere(poseStack, x, y, z,
                brightOuter,
                1.00F, 0.50F, 0.14F, alpha * 0.92F);
        renderExplosionSphere(poseStack, x, y, z,
                midLayer,
                1.00F, 0.76F, 0.28F, alpha * 0.72F);
        renderExplosionSphere(poseStack, x, y, z,
                innerLayer,
                1.00F, 0.92F, 0.62F, alpha * 0.44F);
        renderExplosionSphere(poseStack, x, y, z,
                coreLayer,
                1.00F, 0.98F, 0.90F, alpha * 0.14F);

        renderShockwaveFragments(poseStack, camera, explosion, x, y, z, radius, thickness, progress,
                1.00F, 0.68F + flash * 0.18F, 0.18F, alpha * 0.90F);
    }

    private static void renderCoreFlash(PoseStack poseStack,
                                        double x, double y, double z,
                                        float blast, float aftermath, float flash) {
        float flashStrength = blast > 0.0F
                ? Mth.clamp(0.42F + flash * 0.90F, 0.0F, 1.0F)
                : 0.10F * (1.0F - smooth01(aftermath));
        if (flashStrength <= 0.001F) {
            return;
        }

        float baseRadius = Mth.lerp(flashStrength, 2.8F, 8.6F);
        renderExplosionSphere(poseStack, x, y, z,
                baseRadius,
                1.00F, 0.96F, 0.84F, flashStrength * 0.26F);
        renderExplosionSphere(poseStack, x, y, z,
                baseRadius * 0.64F,
                1.00F, 0.80F, 0.30F, flashStrength * 0.44F);
        renderExplosionSphere(poseStack, x, y, z,
                baseRadius * 0.34F,
                1.00F, 0.99F, 0.94F, flashStrength * 0.68F);
    }

    private static void renderMushroomCloud(PoseStack poseStack, Camera camera, ExplosionMagicEntity explosion,
                                            double x, double y, double z,
                                            float blast, float aftermath, float flash, float time, float fade) {
        float growth = blast > 0.0F ? easeOutCubic(blast) : 1.0F;
        float riseProgress = blast > 0.0F
                ? easeOutCubic(Mth.clamp(blast * 1.10F, 0.0F, 1.0F))
                : 1.0F + aftermath * 0.12F;
        float dissipate = smooth01(Mth.clamp((aftermath - 0.56F) / 0.44F, 0.0F, 1.0F));
        float cloudAlpha = (blast > 0.0F ? 0.82F : 0.60F) * fade * (1.0F - dissipate * 0.78F);
        if (cloudAlpha <= 0.001F) {
            return;
        }

        float stemHeight = Mth.lerp(riseProgress, 6.5F, 28.0F) * (1.0F + dissipate * 0.10F);
        float stemRadius = Mth.lerp(growth, 2.8F, 9.5F) * (1.0F - dissipate * 0.12F);
        float capRadius = Mth.lerp(growth, 7.5F, 27.0F) * (1.0F + dissipate * 0.18F);
        double capY = y + Mth.lerp(riseProgress, 6.5F, 34.0F) + dissipate * 7.0D;
        double stemStartY = y + 1.2D;

        renderMushroomStem(poseStack, camera, explosion, x, z, stemStartY, stemHeight, stemRadius, blast, flash, time, cloudAlpha);
        renderMushroomCap(poseStack, camera, explosion, x, z, capY, capRadius, blast, flash, time, cloudAlpha);
        renderCloudEmbers(poseStack, camera, explosion, x, y, z, capY, capRadius, blast, cloudAlpha);
    }

    private static void renderMushroomStem(PoseStack poseStack, Camera camera, ExplosionMagicEntity explosion,
                                           double centerX, double centerZ, double baseY,
                                           float height, float radius, float blast, float flash, float time, float alpha) {
        final int layers = 14;
        for (int i = 0; i < layers; i++) {
            float local = i / (float) (layers - 1);
            float profile = getMushroomStemProfile(local);
            float layerRadius = radius * profile;
            double py = baseY + height * local + Mth.sin(time * 0.030F + local * 4.0F) * (0.18F + local * 0.28F);
            int sheets = local < 0.18F ? 2 : local < 0.74F ? 3 : 4;

            for (int j = 0; j < sheets; j++) {
                long salt = 0x10101L + i * 97L + j * 17L;
                float seed = getRandomUnit(explosion.getUUID(), salt);
                float swirl = blast * (4.8F + local * 1.4F) + time * (0.030F + local * 0.018F)
                        + j * (Mth.TWO_PI / sheets)
                        + getRandomAngle(explosion.getUUID(), salt ^ 0x20202L);
                float orbit = layerRadius * (0.10F + seed * 0.18F + local * 0.10F);
                double px = centerX + Mth.cos(swirl) * orbit;
                double pz = centerZ + Mth.sin(swirl) * orbit;
                float width = layerRadius * (0.82F + seed * 0.28F);
                float sheetHeight = radius * (1.28F + local * 1.90F + seed * 0.26F);
                float rotation = swirl + seed * Mth.PI;
                float layerAlpha = alpha * (0.15F + local * 0.08F + seed * 0.06F);

                renderSmokeBillboard(poseStack, camera, px, py, pz,
                        width, sheetHeight, rotation,
                        0.82F, 0.13F + local * 0.11F, 0.04F,
                        1.00F, 0.54F + local * 0.18F + flash * 0.10F, 0.14F + local * 0.04F,
                        layerAlpha);

                if (local > 0.20F) {
                    renderBillboardArc(poseStack, camera, px, py, pz,
                            width * 1.06F, width * 0.42F, rotation + 0.35F,
                            1.00F, 0.76F + flash * 0.08F, 0.30F, layerAlpha * 0.44F);
                }
            }
        }
    }

    private static void renderMushroomCap(PoseStack poseStack, Camera camera, ExplosionMagicEntity explosion,
                                          double centerX, double centerZ, double capY,
                                          float capRadius, float blast, float flash, float time, float alpha) {
        renderSmokeBillboard(poseStack, camera, centerX, capY, centerZ,
                capRadius * 1.36F, capRadius * 0.76F, time * 0.015F,
                0.88F, 0.16F, 0.05F,
                1.00F, 0.66F + flash * 0.08F, 0.18F,
                alpha * 0.36F);
        renderSmokeBillboard(poseStack, camera, centerX, capY + capRadius * 0.12D, centerZ,
                capRadius * 0.92F, capRadius * 0.48F, -time * 0.012F,
                0.96F, 0.28F, 0.08F,
                1.00F, 0.86F, 0.48F,
                alpha * 0.22F);

        final int lobes = 22;
        for (int i = 0; i < lobes; i++) {
            float seed = getRandomUnit(explosion.getUUID(), 0x30303L + i * 79L);
            float angle = blast * 3.0F + time * 0.030F + getRandomAngle(explosion.getUUID(), 0x40404L + i * 61L);
            float orbit = capRadius * (0.34F + seed * 0.54F);
            double px = centerX + Mth.cos(angle) * orbit;
            double pz = centerZ + Mth.sin(angle) * orbit;
            double py = capY - capRadius * 0.08D + Mth.sin(time * 0.06F + i * 0.7F) * capRadius * 0.08F;
            float width = capRadius * (0.38F + seed * 0.28F);
            float height = capRadius * (0.20F + seed * 0.14F);
            float rotation = angle + Mth.HALF_PI;
            float layerAlpha = alpha * (0.20F + seed * 0.16F);

            renderSmokeBillboard(poseStack, camera, px, py, pz,
                    width, height, rotation,
                    0.86F, 0.14F + seed * 0.10F, 0.05F,
                    1.00F, 0.58F + seed * 0.22F + flash * 0.10F, 0.16F,
                    layerAlpha);
            renderBillboardArc(poseStack, camera, px, py, pz,
                    width * 1.02F, width * 0.40F, rotation,
                    1.00F, 0.84F + flash * 0.08F, 0.40F, layerAlpha * 0.62F);
        }

        final int undersideSheets = 10;
        for (int i = 0; i < undersideSheets; i++) {
            float seed = getRandomUnit(explosion.getUUID(), 0x50505L + i * 83L);
            float angle = blast * 2.4F + time * 0.022F + i * (Mth.TWO_PI / undersideSheets);
            float orbit = capRadius * (0.20F + seed * 0.22F);
            double px = centerX + Mth.cos(angle) * orbit;
            double pz = centerZ + Mth.sin(angle) * orbit;
            double py = capY - capRadius * (0.18F + seed * 0.08F);
            renderSmokeBillboard(poseStack, camera, px, py, pz,
                    capRadius * (0.34F + seed * 0.14F), capRadius * (0.14F + seed * 0.06F), angle,
                    0.80F, 0.10F, 0.04F,
                    1.00F, 0.46F + seed * 0.12F, 0.12F,
                    alpha * (0.14F + seed * 0.08F));
        }

        final int crownSheets = 12;
        for (int i = 0; i < crownSheets; i++) {
            float angle = blast * 2.2F + i * (Mth.TWO_PI / crownSheets) + time * 0.018F;
            float orbit = capRadius * 0.26F;
            double px = centerX + Mth.cos(angle) * orbit;
            double pz = centerZ + Mth.sin(angle) * orbit;
            double py = capY + capRadius * 0.22D + Mth.cos(time * 0.04F + i) * capRadius * 0.03F;
            renderSmokeBillboard(poseStack, camera, px, py, pz,
                    capRadius * 0.40F, capRadius * 0.24F, angle,
                    1.00F, 0.30F, 0.10F,
                    1.00F, 0.90F, 0.58F,
                    alpha * (0.16F + flash * 0.12F));
        }
    }

    private static void renderSmokeBillboard(PoseStack poseStack, Camera camera,
                                             double x, double y, double z,
                                             float width, float height, float rotation,
                                             float outerRed, float outerGreen, float outerBlue,
                                             float innerRed, float innerGreen, float innerBlue,
                                             float alpha) {
        if (alpha <= 0.001F || width <= 0.001F || height <= 0.001F) {
            return;
        }

        float strongAlpha = Math.min(1.0F, alpha * 1.35F + 0.08F);
        renderBillboardSheet(poseStack, camera, x, y, z,
                width, height, rotation,
                outerRed, outerGreen, outerBlue, strongAlpha);
        renderBillboardSheet(poseStack, camera, x, y, z,
                width * 0.86F, height * 0.86F, rotation * -0.72F,
                outerRed, outerGreen, outerBlue, strongAlpha * 0.56F);
        renderBillboardSheet(poseStack, camera, x, y, z,
                width * 0.58F, height * 0.58F, rotation * -0.72F,
                innerRed, innerGreen, innerBlue, strongAlpha * 0.74F);
        renderBillboardQuad(poseStack, camera, x, y, z,
                width * 0.28F, height * 0.28F, rotation + 0.18F,
                1.00F, Math.min(1.0F, innerGreen + 0.18F), Math.min(1.0F, innerBlue + 0.12F), strongAlpha * 0.42F);
        renderBillboardArc(poseStack, camera, x, y, z,
                Math.max(width * 0.72F, height * 0.40F), Math.max(width * 0.32F, height * 0.18F), rotation + 0.42F,
                innerRed, innerGreen, innerBlue, strongAlpha * 0.54F);
    }

    private static float getMushroomStemProfile(float local) {
        float clamped = Mth.clamp(local, 0.0F, 1.0F);
        if (clamped < 0.30F) {
            return Mth.lerp(clamped / 0.30F, 0.92F, 0.62F);
        }
        if (clamped < 0.62F) {
            return Mth.lerp((clamped - 0.30F) / 0.32F, 0.62F, 0.50F);
        }
        return Mth.lerp((clamped - 0.62F) / 0.38F, 0.50F, 1.10F);
    }

    private static void renderBillboardSheet(PoseStack poseStack, Camera camera,
                                             double x, double y, double z,
                                             float width, float height, float rotation,
                                             float red, float green, float blue, float alpha) {
        if (alpha <= 0.001F || width <= 0.001F || height <= 0.001F) {
            return;
        }

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        poseStack.mulPose(new Quaternionf(camera.rotation()));
        poseStack.mulPose(Axis.ZP.rotation(rotation));
        poseStack.scale(width, height, 1.0F);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);

        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addQuad(bufferBuilder,
                -0.88F, -0.66F, 0.0F,
                0.88F, -0.66F, 0.0F,
                0.88F, 0.66F, 0.0F,
                -0.88F, 0.66F, 0.0F,
                r, g, b, a);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderShockwaveFragments(PoseStack poseStack, Camera camera, ExplosionMagicEntity explosion,
                                                 double x, double y, double z,
                                                 float radius, float thickness, float progress,
                                                 float red, float green, float blue, float alpha) {
        if (alpha <= 0.001F) {
            return;
        }

        final int fragmentCount = 28;
        for (int i = 0; i < fragmentCount; i++) {
            float seed = getRandomUnit(explosion.getUUID(), 0x4004L + i * 131L);
            float angle = getRandomAngle(explosion.getUUID(), 0x5005L + i * 79L) + progress * (1.4F + seed * 1.1F);
            float vertical = Mth.lerp(getRandomUnit(explosion.getUUID(), 0x6006L + i * 43L), -0.45F, 0.45F);
            float orbit = radius * (0.84F + seed * 0.28F);
            double px = x + Mth.cos(angle) * orbit * Mth.sqrt(1.0F - vertical * vertical);
            double py = y + vertical * orbit;
            double pz = z + Mth.sin(angle) * orbit * Mth.sqrt(1.0F - vertical * vertical);

            float phase = Mth.frac(progress * (1.0F + seed * 0.9F) + seed);
            float size = thickness * (0.34F + seed * 0.54F) * (0.84F + phase * 0.55F);
            float fragmentAlpha = alpha * (1.0F - phase) * (0.22F + seed * 0.22F);
            float rotation = angle + progress * 3.0F + seed * Mth.PI;

            renderBillboardQuad(poseStack, camera, px, py, pz,
                    size, size * 0.42F, rotation,
                    red, green, blue, fragmentAlpha);
            renderBillboardQuad(poseStack, camera, px, py, pz,
                    size * 0.44F, size * 0.44F, rotation,
                    1.00F, 0.96F, 0.80F, fragmentAlpha * 0.28F);
        }
    }

    private static void renderCloudEmbers(PoseStack poseStack, Camera camera, ExplosionMagicEntity explosion,
                                          double x, double y, double z, double capY,
                                          float capRadius, float blast, float alpha) {
        if (alpha <= 0.001F) {
            return;
        }

        final int emberCount = 22;
        for (int i = 0; i < emberCount; i++) {
            float seed = getRandomUnit(explosion.getUUID(), 0x7007L + i * 97L);
            float angle = blast * 2.8F + getRandomAngle(explosion.getUUID(), 0x8008L + i * 53L);
            float orbit = capRadius * (0.16F + seed * 0.66F);
            double px = x + Mth.cos(angle) * orbit;
            double pz = z + Mth.sin(angle) * orbit;
            double py = Mth.lerp(seed, y + 2.0D, capY + capRadius * 0.25D);
            float size = 0.45F + seed * 0.95F;
            float emberAlpha = alpha * (0.08F + seed * 0.14F);
            renderBillboardQuad(poseStack, camera, px, py, pz,
                    size, size, angle,
                    1.00F, 0.58F + seed * 0.22F, 0.14F, emberAlpha);
        }
    }

    private static void renderRing(ShaderInstance shader, PoseStack poseStack,
                                   double x, double y, double z,
                                   float outerRadius, float innerRadius, float softness, float intensity,
                                   float red, float green, float blue, float alpha) {
        float clampedSoftness = Math.max(softness, 0.01F);
        float clampedInner = Math.max(innerRadius, 0.0F);
        float clampedOuter = Math.max(outerRadius, clampedInner + clampedSoftness);
        poseStack.pushPose();
        poseStack.translate(x, y, z);
        RenderSystem.applyModelViewMatrix();

        RenderSystem.defaultBlendFunc();

        if (shader.getUniform("OuterRadius") != null) {
            shader.getUniform("OuterRadius").set(clampedOuter);
        }
        if (shader.getUniform("InnerRadius") != null) {
            shader.getUniform("InnerRadius").set(clampedInner);
        }
        if (shader.getUniform("Softness") != null) {
            shader.getUniform("Softness").set(clampedSoftness);
        }
        if (shader.getUniform("Intensity") != null) {
            shader.getUniform("Intensity").set(intensity);
        }
        if (shader.getUniform("Time") != null && Minecraft.getInstance().level != null) {
            shader.getUniform("Time").set((Minecraft.getInstance().level.getGameTime() % 24000L) * 0.04F);
        }
        if (shader.getUniform("RingPlane") != null) {
            shader.getUniform("RingPlane").set(0.0F);
        }

        float size = clampedOuter + clampedSoftness * 1.3F;
        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addGroundQuadTriangles(bufferBuilder, size, red, green, blue, alpha);
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderSemiRing(ShaderInstance shader, PoseStack poseStack,
                                       double x, double y, double z,
                                       float outerRadius, float innerRadius, float softness, float intensity,
                                       float startAngle,
                                       float red, float green, float blue, float alpha) {
        float clampedSoftness = Math.max(softness, 0.01F);
        float clampedInner = Math.max(innerRadius, 0.0F);
        float clampedOuter = Math.max(outerRadius, clampedInner + clampedSoftness);
        poseStack.pushPose();
        poseStack.translate(x, y, z);
        RenderSystem.applyModelViewMatrix();

        RenderSystem.defaultBlendFunc();

        if (shader.getUniform("OuterRadius") != null) {
            shader.getUniform("OuterRadius").set(clampedOuter);
        }
        if (shader.getUniform("InnerRadius") != null) {
            shader.getUniform("InnerRadius").set(clampedInner);
        }
        if (shader.getUniform("Softness") != null) {
            shader.getUniform("Softness").set(clampedSoftness);
        }
        if (shader.getUniform("Intensity") != null) {
            shader.getUniform("Intensity").set(intensity);
        }
        if (shader.getUniform("Time") != null && Minecraft.getInstance().level != null) {
            shader.getUniform("Time").set((Minecraft.getInstance().level.getGameTime() % 24000L) * 0.04F);
        }
        if (shader.getUniform("RingPlane") != null) {
            shader.getUniform("RingPlane").set(0.0F);
        }

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addSemiRing(bufferBuilder, clampedInner, clampedOuter, startAngle, red, green, blue, alpha);
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderBillboardQuad(PoseStack poseStack, Camera camera,
                                            double x, double y, double z,
                                            float width, float height, float rotation,
                                            float red, float green, float blue, float alpha) {
        poseStack.pushPose();
        poseStack.translate(x, y, z);
        poseStack.mulPose(new Quaternionf(camera.rotation()));
        poseStack.mulPose(Axis.ZP.rotation(rotation));
        poseStack.scale(width, height, 1.0F);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);

        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        float longArm = 0.80F;
        float shortArm = longArm / 3.0F;
        float centerHalfWidth = shortArm * 0.42F;
        addTriangle(bufferBuilder, 0.0F, -centerHalfWidth, 0.0F, longArm, 0.0F, 0.0F, 0.0F, centerHalfWidth, 0.0F, r, g, b, a);
        addTriangle(bufferBuilder, 0.0F, -centerHalfWidth, 0.0F, -longArm, 0.0F, 0.0F, 0.0F, centerHalfWidth, 0.0F, r, g, b, a);
        addTriangle(bufferBuilder, -centerHalfWidth, 0.0F, 0.0F, 0.0F, shortArm, 0.0F, centerHalfWidth, 0.0F, 0.0F, r, g, b, a);
        addTriangle(bufferBuilder, -centerHalfWidth, 0.0F, 0.0F, 0.0F, -shortArm, 0.0F, centerHalfWidth, 0.0F, 0.0F, r, g, b, a);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderBillboardArc(PoseStack poseStack, Camera camera,
                                           double x, double y, double z,
                                           float outerRadius, float innerRadius, float rotation,
                                           float red, float green, float blue, float alpha) {
        float clampedOuter = Math.max(outerRadius, 0.01F);
        float clampedInner = Mth.clamp(innerRadius, 0.0F, clampedOuter - 0.001F);
        if (alpha <= 0.001F || clampedOuter <= clampedInner) {
            return;
        }

        poseStack.pushPose();
        poseStack.translate(x, y, z);
        poseStack.mulPose(new Quaternionf(camera.rotation()));
        poseStack.mulPose(Axis.ZP.rotation(rotation));
        RenderSystem.applyModelViewMatrix();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addArc(bufferBuilder, clampedInner, clampedOuter, 0.0F, Mth.PI,
                red, green, blue, alpha);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static double getRenderCoord(double oldCoord, double currentCoord, int tickCount, float partialTick) {
        return tickCount <= 1 ? currentCoord : Mth.lerp(partialTick, oldCoord, currentCoord);
    }

    private static float smooth01(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        return clamped * clamped * (3.0F - 2.0F * clamped);
    }

    private static float easeOutCubic(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        float inverse = 1.0F - clamped;
        return 1.0F - inverse * inverse * inverse;
    }

    private static float easeInOutSine(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        return 0.5F - 0.5F * Mth.cos(clamped * Mth.PI);
    }

    private static float quickInQuickOutWindow(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        if (clamped < 0.10F) {
            return easeOutCubic(clamped / 0.10F);
        }
        if (clamped < 0.88F) {
            return 1.0F;
        }
        return 1.0F - easeInCubic((clamped - 0.88F) / 0.12F);
    }

    private static float fastInFastOutSlowMiddle(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        if (clamped < 0.18F) {
            return 0.48F * easeOutCubic(clamped / 0.18F);
        }
        if (clamped < 0.82F) {
            return 0.48F + 0.18F * easeInOutSine((clamped - 0.18F) / 0.64F);
        }
        return 0.66F + 0.34F * easeOutCubic((clamped - 0.82F) / 0.18F);
    }

    private static float easeInCubic(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        return clamped * clamped * clamped;
    }

    private static float easeOutBack(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        float shifted = clamped - 1.0F;
        float c1 = 1.70158F;
        float c3 = c1 + 1.0F;
        return 1.0F + c3 * shifted * shifted * shifted + c1 * shifted * shifted;
    }

    private static float getRandomAngle(UUID uuid, long salt) {
        return getRandomUnit(uuid, salt) * Mth.TWO_PI;
    }

    private static float getRandomUnit(UUID uuid, long salt) {
        long hash = uuid.getMostSignificantBits()
                ^ Long.rotateLeft(uuid.getLeastSignificantBits(), 17)
                ^ salt;
        hash ^= hash >>> 33;
        hash *= 0xff51afd7ed558ccdL;
        hash ^= hash >>> 33;
        hash *= 0xc4ceb9fe1a85ec53L;
        hash ^= hash >>> 33;
        double normalized = (hash >>> 1) / (double) Long.MAX_VALUE;
        return (float) normalized;
    }

    private static int[] sortIndicesByDistanceDescending(double[] distSqValues, int count) {
        int[] order = new int[count];
        for (int i = 0; i < count; i++) {
            order[i] = i;
        }

        for (int i = 0; i < count - 1; i++) {
            int bestIndex = i;
            for (int j = i + 1; j < count; j++) {
                if (distSqValues[order[j]] > distSqValues[order[bestIndex]]) {
                    bestIndex = j;
                }
            }

            if (bestIndex != i) {
                int swap = order[i];
                order[i] = order[bestIndex];
                order[bestIndex] = swap;
            }
        }

        return order;
    }

    private static void addCylinder(BufferBuilder bufferBuilder, float radius, float height,
                                    float red, float green, float blue, float alpha) {
        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);

        for (int segment = 0; segment < CYLINDER_SEGMENTS; segment++) {
            float angle0 = (segment / (float) CYLINDER_SEGMENTS) * Mth.TWO_PI;
            float angle1 = ((segment + 1) / (float) CYLINDER_SEGMENTS) * Mth.TWO_PI;

            float x0 = Mth.cos(angle0) * radius;
            float z0 = Mth.sin(angle0) * radius;
            float x1 = Mth.cos(angle1) * radius;
            float z1 = Mth.sin(angle1) * radius;

            addQuad(bufferBuilder, x0, 0.0F, z0, x1, 0.0F, z1, x1, height, z1, x0, height, z0, r, g, b, a);
        }
    }

    private static void addSphere(BufferBuilder bufferBuilder, float red, float green, float blue, float alpha) {
        for (int lat = 0; lat < SPHERE_LATITUDE_SEGMENTS; lat++) {
            float v0 = (float) lat / SPHERE_LATITUDE_SEGMENTS;
            float v1 = (float) (lat + 1) / SPHERE_LATITUDE_SEGMENTS;
            float theta0 = (v0 - 0.5F) * Mth.PI;
            float theta1 = (v1 - 0.5F) * Mth.PI;

            for (int lon = 0; lon < SPHERE_LONGITUDE_SEGMENTS; lon++) {
                float u0 = (float) lon / SPHERE_LONGITUDE_SEGMENTS;
                float u1 = (float) (lon + 1) / SPHERE_LONGITUDE_SEGMENTS;
                float phi0 = u0 * Mth.TWO_PI;
                float phi1 = u1 * Mth.TWO_PI;

                addSphereTriangle(bufferBuilder, theta0, phi0, theta1, phi0, theta1, phi1, red, green, blue, alpha);
                addSphereTriangle(bufferBuilder, theta0, phi0, theta1, phi1, theta0, phi1, red, green, blue, alpha);
            }
        }
    }

    private static void addSphereTriangle(BufferBuilder bufferBuilder,
                                          float thetaA, float phiA, float thetaB, float phiB, float thetaC, float phiC,
                                          float red, float green, float blue, float alpha) {
        addSphereVertex(bufferBuilder, thetaA, phiA, red, green, blue, alpha);
        addSphereVertex(bufferBuilder, thetaB, phiB, red, green, blue, alpha);
        addSphereVertex(bufferBuilder, thetaC, phiC, red, green, blue, alpha);
    }

    private static void addSphereVertex(BufferBuilder bufferBuilder, float theta, float phi,
                                        float red, float green, float blue, float alpha) {
        float cosTheta = Mth.cos(theta);
        float x = cosTheta * Mth.cos(phi);
        float y = Mth.sin(theta);
        float z = cosTheta * Mth.sin(phi);
        float glow = 0.72F + 0.28F * (1.0F - Math.abs(y));
        int r = (int) (Mth.clamp(red * glow, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green * glow, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue * glow, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha * (0.86F + glow * 0.14F), 0.0F, 1.0F) * 255.0F);
        bufferBuilder.vertex(x, y, z).color(r, g, b, a).endVertex();
    }

    private static void addSkyDisc(BufferBuilder bufferBuilder, float radius,
                                   float centerRed, float centerGreen, float centerBlue, float centerAlpha,
                                   float edgeRed, float edgeGreen, float edgeBlue, float edgeAlpha) {
        int centerR = (int) (Mth.clamp(centerRed, 0.0F, 1.0F) * 255.0F);
        int centerG = (int) (Mth.clamp(centerGreen, 0.0F, 1.0F) * 255.0F);
        int centerB = (int) (Mth.clamp(centerBlue, 0.0F, 1.0F) * 255.0F);
        int centerA = (int) (Mth.clamp(centerAlpha, 0.0F, 1.0F) * 255.0F);
        int edgeR = (int) (Mth.clamp(edgeRed, 0.0F, 1.0F) * 255.0F);
        int edgeG = (int) (Mth.clamp(edgeGreen, 0.0F, 1.0F) * 255.0F);
        int edgeB = (int) (Mth.clamp(edgeBlue, 0.0F, 1.0F) * 255.0F);
        int edgeA = (int) (Mth.clamp(edgeAlpha, 0.0F, 1.0F) * 255.0F);

        for (int segment = 0; segment < SKY_DISC_SEGMENTS; segment++) {
            float angle0 = (segment / (float) SKY_DISC_SEGMENTS) * Mth.TWO_PI;
            float angle1 = ((segment + 1) / (float) SKY_DISC_SEGMENTS) * Mth.TWO_PI;

            float x0 = Mth.cos(angle0) * radius;
            float z0 = Mth.sin(angle0) * radius;
            float x1 = Mth.cos(angle1) * radius;
            float z1 = Mth.sin(angle1) * radius;

            bufferBuilder.vertex(0.0F, 0.0F, 0.0F).color(centerR, centerG, centerB, centerA).endVertex();
            bufferBuilder.vertex(x0, 0.0F, z0).color(edgeR, edgeG, edgeB, edgeA).endVertex();
            bufferBuilder.vertex(x1, 0.0F, z1).color(edgeR, edgeG, edgeB, edgeA).endVertex();
        }
    }

    private static void addSemiRing(BufferBuilder bufferBuilder, float innerRadius, float outerRadius, float startAngle,
                                    float red, float green, float blue, float alpha) {
        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);

        for (int segment = 0; segment < SEMI_RING_SEGMENTS; segment++) {
            float a0 = startAngle + Mth.PI * (segment / (float) SEMI_RING_SEGMENTS);
            float a1 = startAngle + Mth.PI * ((segment + 1) / (float) SEMI_RING_SEGMENTS);

            float outerX0 = Mth.cos(a0) * outerRadius;
            float outerZ0 = Mth.sin(a0) * outerRadius;
            float outerX1 = Mth.cos(a1) * outerRadius;
            float outerZ1 = Mth.sin(a1) * outerRadius;
            float innerX0 = Mth.cos(a0) * innerRadius;
            float innerZ0 = Mth.sin(a0) * innerRadius;
            float innerX1 = Mth.cos(a1) * innerRadius;
            float innerZ1 = Mth.sin(a1) * innerRadius;

            addQuad(bufferBuilder,
                    outerX0, 0.0F, outerZ0,
                    innerX0, 0.0F, innerZ0,
                    innerX1, 0.0F, innerZ1,
                    outerX1, 0.0F, outerZ1,
                    r, g, b, a);
        }
    }

    private static void addGroundQuad(BufferBuilder bufferBuilder, float size, float red, float green, float blue, float alpha) {
        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);

        bufferBuilder.vertex(-size, 0.0F, -size).color(r, g, b, a).endVertex();
        bufferBuilder.vertex(size, 0.0F, -size).color(r, g, b, a).endVertex();
        bufferBuilder.vertex(size, 0.0F, size).color(r, g, b, a).endVertex();
        bufferBuilder.vertex(-size, 0.0F, size).color(r, g, b, a).endVertex();
    }

    private static void addGroundQuadTriangles(BufferBuilder bufferBuilder, float size, float red, float green, float blue, float alpha) {
        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);

        addQuad(bufferBuilder,
                -size, 0.0F, -size,
                size, 0.0F, -size,
                size, 0.0F, size,
                -size, 0.0F, size,
                r, g, b, a);
    }

    private static void addQuad(BufferBuilder bufferBuilder,
                                float x0, float y0, float z0,
                                float x1, float y1, float z1,
                                float x2, float y2, float z2,
                                float x3, float y3, float z3,
                                int red, int green, int blue, int alpha) {
        bufferBuilder.vertex(x0, y0, z0).color(red, green, blue, alpha).endVertex();
        bufferBuilder.vertex(x1, y1, z1).color(red, green, blue, alpha).endVertex();
        bufferBuilder.vertex(x2, y2, z2).color(red, green, blue, alpha).endVertex();

        bufferBuilder.vertex(x0, y0, z0).color(red, green, blue, alpha).endVertex();
        bufferBuilder.vertex(x2, y2, z2).color(red, green, blue, alpha).endVertex();
        bufferBuilder.vertex(x3, y3, z3).color(red, green, blue, alpha).endVertex();
    }

    private static void addTriangle(BufferBuilder bufferBuilder,
                                    float x0, float y0, float z0,
                                    float x1, float y1, float z1,
                                    float x2, float y2, float z2,
                                    int red, int green, int blue, int alpha) {
        bufferBuilder.vertex(x0, y0, z0).color(red, green, blue, alpha).endVertex();
        bufferBuilder.vertex(x1, y1, z1).color(red, green, blue, alpha).endVertex();
        bufferBuilder.vertex(x2, y2, z2).color(red, green, blue, alpha).endVertex();
    }

    private static void addArc(BufferBuilder bufferBuilder, float innerRadius, float outerRadius, float startAngle, float sweepAngle,
                               float red, float green, float blue, float alpha) {
        int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
        int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
        int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
        int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);
        float centerRadius = (innerRadius + outerRadius) * 0.5F;
        float maxHalfWidth = Math.max((outerRadius - innerRadius) * 0.5F, 0.0005F);

        for (int segment = 0; segment < SEMI_RING_SEGMENTS; segment++) {
            float progress0 = segment / (float) SEMI_RING_SEGMENTS;
            float progress1 = (segment + 1) / (float) SEMI_RING_SEGMENTS;
            float angle0 = startAngle + sweepAngle * progress0;
            float angle1 = startAngle + sweepAngle * progress1;
            float widthFactor0 = getArcFlashWidth(progress0);
            float widthFactor1 = getArcFlashWidth(progress1);
            float outerRadius0 = centerRadius + maxHalfWidth * widthFactor0;
            float outerRadius1 = centerRadius + maxHalfWidth * widthFactor1;
            float innerRadius0 = Math.max(centerRadius - maxHalfWidth * widthFactor0, 0.0F);
            float innerRadius1 = Math.max(centerRadius - maxHalfWidth * widthFactor1, 0.0F);

            float outerX0 = Mth.cos(angle0) * outerRadius0;
            float outerY0 = Mth.sin(angle0) * outerRadius0;
            float outerX1 = Mth.cos(angle1) * outerRadius1;
            float outerY1 = Mth.sin(angle1) * outerRadius1;
            float innerX0 = Mth.cos(angle0) * innerRadius0;
            float innerY0 = Mth.sin(angle0) * innerRadius0;
            float innerX1 = Mth.cos(angle1) * innerRadius1;
            float innerY1 = Mth.sin(angle1) * innerRadius1;

            addQuad(bufferBuilder,
                    outerX0, outerY0, 0.0F,
                    innerX0, innerY0, 0.0F,
                    innerX1, innerY1, 0.0F,
                    outerX1, outerY1, 0.0F,
                    r, g, b, a);
        }
    }

    private static float getArcFlashWidth(float progress) {
        float clamped = Mth.clamp(progress, 0.0F, 1.0F);
        float middle = Mth.sin(clamped * Mth.PI);
        return 0.04F + 0.96F * (float) Math.pow(middle, 1.85D);
    }
}
