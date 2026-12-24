package io.github.seel110.spirit;

import io.github.seel110.combat.Targets;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 精霊（design/renatus-spiritist.md「精霊」）。Modで一から作るモブ。
 *
 * - 死なない。倒されても、しばらく存在が薄れて見えなくなる（触れられない・戦わない）だけ。薄れが明けると戻る
 * - 地形をすり抜けて、持ち主の周りを漂う。持ち主がどれだけ速くても追いつき、離れすぎたらそばへ移る
 * - 見通せる相手（あいだに壁がない相手）にしか攻撃しない。壁の中にいるあいだも攻撃しない
 * - 保存しない（契約した精霊は SpiritPacts が持ち主のそばに呼び直す）
 */
public class Spirit extends PathfinderMob implements OwnableEntity {

    private static final EntityDataAccessor<Integer> KIND = SynchedEntityData.defineId(Spirit.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> SIZE = SynchedEntityData.defineId(Spirit.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> FADED = SynchedEntityData.defineId(Spirit.class, EntityDataSerializers.BOOLEAN);

    public enum Mode { FOLLOW, ATTACK, GUARD }

    @Nullable
    private UUID owner;
    /** 契約の枠（契約していなければ -1） */
    int slot = -1;
    /** 消える時刻（0なら消えない） */
    long expireAt;
    boolean great;
    /** 精霊招きで呼んだ（同時に呼べる数に数える） */
    boolean counted;
    float damage = 3;
    Mode mode = Mode.FOLLOW;
    @Nullable
    UUID commandTarget;
    @Nullable
    BlockPos guardPos;
    private int attackCooldown;
    private long fadedUntil;
    private final float phase;

    public Spirit(EntityType<? extends Spirit> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.setNoGravity(true);
        this.phase = level.random.nextFloat() * (float) (Math.PI * 2);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes().add(Attributes.MAX_HEALTH, 10).add(Attributes.MOVEMENT_SPEED, 0.4)
                .add(Attributes.FLYING_SPEED, 0.6).add(Attributes.FOLLOW_RANGE, 32);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(KIND, 0);
        builder.define(SIZE, 1f);
        builder.define(FADED, false);
    }

    public FieldKind kind() {
        return FieldKind.byIndex(entityData.get(KIND));
    }

    public float size() {
        return entityData.get(SIZE);
    }

    public boolean isFaded() {
        return entityData.get(FADED);
    }

    @Nullable
    @Override
    public UUID getOwnerUUID() {
        return owner;
    }

    private java.lang.ref.WeakReference<ServerPlayer> ownerRef = new java.lang.ref.WeakReference<>(null);

    @Nullable
    public ServerPlayer serverOwner() {
        if (owner == null || !(level() instanceof ServerLevel server)) {
            return null;
        }
        ServerPlayer cached = ownerRef.get();
        if (cached != null && !cached.isRemoved() && cached.getUUID().equals(owner)) {
            return cached;
        }
        ServerPlayer found = server.getServer().getPlayerList().getPlayer(owner);
        ownerRef = new java.lang.ref.WeakReference<>(found);
        return found;
    }

    // ===== 呼び出したとき =====

    /** その場の小精霊（招き・群れ招き）・大精霊 */
    void setupSummon(ServerPlayer player, FieldKind kind, int ticks, float dmg, float hp, float size, boolean isGreat) {
        owner = player.getUUID();
        ownerRef = new java.lang.ref.WeakReference<>(player);
        entityData.set(KIND, kind.ordinal());
        entityData.set(SIZE, size);
        expireAt = level().getGameTime() + ticks;
        damage = dmg;
        great = isGreat;
        setHealthMax(hp);
        refreshDimensions();
    }

    void setupPact(ServerPlayer player, int slotIndex, SpiritPacts.Pact pact) {
        owner = player.getUUID();
        ownerRef = new java.lang.ref.WeakReference<>(player);
        slot = slotIndex;
        expireAt = 0;
        refreshPact(player, pact);
        setHealth(getMaxHealth());
    }

    /** 契約精霊の強さ：育ち（1段ごとに攻撃+8%・体力+2）・絆（体力1.5倍・攻撃1.3倍）・昇華（大きく、1.5倍） */
    void refreshPact(ServerPlayer player, SpiritPacts.Pact pact) {
        entityData.set(KIND, pact.kind());
        float hp = 16 + 2 * (pact.level() - 1);
        float dmg = 4 * (1 + 0.08f * (pact.level() - 1));
        if (Perks.spirit(player, "bond")) {
            hp *= 1.5f;
            dmg *= 1.3f;
        }
        if (pact.ascended()) {
            hp *= 1.5f;
            dmg *= 1.5f;
        }
        damage = dmg;
        float size = pact.ascended() ? 1.6f : 1.15f;
        if (entityData.get(SIZE) != size) {
            entityData.set(SIZE, size);
            refreshDimensions();
        }
        float ratio = getHealth() / Math.max(1, getMaxHealth());
        var attr = getAttribute(Attributes.MAX_HEALTH);
        if (attr != null && attr.getBaseValue() != hp) {
            attr.setBaseValue(hp);
            setHealth(hp * ratio);
        }
        setCustomName(Component.literal((pact.ascended() ? "【昇】" : "") + pact.name() + " Lv" + pact.level()));
        setCustomNameVisible(true);
    }

    private void setHealthMax(float hp) {
        var attr = getAttribute(Attributes.MAX_HEALTH);
        if (attr != null) {
            attr.setBaseValue(hp);
        }
        setHealth(hp);
    }

    @Override
    public net.minecraft.world.entity.EntityDimensions getDefaultDimensions(net.minecraft.world.entity.Pose pose) {
        return super.getDefaultDimensions(pose).scale(entityData == null ? 1f : size());
    }

    // ===== 死なない =====

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (isFaded() || level().isClientSide) {
            return false;
        }
        if (source.getEntity() != null && owner != null && source.getEntity().getUUID().equals(owner)) {
            return false;
        }
        if (source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return super.hurt(source, amount);
        }
        if (amount >= getHealth()) {
            fade();
            return true;
        }
        return super.hurt(source, amount);
    }

    /** 存在が薄れる：しばらく見えなくなり、触れられず、戦わない */
    public void fade() {
        int ticks = slot >= 0 ? 600 : 400;
        fadedUntil = level().getGameTime() + ticks;
        entityData.set(FADED, true);
        setInvisible(true);
        setHealth(getMaxHealth());
        ServerPlayer o = serverOwner();
        if (o != null && slot >= 0) {
            o.displayClientMessage(Component.literal(getCustomName() == null ? "精霊の存在が薄れた" : getCustomName().getString() + "の存在が薄れた。しばらくすると戻ってくる"), true);
        }
        if (level() instanceof ServerLevel server) {
            server.sendParticles(kind().particle(), getX(), getY() + 0.3, getZ(), 20, 0.4, 0.4, 0.4, 0.05);
        }
    }

    @Override
    public boolean isPickable() {
        return !isFaded() && super.isPickable();
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    protected void registerGoals() {
    }

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        return false;
    }

    @Override
    public boolean canBeLeashed() {
        return false;
    }

    // ===== 動き =====

    @Override
    public void tick() {
        noPhysics = true;
        setNoGravity(true);
        super.tick();
        noPhysics = true;
        if (!level().isClientSide) {
            serverTick();
        }
    }

    private void serverTick() {
        long now = level().getGameTime();
        ServerPlayer o = serverOwner();
        if (o == null || !o.isAlive() || o.level() != level() || (expireAt > 0 && now > expireAt)) {
            if (level() instanceof ServerLevel server && !isFaded()) {
                server.sendParticles(kind().particle(), getX(), getY() + 0.3, getZ(), 12, 0.3, 0.3, 0.3, 0.02);
            }
            discard();
            return;
        }
        if (isFaded()) {
            if (now >= fadedUntil) {
                entityData.set(FADED, false);
                setInvisible(false);
                setHealth(getMaxHealth());
                teleportTo(o.getX(), o.getY() + 1.5, o.getZ());
            } else {
                Vec3 at = o.position().add(0, 1.5, 0);
                setPos(at.x, at.y, at.z);
                return;
            }
        }
        if (attackCooldown > 0) {
            attackCooldown--;
        }
        LivingEntity target = chooseTarget(o);
        Vec3 goal;
        if (target != null) {
            goal = target.position().add(0, target.getBbHeight() * 0.6, 0);
            Vec3 away = position().subtract(goal);
            if (away.lengthSqr() > 1.0E-4) {
                goal = goal.add(away.normalize().scale(1.2 + size() * 0.4));
            }
        } else if (mode == Mode.GUARD && guardPos != null) {
            double t = now / 30.0 + phase;
            goal = Vec3.atCenterOf(guardPos).add(Math.cos(t) * 1.5, 1.2, Math.sin(t) * 1.5);
        } else {
            double t = now / 40.0 + phase;
            goal = o.position().add(Math.cos(t) * 1.6, 1.6 + Math.sin(now / 15.0 + phase) * 0.2, Math.sin(t) * 1.6);
        }
        double ownerSpeed = o.position().distanceTo(new Vec3(o.xo, o.yo, o.zo));
        double step = Math.max(0.35, ownerSpeed * 1.6 + 0.1);
        Vec3 d = goal.subtract(position());
        double dist = d.length();
        if (target == null && o.distanceTo(this) > 14) {
            teleportTo(goal.x, goal.y, goal.z);
        } else if (dist > 0.05) {
            Vec3 move = d.scale(Math.min(1, step / dist));
            setPos(getX() + move.x, getY() + move.y, getZ() + move.z);
            setDeltaMovement(move);
            setYRot((float) (Math.atan2(-move.x, move.z) * 180 / Math.PI));
            yBodyRot = getYRot();
            yHeadRot = getYRot();
        }
        if (target != null && attackCooldown <= 0) {
            tryAttack(o, target);
        }
        if (now % 10 == 0 && level() instanceof ServerLevel server) {
            server.sendParticles(kind().particle(), getX(), getY() + 0.3 * size(), getZ(), 1, 0.15, 0.15, 0.15, 0.0);
            server.sendParticles(SpiritFx.dust(kind(), 0.9f), getX(), getY() + 0.3 * size(), getZ(), 2, 0.25 * size(), 0.25 * size(), 0.25 * size(), 0.0);
            if (great && now % 20 == 0) {
                // 大精霊のまわり（3ブロック）は、その場の主の領分
                SpiritFx.ring(server, kind(), position().add(0, -1.5, 0), 3, now * 0.05);
                server.sendParticles(SpiritFx.accent(kind()), getX(), getY() + 1, getZ(), 3, 1.2, 1, 1.2, 0);
            }
        }
    }

    @Nullable
    private LivingEntity chooseTarget(ServerPlayer o) {
        if (level() instanceof ServerLevel server) {
            if (commandTarget != null) {
                Entity e = server.getEntity(commandTarget);
                if (e instanceof LivingEntity l && l.isAlive() && l.distanceTo(o) < 32 && Targets.isEnemy(o, l)) {
                    return l;
                }
                commandTarget = null;
                if (mode == Mode.ATTACK) {
                    mode = Mode.FOLLOW;
                }
            }
            if (mode == Mode.GUARD && guardPos != null) {
                var list = Targets.enemiesAround(o, Vec3.atCenterOf(guardPos), 6);
                list.removeIf(e -> e instanceof Spirit);
                return list.isEmpty() ? null : list.get(0);
            }
            LivingEntity hurtByOwner = o.getLastHurtMob();
            if (hurtByOwner != null && hurtByOwner.isAlive() && o.tickCount - o.getLastHurtMobTimestamp() < 200
                    && hurtByOwner.distanceTo(o) < 16 && Targets.isEnemy(o, hurtByOwner)) {
                return hurtByOwner;
            }
            LivingEntity attacker = o.getLastHurtByMob();
            if (attacker != null && attacker.isAlive() && attacker.distanceTo(o) < 16 && Targets.isEnemy(o, attacker)) {
                return attacker;
            }
        }
        return null;
    }

    /** 見通せる相手にだけ当たる（壁の向こう・壁の中からは攻撃しない） */
    private void tryAttack(ServerPlayer o, LivingEntity target) {
        double reach = 2.2 + size() * 0.6;
        if (distanceTo(target) > reach + target.getBbWidth() / 2 || !hasLineOfSight(target) || !level().getBlockState(blockPosition()).getCollisionShape(level(), blockPosition()).isEmpty()) {
            return;
        }
        // 壁越しに攻めない：持ち主からも見えている相手だけ（守らせている場所の近くは、精霊から見えていればよい）
        boolean guarding = mode == Mode.GUARD && guardPos != null && target.position().distanceTo(Vec3.atCenterOf(guardPos)) <= 7;
        if (!guarding && !o.hasLineOfSight(target)) {
            return;
        }
        float amount = damage;
        if (great) {
            if (level() instanceof ServerLevel server) {
                SpiritFx.ring(server, kind(), target.position(), 3, tickCount * 0.1);
                SpiritFx.flourish(server, kind(), target.position().add(0, 0.5, 0), 1.2, 16);
            }
            for (LivingEntity e : Targets.enemiesAround(o, target.position(), 3)) {
                if (!(e instanceof Spirit)) {
                    strike(o, e, amount);
                }
            }
            attackCooldown = 30;
        } else {
            strike(o, target, amount);
            attackCooldown = 20;
        }
    }

    void strike(ServerPlayer o, LivingEntity e, float amount) {
        e.invulnerableTime = 0;
        if (e.hurt(kind().element.damage(o, this), amount)) {
            onHitEffect(e);
            SpiritPacts.grow(o, slot, amount);
        }
        if (level() instanceof ServerLevel server) {
            server.sendParticles(kind().particle(), e.getX(), e.getY() + e.getBbHeight() / 2, e.getZ(), 8, 0.3, 0.3, 0.3, 0.05);
        }
    }

    /** 種類ごとのおまけ（木は絡みつく、水は押し流す、風は浮かせる、土は重く、火は燃やす） */
    private void onHitEffect(LivingEntity e) {
        switch (kind()) {
            case WOOD -> e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
            case WATER -> e.knockback(0.4, getX() - e.getX(), getZ() - e.getZ());
            case WIND -> e.push(0, 0.25, 0);
            case EARTH -> e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WEAKNESS, 40, 0));
            case FIRE -> e.igniteForSeconds(2);
        }
    }

    @Override
    public boolean isAlliedTo(Entity other) {
        if (owner != null && (other.getUUID().equals(owner) || (other instanceof OwnableEntity own && owner.equals(own.getOwnerUUID())))) {
            return true;
        }
        return super.isAlliedTo(other);
    }

    @Override
    public boolean shouldShowName() {
        return slot >= 0 && !isFaded();
    }

    @Override
    protected boolean shouldDespawnInPeaceful() {
        return false;
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return isFaded() || super.isInvulnerableTo(source);
    }

    /** 持ち主がしゃがんで右クリック：何もしない（名札で呼び名を変えられるように、名札は通す） */
    @Override
    protected net.minecraft.world.InteractionResult mobInteract(Player player, net.minecraft.world.InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (slot >= 0 && owner != null && owner.equals(player.getUUID()) && stack.is(net.minecraft.world.item.Items.NAME_TAG)
                && stack.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME) && player instanceof ServerPlayer sp) {
            String name = stack.getHoverName().getString();
            SpiritPacts.update(sp, slot, p -> p.withName(name));
            refreshPact(sp, SpiritPacts.pacts(sp).get(slot));
            if (!sp.getAbilities().instabuild) {
                stack.shrink(1);
            }
            sp.displayClientMessage(Component.literal("呼び名を「" + name + "」にした"), true);
            return net.minecraft.world.InteractionResult.SUCCESS;
        }
        return net.minecraft.world.InteractionResult.PASS;
    }
}
