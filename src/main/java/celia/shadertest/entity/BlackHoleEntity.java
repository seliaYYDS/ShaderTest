package celia.shadertest.entity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraftforge.network.NetworkHooks;

public class BlackHoleEntity extends Entity {
    public static final int LIFETIME_TICKS = 200;
    public static final float DEFAULT_VISUAL_RADIUS = 8.5F;
    public static final float MIN_VISUAL_RADIUS = 2.0F;
    public static final float MAX_VISUAL_RADIUS = 50.0F;
    public static final float VISUAL_RADIUS_STEP = 0.5F;

    private static final EntityDataAccessor<Float> DATA_VISUAL_RADIUS =
            SynchedEntityData.defineId(BlackHoleEntity.class, EntityDataSerializers.FLOAT);

    public BlackHoleEntity(EntityType<? extends BlackHoleEntity> entityType, Level level) {
        super(entityType, level);
        this.noPhysics = true;
        this.noCulling = true;
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(DATA_VISUAL_RADIUS, DEFAULT_VISUAL_RADIUS);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        this.tickCount = tag.getInt("Age");
        if (tag.contains("VisualRadius")) {
            this.setVisualRadius(tag.getFloat("VisualRadius"));
        }
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Age", this.tickCount);
        tag.putFloat("VisualRadius", this.getVisualRadius());
    }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide && this.tickCount >= LIFETIME_TICKS) {
            this.discard();
        }
    }

    @Override
    public boolean isNoGravity() {
        return true;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 256.0D * 256.0D;
    }

    public float getVisualRadius() {
        return this.entityData.get(DATA_VISUAL_RADIUS);
    }

    public void setVisualRadius(float radius) {
        this.entityData.set(DATA_VISUAL_RADIUS, Mth.clamp(radius, MIN_VISUAL_RADIUS, MAX_VISUAL_RADIUS));
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
