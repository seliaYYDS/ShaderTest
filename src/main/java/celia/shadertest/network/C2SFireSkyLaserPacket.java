package celia.shadertest.network;

import celia.shadertest.item.SkyLaserEmitterItem;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public record C2SFireSkyLaserPacket(InteractionHand hand, double x, double z) {
    public static void encode(C2SFireSkyLaserPacket packet, FriendlyByteBuf buffer) {
        buffer.writeEnum(packet.hand());
        buffer.writeDouble(packet.x());
        buffer.writeDouble(packet.z());
    }

    public static C2SFireSkyLaserPacket decode(FriendlyByteBuf buffer) {
        return new C2SFireSkyLaserPacket(
                buffer.readEnum(InteractionHand.class),
                buffer.readDouble(),
                buffer.readDouble()
        );
    }

    public static void handle(C2SFireSkyLaserPacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null || !SkyLaserEmitterItem.isEmitter(player.getItemInHand(packet.hand()))) {
                return;
            }

            double startY = player.level().getMaxBuildHeight() + 32.0D;
            double endY = player.level().getMinBuildHeight() - 32.0D;
            Vec3 start = new Vec3(packet.x(), startY, packet.z());
            Vec3 end = new Vec3(packet.x(), endY, packet.z());
            BlockHitResult hitResult = player.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hitResult.getType() != HitResult.Type.BLOCK) {
                return;
            }

            SkyLaserEmitterItem.summonSkyLaser(player.level(), player, packet.hand(), hitResult);
        });
        context.setPacketHandled(true);
    }
}
