package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.item.SkyLaserEmitterItem;
import celia.shadertest.network.C2SFireSkyLaserPacket;
import celia.shadertest.network.ModNetwork;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Method;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class SkyLaserSkyModeController {
    private static final float SKY_MODE_YAW = 180.0F;
    private static final double MIN_CAMERA_Y = 100.0D;
    private static final double MAX_CAMERA_Y = 500.0D;
    private static final double CAMERA_HEIGHT_STEP = 5.0D;
    private static final double CAMERA_HEIGHT = 128.0D;
    private static final double MOVE_SPEED = 2.1D;
    private static final double SPRINT_MULTIPLIER = 2.4D;

    private static boolean active;
    private static InteractionHand activeHand = InteractionHand.MAIN_HAND;
    private static CameraType previousCameraType = CameraType.FIRST_PERSON;
    private static float lockedYaw;
    private static float storedYaw;
    private static float storedPitch;
    private static float storedBodyYaw;
    private static float storedHeadYaw;
    private static double fixedY;
    private static Vec3 cameraPos = Vec3.ZERO;
    private static Vec3 previousCameraPos = Vec3.ZERO;
    private static final Method CAMERA_SET_ROTATION = findCameraMethod("setRotation", float.class, float.class);
    private static final Method CAMERA_SET_POSITION = findCameraMethod("setPosition", Vec3.class);

    public enum CrosshairState {
        GRAY,
        GREEN,
        RED
    }

    private SkyLaserSkyModeController() {
    }

    public static boolean isActive() {
        return active;
    }

    public static InteractionHand getActiveHand() {
        return activeHand;
    }

    public static CrosshairState getCrosshairState(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (!active || player == null || minecraft.level == null) {
            return CrosshairState.GRAY;
        }

        if (!SkyLaserEmitterItem.isEmitter(player.getItemInHand(activeHand))
                || player.getCooldowns().isOnCooldown(player.getItemInHand(activeHand).getItem())) {
            return CrosshairState.GRAY;
        }

        BlockHitResult hitResult = pickGround(minecraft, player);
        if (hitResult.getType() != HitResult.Type.BLOCK) {
            return CrosshairState.GRAY;
        }

        Vec3 location = hitResult.getLocation();
        AABB queryBox = new AABB(
                location.x - 3.0D, minecraft.level.getMinBuildHeight(), location.z - 3.0D,
                location.x + 3.0D, minecraft.level.getMaxBuildHeight(), location.z + 3.0D
        );
        boolean aimingAtEntity = !minecraft.level.getEntitiesOfClass(LivingEntity.class, queryBox,
                entity -> entity.isAlive()
                        && entity != player
                        && !entity.isSpectator()
                        && !(entity instanceof Player)
                        && isPointInsideEntityXZ(location, entity.getBoundingBox(), 3.0D)).isEmpty();
        return aimingAtEntity ? CrosshairState.RED : CrosshairState.GREEN;
    }

    public static boolean enter(Minecraft minecraft, LocalPlayer player, InteractionHand hand) {
        if (minecraft.level == null || !SkyLaserEmitterItem.isEmitter(player.getItemInHand(hand))) {
            return false;
        }

        if (active) {
            exit(minecraft, false);
        }

        previousCameraType = minecraft.options.getCameraType();
        storedYaw = player.getYRot();
        storedPitch = player.getXRot();
        storedBodyYaw = player.yBodyRot;
        storedHeadYaw = player.getYHeadRot();
        lockedYaw = SKY_MODE_YAW;
        fixedY = resolveCameraHeight(player);
        activeHand = hand;
        cameraPos = new Vec3(player.getX(), fixedY, player.getZ());
        previousCameraPos = cameraPos;
        active = true;

        minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        lockPlayerRotation(player);
        player.displayClientMessage(Component.translatable("message.shadertest.sky_mode.enter"), true);
        return true;
    }

    public static void exit(Minecraft minecraft, boolean notify) {
        if (!active) {
            return;
        }

        LocalPlayer player = minecraft.player;
        if (player != null) {
            restorePlayerRotation(player);
            if (notify) {
                player.displayClientMessage(Component.translatable("message.shadertest.sky_mode.exit"), true);
            }
        }

        minecraft.options.setCameraType(previousCameraType);
        cameraPos = Vec3.ZERO;
        previousCameraPos = Vec3.ZERO;
        activeHand = InteractionHand.MAIN_HAND;
        active = false;
    }

    public static void tick(Minecraft minecraft) {
        if (!active) {
            return;
        }

        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || !player.isAlive() || !SkyLaserEmitterItem.isEmitter(player.getItemInHand(activeHand))) {
            exit(minecraft, false);
            return;
        }

        lockPlayerRotation(player);
        player.setShiftKeyDown(false);
        if (player.isCrouching()) {
            player.setPose(Pose.STANDING);
        }
        if (!minecraft.isPaused()) {
            updateMovement(minecraft);
        }
    }

    public static void suppressPlayerMovement(MovementInputUpdateEvent event) {
        if (!active || event.getEntity() != Minecraft.getInstance().player) {
            return;
        }

        Input input = event.getInput();
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
        input.shiftKeyDown = false;
    }

    public static boolean tryFire(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (!active || player == null || minecraft.level == null) {
            return false;
        }

        if (!SkyLaserEmitterItem.isEmitter(player.getItemInHand(activeHand))) {
            exit(minecraft, false);
            return false;
        }

        if (player.getCooldowns().isOnCooldown(player.getItemInHand(activeHand).getItem())) {
            return false;
        }

        BlockHitResult hitResult = pickGround(minecraft, player);
        if (hitResult.getType() != HitResult.Type.BLOCK) {
            return false;
        }

        ModNetwork.CHANNEL.sendToServer(new C2SFireSkyLaserPacket(activeHand, hitResult.getLocation().x, hitResult.getLocation().z));
        return true;
    }

    public static boolean adjustHeight(LocalPlayer player, int step) {
        if (!active || step == 0) {
            return false;
        }

        fixedY = Mth.clamp(fixedY + step * CAMERA_HEIGHT_STEP, MIN_CAMERA_Y, MAX_CAMERA_Y);
        cameraPos = new Vec3(cameraPos.x, fixedY, cameraPos.z);
        previousCameraPos = cameraPos;
        if (player != null) {
            player.displayClientMessage(Component.literal("Sky Height: " + (int) fixedY), true);
        }
        return true;
    }

    private static void updateMovement(Minecraft minecraft) {
        previousCameraPos = cameraPos;

        double forwardInput = 0.0D;
        double strafeInput = 0.0D;
        if (minecraft.options.keyUp.isDown()) {
            forwardInput += 1.0D;
        }
        if (minecraft.options.keyDown.isDown()) {
            forwardInput -= 1.0D;
        }
        if (minecraft.options.keyLeft.isDown()) {
            strafeInput -= 1.0D;
        }
        if (minecraft.options.keyRight.isDown()) {
            strafeInput += 1.0D;
        }

        Vec3 movement = getForwardVector().scale(forwardInput).add(getRightVector().scale(strafeInput));
        if (movement.lengthSqr() > 1.0E-6D) {
            double speed = MOVE_SPEED;
            if (minecraft.options.keySprint.isDown()) {
                speed *= SPRINT_MULTIPLIER;
            }
            movement = movement.normalize().scale(speed);
        } else {
            movement = Vec3.ZERO;
        }

        cameraPos = new Vec3(cameraPos.x + movement.x, fixedY, cameraPos.z + movement.z);
    }

    private static void lockPlayerRotation(LocalPlayer player) {
        player.setYRot(storedYaw);
        player.setXRot(storedPitch);
        player.yRotO = storedYaw;
        player.xRotO = storedPitch;
        player.yBodyRot = storedBodyYaw;
        player.yBodyRotO = storedBodyYaw;
        player.setYHeadRot(storedHeadYaw);
        player.yHeadRotO = storedHeadYaw;
    }

    private static void restorePlayerRotation(LocalPlayer player) {
        lockPlayerRotation(player);
    }

    private static double resolveCameraHeight(LocalPlayer player) {
        double desiredY = Math.max(player.getY() + CAMERA_HEIGHT, player.level().getSeaLevel() + 64.0D);
        return Mth.clamp(desiredY, MIN_CAMERA_Y, MAX_CAMERA_Y);
    }

    private static BlockHitResult pickGround(Minecraft minecraft, LocalPlayer player) {
        Vec3 start = cameraPos;
        Vec3 end = new Vec3(start.x, minecraft.level.getMinBuildHeight() - 32.0D, start.z);
        return minecraft.level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
    }

    private static Vec3 getForwardVector() {
        Vec3 forward = Vec3.directionFromRotation(0.0F, lockedYaw);
        return new Vec3(forward.x, 0.0D, forward.z).normalize();
    }

    private static Vec3 getRightVector() {
        Vec3 forward = getForwardVector();
        return new Vec3(-forward.z, 0.0D, forward.x);
    }

    private static boolean isPointInsideEntityXZ(Vec3 point, AABB box, double inflate) {
        return point.x >= box.minX - inflate && point.x <= box.maxX + inflate
                && point.z >= box.minZ - inflate && point.z <= box.maxZ + inflate;
    }

    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (!active || Minecraft.getInstance().player == null) {
            return;
        }

        float partialTick = (float) event.getPartialTick();
        Vec3 renderPos = previousCameraPos.lerp(cameraPos, Mth.clamp(partialTick, 0.0F, 1.0F));
        invokeCameraMethod(CAMERA_SET_ROTATION, event.getCamera(), lockedYaw, 90.0F);
        invokeCameraMethod(CAMERA_SET_POSITION, event.getCamera(), renderPos);
        event.setYaw(lockedYaw);
        event.setPitch(90.0F);
        event.setRoll(0.0F);
    }

    private static Method findCameraMethod(String name, Class<?>... parameterTypes) {
        try {
            Method method = net.minecraft.client.Camera.class.getDeclaredMethod(name, parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException exception) {
            return null;
        }
    }

    private static void invokeCameraMethod(Method method, Object target, Object... args) {
        if (method == null) {
            return;
        }

        try {
            method.invoke(target, args);
        } catch (ReflectiveOperationException ignored) {
        }
    }
}
