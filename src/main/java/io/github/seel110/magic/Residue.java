package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 澱（おり。殲滅の芯）。2026-12-24 ちびちゃんの案で作り直し：**魔法が降り注いだ空間そのものに溜まる**（前は当たった敵の体に溜まっていた）。
 *
 * - 地面を2×2ブロックの区画に分け、区画ごとに「誰の・どの属性の澱が・どれだけ」あるかを覚える（サーバーの記憶だけ。再起動で消える）
 * - 時間で抜ける（1秒に0.5。しみ込む澱で0.25。満タンの10から20秒くらい）。渦の中では抜けない
 * - 地面に属性の色の薄いもやとして見える（誰にでも。濃いほど多い）
 * - **それだけで効き目がある**：澱の上に立つ敵（澱を撒いた人の敵）に、量に応じた属性の害（火＝焼ける、水＝鈍る、風＝吹き飛ばされやすい、
 *   土＝体が重く跳べない、空間＝ときどき位置がずれる）。その属性の魔法を受けたときのダメージも増える（1につき+3%、しみ込む澱で+4%）
 * - 上限（10）まで溜まると、あふれて小さく爆ぜる（その区画の敵に。1体は1秒に1回まで）。爆ぜたあと4に減る
 * - 渦は周りの澱を真ん中へ集めて濃くする。天崩は周り18ブロックの自分の澱をいっせいに起爆する
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Residue {

    public static final double MAX = 10;
    private static final double AFTER_OVERFLOW = 4;

    /** 区画ひとつ */
    public static final class Pocket {
        public final int cx;
        public final int y;
        public final int cz;
        public UUID owner;
        /** 撒いた人（プレイヤー一覧にいないとき用。テストの偽プレイヤーなど） */
        java.lang.ref.WeakReference<ServerPlayer> ownerRef;
        public MagicElement element;
        public double amount;
        public double power;
        public boolean seeping;
        long pausedUntil;

        Pocket(int cx, int y, int cz) {
            this.cx = cx;
            this.y = y;
            this.cz = cz;
        }

        /** 区画の真ん中（足もとの高さ） */
        public Vec3 center() {
            return new Vec3(cx * 2 + 1, y, cz * 2 + 1);
        }

        AABB box() {
            return new AABB(cx * 2, y - 0.5, cz * 2, cx * 2 + 2, y + 2, cz * 2 + 2);
        }
    }

    private static final Map<ResourceKey<Level>, Map<Long, Pocket>> FIELDS = new HashMap<>();
    /** あふれた爆ぜを最後に受けた時刻（1体は1秒に1回まで） */
    private static final Map<UUID, Long> BURST_HIT = new HashMap<>();
    /** 見ている地面の澱の量の表示（最後に送った値） */
    private static final Map<UUID, Integer> SHOWN = new HashMap<>();

    private Residue() {
    }

    private static Map<Long, Pocket> field(Level level) {
        return FIELDS.computeIfAbsent(level.dimension(), k -> new HashMap<>());
    }

    private static long key(int cx, int y, int cz) {
        return BlockPos.asLong(cx, y, cz);
    }

    private static int cell(double coord) {
        return Math.floorDiv((int) Math.floor(coord), 2);
    }

    /** その場所の区画（なければ null）。少し上・下の高さも見る（段差や跳んでいるとき） */
    public static Pocket at(Level level, Vec3 pos) {
        Map<Long, Pocket> field = FIELDS.get(level.dimension());
        if (field == null || field.isEmpty()) {
            return null;
        }
        int cx = cell(pos.x);
        int cz = cell(pos.z);
        int y = (int) Math.floor(pos.y + 0.01);
        for (int dy : new int[]{0, -1, 1, -2}) {
            Pocket p = field.get(key(cx, y + dy, cz));
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    /** 地面の高さ（足もとの空気のブロックのy）。from から下へ探す。見つからなければ fallback */
    public static int groundY(Level level, double x, double z, double from, int fallback) {
        Vec3 top = new Vec3(x, from, z);
        BlockHitResult hit = level.clip(new ClipContext(top, top.add(0, -12, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, net.minecraft.world.phys.shapes.CollisionContext.empty()));
        if (hit.getType() == HitResult.Type.MISS) {
            return fallback;
        }
        return (int) Math.floor(hit.getLocation().y + 0.01);
    }

    /** 澱を溜める（その場所の区画に） */
    public static void add(ServerPlayer caster, Vec3 pos, MagicElement element, double amount, double power) {
        ServerLevel level = caster.serverLevel();
        int cx = cell(pos.x);
        int cz = cell(pos.z);
        int y = (int) Math.floor(pos.y + 0.01);
        Pocket p = field(level).computeIfAbsent(key(cx, y, cz), k -> new Pocket(cx, y, cz));
        if (p.owner != null && (!p.owner.equals(caster.getUUID()) || p.element != element)) {
            p.amount *= 0.5; // 別の人・別の属性の澱が来たら、前の澱は薄まって入れ替わる
        }
        p.owner = caster.getUUID();
        p.ownerRef = new java.lang.ref.WeakReference<>(caster);
        p.element = element;
        p.power = power;
        p.seeping = Perks.mage(caster, "seeping");
        p.amount = Math.min(MAX, p.amount + amount);
        if (p.amount >= MAX) {
            overflow(caster, p);
        }
    }

    /** 渦の中など：しばらく澱が抜けない */
    public static void pause(Level level, Vec3 center, double radius, int ticks) {
        long until = level.getGameTime() + ticks;
        for (Pocket p : near(level, center, radius)) {
            p.pausedUntil = Math.max(p.pausedUntil, until);
        }
    }

    /** 渦：周りの区画の澱を、真ん中の区画へ少しずつ集める（rate＝1回で動く割合）。真ん中は濃くなり、あふれれば爆ぜる */
    public static void gather(ServerPlayer caster, Vec3 center, double radius, double rate) {
        ServerLevel level = caster.serverLevel();
        Pocket middle = at(level, center);
        double moved = 0;
        MagicElement element = null;
        for (Pocket p : near(level, center, radius)) {
            if (p == middle || !caster.getUUID().equals(p.owner)) {
                continue;
            }
            double take = p.amount * rate;
            p.amount -= take;
            moved += take;
            element = p.element;
            // 澱が真ん中へ流れていく見た目
            Vec3 from = p.center().add(0, 0.2, 0);
            Vec3 dir = center.subtract(from);
            level.sendParticles(p.element.dust(1.0f), from.x, from.y, from.z, 1, 0.3, 0.05, 0.3, 0);
            level.sendParticles(ParticleTypes.CLOUD, from.x, from.y, from.z, 0, dir.x, 0.05, dir.z, 0.06);
        }
        if (moved > 0) {
            add(caster, center, middle != null && caster.getUUID().equals(middle.owner) ? middle.element : element, moved, middle != null ? middle.power : 1);
        }
    }

    /** 周りの区画 */
    public static List<Pocket> near(Level level, Vec3 center, double radius) {
        List<Pocket> list = new ArrayList<>();
        Map<Long, Pocket> field = FIELDS.get(level.dimension());
        if (field == null) {
            return list;
        }
        double r2 = (radius + 1.5) * (radius + 1.5);
        for (Pocket p : field.values()) {
            Vec3 c = p.center();
            double dx = c.x - center.x;
            double dz = c.z - center.z;
            if (dx * dx + dz * dz <= r2 && Math.abs(c.y - center.y) <= 6) {
                list.add(p);
            }
        }
        return list;
    }

    /** 天崩：周りの自分の澱を取り出して消す */
    public static List<Pocket> takeOwned(ServerPlayer caster, double radius) {
        ServerLevel level = caster.serverLevel();
        Map<Long, Pocket> field = FIELDS.get(level.dimension());
        List<Pocket> list = new ArrayList<>();
        if (field == null) {
            return list;
        }
        double r2 = radius * radius;
        Iterator<Pocket> it = field.values().iterator();
        while (it.hasNext()) {
            Pocket p = it.next();
            if (caster.getUUID().equals(p.owner) && p.center().distanceToSqr(caster.position()) <= r2 && p.amount > 0) {
                list.add(p);
                it.remove();
            }
        }
        return list;
    }

    /** 同じ属性の魔法を受けたときの倍率（澱1につき+3%、しみ込む澱で+4%）。立っている区画の澱で決まる */
    public static float amplifier(LivingEntity target, MagicElement element) {
        Pocket p = harmful(target);
        if (p == null || p.element.family() != element.family()) {
            return 1f;
        }
        return (float) (1 + p.amount * (p.seeping ? 0.04 : 0.03));
    }

    /** この相手に効く区画（撒いた人の敵のときだけ） */
    private static Pocket harmful(LivingEntity target) {
        if (target.level().isClientSide()) {
            return null;
        }
        Pocket p = at(target.level(), target.position());
        if (p == null || p.amount <= 0) {
            return null;
        }
        ServerPlayer owner = owner((ServerLevel) target.level(), p);
        if (owner == null || owner.level() != target.level() || !Targets.isEnemy(owner, target)) {
            return null;
        }
        return p;
    }

    private static ServerPlayer owner(ServerLevel level, Pocket p) {
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(p.owner);
        if (player == null && p.ownerRef != null) {
            ServerPlayer ref = p.ownerRef.get();
            if (ref != null && !ref.isRemoved()) {
                player = ref;
            }
        }
        return player;
    }

    /** あふれて小さく爆ぜる */
    private static void overflow(ServerPlayer caster, Pocket p) {
        ServerLevel level = caster.serverLevel();
        Vec3 c = p.center();
        float damage = (float) (3 * p.power);
        long now = level.getGameTime();
        for (LivingEntity other : level.getEntitiesOfClass(LivingEntity.class, p.box().inflate(0.75), e -> Targets.isEnemy(caster, e))) {
            Long last = BURST_HIT.get(other.getUUID());
            if (last != null && now - last < 20) {
                continue;
            }
            BURST_HIT.put(other.getUUID(), now);
            MagicEffects.strike(caster, other, p.element, damage, MagicEffects.Form.AREA);
        }
        AreaFx.burst(level, p.element, c, 1.2, false);
        level.playSound(null, BlockPos.containing(c), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.25f, 1.7f);
        p.amount = AFTER_OVERFLOW;
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Map<Long, Pocket> field = FIELDS.get(level.dimension());
        if (field == null || field.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        // 地面のもや（誰にでも見える。濃いほど多い）
        if (now % 10 == 0) {
            for (Pocket p : field.values()) {
                Vec3 c = p.center();
                int count = 1 + (int) Math.min(4, p.amount / 2.5);
                level.sendParticles(p.element.dust(0.9f + (float) (p.amount / MAX) * 0.6f), c.x, c.y + 0.12, c.z, count, 0.55, 0.04, 0.55, 0);
                if (p.amount >= 6 && level.random.nextInt(3) == 0) {
                    level.sendParticles(AreaFx.mist(p.element), c.x, c.y + 0.2, c.z, 1, 0.5, 0.05, 0.5, 0.005);
                }
            }
        }
        if (now % 20 != 0) {
            return;
        }
        BURST_HIT.values().removeIf(t -> now - t > 40);
        Iterator<Pocket> it = field.values().iterator();
        while (it.hasNext()) {
            Pocket p = it.next();
            if (now >= p.pausedUntil) {
                p.amount -= p.seeping ? 0.25 : 0.5;
            }
            if (p.amount <= 0.01) {
                it.remove();
                continue;
            }
            ServerPlayer owner = owner(level, p);
            if (owner == null || owner.level() != level) {
                continue;
            }
            for (LivingEntity living : level.getEntitiesOfClass(LivingEntity.class, p.box(), e -> Targets.isEnemy(owner, e))) {
                harm(owner, living, p);
            }
        }
    }

    /** 溜まった量に応じた属性の害（1秒ごと） */
    private static void harm(ServerPlayer owner, LivingEntity living, Pocket p) {
        double harm = p.amount * (p.seeping ? 1.5 : 1.0);
        switch (p.element.family()) {
            case FIRE -> {
                living.invulnerableTime = 0;
                living.hurt(p.element.damage(owner, null), (float) (0.15 * harm));
            }
            case WATER -> living.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, Math.min(3, (int) (harm / 3))));
            case EARTH -> living.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 0));
            case SPACE -> {
                if (harm >= 3 && living.getRandom().nextFloat() < 0.35f) {
                    living.teleportTo(living.getX() + (living.getRandom().nextDouble() - 0.5) * 1.2, living.getY(),
                            living.getZ() + (living.getRandom().nextDouble() - 0.5) * 1.2);
                }
            }
            default -> {
            }
        }
    }

    /** 風の澱：踏ん張れず吹き飛ばされやすい */
    @SubscribeEvent
    public static void onKnockback(LivingKnockBackEvent event) {
        Pocket p = harmful(event.getEntity());
        if (p != null && p.element.family() == MagicElement.WIND) {
            event.setStrength((float) (event.getStrength() * (1 + 0.1 * p.amount)));
        }
    }

    /** 土の澱：体が重くて跳べない */
    @SubscribeEvent
    public static void onJump(LivingEvent.LivingJumpEvent event) {
        Pocket p = harmful(event.getEntity());
        if (p != null && p.element.family() == MagicElement.EARTH) {
            LivingEntity living = event.getEntity();
            double keep = Math.max(0, 1 - 0.12 * p.amount);
            living.setDeltaMovement(living.getDeltaMovement().multiply(1, keep, 1));
        }
    }

    /** 見ている地面の澱の量（「情報を見る」キーで見える。殲滅の「降り注ぐ」を覚えた人だけ） */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 10 != 0 || !Perks.mage(player, "rain")) {
            return;
        }
        int value = 0;
        Vec3 from = player.getEyePosition();
        BlockHitResult hit = player.level().clip(new ClipContext(from, from.add(player.getLookAngle().scale(28)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.MISS) {
            Pocket p = at(player.level(), Vec3.atBottomCenterOf(hit.getBlockPos().above()));
            if (p != null) {
                value = (int) Math.ceil(p.amount);
            }
        }
        Integer shown = SHOWN.get(player.getUUID());
        if (shown == null || shown != value) {
            SHOWN.put(player.getUUID(), value);
            CorePayloads.send(player, "residue", value, (int) MAX);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SHOWN.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent event) {
        FIELDS.clear();
        BURST_HIT.clear();
        SHOWN.clear();
    }

    /** テスト用：その場所の澱の量 */
    public static double amountAt(Level level, Vec3 pos) {
        Pocket p = at(level, pos);
        return p == null ? 0 : p.amount;
    }
}
