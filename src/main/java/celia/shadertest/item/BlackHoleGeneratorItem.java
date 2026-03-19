package celia.shadertest.item;

import celia.shadertest.entity.BlackHoleEntity;
import celia.shadertest.registry.ModEntities;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

public class BlackHoleGeneratorItem extends Item {
    private static final double MAX_RANGE = 32.0D;
    private static final double BLOCK_OFFSET = 0.35D;
    private static final String TAG_VISUAL_RADIUS = "VisualRadius";

    public BlackHoleGeneratorItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand usedHand) {
        ItemStack stack = player.getItemInHand(usedHand);

        if (!level.isClientSide) {
            Vec3 spawnPos = getSpawnPosition(player);
            BlackHoleEntity blackHole = ModEntities.BLACK_HOLE.get().create(level);
            if (blackHole != null) {
                blackHole.setVisualRadius(getConfiguredRadius(stack));
                blackHole.moveTo(spawnPos.x, spawnPos.y, spawnPos.z, 0.0F, 0.0F);
                level.addFreshEntity(blackHole);
                level.playSound(null, spawnPos.x, spawnPos.y, spawnPos.z, SoundEvents.END_PORTAL_SPAWN, SoundSource.PLAYERS, 0.6F, 1.25F);
            }

            player.getCooldowns().addCooldown(this, 12);
            player.awardStat(Stats.ITEM_USED.get(this));
        }

        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    private static Vec3 getSpawnPosition(Player player) {
        HitResult hitResult = player.pick(MAX_RANGE, 1.0F, false);
        Vec3 eyePosition = player.getEyePosition();
        Vec3 lookDirection = player.getLookAngle();

        if (hitResult instanceof BlockHitResult blockHitResult) {
            Direction direction = blockHitResult.getDirection();
            Vec3 normal = Vec3.atLowerCornerOf(direction.getNormal());
            return blockHitResult.getLocation().add(normal.scale(BLOCK_OFFSET));
        }

        return eyePosition.add(lookDirection.scale(MAX_RANGE));
    }

    public static float getConfiguredRadius(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(TAG_VISUAL_RADIUS)) {
            return BlackHoleEntity.DEFAULT_VISUAL_RADIUS;
        }

        return clampRadius(tag.getFloat(TAG_VISUAL_RADIUS));
    }

    public static boolean adjustRadius(ItemStack stack, int step) {
        float updatedRadius = getAdjustedRadius(getConfiguredRadius(stack), step);
        if (Mth.equal(updatedRadius, getConfiguredRadius(stack))) {
            return false;
        }

        if (Mth.equal(updatedRadius, BlackHoleEntity.DEFAULT_VISUAL_RADIUS)) {
            CompoundTag tag = stack.getTag();
            if (tag != null) {
                tag.remove(TAG_VISUAL_RADIUS);
                if (tag.isEmpty()) {
                    stack.setTag(null);
                }
            }
        } else {
            stack.getOrCreateTag().putFloat(TAG_VISUAL_RADIUS, updatedRadius);
        }

        return true;
    }

    public static float getAdjustedRadius(float currentRadius, int step) {
        return clampRadius(currentRadius + Integer.signum(step) * BlackHoleEntity.VISUAL_RADIUS_STEP);
    }

    public static String formatRadius(float radius) {
        return String.format(Locale.ROOT, "%.1f", clampRadius(radius));
    }

    private static float clampRadius(float radius) {
        return Mth.clamp(radius, BlackHoleEntity.MIN_VISUAL_RADIUS, BlackHoleEntity.MAX_VISUAL_RADIUS);
    }
}
