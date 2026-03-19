package celia.shadertest.entity;

import celia.shadertest.item.ExplosionStaffItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.UUID;

public class ExplosionMagicEntity extends Entity {
    public static final int CHARGE_DURATION_TICKS = 100;
    public static final int SIGIL_BURST_DURATION_TICKS = 24;
    public static final int BLAST_DURATION_TICKS = 16;
    public static final int AFTERMATH_DURATION_TICKS = 120;
    public static final int IMPACT_TICK = CHARGE_DURATION_TICKS + SIGIL_BURST_DURATION_TICKS;
    public static final int TOTAL_LIFETIME_TICKS = IMPACT_TICK + BLAST_DURATION_TICKS + AFTERMATH_DURATION_TICKS;
    public static final float BLAST_POWER = 21.0F;
    public static final float SHOCKWAVE_RADIUS = 30.0F;
    public static final float CAMERA_SHAKE_RADIUS = 72.0F;
    private static final int TERRAIN_BLOCKS_PER_TICK = 960;

    private static final EntityDataAccessor<Boolean> DATA_RELEASED =
            SynchedEntityData.defineId(ExplosionMagicEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_RELEASE_START_AGE =
            SynchedEntityData.defineId(ExplosionMagicEntity.class, EntityDataSerializers.INT);

    @Nullable
    private UUID casterUuid;
    private boolean exploded;
    private boolean terrainDestructionActive;
    private boolean terrainDestructionCompleted;
    private boolean terrainDropBlocks;
    private int[] terrainColumnXs;
    private int[] terrainColumnZs;
    private int terrainColumnCount;
    private int terrainColumnIndex;
    private int terrainCurrentColumnX;
    private int terrainCurrentColumnZ;
    private int terrainCursorY;
    private int terrainColumnMinY;
    private int terrainColumnMaxY;
    private float terrainRadiusSq;
    private float terrainCurrentHorizontalSq;
    private boolean terrainColumnPrepared;

    public ExplosionMagicEntity(EntityType<? extends ExplosionMagicEntity> entityType, Level level) {
        super(entityType, level);
        this.noPhysics = true;
        this.noCulling = true;
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(DATA_RELEASED, false);
        this.entityData.define(DATA_RELEASE_START_AGE, -1);
    }

    public void setCaster(Player player) {
        this.casterUuid = player.getUUID();
    }

    public void setTargetPosition(Vec3 targetPos) {
        this.moveTo(targetPos.x, targetPos.y, targetPos.z, 0.0F, 0.0F);
    }

    @Nullable
    public UUID getCasterUuid() {
        return this.casterUuid;
    }

    public boolean hasCompletedCharge() {
        return this.tickCount >= CHARGE_DURATION_TICKS;
    }

    public boolean beginRelease() {
        if (this.isReleased()) {
            return false;
        }

        this.entityData.set(DATA_RELEASED, true);
        this.entityData.set(DATA_RELEASE_START_AGE, this.tickCount);
        return true;
    }

    public boolean isReleased() {
        return this.entityData.get(DATA_RELEASED);
    }

    public boolean isWaitingRelease() {
        return !this.isReleased() && this.hasCompletedCharge();
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        this.tickCount = tag.getInt("Age");
        this.exploded = tag.getBoolean("Exploded");
        this.entityData.set(DATA_RELEASED, tag.getBoolean("Released"));
        this.entityData.set(DATA_RELEASE_START_AGE, tag.contains("ReleaseStartAge") ? tag.getInt("ReleaseStartAge") : -1);
        if (tag.hasUUID("Caster")) {
            this.casterUuid = tag.getUUID("Caster");
        } else {
            this.casterUuid = null;
        }
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Age", this.tickCount);
        tag.putBoolean("Exploded", this.exploded);
        tag.putBoolean("Released", this.isReleased());
        tag.putInt("ReleaseStartAge", this.entityData.get(DATA_RELEASE_START_AGE));
        if (this.casterUuid != null) {
            tag.putUUID("Caster", this.casterUuid);
        }
    }

    @Override
    public void tick() {
        super.tick();

        if (!this.level().isClientSide) {
            if (!this.isReleased() && !isCasterStillChanneling()) {
                this.discard();
                return;
            }

            if (this.exploded && !this.terrainDestructionCompleted) {
                if (!this.terrainDestructionActive) {
                    beginTerrainDestruction(false);
                }
                processTerrainDestruction(TERRAIN_BLOCKS_PER_TICK);
            }

            if (this.tickCount == CHARGE_DURATION_TICKS) {
                this.level().playSound(null, this.getX(), this.getY() + 8.0D, this.getZ(),
                        SoundEvents.RESPAWN_ANCHOR_SET_SPAWN, SoundSource.WEATHER, 2.2F, 0.72F);
                this.level().playSound(null, this.getX(), this.getY() + 8.0D, this.getZ(),
                        SoundEvents.BEACON_ACTIVATE, SoundSource.WEATHER, 2.4F, 0.58F);
            }

            int releaseAge = getReleaseAgeTicks();
            if (this.isReleased() && releaseAge == SIGIL_BURST_DURATION_TICKS - 4) {
                this.level().playSound(null, this.getX(), this.getY() + 10.0D, this.getZ(),
                        SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.WEATHER, 2.8F, 1.55F);
            }

            if (this.isReleased() && releaseAge >= SIGIL_BURST_DURATION_TICKS && !this.exploded) {
                triggerImpact();
            }

            if (this.isReleased() && releaseAge >= SIGIL_BURST_DURATION_TICKS + BLAST_DURATION_TICKS + AFTERMATH_DURATION_TICKS) {
                this.discard();
            }
        }
    }

    private void triggerImpact() {
        this.exploded = true;
        beginTerrainDestruction(false);

        AABB shockwaveBounds = new AABB(this.position(), this.position()).inflate(SHOCKWAVE_RADIUS, SHOCKWAVE_RADIUS * 0.7D, SHOCKWAVE_RADIUS);
        DamageSource damageSource = this.level().damageSources().explosion(this, null);
        for (LivingEntity livingEntity : this.level().getEntitiesOfClass(LivingEntity.class, shockwaveBounds, Entity::isAlive)) {
            double distance = Math.sqrt(livingEntity.distanceToSqr(this));
            if (distance > SHOCKWAVE_RADIUS) {
                continue;
            }

            float strength = 1.0F - (float) (distance / SHOCKWAVE_RADIUS);
            if (strength <= 0.0F) {
                continue;
            }

            Vec3 horizontal = new Vec3(livingEntity.getX() - this.getX(), 0.0D, livingEntity.getZ() - this.getZ());
            Vec3 pushDirection = horizontal.lengthSqr() > 1.0E-4D ? horizontal.normalize() : Vec3.ZERO;
            livingEntity.hurt(damageSource, 20.0F + strength * BLAST_POWER * 3.35F);
            double pushStrength = 0.48D + strength * strength * 1.45D;
            livingEntity.push(pushDirection.x * pushStrength, 0.26D + strength * 0.62D, pushDirection.z * pushStrength);
            livingEntity.setSecondsOnFire(Mth.ceil(6.0F + strength * 11.0F));
        }

        this.level().playSound(null, this.getX(), this.getY(), this.getZ(),
                SoundEvents.GENERIC_EXPLODE, SoundSource.WEATHER, 6.0F, 0.65F);
        this.level().playSound(null, this.getX(), this.getY(), this.getZ(),
                SoundEvents.DRAGON_FIREBALL_EXPLODE, SoundSource.WEATHER, 5.5F, 0.55F);
        this.level().playSound(null, this.getX(), this.getY(), this.getZ(),
                SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.WEATHER, 4.5F, 0.55F);

        if (this.level() instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.EXPLOSION_EMITTER, this.getX(), this.getY() + 0.4D, this.getZ(), 8, 0.6D, 0.2D, 0.6D, 0.01D);
            serverLevel.sendParticles(ParticleTypes.FLAME, this.getX(), this.getY() + 0.8D, this.getZ(), 260, 5.0D, 2.4D, 5.0D, 0.14D);
            serverLevel.sendParticles(ParticleTypes.LAVA, this.getX(), this.getY() + 0.6D, this.getZ(), 110, 3.6D, 1.5D, 3.6D, 0.08D);
            serverLevel.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, this.getX(), this.getY() + 1.0D, this.getZ(), 52, 2.8D, 1.4D, 2.8D, 0.03D);
        }
    }

    private void beginTerrainDestruction(boolean dropBlocks) {
        if (this.terrainDestructionActive || this.terrainDestructionCompleted || !(this.level() instanceof ServerLevel)) {
            return;
        }

        this.terrainDropBlocks = dropBlocks;
        int terrainBlockRadius = Mth.ceil(SHOCKWAVE_RADIUS);
        this.terrainRadiusSq = SHOCKWAVE_RADIUS * SHOCKWAVE_RADIUS;
        ColumnOffsets offsets = buildOrderedColumns(terrainBlockRadius, this.terrainRadiusSq);
        this.terrainColumnXs = offsets.xs();
        this.terrainColumnZs = offsets.zs();
        this.terrainColumnCount = this.terrainColumnXs.length;
        this.terrainColumnIndex = 0;
        this.terrainCursorY = 0;
        this.terrainColumnPrepared = false;
        this.terrainDestructionActive = true;
    }

    private void processTerrainDestruction(int budget) {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        if (!this.terrainDestructionActive) {
            return;
        }

        BlockPos center = BlockPos.containing(this.getX(), this.getY(), this.getZ());
        int handled = 0;

        while (handled < budget && this.terrainDestructionActive) {
            prepareTerrainColumn();
            if (!this.terrainDestructionActive) {
                break;
            }

            BlockPos pos = center.offset(this.terrainCurrentColumnX, this.terrainCursorY, this.terrainCurrentColumnZ);
            BlockState state = serverLevel.getBlockState(pos);
            if (!state.isAir() && state.getDestroySpeed(serverLevel, pos) >= 0.0F) {
                double dy = pos.getY() + 0.5D - this.getY();
                double normalizedDistance = Math.sqrt((this.terrainCurrentHorizontalSq + dy * dy * 0.72D) / this.terrainRadiusSq);
                if (normalizedDistance <= 1.0D) {
                    float distanceFalloff = (float) Math.pow(1.0D - normalizedDistance, 1.05D);
                    float coreBoost = normalizedDistance < 0.26D ? 0.32F : 0.0F;
                    float verticalBoost = dy < 0.0D ? 0.08F : 0.0F;
                    float destroyChance = distanceFalloff + coreBoost + verticalBoost;
                    float resistancePenalty = Mth.clamp(state.getBlock().getExplosionResistance() / 26.0F, 0.0F, 0.88F);
                    if (destroyChance > 0.08F + resistancePenalty) {
                        serverLevel.destroyBlock(pos, this.terrainDropBlocks, this);
                    }
                }
            }

            handled++;
            advanceTerrainCursor();
        }
    }

    private void prepareTerrainColumn() {
        while (this.terrainDestructionActive && !this.terrainColumnPrepared) {
            if (this.terrainColumnIndex >= this.terrainColumnCount) {
                this.terrainDestructionActive = false;
                this.terrainDestructionCompleted = true;
                return;
            }

            this.terrainCurrentColumnX = this.terrainColumnXs[this.terrainColumnIndex];
            this.terrainCurrentColumnZ = this.terrainColumnZs[this.terrainColumnIndex];
            float horizontalSq = this.terrainCurrentColumnX * this.terrainCurrentColumnX
                    + this.terrainCurrentColumnZ * this.terrainCurrentColumnZ;
            float remainingSq = Math.max(this.terrainRadiusSq - horizontalSq, 0.0F);
            int verticalReach = Mth.floor(Mth.sqrt(remainingSq / 0.72F));
            int terrainBlockRadius = Mth.ceil(SHOCKWAVE_RADIUS);
            int downwardBoost = Mth.floor((1.0F - Mth.sqrt(horizontalSq / Math.max(this.terrainRadiusSq, 0.001F))) * terrainBlockRadius * 0.35F);
            this.terrainColumnMinY = -Math.min(terrainBlockRadius + downwardBoost, verticalReach + downwardBoost);
            this.terrainColumnMaxY = Math.min(terrainBlockRadius, verticalReach);
            this.terrainCursorY = this.terrainColumnMinY;
            this.terrainCurrentHorizontalSq = horizontalSq;
            this.terrainColumnPrepared = true;
        }
    }

    private void advanceTerrainCursor() {
        this.terrainCursorY++;
        if (this.terrainCursorY <= this.terrainColumnMaxY) {
            return;
        }

        advanceToNextTerrainColumn();
    }

    private void advanceToNextTerrainColumn() {
        this.terrainColumnIndex++;
        this.terrainColumnPrepared = false;
        if (this.terrainColumnIndex >= this.terrainColumnCount) {
            this.terrainDestructionActive = false;
            this.terrainDestructionCompleted = true;
        }
    }

    private static ColumnOffsets buildOrderedColumns(int blockRadius, float radiusSq) {
        ArrayList<ColumnCandidate> candidates = new ArrayList<>();
        for (int x = -blockRadius; x <= blockRadius; x++) {
            for (int z = -blockRadius; z <= blockRadius; z++) {
                float distanceSq = x * x + z * z;
                if (distanceSq > radiusSq) {
                    continue;
                }
                candidates.add(new ColumnCandidate(x, z, distanceSq));
            }
        }

        candidates.sort((left, right) -> {
            int compareDistance = Float.compare(left.distanceSq(), right.distanceSq());
            if (compareDistance != 0) {
                return compareDistance;
            }
            int compareAxis = Integer.compare(Math.abs(left.x()) + Math.abs(left.z()), Math.abs(right.x()) + Math.abs(right.z()));
            if (compareAxis != 0) {
                return compareAxis;
            }
            int compareX = Integer.compare(Math.abs(left.x()), Math.abs(right.x()));
            if (compareX != 0) {
                return compareX;
            }
            return Integer.compare(Math.abs(left.z()), Math.abs(right.z()));
        });

        int[] xs = new int[candidates.size()];
        int[] zs = new int[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            ColumnCandidate candidate = candidates.get(i);
            xs[i] = candidate.x();
            zs[i] = candidate.z();
        }
        return new ColumnOffsets(xs, zs);
    }

    private record ColumnCandidate(int x, int z, float distanceSq) {
    }

    private record ColumnOffsets(int[] xs, int[] zs) {
    }

    public boolean isBeforeImpact(float partialTick) {
        return !this.isReleased() || getReleaseAge(partialTick) < SIGIL_BURST_DURATION_TICKS;
    }

    public boolean isSigilBurstPhase(float partialTick) {
        float releaseAge = getReleaseAge(partialTick);
        return this.isReleased() && releaseAge >= 0.0F && releaseAge < SIGIL_BURST_DURATION_TICKS;
    }

    public float getChargeProgress(float partialTick) {
        float age = this.isReleased()
                ? CHARGE_DURATION_TICKS
                : Math.min(getAge(partialTick), CHARGE_DURATION_TICKS);
        return Mth.clamp(age / (float) CHARGE_DURATION_TICKS, 0.0F, 1.0F);
    }

    public float getSigilBurstProgress(float partialTick) {
        if (!this.isReleased()) {
            return 0.0F;
        }
        return Mth.clamp(getReleaseAge(partialTick) / (float) SIGIL_BURST_DURATION_TICKS, 0.0F, 1.0F);
    }

    public float getBlastProgress(float partialTick) {
        if (!this.isReleased()) {
            return 0.0F;
        }
        return Mth.clamp((getReleaseAge(partialTick) - SIGIL_BURST_DURATION_TICKS) / (float) BLAST_DURATION_TICKS, 0.0F, 1.0F);
    }

    public float getAftermathProgress(float partialTick) {
        if (!this.isReleased()) {
            return 0.0F;
        }
        return Mth.clamp((getReleaseAge(partialTick) - SIGIL_BURST_DURATION_TICKS - BLAST_DURATION_TICKS) / (float) AFTERMATH_DURATION_TICKS, 0.0F, 1.0F);
    }

    public float getShockwaveProgress(float partialTick) {
        float blastProgress = getBlastProgress(partialTick);
        if (blastProgress <= 0.0F) {
            return 0.0F;
        }
        return Mth.clamp((float) Math.pow(blastProgress, 0.75D), 0.0F, 1.0F);
    }

    public float getBlastFlash(float partialTick) {
        float blastProgress = getBlastProgress(partialTick);
        if (blastProgress <= 0.0F) {
            return 0.0F;
        }

        float rise = Mth.clamp(blastProgress / 0.16F, 0.0F, 1.0F);
        float fade = 1.0F - Mth.clamp((blastProgress - 0.10F) / 0.90F, 0.0F, 1.0F);
        return rise * fade * fade;
    }

    public float getPostDarken(float partialTick) {
        float charge = getChargeProgress(partialTick);
        float sigil = getSigilBurstProgress(partialTick);
        float earlyCharge = charge * 0.24F;
        float midCharge = smoothStep((charge - 0.18F) / 0.82F) * 0.12F;
        float lateCharge = smoothStep((charge - 0.62F) / 0.38F) * 0.18F;
        float sigilDarken = sigil * 0.38F;
        float darken = earlyCharge + midCharge + lateCharge + sigilDarken;
        return Mth.clamp(darken * (1.0F - getBlastFlash(partialTick) * 0.82F), 0.0F, 1.0F);
    }

    public float getPostCollapse(float partialTick) {
        return Mth.clamp(getSigilBurstProgress(partialTick) * 0.92F + getBlastFlash(partialTick) * 0.25F, 0.0F, 1.0F);
    }

    public float getPostHeat(float partialTick) {
        float blast = getBlastProgress(partialTick);
        float aftermath = getAftermathProgress(partialTick);
        float blastHeat = blast > 0.0F ? Mth.lerp(blast, 1.0F, 0.55F) : 0.0F;
        float aftermathHeat = aftermath > 0.0F ? 1.0F - aftermath : 0.0F;
        return Mth.clamp(Math.max(blastHeat, aftermathHeat * 0.72F), 0.0F, 1.0F);
    }

    public float getPostIntensity(float partialTick) {
        return Mth.clamp(getPostDarken(partialTick) * 0.40F
                + getPostCollapse(partialTick) * 0.58F
                + getBlastFlash(partialTick) * 1.25F
                + getPostHeat(partialTick) * 0.68F, 0.0F, 1.0F);
    }

    public float getCameraShakeAmount(float partialTick) {
        float charge = getChargeProgress(partialTick);
        float lateCharge = Mth.clamp((charge - 0.70F) / 0.30F, 0.0F, 1.0F);
        float hold = this.isWaitingRelease() ? 0.12F : 0.0F;
        float sigil = getSigilBurstProgress(partialTick);
        float flash = getBlastFlash(partialTick);
        float aftermath = getAftermathProgress(partialTick);
        float aftermathShake = aftermath > 0.0F ? (1.0F - aftermath) * 0.18F : 0.0F;
        return Mth.clamp(lateCharge * 0.24F + hold + sigil * 0.38F + flash * 1.15F + aftermathShake, 0.0F, 1.0F);
    }

    private float getAge(float partialTick) {
        return this.tickCount + partialTick;
    }

    private static float smoothStep(float value) {
        float clamped = Mth.clamp(value, 0.0F, 1.0F);
        return clamped * clamped * (3.0F - 2.0F * clamped);
    }

    private int getReleaseAgeTicks() {
        if (!this.isReleased()) {
            return -1;
        }
        return Math.max(0, this.tickCount - this.entityData.get(DATA_RELEASE_START_AGE));
    }

    private float getReleaseAge(float partialTick) {
        if (!this.isReleased()) {
            return -1.0F;
        }
        return Math.max(0.0F, getAge(partialTick) - this.entityData.get(DATA_RELEASE_START_AGE));
    }

    private boolean isCasterStillChanneling() {
        if (!(this.level() instanceof ServerLevel serverLevel) || this.casterUuid == null) {
            return false;
        }

        Player player = serverLevel.getPlayerByUUID(this.casterUuid);
        return player != null
                && player.isAlive()
                && player.isUsingItem()
                && ExplosionStaffItem.tracksCharge(player.getUseItem(), this.getUUID());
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
        return distance < 2048.0D * 2048.0D;
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
