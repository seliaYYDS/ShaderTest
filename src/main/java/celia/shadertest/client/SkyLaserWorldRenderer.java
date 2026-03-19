package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.entity.SkyLaserTargetEntity;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SkyLaserWorldRenderer {
    private static final int CYLINDER_SEGMENTS = 160;
    private static final double BEAM_FRUSTUM_HEIGHT = 3400.0D;
    private static final double BEAM_FRUSTUM_RADIUS = 640.0D;
    private static final float STRIKE_GROUND_PENETRATION_DEPTH = 96.0F;
    private static final float BEAM_TOP_EXTENSION = 640.0F;
    private static final double RING_RENDER_LIFT = 0.18D;

    private SkyLaserWorldRenderer() {
    }

    @SubscribeEvent
    public static void renderSkyLasers(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }

        ShaderInstance beamShader = SkyBeamShaderRegistry.getShader();
        ShaderInstance ringShader = SkyRingShaderRegistry.getShader();
        if (beamShader == null || ringShader == null) {
            return;
        }

        Vec3 cameraPos = event.getCamera().getPosition();
        double queryRange = getQueryRange(minecraft);
        List<SkyLaserTargetEntity> targets = minecraft.level.getEntitiesOfClass(
                SkyLaserTargetEntity.class,
                new AABB(cameraPos, cameraPos).inflate(queryRange),
                entity -> entity.isAlive() && event.getFrustum().isVisible(entity.getBoundingBox().inflate(BEAM_FRUSTUM_RADIUS, BEAM_FRUSTUM_HEIGHT, BEAM_FRUSTUM_RADIUS))
        );

        if (targets.isEmpty()) {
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

        for (SkyLaserTargetEntity target : targets) {
            renderTarget(beamShader, ringShader, target, cameraPos, event.getPartialTick(), minecraft);
        }

        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        modelViewStack.popPose();
        RenderSystem.applyModelViewMatrix();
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
        List<SkyLaserTargetEntity> nearbyStrikes = minecraft.level.getEntitiesOfClass(
                SkyLaserTargetEntity.class,
                new AABB(cameraPos, cameraPos).inflate(SkyLaserTargetEntity.SHAKE_RADIUS),
                entity -> entity.isAlive() && entity.isImpactPhase((float) event.getPartialTick())
        );

        if (nearbyStrikes.isEmpty()) {
            return;
        }

        float time = (player.tickCount + (float) event.getPartialTick()) * 0.45F;
        float yaw = event.getYaw();
        float pitch = event.getPitch();
        float roll = event.getRoll();

        for (SkyLaserTargetEntity strike : nearbyStrikes) {
            float distance = (float) cameraPos.distanceTo(strike.position());
            float distanceFade = 1.0F - Mth.clamp(distance / SkyLaserTargetEntity.SHAKE_RADIUS, 0.0F, 1.0F);
            float expand = strike.getStrikeExpandProgress((float) event.getPartialTick());
            float impact = strike.getStrikeImpactProgress((float) event.getPartialTick());
            float fade = strike.getStrikeFadeAlpha((float) event.getPartialTick());
            float amplitude = distanceFade * distanceFade * impact * fade * (1.3F + expand * 2.9F);
            float seed = strike.getId() * 0.71F;
            yaw += Mth.sin(time * 1.9F + seed) * amplitude * 1.45F;
            pitch += Mth.cos(time * 2.5F + seed * 1.3F) * amplitude * 1.10F;
            roll += Mth.sin(time * 3.3F + seed * 1.9F) * amplitude * 2.25F;
        }

        event.setYaw(yaw);
        event.setPitch(pitch);
        event.setRoll(roll);
    }

    private static void renderTarget(ShaderInstance beamShader, ShaderInstance ringShader, SkyLaserTargetEntity target, Vec3 cameraPos, float partialTick, Minecraft minecraft) {
        float beamHeight = Math.max(1800.0F, minecraft.level.getMaxBuildHeight() - (float) target.getY() + 1100.0F);
        double x = getRenderCoord(target.xOld, target.getX(), target.tickCount, partialTick) - cameraPos.x;
        double targetWorldY = getRenderCoord(target.yOld, target.getY(), target.tickCount, partialTick);
        double y = targetWorldY - cameraPos.y;
        double z = getRenderCoord(target.zOld, target.getZ(), target.tickCount, partialTick) - cameraPos.z;
        double projectedRingY = getProjectedRingY(target, partialTick, minecraft) - cameraPos.y;

        PoseStack poseStack = RenderSystem.getModelViewStack();
        float time = target.tickCount + partialTick;

        if (!target.isStrikePhase(partialTick)) {
            float indicatorProgress = target.getIndicatorProgress(partialTick);
            float appear = slowEase(indicatorProgress * 6.0F);
            float sourceRingAlpha = (float) Math.pow(Mth.clamp(indicatorProgress, 0.0F, 1.0F), 2.15F);
            float pulse = 0.82F + 0.18F * Mth.sin(time * 0.24F);
            float indicatorHeight = 180.0F + 180.0F * appear;
            float indicatorYOffset = beamHeight - indicatorHeight;
            float extendedIndicatorHeight = indicatorHeight + BEAM_TOP_EXTENSION;
            double sourceBeamTopY = y + beamHeight + BEAM_TOP_EXTENSION - 0.12D;
            double sourceFixedY = getVisibleSourceTopY(sourceBeamTopY);
            renderFixedSourceRings(ringShader, poseStack, x, sourceFixedY, z,
                    SkyLaserTargetEntity.STRIKE_RADIUS * 1.28F,
                    sourceRingAlpha);
            renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                    indicatorYOffset, SkyLaserTargetEntity.INDICATOR_RADIUS * (0.50F + 0.14F * appear), extendedIndicatorHeight,
                    0.016F, 1.05F * pulse, appear, true, 1.0F,
                    0.18F, 1.00F, 0.74F, 0.18F);
            renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                    indicatorYOffset, SkyLaserTargetEntity.INDICATOR_RADIUS * (0.22F + 0.08F * appear), extendedIndicatorHeight,
                    0.014F, 1.75F * pulse, appear, true, 1.0F,
                    0.80F, 1.00F, 0.94F, 0.26F);
            renderRing(ringShader, poseStack, x, projectedRingY, z, 1.12F + pulse * 0.03F, 1.02F, 0.06F, 0.34F * appear,
                    0.28F, 1.00F, 0.76F, 0.07F);
        } else {
            float strikeProgress = target.getStrikeProgress(partialTick);
            float expandProgress = target.getStrikeExpandProgress(partialTick);
            float appear = slowEase(expandProgress);
            float descend = (float) Math.pow(Mth.clamp(expandProgress, 0.0F, 1.0F), 1.55F);
            float impact = target.getStrikeImpactProgress(partialTick);
            float fadeProgress = target.getStrikeFadeProgress(partialTick);
            float visualFade = getStrikeVisualFade(fadeProgress);
            float envelope = 0.85F + 0.15F * Mth.sin((time - SkyLaserTargetEntity.MARK_DURATION_TICKS) * 0.18F);
            float outerRadius = SkyLaserTargetEntity.STRIKE_RADIUS * (0.18F + (0.82F + envelope * 0.30F) * appear);
            float coreRadius = outerRadius * 0.22F;
            double sourceBeamTopY = y + beamHeight + BEAM_TOP_EXTENSION - 0.12D;
            double sourceFixedY = getVisibleSourceTopY(sourceBeamTopY);
            double sourceWaveY = sourceFixedY - Math.min(180.0D, beamHeight * 0.08D);
            double ringY = Math.max(projectedRingY, y + RING_RENDER_LIFT);
            renderRing(ringShader, poseStack, x, ringY, z, outerRadius * (1.20F + envelope * 0.10F), outerRadius * 0.78F, outerRadius * 0.14F, 0.92F * appear * impact * visualFade,
                    0.62F, 0.90F, 1.00F, 0.34F * impact * visualFade);
            renderRing(ringShader, poseStack, x, ringY, z, outerRadius * (0.78F + envelope * 0.06F), outerRadius * 0.50F, outerRadius * 0.10F, 1.10F * appear * impact * visualFade,
                    0.92F, 0.98F, 1.00F, 0.42F * impact * visualFade);

            float ringTime = strikeProgress * 2.6F;
            for (int i = 0; i < 3; i++) {
                float wave = Mth.frac(ringTime - i / 3.0F);
                float eased = slowEase(wave);
                float ringOuter = outerRadius * (0.95F + eased * 2.6F);
                float ringWidth = outerRadius * Mth.lerp(eased, 0.26F, 0.05F);
                float ringInner = Math.max(ringOuter - ringWidth, 0.0F);
                float ringSoftness = outerRadius * Mth.lerp(eased, 0.16F, 0.05F);
                float ringAlpha = Mth.lerp(eased, 0.26F, 0.02F) * impact * visualFade;
                float ringIntensity = Mth.lerp(eased, 1.05F, 0.18F) * impact * visualFade;
                renderRing(ringShader, poseStack, x, ringY, z, ringOuter, ringInner, ringSoftness, ringIntensity,
                        0.78F, 0.94F, 1.00F, ringAlpha);
            }

            renderFixedSourceRings(ringShader, poseStack, x, sourceFixedY, z,
                    SkyLaserTargetEntity.STRIKE_RADIUS * 1.28F,
                    visualFade);
            renderSourceWaveRings(ringShader, poseStack, x, sourceWaveY, z, outerRadius, strikeProgress, visualFade);

            renderDescendingStrike(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft, beamHeight,
                    outerRadius, coreRadius, appear, descend, impact, fadeProgress, visualFade, envelope);
        }
    }

    private static double getVisibleSourceTopY(double actualTopY) {
        return Math.min(actualTopY, 420.0D);
    }

    private static float getStrikeVisualFade(float fadeProgress) {
        if (fadeProgress <= 0.0F) {
            return 1.0F;
        }
        float remaining = 1.0F - Mth.clamp(fadeProgress, 0.0F, 1.0F);
        return remaining * remaining * remaining;
    }

    private static double getQueryRange(Minecraft minecraft) {
        return Math.max(1024.0D, minecraft.options.getEffectiveRenderDistance() * 16.0D + 256.0D);
    }

    private static void renderFixedSourceRings(ShaderInstance shader, PoseStack poseStack,
                                               double x, double topY, double z,
                                               float ringScale, float alpha) {
        if (alpha <= 0.002F) {
            return;
        }

        float pulse = 0.92F + 0.08F * Mth.sin((Minecraft.getInstance().level.getGameTime() % 24000L) * 0.05F);
        renderRing(shader, poseStack, x, topY, z,
                ringScale * 28.0F, ringScale * 23.6F, ringScale * 1.36F,
                1.28F * alpha * pulse,
                0.48F, 0.78F, 1.00F, 0.18F * alpha);
        renderRing(shader, poseStack, x, topY + 0.18D, z,
                ringScale * 16.8F, ringScale * 12.8F, ringScale * 0.86F,
                1.42F * alpha * pulse,
                0.70F, 0.90F, 1.00F, 0.22F * alpha);
        renderRing(shader, poseStack, x, topY + 0.36D, z,
                ringScale * 8.4F, ringScale * 5.8F, ringScale * 0.50F,
                1.52F * alpha * pulse,
                0.92F, 0.98F, 1.00F, 0.26F * alpha);
    }

    private static void renderSourceWaveRings(ShaderInstance shader, PoseStack poseStack,
                                              double x, double waveY, double z,
                                              float outerRadius, float strikeProgress, float visualFade) {
        float alpha = visualFade;
        if (alpha <= 0.002F) {
            return;
        }

        for (int i = 0; i < 3; i++) {
            float wave = Mth.clamp(strikeProgress - i * 0.22F, 0.0F, 1.0F);
            if (wave <= 0.001F) {
                continue;
            }
            float eased = slowEase(wave);
            float waveOuter = outerRadius * (2.0F + eased * (3.6F + i * 1.0F));
            float waveWidth = outerRadius * Mth.lerp(eased, 0.40F, 0.14F);
            float waveInner = Math.max(waveOuter - waveWidth, 0.0F);
            float waveSoftness = outerRadius * Mth.lerp(eased, 0.30F, 0.12F);
            float waveAlpha = Mth.lerp(eased, 0.14F, 0.02F) * alpha * (1.0F - i * 0.16F);
            float waveIntensity = Mth.lerp(eased, 1.16F, 0.28F) * alpha;
            renderRing(shader, poseStack, x, waveY - 0.26D * i, z,
                    waveOuter, waveInner, waveSoftness, waveIntensity,
                    0.68F, 0.88F, 1.00F, waveAlpha);
        }
    }

    private static void renderDescendingStrike(ShaderInstance beamShader, PoseStack poseStack,
                                               double x, double y, double z, double targetWorldY, Vec3 cameraPos, Minecraft minecraft,
                                               float beamHeight, float outerRadius, float coreRadius,
                                               float appear, float descend, float impact, float fadeProgress, float visualFade, float envelope) {
        float revealFraction = Mth.clamp(descend, 0.0F, 1.0F);
        if (revealFraction <= 0.001F) {
            return;
        }
        if (visualFade <= 0.002F) {
            return;
        }
        float sustainVisibility = Mth.lerp(appear, 0.20F, 0.92F);
        float headSustain = Mth.lerp(appear, 0.24F, 0.78F);
        float beamFade = visualFade * visualFade;
        float radiusFade = Mth.lerp(1.0F - visualFade, 1.0F, 0.30F);
        float revealFade = Mth.lerp(1.0F - visualFade, revealFraction, Math.max(revealFraction * 0.82F, 0.08F));
        float beamVisibility = sustainVisibility * beamFade;
        float headVisibility = headSustain * beamFade * (0.88F + impact * 0.08F);
        float headPulse = 1.0F + impact * 0.18F;
        float penetratedBeamHeight = beamHeight + STRIKE_GROUND_PENETRATION_DEPTH + BEAM_TOP_EXTENSION;
        float penetratedYOffset = -STRIKE_GROUND_PENETRATION_DEPTH;
        float fadeCollapse = Mth.clamp(fadeProgress, 0.0F, 1.0F);
        float retractedHeight = penetratedBeamHeight * Mth.lerp(fadeCollapse, 1.0F, 0.04F);
        float effectiveBeamHeight = Math.max(1.0F, retractedHeight);
        float effectiveYOffset = penetratedYOffset + (penetratedBeamHeight - effectiveBeamHeight);
        float collapseRadius = Mth.lerp(fadeCollapse, 1.0F, 0.10F);
        float collapseIntensity = Mth.lerp(fadeCollapse, 1.0F, 0.12F);
        float collapseReveal = Mth.lerp(fadeCollapse, revealFade, Math.max(revealFade * 0.18F, 0.03F));
        if (beamVisibility * collapseIntensity <= 0.002F && headVisibility * collapseIntensity <= 0.002F) {
            return;
        }

        renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                effectiveYOffset, outerRadius * 1.24F * radiusFade * collapseRadius, effectiveBeamHeight,
                outerRadius * 0.07F * radiusFade * collapseRadius, (0.62F + envelope * 0.22F) * collapseIntensity, beamVisibility * collapseIntensity, false, collapseReveal,
                0.48F, 0.76F, 1.00F, 0.85F);
        renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                effectiveYOffset, outerRadius * radiusFade * collapseRadius, effectiveBeamHeight,
                coreRadius * radiusFade * collapseRadius, (1.18F + envelope * 0.34F) * collapseIntensity, beamVisibility * collapseIntensity, false, collapseReveal,
                0.66F, 0.88F, 1.00F, 0.16F);
        renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                effectiveYOffset, outerRadius * 0.48F * radiusFade * collapseRadius, effectiveBeamHeight,
                outerRadius * 0.15F * radiusFade * collapseRadius, (1.70F + envelope * 0.34F) * collapseIntensity, beamVisibility * collapseIntensity, false, collapseReveal,
                0.94F, 0.98F, 1.00F, 0.20F);
        renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                effectiveYOffset, outerRadius * (0.92F + impact * 0.04F) * radiusFade * collapseRadius, effectiveBeamHeight,
                outerRadius * 0.15F * radiusFade * collapseRadius, (1.96F + envelope * 0.38F) * headPulse * collapseIntensity, headVisibility * collapseIntensity, false, collapseReveal,
                0.84F, 0.94F, 1.00F, 0.12F);
        renderBeamWithCloudOcclusion(beamShader, poseStack, x, y, z, targetWorldY, cameraPos, minecraft,
                effectiveYOffset, outerRadius * 0.30F * radiusFade * collapseRadius, effectiveBeamHeight,
                outerRadius * 0.16F * radiusFade * collapseRadius, (2.28F + envelope * 0.40F) * headPulse * collapseIntensity, headVisibility * collapseIntensity, false, collapseReveal,
                0.98F, 0.99F, 1.00F, 0.12F);
    }

    private static double getProjectedRingY(SkyLaserTargetEntity target, float partialTick, Minecraft minecraft) {
        Vec3 targetPos = new Vec3(
                getRenderCoord(target.xOld, target.getX(), target.tickCount, partialTick),
                getRenderCoord(target.yOld, target.getY(), target.tickCount, partialTick),
                getRenderCoord(target.zOld, target.getZ(), target.tickCount, partialTick)
        );
        double startY = Math.min(minecraft.level.getMaxBuildHeight() + 8.0D, targetPos.y + 6.0D);
        double endY = Math.max(minecraft.level.getMinBuildHeight() - 8.0D, targetPos.y - 96.0D);
        Vec3 start = new Vec3(targetPos.x, startY, targetPos.z);
        Vec3 end = new Vec3(targetPos.x, endY, targetPos.z);
        BlockHitResult hitResult = minecraft.level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target));
        if (hitResult.getType() == HitResult.Type.BLOCK) {
            return hitResult.getLocation().y + 0.03D;
        }
        return targetPos.y + 0.03D;
    }

    private static double getRenderCoord(double oldCoord, double currentCoord, int tickCount, float partialTick) {
        return tickCount <= 1 ? currentCoord : Mth.lerp(partialTick, oldCoord, currentCoord);
    }

    private static float slowEase(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        return 1.0F - (float) Math.pow(1.0F - clamped, 3.0);
    }

    private static void renderBeamWithCloudOcclusion(ShaderInstance shader, PoseStack poseStack,
                                                     double x, double y, double z, double targetWorldY, Vec3 cameraPos, Minecraft minecraft,
                                                     float yOffset, float beamRadius, float beamHeight, float coreRadius, float intensity, float lifeAlpha, boolean preserveSilhouette, float revealFraction,
                                                     float red, float green, float blue, float alpha) {
        renderBeam(shader, poseStack, x, y, z, yOffset, beamRadius, beamHeight, coreRadius, intensity, lifeAlpha, revealFraction, red, green, blue, alpha);
    }

    private static void renderBeam(ShaderInstance shader, PoseStack poseStack,
                                   double x, double y, double z, float yOffset,
                                   float beamRadius, float beamHeight, float coreRadius, float intensity, float lifeAlpha, float revealFraction,
                                   float red, float green, float blue, float alpha) {
        poseStack.pushPose();
        poseStack.translate(x, y + yOffset, z);
        RenderSystem.applyModelViewMatrix();

        if (shader.getUniform("Time") != null) {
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
            shader.getUniform("Intensity").set(intensity * lifeAlpha);
        }
        if (shader.getUniform("RevealFraction") != null) {
            shader.getUniform("RevealFraction").set(revealFraction);
        }

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addCylinder(bufferBuilder, beamRadius, beamHeight, red, green, blue, alpha * lifeAlpha);
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void renderRing(ShaderInstance shader, PoseStack poseStack,
                                   double x, double y, double z,
                                   float outerRadius, float innerRadius, float softness, float intensity,
                                   float red, float green, float blue, float alpha) {
        float clampedSoftness = Math.max(softness, 0.01F);
        float clampedInner = Math.max(innerRadius, 0.0F);
        float clampedOuter = Math.max(outerRadius, clampedInner + clampedSoftness);
        poseStack.pushPose();
        poseStack.translate(x, y + RING_RENDER_LIFT, z);
        RenderSystem.applyModelViewMatrix();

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
        if (shader.getUniform("Time") != null) {
            shader.getUniform("Time").set((Minecraft.getInstance().level.getGameTime() % 24000L) * 0.04F);
        }
        if (shader.getUniform("RingPlane") != null) {
            shader.getUniform("RingPlane").set(0.0F);
        }

        float size = clampedOuter + clampedSoftness * 1.3F;
        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addGroundQuad(bufferBuilder, size, red, green, blue, alpha);
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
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

    private static void addGroundQuad(BufferBuilder bufferBuilder, float size, float red, float green, float blue, float alpha) {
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

}
