package celia.shadertest.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

import java.util.ArrayList;

public class SkyLaserTargetEntity extends Entity {
    public static final int MARK_DURATION_TICKS = 100;
    public static final int STRIKE_EXPAND_TICKS = 28;
    public static final int STRIKE_HOLD_TICKS = 100;
    public static final int STRIKE_FADE_TICKS = 28;
    public static final float STRIKE_IMPACT_THRESHOLD = 0.96F;
    public static final int STRIKE_IMPACT_START_TICKS = Math.max(1, Mth.ceil(STRIKE_EXPAND_TICKS * STRIKE_IMPACT_THRESHOLD));
    public static final int STRIKE_DURATION_TICKS = STRIKE_EXPAND_TICKS + STRIKE_HOLD_TICKS + STRIKE_FADE_TICKS;
    public static final int TOTAL_LIFETIME_TICKS = MARK_DURATION_TICKS + STRIKE_DURATION_TICKS;
    public static final float INDICATOR_RADIUS = 0.42F;
    public static final float STRIKE_RADIUS = 4.6F;
    public static final float SHAKE_RADIUS = 48.0F;
    public static final float STRIKE_EXPLOSION_POWER = 11.5F;
    public static final float STRIKE_DAMAGE_RADIUS = 14.5F;
    private static final float STRIKE_BEAM_DAMAGE_RADIUS = 6.8F;
    private static final int STRIKE_DAMAGE_INTERVAL_TICKS = 4;
    private static final float STRIKE_DAMAGE_BASE = 30.0F;
    private static final float STRIKE_DAMAGE_BONUS = 0.0F;
    private static final int TERRAIN_BLOCKS_PER_TICK = 720;
    private static final int BEAM_BLOCKS_PER_TICK = 240;
    private static final float STRIKE_BEAM_BREAK_RADIUS = 6.8F;

    private boolean impacted;
    private boolean terrainDestructionActive;
    private boolean terrainDestructionCompleted;
    private boolean terrainDropBlocks;
    private float terrainRadius;
    private int[] terrainColumnXs;
    private int[] terrainColumnZs;
    private int terrainColumnCount;
    private int terrainColumnIndex;
    private int terrainCurrentColumnX;
    private int terrainCurrentColumnZ;
    private int terrainSurfaceTop;
    private int terrainSurfaceBottom;
    private int terrainPenetrationDepth;
    private int terrainCursorY;
    private int terrainCursorDepth;
    private boolean terrainSurfaceStage;
    private boolean terrainColumnPrepared;
    private float terrainColumnHorizontalDistance;
    private float terrainColumnCraterStrength;
    private int terrainColumnDepthLimit;
    private boolean beamDestructionActive;
    private boolean beamDestructionCompleted;
    private int[] beamColumnXs;
    private int[] beamColumnZs;
    private int beamColumnCount;
    private int beamColumnIndex;
    private int beamCurrentColumnX;
    private int beamCurrentColumnZ;
    private int beamCursorY;
    private int beamTopY;
    private int beamBottomY;
    private boolean beamColumnPrepared;

    public SkyLaserTargetEntity(EntityType<? extends SkyLaserTargetEntity> entityType, Level level) {
        super(entityType, level);
        this.noPhysics = true;
        this.noCulling = true;
    }

    @Override
    protected void defineSynchedData() {
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        this.tickCount = tag.getInt("Age");
        this.impacted = tag.getBoolean("Impacted");
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Age", this.tickCount);
        tag.putBoolean("Impacted", this.impacted);
    }

    @Override
    public void tick() {
        super.tick();

        if (!this.level().isClientSide) {
            if (this.impacted && !this.terrainDestructionCompleted) {
                if (!this.terrainDestructionActive) {
                    beginTerrainDestruction(STRIKE_RADIUS * 3.1F, false);
                }
                processTerrainDestruction(TERRAIN_BLOCKS_PER_TICK);
            }
            if (this.impacted && !this.beamDestructionCompleted) {
                if (!this.beamDestructionActive) {
                    beginBeamDestruction(STRIKE_BEAM_BREAK_RADIUS);
                }
                processBeamDestruction(BEAM_BLOCKS_PER_TICK);
            }

            if (this.impacted && this.tickCount >= MARK_DURATION_TICKS + STRIKE_IMPACT_START_TICKS
                    && this.tickCount < TOTAL_LIFETIME_TICKS && this.tickCount % STRIKE_DAMAGE_INTERVAL_TICKS == 0) {
                applySustainedStrikeDamage();
            }

            if (this.tickCount == MARK_DURATION_TICKS + STRIKE_IMPACT_START_TICKS) {
                this.level().playSound(null, this.getX(), this.getY(), this.getZ(),
                        SoundEvents.BEACON_ACTIVATE,
                        SoundSource.WEATHER, 5.5F, 0.65F);
                triggerImpact();
            }

            if (this.tickCount >= TOTAL_LIFETIME_TICKS) {
                this.discard();
            }
        }
    }

    private void applySustainedStrikeDamage() {
        DamageSource damageSource = this.level().damageSources().explosion(this, null);
        AABB damageBounds = new AABB(
                this.getX() - STRIKE_BEAM_DAMAGE_RADIUS, this.level().getMinBuildHeight(),
                this.getZ() - STRIKE_BEAM_DAMAGE_RADIUS, this.getX() + STRIKE_BEAM_DAMAGE_RADIUS,
                this.level().getMaxBuildHeight(), this.getZ() + STRIKE_BEAM_DAMAGE_RADIUS
        );
        for (LivingEntity livingEntity : this.level().getEntitiesOfClass(LivingEntity.class, damageBounds, Entity::isAlive)) {
            double horizontalDx = livingEntity.getX() - this.getX();
            double horizontalDz = livingEntity.getZ() - this.getZ();
            double horizontalDistance = Math.sqrt(horizontalDx * horizontalDx + horizontalDz * horizontalDz);
            if (horizontalDistance > STRIKE_BEAM_DAMAGE_RADIUS) {
                continue;
            }

            float strength = 1.0F - (float) (horizontalDistance / STRIKE_BEAM_DAMAGE_RADIUS);
            if (strength <= 0.0F) {
                continue;
            }

            Vec3 horizontal = new Vec3(horizontalDx, 0.0D, horizontalDz);
            Vec3 pushDirection = horizontal.lengthSqr() > 1.0E-4D ? horizontal.normalize() : Vec3.ZERO;
            livingEntity.hurt(damageSource, STRIKE_DAMAGE_BASE + strength * STRIKE_DAMAGE_BONUS);
            double pushStrength = 0.04D + strength * 0.08D;
            livingEntity.push(pushDirection.x * pushStrength, 0.04D + strength * 0.08D, pushDirection.z * pushStrength);
            livingEntity.setSecondsOnFire(Mth.ceil(3.0F + strength * 5.0F));
        }
    }

    private void triggerImpact() {
        if (this.impacted) {
            return;
        }
        this.impacted = true;

        beginTerrainDestruction(STRIKE_RADIUS * 3.1F, false);
        beginBeamDestruction(STRIKE_BEAM_BREAK_RADIUS);
        if (this.level() instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.FLASH, this.getX(), this.getY() + 0.2D, this.getZ(),
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
            serverLevel.sendParticles(ParticleTypes.ELECTRIC_SPARK, this.getX(), this.getY() + 0.4D, this.getZ(),
                    72, STRIKE_RADIUS * 0.75D, 1.6D, STRIKE_RADIUS * 0.75D, 0.18D);
            serverLevel.sendParticles(ParticleTypes.EXPLOSION_EMITTER, this.getX(), this.getY() + 0.3D, this.getZ(),
                    10, 0.6D, 0.2D, 0.6D, 0.02D);
            serverLevel.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, this.getX(), this.getY() + 0.6D, this.getZ(),
                    28, 1.8D, 1.0D, 1.8D, 0.02D);
        }
        applySustainedStrikeDamage();
    }

    private void beginTerrainDestruction(float radius, boolean dropBlocks) {
        if (this.terrainDestructionActive || this.terrainDestructionCompleted || !(this.level() instanceof ServerLevel)) {
            return;
        }

        this.terrainRadius = radius;
        this.terrainDropBlocks = dropBlocks;
        int terrainHorizontalRadius = Mth.ceil(radius * 1.22F);
        ColumnOffsets offsets = buildOrderedColumns(terrainHorizontalRadius, radius * radius);
        this.terrainColumnXs = offsets.xs();
        this.terrainColumnZs = offsets.zs();
        this.terrainColumnCount = this.terrainColumnXs.length;
        this.terrainColumnIndex = 0;
        this.terrainSurfaceTop = 5;
        this.terrainSurfaceBottom = 4;
        this.terrainPenetrationDepth = Math.max(34, Mth.ceil(radius * 5.2F));
        this.terrainCursorY = this.terrainSurfaceTop;
        this.terrainCursorDepth = 1;
        this.terrainSurfaceStage = true;
        this.terrainColumnPrepared = false;
        this.terrainDestructionActive = true;
    }

    private void beginBeamDestruction(float radius) {
        if (this.beamDestructionActive || this.beamDestructionCompleted || !(this.level() instanceof ServerLevel)) {
            return;
        }

        int beamHorizontalRadius = Mth.ceil(radius);
        ColumnOffsets offsets = buildOrderedColumns(beamHorizontalRadius, radius * radius);
        this.beamColumnXs = offsets.xs();
        this.beamColumnZs = offsets.zs();
        this.beamColumnCount = this.beamColumnXs.length;
        this.beamColumnIndex = 0;
        this.beamTopY = this.level().getMaxBuildHeight() - 1;
        this.beamBottomY = Mth.floor(this.getY()) - 2;
        this.beamCursorY = this.beamTopY;
        this.beamColumnPrepared = false;
        this.beamDestructionActive = true;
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

            if (this.terrainSurfaceStage) {
                tryDestroyBlock(serverLevel, center.offset(this.terrainCurrentColumnX, this.terrainCursorY, this.terrainCurrentColumnZ),
                        0.62F + this.terrainColumnCraterStrength * 0.58F - Math.max(this.terrainCursorY, 0) * 0.06F, this.terrainDropBlocks);
                handled++;
                this.terrainCursorY--;
                if (this.terrainCursorY < -this.terrainSurfaceBottom) {
                    this.terrainSurfaceStage = false;
                    this.terrainCursorDepth = 1;
                }
                continue;
            }

            if (this.terrainCursorDepth > this.terrainColumnDepthLimit) {
                advanceTerrainColumn();
                continue;
            }

            float depthProgress = this.terrainCursorDepth / (float) this.terrainColumnDepthLimit;
            float columnRadius = Math.max(2.0F, Mth.lerp(depthProgress, this.terrainRadius * 0.90F, Math.max(3.0F, this.terrainRadius * 0.28F)));
            if (this.terrainColumnHorizontalDistance <= columnRadius) {
                float tunnelStrength = this.terrainColumnCraterStrength * (1.0F - depthProgress * 0.18F)
                        + (1.0F - this.terrainColumnHorizontalDistance / Math.max(columnRadius, 0.001F)) * 0.40F
                        + 0.18F;
                tryDestroyBlock(serverLevel, center.offset(this.terrainCurrentColumnX, -this.terrainCursorDepth, this.terrainCurrentColumnZ), tunnelStrength, this.terrainDropBlocks);
            }

            handled++;
            this.terrainCursorDepth++;
        }
    }

    private void processBeamDestruction(int budget) {
        if (!(this.level() instanceof ServerLevel serverLevel) || !this.beamDestructionActive) {
            return;
        }

        BlockPos center = BlockPos.containing(this.getX(), this.getY(), this.getZ());
        int handled = 0;
        while (handled < budget && this.beamDestructionActive) {
            prepareBeamColumn();
            if (!this.beamDestructionActive) {
                break;
            }

            if (this.beamCursorY < this.beamBottomY) {
                advanceBeamColumn();
                continue;
            }

            float radialDistance = Mth.sqrt(this.beamCurrentColumnX * this.beamCurrentColumnX + this.beamCurrentColumnZ * this.beamCurrentColumnZ);
            float radialStrength = 1.0F - Mth.clamp(radialDistance / Math.max(STRIKE_BEAM_BREAK_RADIUS, 0.001F), 0.0F, 1.0F);
            float heightNorm = (this.beamCursorY - this.beamBottomY) / (float) Math.max(this.beamTopY - this.beamBottomY, 1);
            float beamStrength = 0.62F + radialStrength * 0.86F + heightNorm * 0.18F;
            tryDestroyBlock(serverLevel, center.offset(this.beamCurrentColumnX, this.beamCursorY - center.getY(), this.beamCurrentColumnZ),
                    beamStrength, false);
            this.beamCursorY--;
            handled++;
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
            float horizontalDistanceSq = this.terrainCurrentColumnX * this.terrainCurrentColumnX
                    + this.terrainCurrentColumnZ * this.terrainCurrentColumnZ;
            this.terrainColumnHorizontalDistance = Mth.sqrt(horizontalDistanceSq);
            float horizontalNorm = this.terrainColumnHorizontalDistance / Math.max(this.terrainRadius, 0.001F);
            this.terrainColumnCraterStrength = 1.0F - Mth.clamp(horizontalNorm, 0.0F, 1.0F);
            this.terrainColumnDepthLimit = Mth.ceil(Mth.lerp((float) Math.pow(this.terrainColumnCraterStrength, 0.52D),
                    this.terrainPenetrationDepth * 0.46F, this.terrainPenetrationDepth));
            this.terrainColumnPrepared = true;
        }
    }

    private void prepareBeamColumn() {
        while (this.beamDestructionActive && !this.beamColumnPrepared) {
            if (this.beamColumnIndex >= this.beamColumnCount) {
                this.beamDestructionActive = false;
                this.beamDestructionCompleted = true;
                return;
            }

            this.beamCurrentColumnX = this.beamColumnXs[this.beamColumnIndex];
            this.beamCurrentColumnZ = this.beamColumnZs[this.beamColumnIndex];
            this.beamCursorY = this.beamTopY;
            this.beamColumnPrepared = true;
        }
    }

    private void advanceTerrainColumn() {
        this.terrainColumnIndex++;
        resetTerrainColumnState();
        if (this.terrainColumnIndex >= this.terrainColumnCount) {
            this.terrainDestructionActive = false;
            this.terrainDestructionCompleted = true;
        }
    }

    private void advanceBeamColumn() {
        this.beamColumnIndex++;
        this.beamColumnPrepared = false;
        if (this.beamColumnIndex >= this.beamColumnCount) {
            this.beamDestructionActive = false;
            this.beamDestructionCompleted = true;
        }
    }

    private void resetTerrainColumnState() {
        this.terrainCursorY = this.terrainSurfaceTop;
        this.terrainCursorDepth = 1;
        this.terrainSurfaceStage = true;
        this.terrainColumnPrepared = false;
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

    private void tryDestroyBlock(ServerLevel serverLevel, BlockPos pos, float strength, boolean dropBlocks) {
        BlockState state = serverLevel.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(serverLevel, pos) < 0.0F) {
            return;
        }

        float clampedStrength = Mth.clamp(strength, 0.0F, 1.55F);
        float resistancePenalty = Mth.clamp(state.getBlock().getExplosionResistance() / 42.0F, 0.0F, 0.84F);
        if (clampedStrength <= 0.08F + resistancePenalty) {
            return;
        }

        serverLevel.destroyBlock(pos, dropBlocks, this);
    }

    public boolean isStrikePhase(float partialTick) {
        return this.tickCount + partialTick >= MARK_DURATION_TICKS;
    }

    public boolean isImpactPhase(float partialTick) {
        return this.tickCount + partialTick >= MARK_DURATION_TICKS + STRIKE_IMPACT_START_TICKS;
    }

    public float getIndicatorProgress(float partialTick) {
        return Math.min((this.tickCount + partialTick) / (float) MARK_DURATION_TICKS, 1.0F);
    }

    public float getStrikeProgress(float partialTick) {
        return Math.max(0.0F, Math.min((this.tickCount + partialTick - MARK_DURATION_TICKS) / (float) STRIKE_DURATION_TICKS, 1.0F));
    }

    public float getStrikeExpandProgress(float partialTick) {
        return Math.max(0.0F, Math.min((this.tickCount + partialTick - MARK_DURATION_TICKS) / (float) STRIKE_EXPAND_TICKS, 1.0F));
    }

    public float getStrikeImpactProgress(float partialTick) {
        float expand = getStrikeExpandProgress(partialTick);
        return Mth.clamp((expand - STRIKE_IMPACT_THRESHOLD) / (1.0F - STRIKE_IMPACT_THRESHOLD), 0.0F, 1.0F);
    }

    public float getStrikeFadeAlpha(float partialTick) {
        float fadeProgress = getStrikeFadeProgress(partialTick);
        if (fadeProgress <= 0.0F) {
            return 1.0F;
        }
        return 1.0F - fadeProgress * fadeProgress * (3.0F - 2.0F * fadeProgress);
    }

    public float getStrikeFadeProgress(float partialTick) {
        float strikeAge = this.tickCount + partialTick - MARK_DURATION_TICKS;
        if (strikeAge <= 0.0F) {
            return 0.0F;
        }
        float fadeStart = STRIKE_EXPAND_TICKS + STRIKE_HOLD_TICKS;
        if (strikeAge <= fadeStart) {
            return 0.0F;
        }
        return Mth.clamp((strikeAge - fadeStart) / (float) STRIKE_FADE_TICKS, 0.0F, 1.0F);
    }

    public float getStrikePostAlpha(float partialTick) {
        float strikeAge = this.tickCount + partialTick - MARK_DURATION_TICKS;
        float impactAge = strikeAge - STRIKE_IMPACT_START_TICKS;
        if (impactAge <= 0.0F) {
            return 0.0F;
        }
        float rise = Mth.clamp(impactAge / 4.0F, 0.0F, 1.0F);
        return rise * getStrikeFadeAlpha(partialTick);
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
