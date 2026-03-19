package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.item.BlackHoleGeneratorItem;
import celia.shadertest.item.SkyLaserEmitterItem;
import celia.shadertest.network.C2SAdjustBlackHoleRadiusPacket;
import celia.shadertest.network.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ClientInputEvents {
    private ClientInputEvents() {
    }

    @SubscribeEvent
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || !isShiftModifierHeld(minecraft, player)) {
            return;
        }

        int step = (int) Math.signum(event.getScrollDelta());
        if (step == 0) {
            return;
        }

        if (SkyLaserSkyModeController.isActive() && player instanceof LocalPlayer localPlayer) {
            event.setCanceled(true);
            SkyLaserSkyModeController.adjustHeight(localPlayer, step);
            return;
        }

        InteractionHand hand = getGeneratorHand(player);
        if (hand == null) {
            return;
        }

        event.setCanceled(true);

        ItemStack stack = player.getItemInHand(hand);
        float nextRadius = BlackHoleGeneratorItem.getAdjustedRadius(BlackHoleGeneratorItem.getConfiguredRadius(stack), step);
        player.displayClientMessage(Component.literal("Radius: " + BlackHoleGeneratorItem.formatRadius(nextRadius)), true);
        ModNetwork.CHANNEL.sendToServer(new C2SAdjustBlackHoleRadiusPacket(hand, step));
    }

    @SubscribeEvent
    public static void onUseItem(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }

        InteractionHand emitterHand = SkyLaserEmitterItem.getEmitterHand(player);
        if (SkyLaserSkyModeController.isActive()) {
            event.setCanceled(true);

            if (event.getHand() != SkyLaserSkyModeController.getActiveHand()) {
                event.setSwingHand(false);
                return;
            }

            if (isShiftModifierHeld(minecraft, player)) {
                event.setSwingHand(false);
                SkyLaserSkyModeController.exit(minecraft, true);
                return;
            }

            event.setSwingHand(SkyLaserSkyModeController.tryFire(minecraft));
            return;
        }

        if (!isShiftModifierHeld(minecraft, player) || emitterHand == null || event.getHand() != emitterHand) {
            return;
        }

        event.setCanceled(true);
        event.setSwingHand(false);
        SkyLaserSkyModeController.enter(minecraft, player, emitterHand);
    }

    @SubscribeEvent
    public static void onMovementInputUpdated(MovementInputUpdateEvent event) {
        SkyLaserSkyModeController.suppressPlayerMovement(event);
    }

    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (SkyLaserSkyModeController.isActive()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGuiOverlay(RenderGuiOverlayEvent.Pre event) {
        if (!SkyLaserSkyModeController.isActive()) {
            return;
        }
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            SkyLaserSkyModeController.tick(Minecraft.getInstance());
        }
    }

    private static InteractionHand getGeneratorHand(Player player) {
        if (player.getMainHandItem().getItem() instanceof BlackHoleGeneratorItem) {
            return InteractionHand.MAIN_HAND;
        }
        if (player.getOffhandItem().getItem() instanceof BlackHoleGeneratorItem) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    private static boolean isShiftModifierHeld(Minecraft minecraft, Player player) {
        return minecraft.options.keyShift.isDown() || player.isShiftKeyDown();
    }
}
