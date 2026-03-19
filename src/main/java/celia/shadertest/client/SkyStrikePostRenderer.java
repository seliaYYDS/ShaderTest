package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.entity.SkyLaserTargetEntity;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.List;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SkyStrikePostRenderer {
    private static final double EFFECT_RADIUS = 112.0D;
    private static final double QUERY_RADIUS = 144.0D;
    private static final double CLOSE_RANGE = 22.0D;
    private static final int STATE_GRACE_TICKS = 6;
    private static final float RADAR_BLEND_SPEED = 0.16F;
    private static final float RADAR_ACTIVE_STRENGTH = 0.74F;

    private static TextureTarget sceneCopyTarget;
    private static ActivePostState activeState;
    private static float radarStrength;

    private SkyStrikePostRenderer() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void renderPostEffect(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            activeState = null;
            radarStrength = 0.0F;
            return;
        }

        ShaderInstance shader = SkyStrikePostShaderRegistry.getShader();
        if (shader == null) {
            return;
        }

        PostFocus focus = updateFocus(minecraft, event);
        float targetRadarStrength = SkyLaserSkyModeController.isActive() ? RADAR_ACTIVE_STRENGTH : 0.0F;
        radarStrength = Mth.lerp(RADAR_BLEND_SPEED, radarStrength, targetRadarStrength);

        float focusIntensity = focus != null ? focus.intensity() : 0.0F;
        if (focusIntensity <= 0.001F && radarStrength <= 0.001F) {
            return;
        }

        float focusCenterX = focus != null ? focus.centerX() : 0.5F;
        float focusCenterY = focus != null ? focus.centerY() : 0.5F;
        float focusRadius = focus != null ? focus.radius() : 0.28F;

        RenderTarget mainTarget = minecraft.getMainRenderTarget();
        ensureSceneCopyTarget(mainTarget);
        copyColor(mainTarget, sceneCopyTarget);
        mainTarget.bindWrite(false);

        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();

        shader.setSampler("DiffuseSampler", sceneCopyTarget.getColorTextureId());
        if (shader.getUniform("Intensity") != null) {
            shader.getUniform("Intensity").set(focusIntensity);
        }
        if (shader.getUniform("Time") != null) {
            shader.getUniform("Time").set((minecraft.level.getGameTime() + event.getPartialTick()) * 0.05F);
        }
        if (shader.getUniform("StrikeCenter") != null) {
            shader.getUniform("StrikeCenter").set(focusCenterX, focusCenterY);
        }
        if (shader.getUniform("FocusRadius") != null) {
            shader.getUniform("FocusRadius").set(focusRadius);
        }
        if (shader.getUniform("ScreenSize") != null) {
            shader.getUniform("ScreenSize").set((float) mainTarget.width, (float) mainTarget.height);
        }
        if (shader.getUniform("RadarStrength") != null) {
            shader.getUniform("RadarStrength").set(radarStrength);
        }

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        bufferBuilder.vertex(-1.0D, -1.0D, 0.0D).uv(0.0F, 0.0F).endVertex();
        bufferBuilder.vertex(1.0D, -1.0D, 0.0D).uv(1.0F, 0.0F).endVertex();
        bufferBuilder.vertex(1.0D, 1.0D, 0.0D).uv(1.0F, 1.0F).endVertex();
        bufferBuilder.vertex(-1.0D, 1.0D, 0.0D).uv(0.0F, 1.0F).endVertex();
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }

    private static PostFocus updateFocus(Minecraft minecraft, RenderLevelStageEvent event) {
        Vec3 cameraPos = event.getCamera().getPosition();
        float partialTick = event.getPartialTick();
        List<SkyLaserTargetEntity> strikes = minecraft.level.getEntitiesOfClass(
                SkyLaserTargetEntity.class,
                new AABB(cameraPos, cameraPos).inflate(QUERY_RADIUS),
                entity -> entity.isAlive() && entity.getStrikePostAlpha(partialTick) > 0.001F
        );

        CandidateFocus candidate = findBestCandidate(event, cameraPos, partialTick, strikes);
        long gameTime = minecraft.level.getGameTime();

        if (candidate != null) {
            if (activeState == null || activeState.entityId() != candidate.entityId()) {
                activeState = new ActivePostState(candidate.entityId(), candidate.centerX(), candidate.centerY(), candidate.radius(), candidate.intensity(), gameTime);
            } else {
                activeState = new ActivePostState(
                        candidate.entityId(),
                        Mth.lerp(0.28F, activeState.centerX(), candidate.centerX()),
                        Mth.lerp(0.28F, activeState.centerY(), candidate.centerY()),
                        Mth.lerp(0.30F, activeState.radius(), candidate.radius()),
                        Math.max(candidate.intensity(), Mth.lerp(0.34F, activeState.intensity(), candidate.intensity())),
                        gameTime
                );
            }
            return activeState.toFocus();
        }

        if (activeState != null) {
            long age = gameTime - activeState.lastUpdateGameTime();
            if (age <= STATE_GRACE_TICKS) {
                float decay = (float) Math.pow(0.74F, age + partialTick);
                float intensity = activeState.intensity() * decay;
                if (intensity > 0.001F) {
                    return new PostFocus(
                            activeState.centerX(),
                            activeState.centerY(),
                            Mth.lerp(Math.min((age + partialTick) / (float) STATE_GRACE_TICKS, 1.0F), activeState.radius(), activeState.radius() * 0.86F),
                            intensity
                    );
                }
            }
            activeState = null;
        }

        return null;
    }

    private static CandidateFocus findBestCandidate(RenderLevelStageEvent event, Vec3 cameraPos, float partialTick,
                                                    List<SkyLaserTargetEntity> strikes) {
        Quaternionf inverseCameraRotation = new Quaternionf(event.getCamera().rotation()).conjugate();
        CandidateFocus best = null;
        float bestScore = -1.0F;

        for (SkyLaserTargetEntity strike : strikes) {
            float distance = (float) cameraPos.distanceTo(strike.position());
            if (distance > EFFECT_RADIUS) {
                continue;
            }

            float distanceFade = 1.0F - Mth.clamp(distance / (float) EFFECT_RADIUS, 0.0F, 1.0F);
            float postAlpha = strike.getStrikePostAlpha(partialTick);
            float impact = Math.max(strike.getStrikeImpactProgress(partialTick), 0.35F);
            float intensity = (float) Math.pow(distanceFade, 1.25F) * (0.52F + impact * 0.48F) * postAlpha * 2.0F;
            if (distance < CLOSE_RANGE) {
                intensity += (1.0F - distance / (float) CLOSE_RANGE) * 0.35F * postAlpha;
            }
            if (intensity <= 0.001F) {
                continue;
            }

            ScreenPlacement placement = projectToScreen(event, cameraPos, partialTick, strike, inverseCameraRotation, distance, intensity);
            if (placement == null) {
                continue;
            }

            float stickyBonus = activeState != null && activeState.entityId() == strike.getId() ? 0.08F : 0.0F;
            float score = placement.intensity() + stickyBonus;
            if (score <= bestScore) {
                continue;
            }

            float radius = Mth.clamp(0.20F + placement.intensity() * 0.22F + 24.0F / (distance + 18.0F), 0.20F, 0.54F);
            bestScore = score;
            best = new CandidateFocus(strike.getId(), placement.centerX(), placement.centerY(), radius, placement.intensity());
        }

        return best;
    }

    private static ScreenPlacement projectToScreen(RenderLevelStageEvent event, Vec3 cameraPos, float partialTick,
                                                   SkyLaserTargetEntity strike, Quaternionf inverseCameraRotation,
                                                   float distance, float intensity) {
        Vector3f relative = new Vector3f(
                (float) getRenderCoord(strike.xOld, strike.getX(), strike.tickCount, partialTick) - (float) cameraPos.x,
                (float) getRenderCoord(strike.yOld, strike.getY(), strike.tickCount, partialTick) - (float) cameraPos.y,
                (float) getRenderCoord(strike.zOld, strike.getZ(), strike.tickCount, partialTick) - (float) cameraPos.z
        );
        inverseCameraRotation.transform(relative);

        Vector4f clip = new Vector4f(relative, 1.0F);
        event.getProjectionMatrix().transform(clip);
        if (Math.abs(clip.w) > 0.0001F) {
            float invW = 1.0F / clip.w;
            float ndcX = clip.x * invW;
            float ndcY = clip.y * invW;
            float offscreenX = Math.max(Math.abs(ndcX) - 1.0F, 0.0F);
            float offscreenY = Math.max(Math.abs(ndcY) - 1.0F, 0.0F);
            float offscreen = Math.max(offscreenX, offscreenY);
            if (offscreen < 0.55F) {
                float edgeFade = 1.0F - Mth.clamp(offscreen / 0.55F, 0.0F, 1.0F);
                float centerX = Mth.clamp(ndcX * 0.5F + 0.5F, 0.04F, 0.96F);
                float centerY = Mth.clamp(0.5F - ndcY * 0.5F, 0.04F, 0.96F);
                return new ScreenPlacement(centerX, centerY, intensity * edgeFade);
            }
        }

        if (distance > CLOSE_RANGE) {
            return null;
        }

        return new ScreenPlacement(0.5F, 0.5F, intensity * 0.70F);
    }

    private static double getRenderCoord(double oldCoord, double currentCoord, int tickCount, float partialTick) {
        return tickCount <= 1 ? currentCoord : Mth.lerp(partialTick, oldCoord, currentCoord);
    }

    private static void ensureSceneCopyTarget(RenderTarget mainTarget) {
        if (sceneCopyTarget == null) {
            sceneCopyTarget = new TextureTarget(mainTarget.width, mainTarget.height, false, Minecraft.ON_OSX);
            sceneCopyTarget.setFilterMode(9729);
        } else if (sceneCopyTarget.width != mainTarget.width || sceneCopyTarget.height != mainTarget.height) {
            sceneCopyTarget.resize(mainTarget.width, mainTarget.height, Minecraft.ON_OSX);
            sceneCopyTarget.setFilterMode(9729);
        }
    }

    private static void copyColor(RenderTarget source, RenderTarget target) {
        RenderSystem.assertOnRenderThreadOrInit();
        GlStateManager._glBindFramebuffer(36008, source.frameBufferId);
        GlStateManager._glBindFramebuffer(36009, target.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, source.width, source.height, 0, 0, target.width, target.height, 16384, 9728);
        GlStateManager._glBindFramebuffer(36160, 0);
    }

    private record ScreenPlacement(float centerX, float centerY, float intensity) {
    }

    private record CandidateFocus(int entityId, float centerX, float centerY, float radius, float intensity) {
    }

    private record PostFocus(float centerX, float centerY, float radius, float intensity) {
    }

    private record ActivePostState(int entityId, float centerX, float centerY, float radius, float intensity,
                                   long lastUpdateGameTime) {
        private PostFocus toFocus() {
            return new PostFocus(centerX, centerY, radius, intensity);
        }
    }
}
