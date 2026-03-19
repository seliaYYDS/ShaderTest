package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SkyModeOutlineRenderer {
    private static final double QUERY_RANGE_XZ = 224.0D;
    private static final double BOX_INFLATE_XZ = 0.18D;
    private static final double BOX_INFLATE_Y = 0.10D;
    private static final float CORNER_PIXEL_LENGTH = 12.0F;
    private static final int CORNER_THICKNESS = 2;
    private static final float SCREEN_MARGIN = 0.985F;
    private static final float OFFSCREEN_TOLERANCE = 4.0F;
    private static final float MIN_RECT_PIXELS = 14.0F;
    private static final float CENTER_FALLBACK_SIZE = 18.0F;
    private static final int MAX_OVERHEAD_BLOCKS = 5;
    private static final int MAX_HUD_LINES = 9;
    private static final int HUD_TEXT_COLOR = 0xFFB8FFD0;
    private static final int HUD_ACCENT_COLOR = 0xFF69FFC5;
    private static final int CROSSHAIR_GREEN = 0xD060FFB8;
    private static final int CROSSHAIR_RED = 0xD0FF5A5A;
    private static final int CROSSHAIR_GRAY = 0xC09AA3AD;
    private static final float SCREEN_X_SIGN = -1.0F;

    @Nullable
    private static Vec3 cachedCameraPos;
    @Nullable
    private static Matrix4f cachedViewProjectionMatrix;
    @Nullable
    private static Vector3f cachedCameraRight;
    @Nullable
    private static Vector3f cachedCameraUp;
    @Nullable
    private static Vector3f cachedCameraForward;
    @Nullable
    private static Quaternionf cachedInverseCameraRotation;
    private static final List<String> debugLines = new ArrayList<>();
    private static int debugCandidateCount;
    private static int debugRenderedCount;
    private static int debugFailedCount;
    private static int debugCapturedFrame;
    private static boolean debugCapturedThisFrame;

    private SkyModeOutlineRenderer() {
    }

    @SubscribeEvent
    public static void captureFrameState(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || !SkyLaserSkyModeController.isActive()) {
            if (!SkyLaserSkyModeController.isActive()) {
                clearCache();
            }
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            clearCache();
            return;
        }

        cachedCameraPos = event.getCamera().getPosition();
        cachedViewProjectionMatrix = new Matrix4f(event.getProjectionMatrix())
                .mul(event.getPoseStack().last().pose());
        Quaternionf cameraRotation = new Quaternionf(event.getCamera().rotation());
        cachedCameraRight = new Vector3f(1.0F, 0.0F, 0.0F).rotate(cameraRotation);
        cachedCameraUp = new Vector3f(0.0F, 1.0F, 0.0F).rotate(cameraRotation);
        cachedCameraForward = new Vector3f(0.0F, 0.0F, -1.0F).rotate(cameraRotation);
        cachedInverseCameraRotation = cameraRotation.conjugate(new Quaternionf());
        debugCapturedThisFrame = true;
        debugCapturedFrame = minecraft.player.tickCount;
    }

    @SubscribeEvent
    public static void renderEntityOutlines(RenderGuiEvent.Post event) {
        if (!SkyLaserSkyModeController.isActive()) {
            clearCache();
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (minecraft.level == null || player == null) {
            return;
        }

        int guiWidth = event.getWindow().getGuiScaledWidth();
        int guiHeight = event.getWindow().getGuiScaledHeight();
        if (guiWidth <= 0 || guiHeight <= 0) {
            return;
        }
        GuiGraphics guiGraphics = event.getGuiGraphics();
        if (cachedCameraPos == null || cachedViewProjectionMatrix == null
                || cachedCameraRight == null || cachedCameraUp == null || cachedCameraForward == null
                || cachedInverseCameraRotation == null) {
            beginHudFrame(0, player.tickCount);
            drawOrbitalCrosshair(guiGraphics, guiWidth, guiHeight, player.tickCount, event.getPartialTick());
            drawHudOverlay(guiGraphics, player.tickCount);
            return;
        }

        List<LivingEntity> entities = minecraft.level.getEntitiesOfClass(
                LivingEntity.class,
                new AABB(
                        cachedCameraPos.x - QUERY_RANGE_XZ,
                        minecraft.level.getMinBuildHeight(),
                        cachedCameraPos.z - QUERY_RANGE_XZ,
                        cachedCameraPos.x + QUERY_RANGE_XZ,
                        minecraft.level.getMaxBuildHeight(),
                        cachedCameraPos.z + QUERY_RANGE_XZ
                ),
                entity -> shouldRender(entity, player)
        );
        float partialTick = event.getPartialTick();
        beginHudFrame(entities.size(), player.tickCount);
        if (entities.isEmpty()) {
            drawOrbitalCrosshair(guiGraphics, guiWidth, guiHeight, player.tickCount, event.getPartialTick());
            drawHudOverlay(guiGraphics, player.tickCount);
            return;
        }
        for (LivingEntity entity : entities) {
            OutlineColor color = getOutlineColor(entity, player);
            if (color == null) {
                continue;
            }

            AABB box = getInterpolatedBoundingBox(entity, partialTick).inflate(BOX_INFLATE_XZ, BOX_INFLATE_Y, BOX_INFLATE_XZ);
            if (hasTooMuchOverheadCover(minecraft.level, box, cachedCameraPos)) {
                debugFailedCount++;
                continue;
            }
            ProjectionResult result = projectBoundingBox(box, guiWidth, guiHeight);
            if (result.rect() == null) {
                debugFailedCount++;
                continue;
            }

            debugRenderedCount++;
            float distanceAlpha = getDistanceAlpha(box, cachedCameraPos);
            drawCornerFrame(guiGraphics, result.rect(), color.withAlphaScale(distanceAlpha).toArgb());
        }
        drawOrbitalCrosshair(guiGraphics, guiWidth, guiHeight, player.tickCount, event.getPartialTick());
        drawHudOverlay(guiGraphics, player.tickCount);
    }

    private static void clearCache() {
        cachedCameraPos = null;
        cachedViewProjectionMatrix = null;
        cachedCameraRight = null;
        cachedCameraUp = null;
        cachedCameraForward = null;
        cachedInverseCameraRotation = null;
        debugLines.clear();
        debugCapturedThisFrame = false;
    }

    private static boolean shouldRender(LivingEntity entity, Player localPlayer) {
        return entity.isAlive()
                && !entity.isSpectator()
                && getOutlineColor(entity, localPlayer) != null;
    }

    private static AABB getInterpolatedBoundingBox(LivingEntity entity, float partialTick) {
        if (entity.tickCount <= 1) {
            return entity.getBoundingBox();
        }

        double x = Mth.lerp(partialTick, entity.xOld, entity.getX());
        double y = Mth.lerp(partialTick, entity.yOld, entity.getY());
        double z = Mth.lerp(partialTick, entity.zOld, entity.getZ());
        return entity.getBoundingBox().move(x - entity.getX(), y - entity.getY(), z - entity.getZ());
    }

    @Nullable
    private static ProjectionResult projectBoundingBox(AABB box, int guiWidth, int guiHeight) {
        if (cachedCameraPos == null || cachedInverseCameraRotation == null) {
            return new ProjectionResult(null, "no_view_projection", 0, 0, false);
        }

        double minX = box.minX;
        double minY = box.minY;
        double minZ = box.minZ;
        double maxX = box.maxX;
        double maxZ = box.maxZ;
        double anchorY = minY + 0.05D;
        double centerX = (minX + maxX) * 0.5D;
        double centerZ = (minZ + maxZ) * 0.5D;
        double[][] corners = {
                {minX, anchorY, minZ}, {minX, anchorY, maxZ},
                {maxX, anchorY, minZ}, {maxX, anchorY, maxZ}
        };
        double[][] extraPoints = {
                {centerX, anchorY, centerZ},
                {minX, anchorY, centerZ}, {maxX, anchorY, centerZ},
                {centerX, anchorY, minZ}, {centerX, anchorY, maxZ}
        };

        float minScreenX = Float.POSITIVE_INFINITY;
        float minScreenY = Float.POSITIVE_INFINITY;
        float maxScreenX = Float.NEGATIVE_INFINITY;
        float maxScreenY = Float.NEGATIVE_INFINITY;
        int visibleCount = 0;
        int cornerVisibleCount = 0;
        int extraVisibleCount = 0;

        for (double[] corner : corners) {
            float[] projected = projectToNdc(corner[0], corner[1], corner[2], guiWidth, guiHeight);
            if (projected == null) {
                continue;
            }
            visibleCount++;
            cornerVisibleCount++;
            minScreenX = Math.min(minScreenX, projected[0]);
            minScreenY = Math.min(minScreenY, projected[1]);
            maxScreenX = Math.max(maxScreenX, projected[0]);
            maxScreenY = Math.max(maxScreenY, projected[1]);
        }

        if (visibleCount == 0) {
            for (double[] point : extraPoints) {
                float[] projected = projectToNdc(point[0], point[1], point[2], guiWidth, guiHeight);
                if (projected == null) {
                    continue;
                }
                visibleCount++;
                extraVisibleCount++;
                minScreenX = Math.min(minScreenX, projected[0]);
                minScreenY = Math.min(minScreenY, projected[1]);
                maxScreenX = Math.max(maxScreenX, projected[0]);
                maxScreenY = Math.max(maxScreenY, projected[1]);
            }
        } else {
            for (double[] point : extraPoints) {
                float[] projected = projectToNdc(point[0], point[1], point[2], guiWidth, guiHeight);
                if (projected == null) {
                    continue;
                }
                extraVisibleCount++;
                minScreenX = Math.min(minScreenX, projected[0]);
                minScreenY = Math.min(minScreenY, projected[1]);
                maxScreenX = Math.max(maxScreenX, projected[0]);
                maxScreenY = Math.max(maxScreenY, projected[1]);
            }
        }

        if (visibleCount == 0) {
            return new ProjectionResult(null, "no_points_in_front", cornerVisibleCount, extraVisibleCount, false);
        }

        minScreenX = Mth.clamp(minScreenX, -SCREEN_MARGIN, SCREEN_MARGIN);
        maxScreenX = Mth.clamp(maxScreenX, -SCREEN_MARGIN, SCREEN_MARGIN);
        minScreenY = Mth.clamp(minScreenY, -SCREEN_MARGIN, SCREEN_MARGIN);
        maxScreenY = Mth.clamp(maxScreenY, -SCREEN_MARGIN, SCREEN_MARGIN);
        float minPixelX = (minScreenX * 0.5F + 0.5F) * guiWidth;
        float maxPixelX = (maxScreenX * 0.5F + 0.5F) * guiWidth;
        float minPixelY = (0.5F - maxScreenY * 0.5F) * guiHeight;
        float maxPixelY = (0.5F - minScreenY * 0.5F) * guiHeight;

        float centerPixelX = (minPixelX + maxPixelX) * 0.5F;
        float centerPixelY = (minPixelY + maxPixelY) * 0.5F;
        float halfWidth = Math.max((maxPixelX - minPixelX) * 0.5F, MIN_RECT_PIXELS * 0.5F);
        float halfHeight = Math.max((maxPixelY - minPixelY) * 0.5F, MIN_RECT_PIXELS * 0.5F);
        boolean fallbackSized = false;
        if (visibleCount <= 2) {
            halfWidth = Math.max(halfWidth, CENTER_FALLBACK_SIZE * 0.5F);
            halfHeight = Math.max(halfHeight, CENTER_FALLBACK_SIZE * 0.5F);
            fallbackSized = true;
        }
        float padding = Mth.clamp(Math.max(halfWidth, halfHeight) * 0.08F + 1.5F, 1.5F, 8.0F);
        halfWidth += padding;
        halfHeight += padding;

        minPixelX = Mth.clamp(centerPixelX - halfWidth, 1.0F, guiWidth - 1.0F);
        maxPixelX = Mth.clamp(centerPixelX + halfWidth, 1.0F, guiWidth - 1.0F);
        minPixelY = Mth.clamp(centerPixelY - halfHeight, 1.0F, guiHeight - 1.0F);
        maxPixelY = Mth.clamp(centerPixelY + halfHeight, 1.0F, guiHeight - 1.0F);
        if (maxPixelX - minPixelX <= CORNER_THICKNESS || maxPixelY - minPixelY <= CORNER_THICKNESS) {
            return new ProjectionResult(null, "rect_collapsed_after_clamp", cornerVisibleCount, extraVisibleCount, fallbackSized);
        }

        return new ProjectionResult(new ScreenRect(
                minPixelX,
                minPixelY,
                maxPixelX,
                maxPixelY
        ), fallbackSized ? "ok_fallback" : "ok", cornerVisibleCount, extraVisibleCount, fallbackSized);
    }

    @Nullable
    private static float[] projectToNdc(double x, double y, double z, int guiWidth, int guiHeight) {
        if (cachedCameraPos == null || cachedInverseCameraRotation == null) {
            return null;
        }

        Vector3f relative = new Vector3f(
                (float) (x - cachedCameraPos.x),
                0.0F,
                (float) (z - cachedCameraPos.z)
        );
        cachedInverseCameraRotation.transform(relative);
        float cameraX = relative.x;
        float cameraY = relative.y;
        float cameraZ = Math.abs((float) (cachedCameraPos.y - y));
        if (!Float.isFinite(cameraX) || !Float.isFinite(cameraY) || !Float.isFinite(cameraZ) || cameraZ <= 0.05F) {
            return null;
        }
        float aspect = Math.max(guiWidth / (float) Math.max(guiHeight, 1), 0.001F);
        Number fovOption = (Number) Minecraft.getInstance().options.fov().get();
        float fovDegrees = Math.max(1.0F, fovOption.floatValue());
        float tanHalfFov = (float) Math.tan(Math.toRadians(fovDegrees * 0.5F));
        if (!Float.isFinite(tanHalfFov) || tanHalfFov <= 1.0E-4F) {
            return null;
        }
        float ndcX = SCREEN_X_SIGN * cameraX / (cameraZ * tanHalfFov * aspect);
        float ndcY = cameraY / (cameraZ * tanHalfFov);
        if (!Float.isFinite(ndcX) || !Float.isFinite(ndcY)
                || Math.abs(ndcX) > OFFSCREEN_TOLERANCE || Math.abs(ndcY) > OFFSCREEN_TOLERANCE) {
            return null;
        }

        return new float[]{ndcX, ndcY};
    }

    private static boolean hasTooMuchOverheadCover(Level level, AABB box, Vec3 cameraPos) {
        if (cameraPos == null || cameraPos.y <= box.minY) {
            return false;
        }

        int blockX = Mth.floor((box.minX + box.maxX) * 0.5D);
        int blockZ = Mth.floor((box.minZ + box.maxZ) * 0.5D);
        int startY = Mth.floor(box.minY + 0.05D);
        int endY = Mth.floor(cameraPos.y);
        if (endY <= startY) {
            return false;
        }

        int solidCount = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int y = startY; y <= endY; y++) {
            cursor.set(blockX, y, blockZ);
            BlockState state = level.getBlockState(cursor);
            if (state.isAir() || state.getCollisionShape(level, cursor).isEmpty()) {
                continue;
            }
            solidCount++;
            if (solidCount > MAX_OVERHEAD_BLOCKS) {
                return true;
            }
        }
        return false;
    }

    private static float getDistanceAlpha(AABB box, Vec3 cameraPos) {
        if (cameraPos == null) {
            return 1.0F;
        }

        double centerX = (box.minX + box.maxX) * 0.5D;
        double centerZ = (box.minZ + box.maxZ) * 0.5D;
        float distance = (float) cameraPos.distanceTo(new Vec3(centerX, box.minY, centerZ));
        float normalized = Mth.clamp(distance / (float) QUERY_RANGE_XZ, 0.0F, 1.0F);
        return Mth.lerp(normalized * normalized, 1.0F, 0.28F);
    }

    private static void drawCornerFrame(GuiGraphics guiGraphics, ScreenRect rect, int color) {
        int left = Mth.floor(rect.minX());
        int right = Mth.ceil(rect.maxX());
        int top = Mth.floor(rect.minY());
        int bottom = Mth.ceil(rect.maxY());
        int width = Math.max(1, right - left);
        int height = Math.max(1, bottom - top);
        int horizontal = Math.max(CORNER_THICKNESS + 2, Math.min(Mth.floor(CORNER_PIXEL_LENGTH), Math.round(width * 0.42F)));
        int vertical = Math.max(CORNER_THICKNESS + 2, Math.min(Mth.floor(CORNER_PIXEL_LENGTH), Math.round(height * 0.42F)));

        fill(guiGraphics, left, top, left + horizontal, top + CORNER_THICKNESS, color);
        fill(guiGraphics, left, top, left + CORNER_THICKNESS, top + vertical, color);

        fill(guiGraphics, right - horizontal, top, right, top + CORNER_THICKNESS, color);
        fill(guiGraphics, right - CORNER_THICKNESS, top, right, top + vertical, color);

        fill(guiGraphics, left, bottom - CORNER_THICKNESS, left + horizontal, bottom, color);
        fill(guiGraphics, left, bottom - vertical, left + CORNER_THICKNESS, bottom, color);

        fill(guiGraphics, right - horizontal, bottom - CORNER_THICKNESS, right, bottom, color);
        fill(guiGraphics, right - CORNER_THICKNESS, bottom - vertical, right, bottom, color);
    }

    private static void drawOrbitalCrosshair(GuiGraphics guiGraphics, int guiWidth, int guiHeight, int tickCount, float partialTick) {
        int centerX = guiWidth / 2;
        int centerY = guiHeight / 2;
        float pulse = 0.85F + 0.15F * Mth.sin((tickCount + partialTick) * 0.16F);
        SkyLaserSkyModeController.CrosshairState state = SkyLaserSkyModeController.getCrosshairState(Minecraft.getInstance());
        int baseColor = switch (state) {
            case RED -> CROSSHAIR_RED;
            case GREEN -> CROSSHAIR_GREEN;
            case GRAY -> CROSSHAIR_GRAY;
        };
        int color = scaleAlpha(baseColor, pulse);
        int outer = 8;

        fill(guiGraphics, centerX - outer, centerY - outer, centerX + outer, centerY - outer + 1, color);
        fill(guiGraphics, centerX - outer, centerY + outer - 1, centerX + outer, centerY + outer, color);
        fill(guiGraphics, centerX - outer, centerY - outer, centerX - outer + 1, centerY + outer, color);
        fill(guiGraphics, centerX + outer - 1, centerY - outer, centerX + outer, centerY + outer, color);
        fill(guiGraphics, centerX - 1, centerY - 1, centerX + 1, centerY + 1, color);
    }

    private static void fill(GuiGraphics guiGraphics, int minX, int minY, int maxX, int maxY, int color) {
        if (maxX <= minX || maxY <= minY) {
            return;
        }
        guiGraphics.fill(minX, minY, maxX, maxY, color);
    }

    private static int scaleAlpha(int color, float scale) {
        int alpha = (color >>> 24) & 0xFF;
        int scaledAlpha = Mth.clamp(Math.round(alpha * scale), 0, 255);
        return (color & 0x00FFFFFF) | (scaledAlpha << 24);
    }

    private static void beginHudFrame(int candidates, int tickCount) {
        debugLines.clear();
        debugCandidateCount = candidates;
        debugRenderedCount = 0;
        debugFailedCount = 0;
        Vec3 camera = cachedCameraPos != null ? cachedCameraPos : Vec3.ZERO;
        debugLines.add("SKY-LINK / ORBITAL VIEW");
        debugLines.add(String.format("CAM  X:%6.1f  Y:%6.1f  Z:%6.1f", camera.x, camera.y, camera.z));
        debugLines.add(String.format("ALT  %6.1fm   TICK %d", camera.y, tickCount));
        debugLines.add(String.format("TRACK  %d/%d   MASK %d", debugRenderedCount, candidates, debugFailedCount));
        debugLines.add(String.format("GRID %.0fm  FOV %.0f DEG", QUERY_RANGE_XZ, ((Number) Minecraft.getInstance().options.fov().get()).floatValue()));
        debugLines.add("UPLINK STABLE  //  TARGET FILTER ACTIVE");
    }

    private static void drawHudOverlay(GuiGraphics guiGraphics, int tickCount) {
        if (debugLines.isEmpty()) {
            beginHudFrame(0, tickCount);
        }
        if (debugLines.size() >= 4) {
            debugLines.set(3, String.format("TRACK  %d/%d   MASK %d", debugRenderedCount, debugCandidateCount, debugFailedCount));
        }
        int y = 8;
        for (int i = 0; i < debugLines.size() && i < MAX_HUD_LINES; i++) {
            int color = i == 0 ? HUD_ACCENT_COLOR : HUD_TEXT_COLOR;
            guiGraphics.drawString(Minecraft.getInstance().font, debugLines.get(i), 8, y, color, true);
            y += 10;
        }
        debugCapturedThisFrame = false;
    }

    @Nullable
    private static OutlineColor getOutlineColor(LivingEntity entity, Player localPlayer) {
        if (entity == localPlayer) {
            return new OutlineColor(0.25F, 1.00F, 0.35F, 1.00F);
        }
        if (entity instanceof Player) {
            return null;
        }
        if (entity instanceof Enemy) {
            return new OutlineColor(1.00F, 0.20F, 0.20F, 0.98F);
        }
        return new OutlineColor(0.25F, 0.55F, 1.00F, 0.94F);
    }

    private record OutlineColor(float red, float green, float blue, float alpha) {
        private OutlineColor withAlphaScale(float scale) {
            return new OutlineColor(red, green, blue, Mth.clamp(alpha * scale, 0.0F, 1.0F));
        }

        private int toArgb() {
            int r = (int) (Mth.clamp(red, 0.0F, 1.0F) * 255.0F);
            int g = (int) (Mth.clamp(green, 0.0F, 1.0F) * 255.0F);
            int b = (int) (Mth.clamp(blue, 0.0F, 1.0F) * 255.0F);
            int a = (int) (Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);
            return a << 24 | r << 16 | g << 8 | b;
        }
    }

    private record ScreenRect(float minX, float minY, float maxX, float maxY) {
    }

    private record ProjectionResult(@Nullable ScreenRect rect, String reason, int cornerVisibleCount,
                                    int extraVisibleCount, boolean fallbackSized) {
    }
}

