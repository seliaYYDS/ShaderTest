package celia.shadertest.item;

import celia.shadertest.entity.SkyLaserTargetEntity;
import celia.shadertest.registry.ModEntities;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class SkyLaserEmitterItem extends Item {
    private static final double MAX_RANGE = 96.0D;

    public SkyLaserEmitterItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (player.isShiftKeyDown()) {
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }

        HitResult hitResult = player.pick(MAX_RANGE, 1.0F, false);
        if (!(hitResult instanceof BlockHitResult blockHitResult)) {
            return InteractionResultHolder.fail(stack);
        }

        if (!level.isClientSide) {
            summonSkyLaser(level, player, usedHand, blockHitResult);
        }

        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    public static boolean summonSkyLaser(Level level, Player player, InteractionHand hand, BlockHitResult hitResult) {
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof SkyLaserEmitterItem item)) {
            return false;
        }

        if (player.getCooldowns().isOnCooldown(item) || hitResult.getType() != HitResult.Type.BLOCK) {
            return false;
        }

        Direction direction = hitResult.getDirection();
        Vec3 normal = Vec3.atLowerCornerOf(direction.getNormal());
        Vec3 targetPos = hitResult.getLocation().add(normal.scale(0.04D));
        SkyLaserTargetEntity targetEntity = ModEntities.SKY_LASER_TARGET.get().create(level);
        if (targetEntity == null) {
            return false;
        }

        targetEntity.moveTo(targetPos.x, targetPos.y, targetPos.z, 0.0F, 0.0F);
        level.addFreshEntity(targetEntity);
        level.playSound(null, targetPos.x, targetPos.y, targetPos.z,
                SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1.0F, 1.15F);
        player.getCooldowns().addCooldown(item, 20);
        player.awardStat(Stats.ITEM_USED.get(item));
        return true;
    }

    public static boolean isEmitter(ItemStack stack) {
        return stack.getItem() instanceof SkyLaserEmitterItem;
    }

    @Nullable
    public static InteractionHand getEmitterHand(Player player) {
        if (isEmitter(player.getMainHandItem())) {
            return InteractionHand.MAIN_HAND;
        }
        if (isEmitter(player.getOffhandItem())) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }
}
