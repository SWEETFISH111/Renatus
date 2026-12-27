package io.github.seel110.space;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * 箱庭開きの黒い球（2026-12-28 ちびちゃん：術者から真っ黒な球が「ずわわわ」と掌握の半径まで広がり、それから中の者が世界へ移る）。
 * 見た目だけの入れ物：当たり判定も重さも持たず、保存もされない（読み込まれたら消える）。描くのは client/HakoniwaClient。
 * 半径は GROW tick かけて 0 から目標の半径まで広がり、そのあと HOLD tick 留まって消える。
 */
public class HakoniwaSphere extends Entity {

    public static final int GROW = 30;
    public static final int HOLD = 12;

    private static final EntityDataAccessor<Float> RADIUS = SynchedEntityData.defineId(HakoniwaSphere.class, EntityDataSerializers.FLOAT);

    public HakoniwaSphere(EntityType<? extends HakoniwaSphere> type, Level level) {
        super(type, level);
        noPhysics = true;
        setNoGravity(true);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(RADIUS, 8f);
    }

    public void setRadius(float r) {
        entityData.set(RADIUS, r);
    }

    public float targetRadius() {
        return entityData.get(RADIUS);
    }

    /** 今の半径（partialTick を含む）。0〜目標まで、はじめ速く終わりゆっくり広がる */
    public float radius(float partialTick) {
        float t = Math.min(1f, (tickCount + partialTick) / GROW);
        float eased = 1f - (1f - t) * (1f - t) * (1f - t);
        return targetRadius() * eased;
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide && tickCount > GROW + HOLD) {
            discard();
        }
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 160 * 160;
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        discard();
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }
}
