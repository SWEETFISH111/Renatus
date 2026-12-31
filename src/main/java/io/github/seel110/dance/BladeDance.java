package io.github.seel110.dance;

import io.github.seel110.Renatus;
import io.github.seel110.combat.SwordCore;
import io.github.seel110.combat.Targets;
import io.github.seel110.growth.Rank;
import io.github.seel110.job.PathLocks;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.profile.Profiles;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 剣舞姫の芯（1.0.39、ちびちゃんと決めた形。design/renatus-blade-dancer.md）。
 *
 * - 相方：踊る相手を一人決める（技能「相方取り」、または相方がいなければ最後に斬った相手）。「二人の相方」で2人まで
 * - 交刃：相方を斬り、相方からも斬られる。それが2秒以内にそろうと一度の打ち合い。熱気が溜まり、相方に刃痕が一つ刻まれる
 * - 巡り：相方の周り（5ブロック以内）を回り込んでから斬ると、熱気が多く溜まる。下がるだけ・突っ込むだけでは伸びない
 * - 刃痕：相方の体に残る（冷めない）。相方を替える・相方が死ぬと消える。終の舞で使う
 * - 熱気の段：20〜 相方への攻撃が伸びる／50〜 相方から受けた傷の一部が熱気に変わる（少し軽くもなる）／80〜 終の舞
 * - 強さ比べ：格上の相方ほど熱気と刃痕が多く溜まり、はるかに格下ではほとんど溜まらない
 * - 盾を持っていると、刃を交わす舞にならない（仕組みがすべて止まる）
 *
 * 剣舞姫になる前（踊り子の「舞い斬り」と剣士の「拍子」を持っているとき）から、打ち合いの数と一騎打ちの討伐は数える（なる条件のため）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class BladeDance {

    public static final String EXCHANGES = "blade_dancer.exchanges";
    public static final String DUEL_KILLS = "blade_dancer.duel_kills";
    /**
     * 一騎打ちで倒した数：一度でも刃を交わしてから、自分だけで倒した相方。相手の強さは問わない
     * （2026-12-29 ちびちゃん：強くなることにデメリットが出てはいけない。強さで縛ると、強くなるほど取りにくくなっていた）
     */
    static final int DUEL_EXCHANGES = 1;

    static final int SCAR_CAP = 12;
    static final double FINALE_HEAT = 80;
    static final double CIRCLE_RANGE = 5;

    static final class State {
        final List<UUID> partners = new ArrayList<>();
        final Map<UUID, Long> hitAt = new HashMap<>();
        final Map<UUID, Long> hitByAt = new HashMap<>();
        final Map<UUID, Double> lastAngle = new HashMap<>();
        final Map<UUID, Double> swept = new HashMap<>();
        final Map<UUID, Double> scarFrac = new HashMap<>();
        final Map<UUID, Integer> partnerHits = new HashMap<>();
        /** 相方ごとの交刃の回数（一騎打ちで倒した数の判定に使う。2026-12-29） */
        final Map<UUID, Integer> exchangesWith = new HashMap<>();
        long lastExchange = -1000;
        long lastHitByPartner = -1000;
        long lastCircled = -1000;
        long parryUntil;
        int bloodStacks;
        long bloodUntil;
        boolean shieldWarned;
        int shownScars = -1;
    }

    static final Map<UUID, State> STATES = new HashMap<>();
    /** 刃痕：相方のUUID → (剣舞姫のUUID → 数) */
    static final Map<UUID, Map<UUID, Integer>> SCARS = new HashMap<>();
    /** 相方に手を出した者（一騎打ちの討伐を数えるため）：相方のUUID → 攻撃した者 */
    static final Map<UUID, Set<UUID>> DAMAGERS = new HashMap<>();

    private BladeDance() {
    }

    static State state(Player player) {
        return STATES.computeIfAbsent(player.getUUID(), k -> new State());
    }

    static long now(Entity e) {
        return e.level().getGameTime();
    }

    public static boolean has(Entity e, String node) {
        return Perks.bladeDancer(e, node);
    }

    // ===== 誰に効くか =====

    /** 打ち合いを数えるか（剣舞姫になる前からも：舞い斬り＋拍子を持っている人） */
    public static boolean tracking(Player player) {
        return has(player, "partner") || (Perks.dancer(player, "spin_slash") && Perks.sword(player, "rhythm"));
    }

    static boolean shield(Player player) {
        return player.getOffhandItem().getItem() instanceof ShieldItem || player.getMainHandItem().getItem() instanceof ShieldItem;
    }

    /** 剣舞姫の仕組みが働いているか（相方取りを習得・型が合っている・盾を持っていない） */
    public static boolean active(Player player) {
        return has(player, "partner") && !PathLocks.isDormant(player, Perks.BLADE_DANCER) && !shield(player);
    }

    // ===== 強さ比べ =====

    public static double power(LivingEntity e) {
        AttributeInstance atk = e.getAttribute(Attributes.ATTACK_DAMAGE);
        double attack = atk == null ? 1 : atk.getValue();
        return Math.max(1, e.getMaxHealth()) * (1 + attack) * (1 + e.getArmorValue() / 20.0);
    }

    /** 相方との強さ比べ：格上ほど多く、はるかに格下ではほとんど溜まらない（0.03〜2.5倍） */
    public static double strength(ServerPlayer player, LivingEntity partner) {
        double ratio = power(partner) / power(player);
        double f = Math.sqrt(ratio);
        if (ratio < 0.1) {
            f = 0.03;
        }
        f = Math.max(0.03, Math.min(2.0, f));
        int dr = Rank.of(partner) - Rank.of(player);
        if (dr > 0) {
            f *= 1 + 0.25 * Math.min(dr, 4);
        }
        return Math.min(2.5, f);
    }

    /** 自分と同じかそれより上の相手か（一騎打ちの討伐の数え方） */
    static boolean worthy(ServerPlayer player, LivingEntity partner) {
        return power(partner) >= power(player) * 0.8 || Rank.of(partner) >= Math.max(1, Rank.of(player));
    }

    // ===== 相方 =====

    public static List<UUID> partners(Player player) {
        State s = STATES.get(player.getUUID());
        return s == null ? List.of() : s.partners;
    }

    public static boolean isPartner(Player player, Entity e) {
        return e != null && partners(player).contains(e.getUUID());
    }

    static int maxPartners(Player player) {
        return has(player, "ex_two_partners") ? 2 : 1;
    }

    public static void setPartner(ServerPlayer player, LivingEntity target, boolean announce) {
        State s = state(player);
        if (s.partners.contains(target.getUUID())) {
            if (announce) {
                Dances.say(player, "もう、この相手と踊っている");
            }
            return;
        }
        while (s.partners.size() >= maxPartners(player)) {
            UUID old = s.partners.remove(0);
            forget(player, s, old);
        }
        s.partners.add(target.getUUID());
        DAMAGERS.computeIfAbsent(target.getUUID(), k -> new HashSet<>());
        if (announce) {
            Dances.say(player, "「" + target.getName().getString() + "」と踊る");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.7f, 1.6f);
        }
    }

    /** 相方を手放す。「刃痕は消えず」がなければ刃痕も消える */
    static void forget(ServerPlayer player, State s, UUID partner) {
        s.hitAt.remove(partner);
        s.hitByAt.remove(partner);
        s.lastAngle.remove(partner);
        s.swept.remove(partner);
        s.scarFrac.remove(partner);
        s.partnerHits.remove(partner);
        s.exchangesWith.remove(partner);
        if (!has(player, "fi_keep_scars")) {
            clearScars(partner, player.getUUID());
        }
    }

    public static void releaseAll(ServerPlayer player) {
        State s = state(player);
        for (UUID id : new ArrayList<>(s.partners)) {
            forget(player, s, id);
        }
        s.partners.clear();
        Dances.say(player, "相方を手放した");
    }

    // ===== 刃痕 =====

    public static int scarCap(Player player) {
        return SCAR_CAP + (has(player, "ex_scar_deep") ? 6 : 0) + (has(player, "blade_finale") ? 6 : 0);
    }

    public static int scars(Player player, UUID partner) {
        Map<UUID, Integer> m = SCARS.get(partner);
        return m == null ? 0 : m.getOrDefault(player.getUUID(), 0);
    }

    /** 刃痕の数を決める（ほかの職業からも使える。1.0.39：影舞との絡み合いのため） */
    public static void setScars(Player player, UUID partner, int n) {
        if (n <= 0) {
            clearScars(partner, player.getUUID());
            return;
        }
        SCARS.computeIfAbsent(partner, k -> new HashMap<>()).put(player.getUUID(), Math.min(scarCap(player), n));
    }

    public static void clearScars(UUID partner, UUID dancer) {
        Map<UUID, Integer> m = SCARS.get(partner);
        if (m != null) {
            m.remove(dancer);
            if (m.isEmpty()) {
                SCARS.remove(partner);
            }
        }
    }

    /** 刃痕を刻む（端数は溜めておく）。ほかの職業からも使える */
    public static void addScars(ServerPlayer player, LivingEntity partner, double amount) {
        addScars(player, state(player), partner, amount);
    }

    /** 刃痕をすべて使う。使った数を返す（ほかの職業からも使える） */
    public static int consumeScars(Player player, UUID partner) {
        int n = scars(player, partner);
        clearScars(partner, player.getUUID());
        return n;
    }

    /** 刃痕を刻まれた相方が死んだときに呼ばれる（剣舞姫・死んだ相方・残っていた刃痕の数）。影舞などが使う */
    @FunctionalInterface
    public interface ScarDeathListener {
        void onDeath(ServerPlayer dancer, LivingEntity partner, int scars);
    }

    private static final List<ScarDeathListener> SCAR_DEATH = new ArrayList<>();

    public static void onScarredDeath(ScarDeathListener listener) {
        SCAR_DEATH.add(listener);
    }

    static void addScars(ServerPlayer player, State s, LivingEntity partner, double amount) {
        double frac = s.scarFrac.getOrDefault(partner.getUUID(), 0.0) + amount;
        int whole = (int) Math.floor(frac);
        s.scarFrac.put(partner.getUUID(), frac - whole);
        if (whole > 0) {
            int before = scars(player, partner.getUUID());
            setScars(player, partner.getUUID(), before + whole);
            int cap = scarCap(player);
            if (before < cap && scars(player, partner.getUUID()) >= cap) {
                SCAR_CAP_LISTENERS.forEach(l -> l.onCap(player, partner));
            }
        }
    }

    // ===== 熱気の段 =====

    public static double finaleHeat(Player player) {
        return has(player, "fi_entry") ? 70 : FINALE_HEAT;
    }

    /** 冷め方の倍率（Dances から）。血煙の舞：相方に3秒以内に斬られていれば冷めない。熱を抱く：相方が近いと冷めにくい */
    public static double coolingFactor(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        if (s == null || !active(player)) {
            return 1;
        }
        if (Dances.dancing(player, Dances.Dance.BLOODMIST) && now(player) - s.lastHitByPartner <= 60) {
            return 0;
        }
        double f = 1;
        if (now(player) - s.lastExchange <= 60) {
            f *= 0.25;
        }
        if (has(player, "fi_heatkeep") && nearestPartner(player, 5) != null) {
            f *= 0.6;
        }
        return f;
    }

    static LivingEntity entity(ServerPlayer player, UUID id) {
        Entity e = player.serverLevel().getEntity(id);
        return e instanceof LivingEntity l && l.isAlive() ? l : null;
    }

    /** いちばん近い相方（range 以内）。いなければ null */
    public static LivingEntity nearestPartner(ServerPlayer player, double range) {
        LivingEntity best = null;
        double bestD = range * range;
        for (UUID id : partners(player)) {
            LivingEntity e = entity(player, id);
            if (e != null && e.distanceToSqr(player) <= bestD) {
                best = e;
                bestD = e.distanceToSqr(player);
            }
        }
        return best;
    }

    static double missing(Player player) {
        return 1 - Math.max(0, Math.min(1, player.getHealth() / player.getMaxHealth()));
    }

    static int windowTicks(Player player) {
        return 40 + (has(player, "ex_window") ? 12 : 0);
    }

    // ===== 打ち合い =====

    static void tryExchange(ServerPlayer player, State s, LivingEntity partner) {
        Long a = s.hitAt.get(partner.getUUID());
        Long b = s.hitByAt.get(partner.getUUID());
        if (a == null || b == null || Math.abs(a - b) > windowTicks(player)) {
            return;
        }
        s.hitAt.remove(partner.getUUID());
        s.hitByAt.remove(partner.getUUID());
        exchange(player, s, partner);
    }

    /** 交刃がそろったときに呼ばれる（千刃の冠の加速する拍子など。1.0.55） */
    @FunctionalInterface
    public interface ExchangeListener {
        void onExchange(ServerPlayer dancer, LivingEntity partner);
    }

    private static final List<ExchangeListener> EXCHANGE = new ArrayList<>();

    public static void onExchange(ExchangeListener listener) {
        EXCHANGE.add(listener);
    }

    /** 刃痕が上限に届いた瞬間に呼ばれる（千刃の冠の満開。1.0.55） */
    @FunctionalInterface
    public interface ScarCapListener {
        void onCap(ServerPlayer dancer, LivingEntity partner);
    }

    private static final List<ScarCapListener> SCAR_CAP_LISTENERS = new ArrayList<>();

    public static void onScarCap(ScarCapListener listener) {
        SCAR_CAP_LISTENERS.add(listener);
    }

    /** 一騎打ちで、同格以上の相方を倒したときに呼ばれる（千刃の冠の斬り取り。1.0.55） */
    @FunctionalInterface
    public interface DuelKillListener {
        void onDuelKill(ServerPlayer dancer, LivingEntity partner);
    }

    private static final List<DuelKillListener> DUEL_KILL = new ArrayList<>();

    public static void onDuelKill(DuelKillListener listener) {
        DUEL_KILL.add(listener);
    }

    static void exchange(ServerPlayer player, State s, LivingEntity partner) {
        s.lastExchange = now(player);
        s.exchangesWith.merge(partner.getUUID(), 1, Integer::sum);
        EXCHANGE.forEach(l -> l.onExchange(player, partner));
        Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(EXCHANGES, 1)));
        io.github.seel110.playlog.PlayLog.count(player, "blade_dancer", "exchange", 1);
        if (!active(player)) {
            return;
        }
        double f = strength(player, partner);
        double heat = 6 * f;
        if (has(player, "ex_style")) {
            heat *= 1.3;
        }
        if (Dances.dancing(player, Dances.Dance.BLOOM)) {
            heat *= 1 + missing(player);
        }
        Dances.addHeat(player, heat);
        double scar = f;
        if (Dances.dancing(player, Dances.Dance.DUEL)) {
            scar *= 1.5;
        }
        if (has(player, "ex_twice") && player.getRandom().nextDouble() < 0.2) {
            scar += 1;
        }
        addScars(player, s, partner, scar);
        if (has(player, "ex_vigor")) {
            player.heal(player.getMaxHealth() * 0.01f);
        }
        // 剣の型（剣士・踊り子から根を張る）
        double styleMul = has(player, "st_master") ? 1.5 : 1;
        if (has(player, "st_katana") && SwordCore.katana(player) && Perks.sword(player, "rhythm")) {
            SwordCore.setCombo(player, Math.min(SwordCore.comboCap(player), SwordCore.combo(player) + (styleMul > 1 ? 2 : 1)));
        }
        if (has(player, "st_great") && SwordCore.greatsword(player)) {
            SwordCore.addBreakForced(player, partner, (float) (0.25 * styleMul));
        }
        if (has(player, "st_parry")) {
            s.parryUntil = now(player) + (long) (40 * styleMul);
        }
        if (has(player, "st_spin")) {
            float dmg = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.4 * styleMul);
            for (LivingEntity e : Targets.enemiesAround(player, partner.position(), 3)) {
                if (e != partner && e != player) {
                    e.invulnerableTime = 0;
                    e.hurt(player.damageSources().playerAttack(player), dmg);
                }
            }
        }
        // 刃に咲く（影舞との絡み合い）：打ち合うたびに、相方の足もとへ徒花が一つ
        if (has(player, "x_blade_bloom") && ShadowDance.active(player)) {
            ShadowDance.plant(player, partner.position().add(0, 0.3, 0), 16, 1.0);
        }
        // 血煙の舞：打ち合うたびに重なる
        if (Dances.dancing(player, Dances.Dance.BLOODMIST)) {
            s.bloodStacks = Math.min(8, s.bloodStacks + 1);
            s.bloodUntil = now(player) + 200;
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DIG_SPEED, 200,
                    Math.min(2, s.bloodStacks / 3), true, false));
        }
        ServerLevel level = player.serverLevel();
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CRIT, partner.getX(), partner.getY() + partner.getBbHeight() * 0.6, partner.getZ(), 8, 0.3, 0.3, 0.3, 0.3);
        level.playSound(null, partner.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 0.8f, 1.7f);
    }

    // ===== 毎tick =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        State s = STATES.get(player.getUUID());
        if (s == null) {
            return;
        }
        long now = now(player);
        // いなくなった相方を外す
        for (UUID id : new ArrayList<>(s.partners)) {
            Entity e = player.serverLevel().getEntity(id);
            if (!(e instanceof LivingEntity l) || !l.isAlive() || l.distanceToSqr(player) > 48 * 48) {
                s.partners.remove(id);
                forget(player, s, id);
            }
        }
        if (has(player, "partner") && shield(player)) {
            if (!s.shieldWarned) {
                s.shieldWarned = true;
                player.displayClientMessage(Component.literal("盾を構えたままでは、刃を交わす舞にならない……"), false);
            }
        }
        if (s.bloodStacks > 0 && now > s.bloodUntil) {
            s.bloodStacks = 0;
        }
        boolean active = active(player);
        for (UUID id : s.partners) {
            LivingEntity partner = entity(player, id);
            if (partner == null) {
                continue;
            }
            // 巡り：相方の周りをどれだけ回り込んだか
            double dx = player.getX() - partner.getX();
            double dz = player.getZ() - partner.getZ();
            if (dx * dx + dz * dz <= CIRCLE_RANGE * CIRCLE_RANGE) {
                double ang = Math.atan2(dz, dx);
                Double last = s.lastAngle.get(id);
                if (last != null) {
                    double d = ang - last;
                    while (d > Math.PI) {
                        d -= 2 * Math.PI;
                    }
                    while (d < -Math.PI) {
                        d += 2 * Math.PI;
                    }
                    s.swept.merge(id, Math.abs(d), Double::sum);
                }
                s.lastAngle.put(id, ang);
            } else {
                s.lastAngle.remove(id);
                s.swept.remove(id);
            }
            if (!active) {
                continue;
            }
            // 果し合いの舞：相方は10ブロックより遠くへ行けない（はるかに強い相手・魂の格が3つ上の相手は振りほどく）
            if (Dances.dancing(player, Dances.Dance.DUEL) && partner.distanceTo(player) > 10) {
                boolean resist = power(partner) > power(player) * 3 || Rank.of(partner) >= Rank.of(player) + 3;
                if (resist) {
                    if (now % 40 == 0) {
                        Dances.say(player, "相方は、果し合いの縛りを振りほどいた");
                    }
                } else {
                    Vec3 pull = player.position().subtract(partner.position()).normalize().scale(0.6);
                    partner.setDeltaMovement(pull.x, Math.max(0.1, pull.y), pull.z);
                    partner.hurtMarked = true;
                }
            }
            // 刃痕と相方の印は、剣舞姫にだけ見える
            if (now % 10 == 0) {
                showMarks(player, partner, scars(player, id));
            }
        }
        if (active && now % 5 == 0) {
            UUID first = s.partners.isEmpty() ? null : s.partners.get(0);
            int n = first == null ? 0 : scars(player, first);
            if (n != s.shownScars) {
                s.shownScars = n;
                CorePayloads.send(player, "scar", n, scarCap(player));
            }
        }
    }

    private static final DustParticleOptions SCAR = new DustParticleOptions(new Vector3f(0.85f, 0.1f, 0.2f), 0.6f);
    private static final DustParticleOptions THREAD = new DustParticleOptions(new Vector3f(0.95f, 0.85f, 0.9f), 0.4f);

    static void send(ServerPlayer player, ParticleOptions p, double x, double y, double z) {
        io.github.seel110.dance.DanceFx.particles(player.serverLevel(), player, p, true, x, y, z, 1, 0, 0, 0, 0);
    }

    static void showMarks(ServerPlayer player, LivingEntity partner, int scars) {
        double r = partner.getBbWidth() * 0.7 + 0.2;
        double h = partner.getBbHeight();
        // 相方の印：足もとに細い輪
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4 + player.tickCount * 0.05;
            send(player, THREAD, partner.getX() + Math.cos(a) * r, partner.getY() + 0.1, partner.getZ() + Math.sin(a) * r);
        }
        // 刃痕：体を斜めに横切る細い線を、数だけ
        for (int i = 0; i < scars; i++) {
            double a = i * 2.399963;
            double y0 = h * (0.25 + 0.6 * ((i * 0.37) % 1));
            for (int k = -1; k <= 1; k++) {
                double aa = a + k * 0.25;
                send(player, SCAR, partner.getX() + Math.cos(aa) * r, partner.getY() + y0 + k * 0.12, partner.getZ() + Math.sin(aa) * r);
            }
        }
    }

    // ===== ダメージ =====

    static boolean behind(LivingEntity attacker, LivingEntity target) {
        Vec3 look = target.getViewVector(1f).multiply(1, 0, 1);
        Vec3 to = attacker.position().subtract(target.position()).multiply(1, 0, 1);
        if (look.lengthSqr() < 1.0E-4 || to.lengthSqr() < 1.0E-4) {
            return false;
        }
        return look.normalize().dot(to.normalize()) < -0.3;
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        var source = event.getSource();
        LivingEntity attacker = source.getEntity() instanceof LivingEntity l ? l : null;
        // 剣舞姫が相方を斬る
        // 徒花（影舞の花）の一撃には、剣舞姫の倍率を重ねない（2026-12-31 ちびちゃん）
        if (attacker instanceof ServerPlayer player && source.getDirectEntity() == player && isPartner(player, victim) && active(player)
                && !soulHit(source) && !ShadowDance.blooming) {
            State s = state(player);
            double heat = Dances.heat(player);
            float mul = 1;
            if (heat >= 20) {
                mul *= (float) (1 + 0.2 * heat / 100);
            }
            if (has(player, "ci_back") && behind(player, victim)) {
                mul *= 1.3f;
            }
            if (Dances.dancing(player, Dances.Dance.DUEL)) {
                mul *= 1.2f;
            }
            if (Dances.dancing(player, Dances.Dance.BLOOM)) {
                mul *= (float) (1 + 0.6 * missing(player));
            }
            if (s.bloodStacks > 0) {
                mul *= 1 + 0.04f * s.bloodStacks;
            }
            float add = 0;
            if (has(player, "st_heavy")) {
                int hits = s.partnerHits.merge(victim.getUUID(), 1, Integer::sum);
                int n = scars(player, victim.getUUID());
                if (hits % 3 == 0 && n >= 6) {
                    add = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.08 * n * (has(player, "st_master") ? 1.5 : 1));
                }
            }
            event.setAmount(event.getAmount() * mul + add);
        }
        // 剣舞姫が受ける
        if (victim instanceof ServerPlayer player && attacker != null && attacker != player && active(player)) {
            State s = state(player);
            float amount = event.getAmount();
            if (isPartner(player, attacker)) {
                if (now(player) < s.parryUntil) {
                    amount *= 0.7f;
                    Dances.addHeat(player, 3);
                    s.parryUntil = 0;
                }
                if (Dances.heat(player) >= 50) {
                    double conv = has(player, "ex_wound") ? 0.4 : 0.25;
                    Dances.addHeat(player, amount * conv * 3);
                    amount *= 0.9f;
                }
            } else if (Dances.dancing(player, Dances.Dance.CHALLENGE)) {
                // 挑みの舞：誰に斬られても、少し熱気になる（刃痕は相方だけ）
                Dances.addHeat(player, 1.5);
            }
            if (s.bloodStacks > 0) {
                amount *= 1 + 0.03f * s.bloodStacks;
            }
            event.setAmount(amount);
        }
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        LivingEntity attacker = event.getSource().getEntity() instanceof LivingEntity l ? l : null;
        if (attacker != null) {
            Set<UUID> damagers = DAMAGERS.get(victim.getUUID());
            if (damagers != null) {
                damagers.add(attacker.getUUID());
            }
        }
    }

    /**
     * 刃を交わした（斬った・斬られた）の記録。耐性で無効になった一撃も含める（2026-12-30 ちびちゃん）ので、
     * 耐性の計算より前の「打ち込まれた」時点で見る
     */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void onStrike(LivingIncomingDamageEvent event) {
        if (event.getAmount() <= 0) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        var source = event.getSource();
        LivingEntity attacker = source.getEntity() instanceof LivingEntity l ? l : null;
        // 剣舞姫が斬った
        if (attacker instanceof ServerPlayer player && source.getDirectEntity() == player && victim != player && tracking(player)
                && !soulHit(source) && !ShadowDance.blooming) { // 魂の一撃・花の一撃は刃を交わしたことにならない
            State s = state(player);
            if (s.partners.isEmpty() && (Targets.isEnemy(player, victim) || victim instanceof Mob)) {
                setPartner(player, victim, false);
            }
            if (s.partners.contains(victim.getUUID())) {
                s.hitAt.put(victim.getUUID(), now(player));
                double need = Math.toRadians(has(player, "ci_wide") ? 40 : 60);
                if (s.swept.getOrDefault(victim.getUUID(), 0.0) >= need && active(player)) {
                    s.lastCircled = now(player);
                    double bonus = (has(player, "ci_step") ? 6 : 3) + (has(player, "ring_s") ? 2 : 0);
                    Dances.addHeat(player, bonus * strength(player, victim));
                    if (has(player, "ci_flow")) {
                        addScars(player, s, victim, strength(player, victim));
                    }
                    if (has(player, "ring_n") && has(player, "ring_e") && has(player, "ring_w") && has(player, "ring_s")) {
                        victim.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 30, 1));
                    }
                    if (has(player, "ring_w")) {
                        io.github.seel110.skill.SkillStates.start(player, Dances.STEP, 10);
                    }
                    io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.SWEEP_ATTACK, victim.getX(), victim.getY() + victim.getBbHeight() / 2, victim.getZ(), 1, 0, 0, 0, 0);
                }
                s.swept.put(victim.getUUID(), 0.0);
                tryExchange(player, s, victim);
            }
        }
    }

    /**
     * 剣舞姫が斬られた：耐性で0になった一撃は数えるが、かわして当たらなかった一撃（取り消された一撃）は数えない
     * （2026-12-30：千の舞でかわし続けながら交刃・刃痕・血煙が積み上がり、無傷のままダメージが膨らんでいた）
     */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    public static void onStruck(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide() || !(victim instanceof ServerPlayer player)) {
            return;
        }
        LivingEntity attacker = event.getSource().getEntity() instanceof LivingEntity l ? l : null;
        if (attacker != null && attacker != player && tracking(player)) {
            State s = STATES.get(player.getUUID());
            if (s != null && s.partners.contains(attacker.getUUID())) {
                s.hitByAt.put(attacker.getUUID(), now(player));
                s.lastHitByPartner = now(player);
                tryExchange(player, s, attacker);
            }
        }
    }

    /** 魂の一撃（九生の舞・葬送の舞の魂撃と、その魂の絶対のダメージ）。剣舞の上乗せは刃の一撃にだけ乗る（2026-12-30） */
    static boolean soulHit(net.minecraft.world.damagesource.DamageSource source) {
        return source.is(io.github.seel110.damage.DamageEvents.SOUL_ABSOLUTE)
                || source.typeHolder().unwrapKey().map(k -> k.location().getPath().equals("soul_blow")).orElse(false);
    }

    /** 狂い咲きの舞：食べ物と薬の癒しが半分 */
    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !Dances.dancing(player, Dances.Dance.BLOOM)) {
            return;
        }
        boolean foodOrPotion = StackWalker.getInstance().walk(frames -> frames.limit(24).anyMatch(f -> {
            String c = f.getClassName();
            return c.equals(net.minecraft.world.food.FoodData.class.getName())
                    || c.startsWith("net.minecraft.world.effect.") || c.contains("Potion");
        }));
        if (foodOrPotion) {
            event.setAmount(event.getAmount() * 0.5f);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead.level().isClientSide()) {
            return;
        }
        Set<UUID> damagers = DAMAGERS.remove(dead.getUUID());
        if (event.getSource().getEntity() instanceof ServerPlayer killer && tracking(killer) && isPartner(killer, dead)
                && damagers != null && damagers.stream().allMatch(killer.getUUID()::equals)
                && state(killer).exchangesWith.getOrDefault(dead.getUUID(), 0) >= DUEL_EXCHANGES) {
            Profiles.update(killer, p -> p.withSoul(p.soul().withCounterAdded(DUEL_KILLS, 1)));
            io.github.seel110.playlog.PlayLog.count(killer, "blade_dancer", "duel_kill", 1);
            DUEL_KILL.forEach(l -> l.onDuelKill(killer, dead));
        }
        Map<UUID, Integer> scarred = SCARS.remove(dead.getUUID());
        if (scarred != null && dead.level() instanceof ServerLevel level) {
            scarred.forEach((dancerId, n) -> {
                ServerPlayer dancer = level.getServer().getPlayerList().getPlayer(dancerId);
                if (dancer != null && n > 0) {
                    SCAR_DEATH.forEach(l -> l.onDeath(dancer, dead, n));
                }
            });
        }
        for (Map.Entry<UUID, State> e : STATES.entrySet()) {
            State s = e.getValue();
            if (s.partners.remove(dead.getUUID())) {
                s.hitAt.remove(dead.getUUID());
                s.hitByAt.remove(dead.getUUID());
                s.swept.remove(dead.getUUID());
                s.lastAngle.remove(dead.getUUID());
                s.scarFrac.remove(dead.getUUID());
                s.partnerHits.remove(dead.getUUID());
                s.exchangesWith.remove(dead.getUUID());
            }
        }
        if (dead instanceof ServerPlayer p) {
            STATES.remove(p.getUUID());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        State s = STATES.remove(id);
        if (s != null) {
            for (UUID p : s.partners) {
                clearScars(p, id);
            }
        }
    }

    /** 挑みの舞：周りの敵の気を引く（Dances.pulse から） */
    static void challenge(ServerPlayer player) {
        for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(12),
                m -> m instanceof Enemy && m.isAlive() && Rank.of(m) < Rank.of(player) + 3)) {
            mob.setTarget(player);
        }
    }
}
