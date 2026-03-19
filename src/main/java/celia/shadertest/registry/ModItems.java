package celia.shadertest.registry;

import celia.shadertest.ShaderTest;
import celia.shadertest.item.BlackHoleGeneratorItem;
import celia.shadertest.item.ExplosionStaffItem;
import celia.shadertest.item.SkyLaserEmitterItem;
import net.minecraft.world.item.Item;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, ShaderTest.MODID);

    public static final RegistryObject<Item> BLACK_HOLE_GENERATOR = ITEMS.register(
            "black_hole_generator",
            () -> new BlackHoleGeneratorItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> SKY_LASER_EMITTER = ITEMS.register(
            "sky_laser_emitter",
            () -> new SkyLaserEmitterItem(new Item.Properties().stacksTo(1))
    );

    public static final RegistryObject<Item> EXPLOSION_STAFF = ITEMS.register(
            "explosion_staff",
            () -> new ExplosionStaffItem(new Item.Properties().stacksTo(1))
    );

    private ModItems() {
    }

    public static void register(IEventBus eventBus) {
        ITEMS.register(eventBus);
    }
}
