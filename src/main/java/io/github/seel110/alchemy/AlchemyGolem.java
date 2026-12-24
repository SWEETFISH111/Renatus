package io.github.seel110.alchemy;

import io.github.seel110.combat.Targets;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.capabilities.Capabilities;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * 錬成生命（design/renatus-alchemist.md「錬成生命」）。素材と本質から作る仮の命。
 *
 * - 見た目はアイアンゴーレムの形を、体の素材の色と大きさで変えたもの（仮）
 * - 小さな手伝い（worker）：ついてきて、近くに落ちた物を拾って持ち主に渡す。命じで畑の収穫・箱への運び込み・見張り。戦わない
 * - 戦う器（fighter）・大いなる器（great）：一緒に戦う
 * - 壊れる（死ぬ）。素材があれば作り直せる。確かな器がないと20分で崩れる
 * - 心の芽：倒した・収穫したぶん経験を積み、Lv10まで育つ（1つごとに体力+2・攻撃+0.5）
 * - 世界に保存される（持ち主がいないあいだは、その場でじっとしている）
 */
public class AlchemyGolem extends IronGolem implements OwnableEntity {

    public enum Body {
        CLAY("土くれ", 0xA9B2C0), STONE("石", 0x8C8C8C), IRON("鉄", 0xFFFFFF), WOOD("木", 0xB58A55);

        public final String label;
        public final int color;

        Body(String label, int color) {
            this.label = label;
            this.color = color;
        }

        static Body byIndex(int i) {
            return values()[Math.max(0, Math.min(values().length - 1, i))];
        }
    }

    public enum Size {
        WORKER("小さな手伝い", 0.45f), FIGHTER("戦う器", 0.75f), GREAT("大いなる器", 1.25f);

        public final String label;
        public final float scale;

        Size(String label, float scale) {
            this.label = label;
            this.scale = scale;
        }

        static Size byIndex(int i) {
            return values()[Math.max(0, Math.min(values().length - 1, i))];
        }
    }

    public enum Mode { FOLLOW, ATTACK, GUARD, WORK }

    private static final EntityDataAccessor<Integer> BODY = SynchedEntityData.defineId(AlchemyGolem.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> SIZE = SynchedEntityData.defineId(AlchemyGolem.class, EntityDataSerializers.INT);

    @Nullable
    private UUID owner;
    @Nullable
    private String ownerName;
    long expireAt;
    Mode mode = Mode.FOLLOW;
    @Nullable
    UUID commandTarget;
    @Nullable
    BlockPos guardPos;
    @Nullable
    BlockPos workPos;
    @Nullable
    BlockPos chestPos;
    int level = 1;
    int experience;
    final SimpleContainer carried = new SimpleContainer(9);
    private int workCooldown;

    public AlchemyGolem(EntityType<? extends IronGolem> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return IronGolem.createAttributes().add(Attributes.MAX_HEALTH, 20).add(Attributes.MOVEMENT_SPEED, 0.3)
                .add(Attributes.ATTACK_DAMAGE, 1).add(Attributes.FOLLOW_RANGE, 24);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(BODY, 0);
        builder.define(SIZE, 0);
    }

    public Body body() {
        return Body.byIndex(entityData.get(BODY));
    }

    public Size size() {
        return Size.byIndex(entityData.get(SIZE));
    }

    public boolean canFight() {
        return size() != Size.WORKER;
    }

    @Nullable
    @Override
    public UUID getOwnerUUID() {
        return owner;
    }

    @Nullable
    public ServerPlayer serverOwner() {
        if (owner == null || !(level() instanceof ServerLevel server)) {
            return null;
        }
        return server.getServer().getPlayerList().getPlayer(owner);
    }

    // =====================================================================
    // 作ったとき
    // =====================================================================

    void setup(ServerPlayer player, Body body, Size size) {
        owner = player.getUUID();
        ownerName = player.getGameProfile().getName();
        entityData.set(BODY, body.ordinal());
        entityData.set(SIZE, size.ordinal());
        expireAt = Perks.alchemist(player, "sturdy_vessel") ? 0 : level().getGameTime() + 20 * 60 * 20;
        refreshStats(true);
    }

    /** 体の素材・大きさ・育ちで強さを決める */
    void refreshStats(boolean heal) {
        Size s = size();
        Body b = body();
        double hp = switch (s) {
            case WORKER -> 20;
            case FIGHTER -> 40;
            case GREAT -> 120;
        };
        double dmg = switch (s) {
            case WORKER -> 0;
            case FIGHTER -> 6;
            case GREAT -> 16;
        };
        double speed = s == Size.GREAT ? 0.24 : 0.3;
        double armor = 0;
        switch (b) {
            case STONE -> {
                hp *= 1.5;
                armor += 4;
                speed *= 0.85;
            }
            case IRON -> {
                hp *= 1.3;
                dmg *= 1.5;
                armor += 2;
            }
            case WOOD -> {
                hp *= 0.9;
                speed *= 1.3;
            }
            default -> {
            }
        }
        ServerPlayer o = serverOwner();
        if (o != null && Perks.alchemist(o, "sturdy_vessel")) {
            hp *= 1.5;
        }
        hp += 2 * (level - 1);
        if (dmg > 0) {
            dmg += 0.5 * (level - 1);
        }
        set(Attributes.MAX_HEALTH, hp);
        set(Attributes.ATTACK_DAMAGE, Math.max(1, dmg));
        set(Attributes.MOVEMENT_SPEED, speed);
        set(Attributes.ARMOR, armor);
        set(Attributes.SCALE, s.scale);
        set(Attributes.KNOCKBACK_RESISTANCE, s == Size.GREAT ? 1.0 : s == Size.FIGHTER ? 0.6 : 0.2);
        refreshDimensions();
        if (heal) {
            setHealth(getMaxHealth());
        } else if (getHealth() > getMaxHealth()) {
            setHealth(getMaxHealth());
        }
        String name = (ownerName == null ? "" : ownerName + "の") + b.label + "の" + s.label
                + (level > 1 ? " Lv" + level : "");
        setCustomName(Component.literal(name));
        setCustomNameVisible(false);
    }

    private void set(net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr, double value) {
        AttributeInstance inst = getAttribute(attr);
        if (inst != null && inst.getBaseValue() != value) {
            inst.setBaseValue(value);
        }
    }

    /** 心の芽：経験を積む */
    void gainExperience(int amount) {
        ServerPlayer o = serverOwner();
        if (o == null || !Perks.alchemist(o, "budding_heart") || level >= 10) {
            return;
        }
        experience += amount;
        int need = 40 * level;
        if (experience >= need) {
            experience -= need;
            level++;
            refreshStats(false);
            heal(4);
            o.displayClientMessage(Component.literal(body().label + "の" + size().label + "が育った（Lv" + level + "）"), true);
            if (level() instanceof ServerLevel server) {
                server.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER, getX(), getY() + getBbHeight(), getZ(), 10, 0.4, 0.3, 0.4, 0);
            }
        }
    }

    // =====================================================================
    // 保存
    // =====================================================================

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (owner != null) {
            tag.putUUID("Owner", owner);
        }
        if (ownerName != null) {
            tag.putString("OwnerName", ownerName);
        }
        tag.putInt("Body", body().ordinal());
        tag.putInt("GolemSize", size().ordinal());
        tag.putLong("ExpireAt", expireAt);
        tag.putString("Mode", mode.name());
        if (guardPos != null) {
            tag.put("GuardPos", NbtUtils.writeBlockPos(guardPos));
        }
        if (workPos != null) {
            tag.put("WorkPos", NbtUtils.writeBlockPos(workPos));
        }
        if (chestPos != null) {
            tag.put("ChestPos", NbtUtils.writeBlockPos(chestPos));
        }
        tag.putInt("GolemLevel", level);
        tag.putInt("GolemExp", experience);
        tag.put("Carried", carried.createTag(registryAccess()));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("Owner")) {
            owner = tag.getUUID("Owner");
        }
        if (tag.contains("OwnerName")) {
            ownerName = tag.getString("OwnerName");
        }
        entityData.set(BODY, tag.getInt("Body"));
        entityData.set(SIZE, tag.getInt("GolemSize"));
        expireAt = tag.getLong("ExpireAt");
        try {
            mode = Mode.valueOf(tag.getString("Mode"));
        } catch (IllegalArgumentException e) {
            mode = Mode.FOLLOW;
        }
        guardPos = NbtUtils.readBlockPos(tag, "GuardPos").orElse(null);
        workPos = NbtUtils.readBlockPos(tag, "WorkPos").orElse(null);
        chestPos = NbtUtils.readBlockPos(tag, "ChestPos").orElse(null);
        level = Math.max(1, tag.getInt("GolemLevel"));
        experience = tag.getInt("GolemExp");
        carried.fromTag(tag.getList("Carried", 10), registryAccess());
    }

    // =====================================================================
    // 動き
    // =====================================================================

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.1, true) {
            @Override
            public boolean canUse() {
                return canFight() && super.canUse();
            }
        });
        goalSelector.addGoal(2, new GolemBrain());
        goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 6.0F));
        goalSelector.addGoal(8, new RandomLookAroundGoal(this));
    }

    @Override
    public void aiStep() {
        super.aiStep();
        if (level().isClientSide) {
            return;
        }
        if (expireAt > 0 && level().getGameTime() > expireAt) {
            crumble("時が来て、崩れた");
            return;
        }
        if (tickCount % 10 == 0) {
            chooseTarget();
        }
        if (tickCount % 5 == 0) {
            pickUpItems();
        }
    }

    private void crumble(String why) {
        ServerPlayer o = serverOwner();
        if (o != null) {
            o.displayClientMessage(Component.literal(body().label + "の" + size().label + "は" + why), true);
        }
        dropCarried();
        if (level() instanceof ServerLevel server) {
            server.sendParticles(new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK,
                    net.minecraft.world.level.block.Blocks.CLAY.defaultBlockState()), getX(), getY() + 0.5, getZ(), 30, 0.4, 0.5, 0.4, 0.1);
        }
        discard();
    }

    private void dropCarried() {
        for (int i = 0; i < carried.getContainerSize(); i++) {
            ItemStack s = carried.removeItemNoUpdate(i);
            if (!s.isEmpty()) {
                spawnAtLocation(s);
            }
        }
    }

    @Override
    public void die(DamageSource source) {
        ServerPlayer o = serverOwner();
        if (o != null && !level().isClientSide) {
            o.displayClientMessage(Component.literal(body().label + "の" + size().label + "が壊れた。素材があれば作り直せる"), false);
        }
        if (!level().isClientSide) {
            dropCarried();
        }
        super.die(source);
    }

    private void chooseTarget() {
        if (!canFight()) {
            setTarget(null);
            return;
        }
        ServerPlayer o = serverOwner();
        if (o == null || !(level() instanceof ServerLevel server)) {
            setTarget(null);
            return;
        }
        LivingEntity t = null;
        if (commandTarget != null) {
            Entity e = server.getEntity(commandTarget);
            if (e instanceof LivingEntity l && l.isAlive() && l.distanceTo(this) < 32 && Targets.isEnemy(o, l)) {
                t = l;
            } else {
                commandTarget = null;
                if (mode == Mode.ATTACK) {
                    mode = Mode.FOLLOW;
                }
            }
        }
        if (t == null && mode == Mode.GUARD && guardPos != null) {
            List<LivingEntity> list = Targets.enemiesAround(o, Vec3.atCenterOf(guardPos), 8);
            list.removeIf(e -> e instanceof AlchemyGolem || e == o);
            t = list.isEmpty() ? null : list.get(0);
        }
        if (t == null && o.level() == level() && o.distanceTo(this) < 20) {
            LivingEntity hurt = o.getLastHurtMob();
            if (hurt != null && hurt.isAlive() && o.tickCount - o.getLastHurtMobTimestamp() < 200 && Targets.isEnemy(o, hurt)) {
                t = hurt;
            }
            LivingEntity by = o.getLastHurtByMob();
            if (t == null && by != null && by.isAlive() && Targets.isEnemy(o, by)) {
                t = by;
            }
        }
        if (t != null && (t == o || !Targets.isEnemy(o, t))) {
            t = null;
        }
        setTarget(t);
    }

    @Override
    public boolean doHurtTarget(Entity target) {
        boolean hit = super.doHurtTarget(target);
        if (hit && target instanceof LivingEntity l && !l.isAlive()) {
            gainExperience((int) Math.max(4, l.getMaxHealth()));
        }
        return hit;
    }

    @Override
    public boolean isAlliedTo(Entity other) {
        if (owner != null && (other.getUUID().equals(owner) || (other instanceof OwnableEntity own && owner.equals(own.getOwnerUUID())))) {
            return true;
        }
        return super.isAlliedTo(other);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (source.getEntity() != null && owner != null && source.getEntity().getUUID().equals(owner) && !source.isCreativePlayer()) {
            return false;
        }
        return super.hurt(source, amount);
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public boolean canBeLeashed() {
        return true;
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        return body() == Body.IRON ? SoundEvents.IRON_GOLEM_HURT : body() == Body.WOOD ? SoundEvents.WOOD_HIT : SoundEvents.GRAVEL_HIT;
    }

    @Override
    protected SoundEvent getDeathSound() {
        return body() == Body.IRON ? SoundEvents.IRON_GOLEM_DEATH : SoundEvents.GRAVEL_BREAK;
    }

    // =====================================================================
    // 運ぶ・手伝う
    // =====================================================================

    private void pickUpItems() {
        if (size() != Size.WORKER || mode == Mode.GUARD) {
            return;
        }
        for (ItemEntity item : level().getEntitiesOfClass(ItemEntity.class, getBoundingBox().inflate(1.5))) {
            if (item.isAlive() && !item.hasPickUpDelay()) {
                ItemStack left = carried.addItem(item.getItem().copy());
                if (left.getCount() != item.getItem().getCount()) {
                    take(item, item.getItem().getCount() - left.getCount());
                    if (left.isEmpty()) {
                        item.discard();
                    } else {
                        item.setItem(left);
                    }
                }
            }
        }
    }

    boolean carrying() {
        return !carried.isEmpty();
    }

    /** 持ち主に渡す */
    private void handToOwner(ServerPlayer o) {
        for (int i = 0; i < carried.getContainerSize(); i++) {
            ItemStack s = carried.getItem(i);
            if (!s.isEmpty()) {
                o.getInventory().add(s);
                if (s.isEmpty()) {
                    carried.setItem(i, ItemStack.EMPTY);
                }
            }
        }
    }

    /** 箱に入れる */
    private boolean depositInto(BlockPos pos) {
        IItemHandler handler = level().getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        if (handler == null) {
            BlockEntity be = level().getBlockEntity(pos);
            if (!(be instanceof Container)) {
                return false;
            }
        }
        if (handler == null) {
            return false;
        }
        for (int i = 0; i < carried.getContainerSize(); i++) {
            ItemStack s = carried.getItem(i);
            for (int slot = 0; slot < handler.getSlots() && !s.isEmpty(); slot++) {
                s = handler.insertItem(slot, s, false);
            }
            carried.setItem(i, s);
        }
        return true;
    }

    /** 収穫：育ちきった作物を摘んで植え直す */
    private boolean harvestNear(BlockPos center) {
        if (!(level() instanceof ServerLevel server)) {
            return false;
        }
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-5, -1, -5), center.offset(5, 1, 5))) {
            BlockState state = server.getBlockState(pos);
            if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) {
                if (distanceToSqr(Vec3.atCenterOf(pos)) > 4) {
                    getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 1.0);
                    return true;
                }
                List<ItemStack> drops = Block.getDrops(state, server, pos, null, this, ItemStack.EMPTY);
                server.setBlock(pos, crop.getStateForAge(0), Block.UPDATE_ALL);
                server.levelEvent(2001, pos, Block.getId(state));
                boolean replanted = false;
                for (ItemStack d : drops) {
                    if (!replanted && d.getItem() == crop.getCloneItemStack(server, pos, state).getItem()) {
                        d.shrink(1);
                        replanted = true;
                    }
                    ItemStack left = carried.addItem(d);
                    if (!left.isEmpty()) {
                        spawnAtLocation(left);
                    }
                }
                gainExperience(1);
                return true;
            }
        }
        return false;
    }

    /** 持ち主の命令どおりに動く（ついてくる・守る・働く） */
    private class GolemBrain extends Goal {
        GolemBrain() {
            setFlags(EnumSet.of(Flag.MOVE));
        }

        @Override
        public boolean canUse() {
            return getTarget() == null;
        }

        @Override
        public void tick() {
            ServerPlayer o = serverOwner();
            switch (mode) {
                case GUARD -> {
                    if (guardPos != null && distanceToSqr(Vec3.atCenterOf(guardPos)) > 9) {
                        getNavigation().moveTo(guardPos.getX() + 0.5, guardPos.getY(), guardPos.getZ() + 0.5, 1.0);
                    }
                }
                case WORK -> {
                    if (workCooldown > 0) {
                        workCooldown--;
                        return;
                    }
                    workCooldown = 10;
                    if (carried.getItem(8).getCount() > 0 || (carrying() && carriedCount() > 48)) {
                        deliver(o);
                        return;
                    }
                    if (workPos != null && !harvestNear(workPos)) {
                        if (carrying()) {
                            deliver(o);
                        } else if (distanceToSqr(Vec3.atCenterOf(workPos)) > 16) {
                            getNavigation().moveTo(workPos.getX() + 0.5, workPos.getY(), workPos.getZ() + 0.5, 1.0);
                        }
                    }
                }
                default -> {
                    if (o == null || o.level() != level()) {
                        return;
                    }
                    double d = distanceToSqr(o);
                    if (d > 24 * 24) {
                        teleportTo(o.getX(), o.getY(), o.getZ());
                        getNavigation().stop();
                    } else if (d > 9) {
                        getNavigation().moveTo(o, 1.1);
                    } else {
                        getNavigation().stop();
                        if (carrying() && d < 6) {
                            handToOwner(o);
                        }
                    }
                }
            }
        }

        private void deliver(@Nullable ServerPlayer o) {
            if (chestPos != null) {
                if (distanceToSqr(Vec3.atCenterOf(chestPos)) > 6) {
                    getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.0);
                } else {
                    depositInto(chestPos);
                }
            } else if (o != null && o.level() == level()) {
                if (distanceToSqr(o) > 6) {
                    getNavigation().moveTo(o, 1.1);
                } else {
                    handToOwner(o);
                }
            }
        }
    }

    private int carriedCount() {
        int n = 0;
        for (int i = 0; i < carried.getContainerSize(); i++) {
            n += carried.getItem(i).getCount();
        }
        return n;
    }
}
