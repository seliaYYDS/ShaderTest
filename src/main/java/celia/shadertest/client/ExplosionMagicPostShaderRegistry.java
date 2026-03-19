package celia.shadertest.client;

import net.minecraft.client.renderer.ShaderInstance;
import org.jetbrains.annotations.Nullable;

public final class ExplosionMagicPostShaderRegistry {
    @Nullable
    private static ShaderInstance shader;

    private ExplosionMagicPostShaderRegistry() {
    }

    public static void setShader(@Nullable ShaderInstance shaderInstance) {
        shader = shaderInstance;
    }

    @Nullable
    public static ShaderInstance getShader() {
        return shader;
    }
}
