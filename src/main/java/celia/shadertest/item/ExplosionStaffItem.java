package celia.shadertest.item;

import celia.shadertest.entity.ExplosionMagicEntity;
import celia.shadertest.registry.ModEntities;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

public class ExplosionStaffItem extends Item {
    private static final double MAX_RANGE = 128.0D;
    private static final int COOLDOWN_TICKS = 240;
    private static final double BLOCK_OFFSET = 0.08D;
    private static final String TAG_ACTIVE_CHARGE = "ActiveExplosionCharge";

    public ExplosionStaffItem(Properties properties) {
        super(properties);
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.BOW;
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 72000;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);
        if (player.getCooldowns().isOnCooldown(this)) {
            return InteractionResultHolder.fail(stack);
        }

        BlockHitResult hitResult = findBlockTarget(player);
        if (hitResult == null) {
            return InteractionResultHolder.fail(stack);
        }

        player.startUsingItem(usedHand);
        if (!level.isClientSide && level instanceof ServerLevel serverLevel) {
            clearActiveCharge(stack);
            ExplosionMagicEntity charge = summonCharge(serverLevel, player, hitResult);
            if (charge == null) {
                return InteractionResultHolder.fail(stack);
            }

            storeActiveCharge(stack, charge.getUUID());
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.RESPAWN_ANCHOR_CHARGE, SoundSource.PLAYERS, 0.95F, 0.60F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 0.80F, 0.50F);
        }

        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void onUseTick(Level level, LivingEntity livingEntity, ItemStack stack, int remainingUseDuration) {
        if (level.isClientSide || !(livingEntity instanceof Player player) || !(level instanceof ServerLevel serverLevel)) {
            return;
        }

        ExplosionMagicEntity charge = getActiveCharge(serverLevel, stack);
        if (charge == null || !charge.isAlive()) {
            clearActiveCharge(stack);
            player.stopUsingItem();
        }
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
        super.inventoryTick(stack, level, entity, slotId, isSelected);
        if (level.isClientSide || !(entity instanceof Player player) || !(level instanceof ServerLevel serverLevel)) {
            return;
        }

        ExplosionMagicEntity charge = getActiveCharge(serverLevel, stack);
        if (charge == null || !charge.isAlive()) {
            clearActiveCharge(stack);
            return;
        }

        if (!charge.isReleased() && !tracksCharge(player.getUseItem(), charge.getUUID())) {
            level.playSound(null, charge.getX(), charge.getY(), charge.getZ(),
                    SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.85F, 0.55F);
            charge.discard();
            clearActiveCharge(stack);
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity livingEntity, int timeLeft) {
        if (level.isClientSide || !(livingEntity instanceof Player player) || !(level instanceof ServerLevel serverLevel)) {
            return;
        }

        ExplosionMagicEntity charge = getActiveCharge(serverLevel, stack);
        clearActiveCharge(stack);
        int elapsed = getUseDuration(stack) - timeLeft;
        if (elapsed < ExplosionMagicEntity.CHARGE_DURATION_TICKS && charge != null && charge.isAlive()) {
            level.playSound(null, charge.getX(), charge.getY(), charge.getZ(),
                    SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.85F, 0.55F);
            charge.discard();
        } else if (charge != null && charge.isAlive() && charge.beginRelease()) {
            completeCharge(player, charge);
        }
    }

    private void completeCharge(Player player, ExplosionMagicEntity charge) {
        if (player.level().isClientSide) {
            return;
        }

        player.getCooldowns().addCooldown(this, COOLDOWN_TICKS);
        player.awardStat(Stats.ITEM_USED.get(this));
        player.level().playSound(null, charge.getX(), charge.getY(), charge.getZ(),
                SoundEvents.RESPAWN_ANCHOR_SET_SPAWN, SoundSource.WEATHER, 1.2F, 0.78F);
        player.level().playSound(null, charge.getX(), charge.getY(), charge.getZ(),
                SoundEvents.ENDER_DRAGON_GROWL, SoundSource.WEATHER, 1.6F, 1.35F);
        player.stopUsingItem();
    }

    @Nullable
    private static ExplosionMagicEntity summonCharge(ServerLevel level, Player player, BlockHitResult hitResult) {
        ExplosionMagicEntity explosionMagic = ModEntities.EXPLOSION_MAGIC.get().create(level);
        if (explosionMagic == null) {
            return null;
        }

        explosionMagic.setCaster(player);
        explosionMagic.setTargetPosition(getTargetPos(hitResult));
        level.addFreshEntity(explosionMagic);
        return explosionMagic;
    }

    @Nullable
    private static BlockHitResult findBlockTarget(Player player) {
        HitResult hitResult = player.pick(MAX_RANGE, 1.0F, false);
        return hitResult instanceof BlockHitResult blockHitResult ? blockHitResult : null;
    }

    private static Vec3 getTargetPos(BlockHitResult hitResult) {
        Direction direction = hitResult.getDirection();
        Vec3 normal = Vec3.atLowerCornerOf(direction.getNormal());
        return hitResult.getLocation().add(normal.scale(BLOCK_OFFSET));
    }

    @Nullable
    private static ExplosionMagicEntity getActiveCharge(ServerLevel level, ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.hasUUID(TAG_ACTIVE_CHARGE)) {
            return null;
        }

        UUID uuid = tag.getUUID(TAG_ACTIVE_CHARGE);
        Entity entity = level.getEntity(uuid);
        return entity instanceof ExplosionMagicEntity explosionMagic ? explosionMagic : null;
    }

    private static void storeActiveCharge(ItemStack stack, UUID uuid) {
        stack.getOrCreateTag().putUUID(TAG_ACTIVE_CHARGE, uuid);
    }

    private static void clearActiveCharge(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null) {
            return;
        }

        tag.remove(TAG_ACTIVE_CHARGE);
        if (tag.isEmpty()) {
            stack.setTag(null);
        }
    }

    public static boolean tracksCharge(ItemStack stack, UUID uuid) {
        if (stack.isEmpty()) {
            return false;
        }

        CompoundTag tag = stack.getTag();
        return tag != null && tag.hasUUID(TAG_ACTIVE_CHARGE) && uuid.equals(tag.getUUID(TAG_ACTIVE_CHARGE));
    }
}
