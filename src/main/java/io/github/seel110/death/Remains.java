package io.github.seel110.death;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;

import java.util.Optional;
import java.util.UUID;

/**
 * 亡骸。何かが死ぬと5分間だけ残る（プレイヤー・飼っている動物・村人・名前を付けたモブ。ボスは残らない）。
 * 医療系の最上位技能「蘇生」をかけると生き返る。
 */
public class Remains extends Entity {

    public static final int LIFETIME = 20 * 60 * 5;

    private static final EntityDataAccessor<String> KIND = SynchedEntityData.defineId(Remains.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Optional<UUID>> OWNER = SynchedEntityData.defineId(Remains.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<String> OWNER_NAME = SynchedEntityData.defineId(Remains.class, EntityDataSerializers.STRING);
    /** 亡霊に宿られている（見えない・時間が止まる・蘇生できない） */
    private static final EntityDataAccessor<Boolean> POSSESSED = SynchedEntityData.defineId(Remains.class, EntityDataSerializers.BOOLEAN);

    /** モブの中身（生き返らせるときに使う） */
    private CompoundTag mob = new CompoundTag();
    /** プレイヤーの、死ぬ直前のRenatusのデータ（肉体・魂・不調）と手帳 */
    private CompoundTag snapshot = new CompoundTag();
    private int age;
    /** 蘇生を受け入れるかどうか、本人の返事を待っている */
    public boolean awaiting;

    /** クライアントで描画に使う、中身の生き物（描画側が作って入れておく） */
    public Object renderCache;

    public Remains(EntityType<? extends Remains> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(KIND, "minecraft:pig");
        builder.define(OWNER, Optional.empty());
        builder.define(OWNER_NAME, "");
        builder.define(POSSESSED, false);
    }

    public static Remains ofMob(ServerLevel level, Entity dead, CompoundTag data) {
        Remains remains = new Remains(DeathItems.REMAINS.get(), level);
        remains.entityData.set(KIND, BuiltInRegistries.ENTITY_TYPE.getKey(dead.getType()).toString());
        remains.mob = data;
        remains.place(dead);
        remains.setCustomName(Component.empty().append(dead.getDisplayName()).append("の亡骸"));
        return remains;
    }

    public static Remains ofPlayer(ServerLevel level, net.minecraft.server.level.ServerPlayer dead, CompoundTag snapshot) {
        Remains remains = new Remains(DeathItems.REMAINS.get(), level);
        remains.entityData.set(KIND, "minecraft:player");
        remains.entityData.set(OWNER, Optional.of(dead.getUUID()));
        remains.entityData.set(OWNER_NAME, dead.getGameProfile().getName());
        remains.snapshot = snapshot;
        remains.place(dead);
        remains.setCustomName(Component.empty().append(dead.getDisplayName()).append("の亡骸"));
        return remains;
    }

    private void place(Entity dead) {
        moveTo(dead.getX(), dead.getY(), dead.getZ(), dead.getYRot(), 0);
        setCustomNameVisible(true);
    }

    public ResourceLocation kind() {
        return ResourceLocation.parse(entityData.get(KIND));
    }

    public boolean isPlayer() {
        return entityData.get(OWNER).isPresent();
    }

    public Optional<UUID> owner() {
        return entityData.get(OWNER);
    }

    public String ownerName() {
        return entityData.get(OWNER_NAME);
    }

    public CompoundTag mobData() {
        return mob;
    }

    public CompoundTag snapshot() {
        return snapshot;
    }

    /** 亡霊に宿られているか（design/renatus-evolution-undead.md：奪われているあいだは時間が止まり、蘇生できない） */
    public boolean possessed() {
        return entityData.get(POSSESSED);
    }

    public void setPossessed(boolean value) {
        entityData.set(POSSESSED, value);
        setInvisible(value);
    }

    public int ticksLeft() {
        return LIFETIME - age;
    }

    /** 亡骸が消えるまでの時間を延ばす（医師の「看取り」）。残りが ticks より短ければ ticks にする */
    public void extendTo(int ticks) {
        if (ticksLeft() < ticks) {
            age = LIFETIME - ticks;
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (!isNoGravity()) {
            setDeltaMovement(getDeltaMovement().add(0, -0.04, 0));
        }
        move(MoverType.SELF, getDeltaMovement());
        setDeltaMovement(getDeltaMovement().multiply(0.5, 0.98, 0.5));
        if (onGround()) {
            setDeltaMovement(getDeltaMovement().multiply(0.5, -0.5, 0.5));
        }
        if (level() instanceof ServerLevel level) {
            if (!possessed()) {
                age++;
            } else if (tickCount % 100 == 0 && !io.github.seel110.race.Possession.heldBy(level, getUUID())) {
                // 宿っていた人がいなくなっていたら（落ちたなど）、元に戻す
                setPossessed(false);
            }
            if (age % 40 == 0 && !possessed()) {
                level.sendParticles(ParticleTypes.SOUL, getX(), getY() + 0.4, getZ(), 1, 0.3, 0.1, 0.3, 0.01);
            }
            if (age >= LIFETIME || getY() < level.getMinBuildHeight() - 64) {
                level.sendParticles(ParticleTypes.SOUL, getX(), getY() + 0.3, getZ(), 12, 0.4, 0.2, 0.4, 0.03);
                discard();
            }
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // 亡骸は、プレイヤーが叩くと崩れて消える（2026-12-30 ちびちゃん：プレイヤーの亡骸も）。
        // 宿られているあいだと、蘇生の呼びかけで魂の返事を待っているあいだだけは崩れない
        if (!possessed() && !awaiting && source.getEntity() instanceof net.minecraft.world.entity.player.Player
                && level() instanceof ServerLevel sl && !isRemoved()) {
            crumble(sl);
            return true;
        }
        return false;
    }

    /** 崩れて消える */
    public void crumble(ServerLevel sl) {
        sl.sendParticles(ParticleTypes.SOUL, getX(), getY() + 0.3, getZ(), 10, 0.4, 0.2, 0.4, 0.02);
        sl.sendParticles(ParticleTypes.POOF, getX(), getY() + 0.3, getZ(), 8, 0.4, 0.2, 0.4, 0.02);
        sl.playSound(null, blockPosition(), net.minecraft.sounds.SoundEvents.BONE_BLOCK_BREAK, net.minecraft.sounds.SoundSource.NEUTRAL, 0.8f, 0.9f);
        discard();
    }

    @Override
    public boolean isPickable() {
        return !possessed();
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(KIND, tag.getString("kind"));
        if (tag.hasUUID("owner")) {
            entityData.set(OWNER, Optional.of(tag.getUUID("owner")));
        }
        entityData.set(OWNER_NAME, tag.getString("owner_name"));
        mob = tag.getCompound("mob");
        snapshot = tag.getCompound("snapshot");
        age = tag.getInt("age");
        setPossessed(tag.getBoolean("possessed"));
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putString("kind", entityData.get(KIND));
        entityData.get(OWNER).ifPresent(uuid -> tag.putUUID("owner", uuid));
        tag.putString("owner_name", entityData.get(OWNER_NAME));
        tag.put("mob", mob);
        tag.put("snapshot", snapshot);
        tag.putInt("age", age);
        tag.putBoolean("possessed", possessed());
    }
}
