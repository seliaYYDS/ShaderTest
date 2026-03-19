package celia.shadertest.registry;

import celia.shadertest.ShaderTest;
import celia.shadertest.entity.BlackHoleEntity;
import celia.shadertest.entity.ExplosionMagicEntity;
import celia.shadertest.entity.SkyLaserTargetEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ShaderTest.MODID);

    public static final RegistryObject<EntityType<BlackHoleEntity>> BLACK_HOLE = ENTITY_TYPES.register(
            "black_hole",
            () -> EntityType.Builder.<BlackHoleEntity>of(BlackHoleEntity::new, MobCategory.MISC)
                    .sized(14.0F, 14.0F)
                    .clientTrackingRange(12)
                    .updateInterval(1)
                    .build(new ResourceLocation(ShaderTest.MODID, "black_hole").toString())
    );

    public static final RegistryObject<EntityType<SkyLaserTargetEntity>> SKY_LASER_TARGET = ENTITY_TYPES.register(
            "sky_laser_target",
            () -> EntityType.Builder.<SkyLaserTargetEntity>of(SkyLaserTargetEntity::new, MobCategory.MISC)
                    .sized(1.0F, 1.0F)
                    .clientTrackingRange(64)
                    .updateInterval(1)
                    .build(new ResourceLocation(ShaderTest.MODID, "sky_laser_target").toString())
    );

    public static final RegistryObject<EntityType<ExplosionMagicEntity>> EXPLOSION_MAGIC = ENTITY_TYPES.register(
            "explosion_magic",
            () -> EntityType.Builder.<ExplosionMagicEntity>of(ExplosionMagicEntity::new, MobCategory.MISC)
                    .sized(2.0F, 2.0F)
                    .clientTrackingRange(96)
                    .updateInterval(1)
                    .build(new ResourceLocation(ShaderTest.MODID, "explosion_magic").toString())
    );

    private ModEntities() {
    }

    public static void register(IEventBus eventBus) {
        ENTITY_TYPES.register(eventBus);
    }
}
