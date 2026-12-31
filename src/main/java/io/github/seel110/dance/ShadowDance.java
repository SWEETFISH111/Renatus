package io.github.seel110.dance;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.growth.Rank;
import io.github.seel110.job.PathLocks;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.profile.Profiles;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 影舞の芯（1.0.41、ちびちゃんと決めた形。design/renatus-shadow-dancer.md）。
 *
 * 「駆け抜け、斬りつけ、空間に咲く無数の徒花こそを舞の真髄とする。自らは影に徹し、迫る刃が喉笛をかききるまでその所在を悟らせない」
 *
 * - 駆け抜け：速く動いているあいだが一度の「駆け抜け」。そのあいだに斬った違う敵の数だけ熱気が溜まる（同じ敵を何度斬っても増えない）
 * - 徒花：斬った場所（空間の一点）に見えない花が残り、少し遅れて咲いてその場の敵を斬る。影にいるあいだに咲くと強い
 * - 影：近くの誰にも狙われていない（プレイヤーなら相手の視界の外）状態が少し続くと影に入る。はるかに格上の相手には見破られやすい
 * - 喉笛：影から斬った一撃はとても重い。斬ると影がはがれる
 * - 盾を持っていると、仕組みがすべて止まる（剣舞姫と同じ）
 *
 * 影舞になる前（踊り子の「影踏み」と狩人の「気配消し」を持っているとき）から、駆け抜けと影からの討伐は数える（なる条件のため）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ShadowDance {

    public static final String RUNS = "shadow_dancer.runs";
    /** 影踏みでとどめを刺した数（影舞の条件。2026-12-30） */
    public static final String STEP_KILLS = "shadow_dancer.step_kills";
    public static final String SHADE_KILLS = "shadow_dancer.shade_kills";

    static final int BASE_BLOSSOMS = 6;
    static final double RUN_SPEED = 0.22;

    record Blossom(ResourceKey<Level> dim, Vec3 pos, long bloomAt, double power) {
    }

    static final class State {
        boolean shade;
        int unseen;
        long reentryUntil = -1000;
        long keepShadeUntil = -1000;
        long deepShieldReady;
        boolean namedThisShade;
        // 駆け抜け
        boolean running;
        long lastFast = -1000;
        final Set<UUID> cut = new HashSet<>();
        long dashUntil = -1000;
        boolean dashFromShade;
        // 徒花
        final List<Blossom> blossoms = new ArrayList<>();
        Vec3 scatterFrom;
        // 喉笛・影からの討伐
        boolean oboroNext;
        long lastRunHit = -1000;
        int shownShade = -1;
        int shownBloom = -1;
        boolean shieldWarned;
        // 散り際（血桜舞う影の冠）：最後に喉笛を入れた相手と時刻
        UUID lastThroat;
        long lastThroatAt = -1000;
    }

    static final Map<UUID, State> STATES = new HashMap<>();
    /** 影から傷つけた相手 → (影舞, 時刻)：影からの討伐を数える */
    static final Map<UUID, Map<UUID, Long>> SHADE_HITS = new HashMap<>();
    /** 咲いている最中（咲いた一撃が、また花を植えたり喉笛になったりしないように） */
    public static boolean blooming;

    private ShadowDance() {
    }

    static State state(Player player) {
        return STATES.computeIfAbsent(player.getUUID(), k -> new State());
    }

    static long now(Entity e) {
        return e.level().getGameTime();
    }

    public static boolean has(Entity e, String node) {
        return Perks.shadowDancer(e, node);
    }

    // ===== 誰に効くか =====

    /** 駆け抜け・影からの討伐を数えるか（影舞になる前からも：影踏み＋気配消しを持っている人） */
    public static boolean tracking(Player player) {
        return has(player, "shade_root") || (Perks.dancer(player, "shadow_step") && Perks.hunter(player, "conceal"));
    }

    static boolean shield(Player player) {
        return player.getOffhandItem().getItem() instanceof ShieldItem || player.getMainHandItem().getItem() instanceof ShieldItem;
    }

    /** 影舞の仕組みが働いているか（影の足を習得・型が合っている・盾を持っていない） */
    public static boolean active(Player player) {
        return has(player, "shade_root") && !PathLocks.isDormant(player, Perks.SHADOW_DANCER) && !shield(player);
    }

    /** 影の中にいるか（喉笛の直後の名残りも含む） */
    public static boolean inShade(Player player) {
        State s = STATES.get(player.getUUID());
        return s != null && (s.shade || now(player) <= s.keepShadeUntil);
    }

    // ===== 強さ比べ =====

    /** 相手がこちらより「はるかに格上」か（影を見破る） */
    static boolean farStronger(ServerPlayer player, LivingEntity other) {
        return BladeDance.power(other) > BladeDance.power(player) * 3 || Rank.of(other) >= Rank.of(player) + 2;
    }

    // ===== 影 =====

    static int shadeDelay(ServerPlayer player, State s) {
        if (now(player) <= s.reentryUntil) {
            return 8;
        }
        int d = has(player, "s_heart") ? 22 : 30;
        if (Dances.dancing(player, Dances.Dance.DEEPSHADE)) {
            d = (int) Math.round(d * 0.3);
        }
        return d;
    }

    /** 誰かに見つかっているか */
    static boolean noticed(ServerPlayer player) {
        boolean ignoreChallenge = BladeDance.has(player, "x_omote") && Dances.dancing(player, Dances.Dance.CHALLENGE);
        boolean ignorePartner = has(player, "x_ura") && Dances.dancing(player, Dances.Dance.DUEL);
        boolean ring = has(player, "rs_n") && has(player, "rs_e") && has(player, "rs_w") && has(player, "rs_s");
        double cone = Dances.dancing(player, Dances.Dance.DEEPSHADE) ? 0.75 : 0.5;
        // 血桜の夜（冠）：見られても狙われても影のまま。はるかに格上だけは見破る
        boolean night = ChizakuraCrown.night(player);
        for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(24), Entity::isAlive)) {
            if (io.github.seel110.party.Party.isAlly(player, mob)) {
                continue;
            }
            boolean strong = farStronger(player, mob);
            if (night && !strong) {
                continue;
            }
            if (mob.getTarget() == player) {
                if (ignoreChallenge) {
                    continue;
                }
                if (ignorePartner && BladeDance.isPartner(player, mob)) {
                    continue;
                }
                return true;
            }
            // はるかに格上は、狙っていなくても近くで見ていれば見破る（円の影：その距離が半分）
            double near = ring ? 4 : 8;
            if (strong && mob.distanceToSqr(player) <= near * near && mob.hasLineOfSight(player)) {
                return true;
            }
        }
        for (ServerPlayer other : player.serverLevel().players()) {
            if (other == player || other.isSpectator() || !other.isAlive() || other.distanceToSqr(player) > 24 * 24
                    || io.github.seel110.party.Party.isAlly(player, other)) {
                continue;
            }
            if (ignorePartner && BladeDance.isPartner(player, other)) {
                continue;
            }
            boolean strong = farStronger(player, other);
            if (night && !strong) {
                continue;
            }
            double c = strong ? (ring ? 0.25 : 0.0) : cone;
            Vec3 to = player.getEyePosition().subtract(other.getEyePosition());
            double dist = to.length();
            if (dist < 1.0E-3) {
                return true;
            }
            boolean inView = other.getViewVector(1f).normalize().dot(to.scale(1 / dist)) > c;
            if (inView && other.hasLineOfSight(player)) {
                return true;
            }
            // はるかに格上は、背後でも気配で気づく（4ブロック）
            if (strong && dist <= (ring ? 2 : 4)) {
                return true;
            }
        }
        return false;
    }

    static void enterShade(ServerPlayer player, State s) {
        s.shade = true;
        s.namedThisShade = false;
        if (active(player)) {
            io.github.seel110.dance.DanceFx.particles(player.serverLevel(), player, ParticleTypes.SMOKE, true, player.getX(), player.getY() + 0.8, player.getZ(), 6, 0.3, 0.4, 0.3, 0.01);
        }
    }

    /** 影がはがれる（喉笛・見つかった） */
    static void breakShade(ServerPlayer player, State s) {
        s.shade = false;
        s.unseen = 0;
    }

    // ===== 徒花 =====

    public static int blossomCap(Player player) {
        int cap = BASE_BLOSSOMS;
        if (has(player, "b_cap")) {
            cap += 4;
        }
        if (has(player, "b_master")) {
            cap += 4;
        }
        if (has(player, "m_finale")) {
            cap += 4;
        }
        // 満ちる徒花（血桜舞う影の冠）：真×3・写し×2
        return (int) Math.round(cap * ChizakuraCrown.capMultiplier(player));
    }

    public static int blossoms(Player player) {
        State s = STATES.get(player.getUUID());
        return s == null ? 0 : s.blossoms.size();
    }

    static int bloomDelay(ServerPlayer player, State s) {
        int d = has(player, "b_fast") ? 18 : 30;
        if (has(player, "m_run_bloom2") && s.running) {
            d = Math.max(6, d / 2);
        }
        return d;
    }

    /** 徒花を一つ植える（ほかの職業からも使える。1.0.41：剣舞姫との絡み合い）。上限なら植えない */
    public static boolean plant(ServerPlayer player, Vec3 pos, int delay, double power) {
        State s = state(player);
        if (s.blossoms.size() >= blossomCap(player)) {
            return false;
        }
        s.blossoms.add(new Blossom(player.level().dimension(), pos, now(player) + Math.max(1, delay), power));
        return true;
    }

    static boolean plant(ServerPlayer player, Vec3 pos) {
        State s = state(player);
        return plant(player, pos, bloomDelay(player, s), 1.0);
    }

    static double bloomRadius(Player player) {
        return has(player, "b_spread") ? 3.0 : 1.8;
    }

    /** 花が同じ相手に当たった時（0.5秒のうちは、ほかの花は当たらない） */
    private static final Map<UUID, Long> BLOOM_HITS = new HashMap<>();
    public static final int BLOOM_WINDOW = 10;
    /** 今咲いている花の中の倍率（MultiplierCap が読む） */
    public static double bloomInner = 1;

    static boolean firstBloomOn(ServerPlayer player, LivingEntity target) {
        long now = player.level().getGameTime();
        Long last = BLOOM_HITS.get(target.getUUID());
        if (last != null && now - last < BLOOM_WINDOW) {
            return false;
        }
        BLOOM_HITS.put(target.getUUID(), now);
        if (BLOOM_HITS.size() > 512) {
            BLOOM_HITS.values().removeIf(t -> now - t > BLOOM_WINDOW);
        }
        return true;
    }

    /** 一つ咲かせる */
    static void bloom(ServerPlayer player, State s, Blossom b, double extra) {
        if (!player.level().dimension().equals(b.dim())) {
            return;
        }
        ServerLevel level = player.serverLevel();
        boolean shade = inShade(player);
        double mul = 0.6 * b.power() * extra;
        if (shade) {
            mul *= has(player, "b_master") ? 2.0 : 1.5;
        }
        if (has(player, "b_deep")) {
            mul *= 1.25;
        }
        if (has(player, "m_crown")) {
            mul *= 1.25;
        }
        // 重ね咲き：近くの自分の花を一緒に咲かせて、まとめて強くする
        if (has(player, "b_stack")) {
            int merged = 0;
            for (Iterator<Blossom> it = s.blossoms.iterator(); it.hasNext(); ) {
                Blossom o = it.next();
                if (o.dim().equals(b.dim()) && o.pos().distanceToSqr(b.pos()) <= 1.5 * 1.5) {
                    it.remove();
                    merged++;
                }
            }
            mul *= 1 + 0.3 * merged;
        }
        float dmg = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * mul);
        double r = bloomRadius(player);
        blooming = true;
        // 花の中の倍率（攻撃力×0.6から見た分）。倍率の上限（足し算の重なり）の中に入れる（2026-12-31 ちびちゃん）
        bloomInner = mul / 0.6;
        try {
            for (LivingEntity e : Targets.enemiesAround(player, b.pos(), r)) {
                if (e == player) {
                    continue;
                }
                // 影舞は多対一の職業：花は一人に続けて当たらない。0.5秒のうちに同じ相手へ当たる花は1つだけ（2026-12-31 ちびちゃん）
                if (!firstBloomOn(player, e)) {
                    continue;
                }
                e.invulnerableTime = 0;
                float before = e.getHealth();
                e.hurt(player.damageSources().playerAttack(player), dmg);
                ChizakuraCrown.onBloomDamage(player, Math.max(0, before - Math.max(0, e.getHealth())));
                if (shade) {
                    markShadeHit(player, e);
                }
                if (has(player, "b_petal")) {
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 20, 1));
                }
                // 咲き移り：相方の上で咲くと、刃痕が一つ増える
                if (has(player, "x_bloom_scar") && BladeDance.active(player) && BladeDance.isPartner(player, e)) {
                    BladeDance.addScars(player, e, 1);
                }
            }
        } finally {
            blooming = false;
            bloomInner = 1;
        }
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CHERRY_LEAVES, b.pos().x, b.pos().y + 0.6, b.pos().z, 14, r * 0.4, 0.4, r * 0.4, 0.02);
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SWEEP_ATTACK, b.pos().x, b.pos().y + 0.8, b.pos().z, 1, 0, 0, 0, 0);
        level.playSound(null, b.pos().x, b.pos().y, b.pos().z, SoundEvents.CHERRY_LEAVES_BREAK, SoundSource.PLAYERS, 0.8f, 1.4f);
        // 連鎖咲き：近くの自分の花が、すぐに咲く
        if (has(player, "b_chain")) {
            for (int i = 0; i < s.blossoms.size(); i++) {
                Blossom o = s.blossoms.get(i);
                if (o.dim().equals(b.dim()) && o.pos().distanceToSqr(b.pos()) <= 9 && o.bloomAt() > now(player) + 2) {
                    s.blossoms.set(i, new Blossom(o.dim(), o.pos(), now(player) + 2, o.power() * 1.2));
                }
            }
        }
    }

    /** 植えてある花をすべて今すぐ咲かせる（百花繚乱・仇花一閃）。咲かせた数を返す */
    public static int bloomAll(ServerPlayer player, double extra) {
        State s = state(player);
        List<Blossom> all = new ArrayList<>(s.blossoms);
        s.blossoms.clear();
        for (Blossom b : all) {
            bloom(player, s, b, extra);
        }
        return all.size();
    }

    static void markShadeHit(ServerPlayer player, LivingEntity victim) {
        SHADE_HITS.computeIfAbsent(victim.getUUID(), k -> new HashMap<>()).put(player.getUUID(), now(player));
    }

    // ===== 冷め方（Dances から） =====

    public static double coolingFactor(ServerPlayer player) {
        State s = STATES.get(player.getUUID());
        if (s == null || !active(player)) {
            return 1;
        }
        double f = 1;
        if (now(player) - s.lastRunHit <= 60) {
            f *= 0.25;
        }
        if (has(player, "rs_s") && s.shade) {
            f *= 0.5;
        }
        return f;
    }

    // ===== 毎tick =====

    private static final DustParticleOptions BUD = new DustParticleOptions(new Vector3f(1.0f, 0.75f, 0.85f), 0.5f);

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        boolean tracking = tracking(player);
        State s = STATES.get(player.getUUID());
        if (!tracking && s == null) {
            return;
        }
        if (s == null) {
            s = state(player);
        }
        long now = now(player);
        boolean active = active(player);
        if (has(player, "shade_root") && shield(player) && !s.shieldWarned) {
            s.shieldWarned = true;
            player.displayClientMessage(Component.literal("盾を構えたままでは、影に溶けられない……"), false);
        }
        // 影
        if (now % 4 == 0) {
            if (noticed(player)) {
                if (s.shade) {
                    breakShade(player, s);
                }
                s.unseen = 0;
            } else if (!s.shade) {
                s.unseen += 4;
                if (s.unseen >= shadeDelay(player, s)) {
                    enterShade(player, s);
                }
            }
        }
        if (active && s.shade && now % 20 == 0) {
            if (has(player, "rs_e")) {
                player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 260, 0, true, false));
            }
            if (has(player, "rs_w")) {
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 30, 0, true, false));
            }
            if (has(player, "rs_s")) {
                Dances.addHeat(player, 1);
            }
        }
        // 駆け抜け
        double moved = player.position().subtract(player.xo, player.yo, player.zo).horizontalDistance();
        boolean fast = moved >= RUN_SPEED || now <= s.dashUntil;
        if (fast) {
            if (!s.running) {
                s.running = true;
                s.cut.clear();
            }
            s.lastFast = now;
        } else if (s.running && now - s.lastFast > (has(player, "r_long") ? 25 : 15)) {
            endRun(player, s);
        }
        if (!active) {
            s.blossoms.clear();
            sendHud(player, s, false);
            return;
        }
        // 散華の舞：動いた跡に徒花を撒く
        if (Dances.dancing(player, Dances.Dance.SCATTER)) {
            if (s.scatterFrom == null || s.scatterFrom.distanceToSqr(player.position()) >= 1.5 * 1.5) {
                s.scatterFrom = player.position();
                plant(player, player.position(), bloomDelay(player, s) + 10, 0.7);
            }
        } else {
            s.scatterFrom = null;
        }
        // 花が咲く
        if (!s.blossoms.isEmpty()) {
            List<Blossom> due = new ArrayList<>();
            for (Iterator<Blossom> it = s.blossoms.iterator(); it.hasNext(); ) {
                Blossom b = it.next();
                if (!b.dim().equals(player.level().dimension()) || b.pos().distanceToSqr(player.position()) > 64 * 64) {
                    it.remove();
                } else if (now >= b.bloomAt()) {
                    it.remove();
                    due.add(b);
                }
            }
            for (Blossom b : due) {
                bloom(player, s, b, 1);
            }
            // 蕾は影舞にだけ見える
            if (now % 10 == 0) {
                for (Blossom b : s.blossoms) {
                    io.github.seel110.dance.DanceFx.particles(player.serverLevel(), player, BUD, true, b.pos().x, b.pos().y + 0.5, b.pos().z, 1, 0.05, 0.05, 0.05, 0);
                }
            }
        }
        sendHud(player, s, true);
    }

    static void sendHud(ServerPlayer player, State s, boolean active) {
        if (player.tickCount % 5 != 0) {
            return;
        }
        int shade = active && s.shade ? 1 : 0;
        if (shade != s.shownShade) {
            s.shownShade = shade;
            CorePayloads.send(player, "shade", shade, 1);
        }
        int bloom = active ? s.blossoms.size() : 0;
        if (bloom != s.shownBloom) {
            s.shownBloom = bloom;
            CorePayloads.send(player, "bloom", bloom, blossomCap(player));
        }
    }

    static void endRun(ServerPlayer player, State s) {
        int n = s.cut.size();
        s.running = false;
        s.cut.clear();
        if (n >= 5) {
            Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(RUNS, 1)));
            io.github.seel110.playlog.PlayLog.count(player, "shadow_dancer", "run", 1);
            if (active(player)) {
                Dances.addHeat(player, 2 * (n - 4));
                if (has(player, "r_chain")) {
                    io.github.seel110.skill.SkillActions.resetCooldown(player, ShadowDancerSkills.RUN.id());
                }
                if (has(player, "r_master")) {
                    player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 60, 1, true, true));
                    state(player).oboroNext = true;
                }
                Dances.say(player, "駆け抜けた――" + n + "の刃");
            }
        }
    }

    /** 影走り（技能）から：駆け抜けを始める */
    static void startDash(ServerPlayer player, int ticks) {
        State s = state(player);
        s.dashUntil = now(player) + ticks;
        s.dashFromShade = inShade(player);
        if (!s.running) {
            s.running = true;
            s.cut.clear();
        }
        s.lastFast = now(player);
        // 狙い外し：狙ってきている格下のモブの狙いを外す
        if (has(player, "s_slip")) {
            for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(8),
                    m -> m.getTarget() == player && !farStronger(player, m))) {
                mob.setTarget(null);
            }
        }
    }

    // ===== ダメージ =====

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        var source = event.getSource();
        LivingEntity attacker = source.getEntity() instanceof LivingEntity l ? l : null;
        // 影舞が斬る
        if (attacker instanceof ServerPlayer player && source.getDirectEntity() == player && victim != player && !blooming && tracking(player)) {
            State s = state(player);
            long now = now(player);
            boolean active = active(player);
            boolean enemy = Targets.isEnemy(player, victim) || victim instanceof Mob;
            // 駆け抜け：違う敵を斬った数
            if (s.running && enemy && s.cut.add(victim.getUUID()) && active) {
                double f = BladeDance.strength(player, victim);
                double heat = 2 * f * (has(player, "r_count") ? 1.5 : 1) * (has(player, "m_crown") ? 1.25 : 1);
                Dances.addHeat(player, heat);
                s.lastRunHit = now;
                if (has(player, "m_run_bloom") || ChizakuraCrown.night(player)) {
                    plant(player, victim.position());
                }
            }
            if (!active) {
                if (s.shade) {
                    markShadeHit(player, victim);
                    breakShade(player, s);
                }
                return;
            }
            float amount = event.getAmount();
            // 喉笛：影からの一撃
            if (inShade(player)) {
                double base = has(player, "t_heart") ? 2.3 : 2.0;
                if (s.oboroNext) {
                    base *= 1.5;
                    s.oboroNext = false;
                }
                // 強さ比べ：はるかに格上の相手には、喉笛も浅くなる
                double ratio = BladeDance.power(victim) / BladeDance.power(player);
                if (ratio > 3) {
                    base = 1 + (base - 1) * 3 / ratio;
                }
                amount *= (float) base;
                markShadeHit(player, victim);
                throat(player, s, victim);
                // 影がはがれる（影そのもの：喉笛のあと0.75秒だけ影が残る／深影の舞：6秒に一度、はがれない／影走り：駆け抜けの最初の一太刀ははがれない）
                boolean keep = false;
                if (Dances.dancing(player, Dances.Dance.DEEPSHADE) && now >= s.deepShieldReady) {
                    s.deepShieldReady = now + 120;
                    keep = true;
                } else if (has(player, "m_run_shade") && now <= s.dashUntil && s.dashFromShade) {
                    s.dashFromShade = false;
                    keep = true;
                }
                if (!keep && s.shade) {
                    breakShade(player, s);
                    if (has(player, "s_master")) {
                        s.keepShadeUntil = now + 15;
                    }
                }
            }
            event.setAmount(amount);
            // 徒花：斬った場所に花が残る
            if (enemy) {
                plant(player, victim.position().add(0, victim.getBbHeight() * 0.3, 0));
            }
        }
        // 影舞が受ける
        if (victim instanceof ServerPlayer player && attacker != null && attacker != player && active(player)) {
            State s = state(player);
            float amount = event.getAmount();
            if (inShade(player) && has(player, "s_cloak")) {
                amount *= 0.85f;
            }
            if (has(player, "r_through") && now(player) <= s.dashUntil) {
                amount *= 0.5f;
            }
            if (Dances.dancing(player, Dances.Dance.FEAST) && !inShade(player)) {
                amount *= 1.15f;
            }
            event.setAmount(amount);
        }
    }

    /** 喉笛のあとに付く効き目（掻き切り・喉に咲く・影からの名乗り） */
    static void throat(ServerPlayer player, State s, LivingEntity victim) {
        ServerLevel level = player.serverLevel();
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.DAMAGE_INDICATOR, victim.getX(), victim.getEyeY(), victim.getZ(), 6, 0.2, 0.1, 0.2, 0.1);
        level.playSound(null, victim.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.9f, 1.6f);
        io.github.seel110.playlog.PlayLog.count(player, "shadow_dancer", "throat", 1);
        s.lastThroat = victim.getUUID();
        s.lastThroatAt = now(player);
        if (has(player, "t_bleed")) {
            float tick = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * 0.1);
            for (int i = 1; i <= 6; i++) {
                io.github.seel110.skill.Scheduler.later(i * 10, () -> {
                    if (victim.isAlive() && player.isAlive()) {
                        victim.invulnerableTime = 0;
                        blooming = true;
                        try {
                            victim.hurt(player.damageSources().playerAttack(player), tick);
                        } finally {
                            blooming = false;
                        }
                    }
                });
            }
        }
        if (has(player, "m_bloom_throat")) {
            for (int i = 0; i < 3; i++) {
                double a = i * Math.PI * 2 / 3;
                plant(player, victim.position().add(Math.cos(a) * 1.2, 0.3, Math.sin(a) * 1.2), 10 + i * 4, 1.0);
            }
        }
        // 影からの名乗り（剣舞姫のマス）：影から相方を斬ると、刃痕が一度に3つ
        if (BladeDance.has(player, "x_shade_name") && BladeDance.active(player) && !s.namedThisShade) {
            if (BladeDance.partners(player).isEmpty()) {
                BladeDance.setPartner(player, victim, true);
            }
            if (BladeDance.isPartner(player, victim)) {
                BladeDance.addScars(player, victim, 3);
                s.namedThisShade = true;
                Dances.say(player, "影より名乗る――刃痕が三つ");
            }
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead.level().isClientSide() || !(dead.level() instanceof ServerLevel level)) {
            return;
        }
        Map<UUID, Long> hits = SHADE_HITS.remove(dead.getUUID());
        if (hits != null && event.getSource().getEntity() instanceof ServerPlayer killer) {
            Long at = hits.get(killer.getUUID());
            if (at != null && now(killer) - at <= 20 && tracking(killer)) {
                Profiles.update(killer, p -> p.withSoul(p.soul().withCounterAdded(SHADE_KILLS, 1)));
                io.github.seel110.playlog.PlayLog.count(killer, "shadow_dancer", "shade_kill", 1);
                if (active(killer)) {
                    State s = state(killer);
                    // 散り際（血桜舞う影の冠）：喉笛でとどめを刺したとき
                    if (dead.getUUID().equals(s.lastThroat) && now(killer) - s.lastThroatAt <= 2) {
                        s.lastThroat = null;
                        ChizakuraCrown.onThroatKill(killer, dead);
                    }
                    if (has(killer, "s_step")) {
                        s.reentryUntil = now(killer) + 30;
                    }
                    if (has(killer, "t_keep")) {
                        enterShade(killer, s);
                    }
                    if (Dances.dancing(killer, Dances.Dance.FEAST)) {
                        killer.heal(killer.getMaxHealth() * 0.04f);
                        io.github.seel110.stats.Mana.set(killer, Math.min(io.github.seel110.stats.Mana.max(killer),
                                io.github.seel110.stats.Mana.current(killer) + 2));
                        Dances.addHeat(killer, 6);
                    }
                }
            }
        }
        if (dead instanceof ServerPlayer p) {
            State s = STATES.get(p.getUUID());
            if (s != null) {
                s.blossoms.clear();
                breakShade(p, s);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
    }

    /** 散り花（影舞のマス）：刃痕を刻まれた相方が死ぬと、刃痕の数だけ徒花になって散る */
    public static void init() {
        BladeDance.onScarredDeath((dancer, partner, scars) -> {
            if (!has(dancer, "x_scatter") || !active(dancer)) {
                return;
            }
            Vec3 c = partner.position();
            int planted = 0;
            for (int i = 0; i < scars; i++) {
                double a = i * 2.399963;
                double r = 1 + (i % 4) * 0.8;
                if (plant(dancer, c.add(Math.cos(a) * r, 0.3, Math.sin(a) * r), 8 + i * 2, 1.0)) {
                    planted++;
                }
            }
            if (planted > 0) {
                io.github.seel110.dance.DanceFx.particles(dancer.serverLevel(), ParticleTypes.CHERRY_LEAVES, c.x, c.y + 1, c.z, 20, 1.2, 0.6, 1.2, 0.03);
                Dances.say(dancer, "刃痕が散って、" + planted + "の徒花になった");
            }
        });
    }
}
