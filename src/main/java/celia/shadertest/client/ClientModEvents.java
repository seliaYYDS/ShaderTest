package celia.shadertest.client;

import celia.shadertest.ShaderTest;
import celia.shadertest.registry.ModEntities;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;

@Mod.EventBusSubscriber(modid = ShaderTest.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientModEvents {
    private ClientModEvents() {
    }

    @SubscribeEvent
    public static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.BLACK_HOLE.get(), BlackHoleRenderer::new);
        event.registerEntityRenderer(ModEntities.SKY_LASER_TARGET.get(), context -> new NoopEntityRenderer<>(context));
        event.registerEntityRenderer(ModEntities.EXPLOSION_MAGIC.get(), context -> new NoopEntityRenderer<>(context));
    }

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) throws IOException {
        ShaderInstance shader = new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath(ShaderTest.MODID, "black_hole") , DefaultVertexFormat.POSITION_COLOR);
        event.registerShader(shader, BlackHoleRenderType::setShader);

        ShaderInstance skyBeamShader = new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath(ShaderTest.MODID, "sky_beam"), DefaultVertexFormat.POSITION_COLOR);
        event.registerShader(skyBeamShader, SkyBeamShaderRegistry::setShader);

        ShaderInstance skyRingShader = new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath(ShaderTest.MODID, "sky_ring"), DefaultVertexFormat.POSITION_COLOR);
        event.registerShader(skyRingShader, SkyRingShaderRegistry::setShader);

        ShaderInstance skyStrikePostShader = new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath(ShaderTest.MODID, "sky_strike_post"), DefaultVertexFormat.POSITION_TEX);
        event.registerShader(skyStrikePostShader, SkyStrikePostShaderRegistry::setShader);

        ShaderInstance explosionMagicCircleShader = new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath(ShaderTest.MODID, "explosion_magic_circle"), DefaultVertexFormat.POSITION_COLOR);
        event.registerShader(explosionMagicCircleShader, ExplosionMagicCircleShaderRegistry::setShader);

        ShaderInstance explosionMagicPostShader = new ShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath(ShaderTest.MODID, "explosion_magic_post"), DefaultVertexFormat.POSITION_TEX);
        event.registerShader(explosionMagicPostShader, ExplosionMagicPostShaderRegistry::setShader);
    }
}
