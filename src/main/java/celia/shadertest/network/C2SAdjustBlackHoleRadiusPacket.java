package celia.shadertest.network;

import celia.shadertest.item.BlackHoleGeneratorItem;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record C2SAdjustBlackHoleRadiusPacket(InteractionHand hand, int step) {
    public static void encode(C2SAdjustBlackHoleRadiusPacket packet, FriendlyByteBuf buffer) {
        buffer.writeEnum(packet.hand());
        buffer.writeVarInt(packet.step());
    }

    public static C2SAdjustBlackHoleRadiusPacket decode(FriendlyByteBuf buffer) {
        return new C2SAdjustBlackHoleRadiusPacket(buffer.readEnum(InteractionHand.class), buffer.readVarInt());
    }

    public static void handle(C2SAdjustBlackHoleRadiusPacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null || !player.isShiftKeyDown()) {
                return;
            }

            int normalizedStep = Integer.signum(packet.step());
            if (normalizedStep == 0) {
                return;
            }

            ItemStack stack = player.getItemInHand(packet.hand());
            if (!(stack.getItem() instanceof BlackHoleGeneratorItem)) {
                return;
            }

            if (BlackHoleGeneratorItem.adjustRadius(stack, normalizedStep)) {
                player.getInventory().setChanged();
                player.containerMenu.broadcastChanges();
            }
        });
        context.setPacketHandled(true);
    }
}
