package celia.shadertest.network;

import celia.shadertest.ShaderTest;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class ModNetwork {
    private static final String PROTOCOL_VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(new ResourceLocation(ShaderTest.MODID, "main"))
            .networkProtocolVersion(() -> PROTOCOL_VERSION)
            .clientAcceptedVersions(PROTOCOL_VERSION::equals)
            .serverAcceptedVersions(PROTOCOL_VERSION::equals)
            .simpleChannel();

    private static int nextMessageId;

    private ModNetwork() {
    }

    public static void init() {
        CHANNEL.messageBuilder(C2SAdjustBlackHoleRadiusPacket.class, nextMessageId++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SAdjustBlackHoleRadiusPacket::encode)
                .decoder(C2SAdjustBlackHoleRadiusPacket::decode)
                .consumerMainThread(C2SAdjustBlackHoleRadiusPacket::handle)
                .add();
        CHANNEL.messageBuilder(C2SFireSkyLaserPacket.class, nextMessageId++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SFireSkyLaserPacket::encode)
                .decoder(C2SFireSkyLaserPacket::decode)
                .consumerMainThread(C2SFireSkyLaserPacket::handle)
                .add();
    }
}
