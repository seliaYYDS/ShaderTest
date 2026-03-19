package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.entity.BlackHoleEntity;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class BlackHoleWorldRenderer {
    private static final int LATITUDE_SEGMENTS = 40;
    private static final int LONGITUDE_SEGMENTS = 80;
    private static final double QUERY_RANGE = 160.0D;
    private static final float RANDOM_TILT_RANGE = (float) Math.toRadians(20.0);
    private static final Quaternionf BASE_DISK_ROTATION = new Quaternionf()
            .rotateZ((float) Math.toRadians(16.0))
            .rotateX((float) Math.toRadians(-28.0));

    private static TextureTarget sceneCopyTarget;
    private static TextureTarget opaqueDepthTarget;

    private BlackHoleWorldRenderer() {
    }

    @SubscribeEvent
    public static void renderBlackHoles(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) {
            captureOpaqueDepth(event);
            return;
        }

        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }

        ShaderInstance shader = BlackHoleRenderType.getShader();
        if (shader == null) {
            return;
        }

        Vec3 cameraPos = event.getCamera().getPosition();
        AABB queryBox = new AABB(cameraPos, cameraPos).inflate(QUERY_RANGE);
        List<BlackHoleEntity> blackHoles = minecraft.level.getEntitiesOfClass(
                BlackHoleEntity.class,
                queryBox,
                entity -> entity.isAlive() && event.getFrustum().isVisible(entity.getBoundingBox().inflate(entity.getVisualRadius() * 2.5F))
        );

        if (blackHoles.isEmpty()) {
            return;
        }
        blackHoles.sort(Comparator.comparingDouble(blackHole -> -cameraPos.distanceToSqr(blackHole.position())));

        if (opaqueDepthTarget == null) {
            return;
        }

        PoseStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushPose();
        modelViewStack.setIdentity();
        modelViewStack.mulPoseMatrix(event.getPoseStack().last().pose());
        RenderSystem.applyModelViewMatrix();

        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        RenderTarget mainTarget = minecraft.getMainRenderTarget();
        ensureSceneCopyTarget(mainTarget);
        for (BlackHoleEntity blackHole : blackHoles) {
            copyColor(mainTarget, sceneCopyTarget);
            mainTarget.bindWrite(false);
            shader.setSampler("DiffuseSampler", sceneCopyTarget.getColorTextureId());
            shader.setSampler("DepthSampler", opaqueDepthTarget.getDepthTextureId());
            renderBlackHole(shader, blackHole, cameraPos, event.getPartialTick());
        }

        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        modelViewStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static void captureOpaqueDepth(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }

        RenderTarget mainTarget = minecraft.getMainRenderTarget();
        ensureOpaqueDepthTarget(mainTarget);
        copyDepth(mainTarget, opaqueDepthTarget);
        mainTarget.bindWrite(false);
    }

    private static void renderBlackHole(ShaderInstance shader, BlackHoleEntity blackHole, Vec3 cameraPos, float partialTick) {
        PoseStack poseStack = RenderSystem.getModelViewStack();
        poseStack.pushPose();

        double x = Mth.lerp(partialTick, blackHole.xOld, blackHole.getX()) - cameraPos.x;
        double y = Mth.lerp(partialTick, blackHole.yOld, blackHole.getY()) - cameraPos.y;
        double z = Mth.lerp(partialTick, blackHole.zOld, blackHole.getZ()) - cameraPos.z;

        float age = blackHole.tickCount + partialTick;
        float fadeIn = Mth.clamp(age / 10.0F, 0.0F, 1.0F);
        float fadeOut = 1.0F - Mth.clamp((age - (BlackHoleEntity.LIFETIME_TICKS - 30.0F)) / 30.0F, 0.0F, 1.0F);
        float scale = blackHole.getVisualRadius() * fadeIn * fadeOut;
        if (scale <= 0.001F) {
            poseStack.popPose();
            RenderSystem.applyModelViewMatrix();
            return;
        }

        Vector3f cameraObjectSpace = new Vector3f((float) -x, (float) -y, (float) -z);
        Quaternionf diskRotation = getDiskRotation(blackHole);
        new Quaternionf(diskRotation).conjugate().transform(cameraObjectSpace);
        cameraObjectSpace.div(scale);

        poseStack.translate(x, y, z);
        poseStack.mulPose(diskRotation);
        poseStack.scale(scale, scale, scale);
        RenderSystem.applyModelViewMatrix();

        if (shader.getUniform("CameraPos") != null) {
            shader.getUniform("CameraPos").set(cameraObjectSpace.x, cameraObjectSpace.y, cameraObjectSpace.z);
        }
        if (shader.getUniform("Time") != null && Minecraft.getInstance().level != null) {
            shader.getUniform("Time").set((Minecraft.getInstance().level.getGameTime() + partialTick) * 0.04F);
        }

        BufferBuilder bufferBuilder = Tesselator.getInstance().getBuilder();
        bufferBuilder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        addSphere(bufferBuilder);
        if (cameraObjectSpace.lengthSquared() > 1.05F) {
            RenderSystem.enableCull();
        } else {
            RenderSystem.disableCull();
        }
        RenderSystem.setShader(() -> shader);
        BufferUploader.drawWithShader(bufferBuilder.end());

        poseStack.popPose();
        RenderSystem.applyModelViewMatrix();
    }

    private static Quaternionf getDiskRotation(BlackHoleEntity blackHole) {
        UUID uuid = blackHole.getUUID();
        float spin = getRandomAngle(uuid, 0x1F123BB5L);
        float tiltX = Mth.lerp(getRandomUnit(uuid, 0x52A4D17EL), -RANDOM_TILT_RANGE, RANDOM_TILT_RANGE);
        float tiltZ = Mth.lerp(getRandomUnit(uuid, 0x7C3F91D2L), -RANDOM_TILT_RANGE, RANDOM_TILT_RANGE);
        return new Quaternionf(BASE_DISK_ROTATION)
                .rotateY(spin)
                .rotateX(tiltX)
                .rotateZ(tiltZ);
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

    private static void addSphere(BufferBuilder bufferBuilder) {
        for (int lat = 0; lat < LATITUDE_SEGMENTS; lat++) {
            float v0 = (float) lat / LATITUDE_SEGMENTS;
            float v1 = (float) (lat + 1) / LATITUDE_SEGMENTS;
            float theta0 = (v0 - 0.5F) * Mth.PI;
            float theta1 = (v1 - 0.5F) * Mth.PI;

            for (int lon = 0; lon < LONGITUDE_SEGMENTS; lon++) {
                float u0 = (float) lon / LONGITUDE_SEGMENTS;
                float u1 = (float) (lon + 1) / LONGITUDE_SEGMENTS;
                float phi0 = u0 * Mth.TWO_PI;
                float phi1 = u1 * Mth.TWO_PI;

                addTriangle(bufferBuilder, theta0, phi0, theta1, phi0, theta1, phi1);
                addTriangle(bufferBuilder, theta0, phi0, theta1, phi1, theta0, phi1);
            }
        }
    }

    private static void addTriangle(BufferBuilder bufferBuilder, float thetaA, float phiA, float thetaB, float phiB, float thetaC, float phiC) {
        addVertex(bufferBuilder, thetaA, phiA);
        addVertex(bufferBuilder, thetaB, phiB);
        addVertex(bufferBuilder, thetaC, phiC);
    }

    private static void addVertex(BufferBuilder bufferBuilder, float theta, float phi) {
        float cosTheta = Mth.cos(theta);
        float x = cosTheta * Mth.cos(phi);
        float y = Mth.sin(theta);
        float z = cosTheta * Mth.sin(phi);
        bufferBuilder.vertex(x, y, z).color(255, 255, 255, 255).endVertex();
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

    private static void ensureOpaqueDepthTarget(RenderTarget mainTarget) {
        if (opaqueDepthTarget == null) {
            opaqueDepthTarget = new TextureTarget(mainTarget.width, mainTarget.height, true, Minecraft.ON_OSX);
            opaqueDepthTarget.setFilterMode(9728);
        } else if (opaqueDepthTarget.width != mainTarget.width || opaqueDepthTarget.height != mainTarget.height) {
            opaqueDepthTarget.resize(mainTarget.width, mainTarget.height, Minecraft.ON_OSX);
            opaqueDepthTarget.setFilterMode(9728);
        }
    }

    private static void copyColor(RenderTarget source, RenderTarget target) {
        RenderSystem.assertOnRenderThreadOrInit();
        GlStateManager._glBindFramebuffer(36008, source.frameBufferId);
        GlStateManager._glBindFramebuffer(36009, target.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, source.width, source.height, 0, 0, target.width, target.height, 16384, 9728);
        GlStateManager._glBindFramebuffer(36160, 0);
    }

    private static void copyDepth(RenderTarget source, RenderTarget target) {
        RenderSystem.assertOnRenderThreadOrInit();
        GlStateManager._glBindFramebuffer(36008, source.frameBufferId);
        GlStateManager._glBindFramebuffer(36009, target.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, source.width, source.height, 0, 0, target.width, target.height, 256, 9728);
        GlStateManager._glBindFramebuffer(36160, 0);
    }
}
