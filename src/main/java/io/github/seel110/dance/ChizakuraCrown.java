package io.github.seel110.dance;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.crown.WorldCrownDefs;
import io.github.seel110.crown.WorldCrowns;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 血桜舞う影の冠（1.0.56。design/renatus-crown-chizakura.md）。影舞を極め尽くした者の世界の冠。
 * 真の冠・王冠は強さ1、写しは定義の倍率（0.6）だが、数値は下の表で真／写しを分けて持つ。
 * - 血桜の夜（技能）：花吹雪のあいだ、見られても狙われても影のまま（はるかに格上は見破る）。駆け抜けで斬った敵に徒花が咲き、夜の終わりに残りが一斉に咲く
 * - 散り際：喉笛でとどめを刺すと、すぐ影に戻り、見ている先の次の敵の背後へ一瞬で跳ぶ（自動。一つの討伐に一度）
 * - 満ちる徒花：徒花の上限が 真×3／写し×2
 * - 血吸い桜：咲いた徒花が斬った相手の命を吸う（真15%・写し8%。毎秒 真2・写し1 まで）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ChizakuraCrown {

    public static final String ID = "chizakura";

    // ===== 数値（真／写し） =====
    static final int NIGHT_TICKS_TRUE = 400;
    static final int NIGHT_TICKS_COPY = 200;
    static final int COOLDOWN_TRUE = 3600;
    static final int COOLDOWN_COPY = 6000;
    static final double CAP_TRUE = 3.0;
    static final double CAP_COPY = 2.0;
    static final double DRAIN_TRUE = 0.15;
    static final double DRAIN_COPY = 0.08;
    static final double DRAIN_PER_SEC_TRUE = 2.0;
    static final double DRAIN_PER_SEC_COPY = 1.0;
    static final double BLINK_TRUE = 10.0;
    static final double BLINK_COPY = 7.0;

    private static final DustParticleOptions BLOOD = new DustParticleOptions(new Vector3f(0.72f, 0.04f, 0.12f), 1.1f);
    private static final DustParticleOptions BLOOD_PALE = new DustParticleOptions(new Vector3f(0.95f, 0.45f, 0.55f), 0.8f);

    /** 夜が終わる時刻 */
    static final Map<UUID, Long> NIGHT = new HashMap<>();
    /** 血吸い桜：今の1秒で吸った量（秒 → 量） */
    static final Map<UUID, long[]> DRAIN_SEC = new HashMap<>();
    static final Map<UUID, Double> DRAINED = new HashMap<>();

    private ChizakuraCrown() {
    }

    public static void init() {
        // 技能の登録（クラスを読み込ませる）
        NIGHT_SKILL.id();
    }

    /** 冠の形（真・王冠・写し） */
    static Optional<WorldCrownDefs.Variant> variant(Player player) {
        return WorldCrowns.variant(player, ID);
    }

    public static boolean holds(Player player) {
        return variant(player).isPresent();
    }

    static boolean copy(Player player) {
        return variant(player).map(v -> v == WorldCrownDefs.Variant.COPY).orElse(false);
    }

    /** 血桜の夜のさなかか */
    public static boolean night(Player player) {
        Long until = NIGHT.get(player.getUUID());
        return until != null && player.level().getGameTime() < until;
    }

    /** 満ちる徒花：徒花の上限の倍率 */
    public static double capMultiplier(Player player) {
        if (!holds(player)) {
            return 1;
        }
        return copy(player) ? CAP_COPY : CAP_TRUE;
    }

    // ===== 血桜の夜 =====

    public static final Skill NIGHT_SKILL = Skills.registerSkill(new Skill(Skills.id("chizakura_night"), 20, COOLDOWN_TRUE, false) {
        @Override
        public int cooldown(LivingEntity caster) {
            return caster instanceof Player p && copy(p) ? COOLDOWN_COPY : COOLDOWN_TRUE;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            if (!holds(player)) {
                return false;
            }
            if (!ShadowDance.active(player)) {
                Dances.say(player, ShadowDance.shield(player) ? "盾を持っていては舞えない" : "この肉体では、この夜は眠っている");
                return false;
            }
            int ticks = copy(player) ? NIGHT_TICKS_COPY : NIGHT_TICKS_TRUE;
            NIGHT.put(player.getUUID(), player.level().getGameTime() + ticks);
            ShadowDance.State s = ShadowDance.state(player);
            if (!s.shade) {
                ShadowDance.enterShade(player, s);
            }
            ServerLevel level = player.serverLevel();
            io.github.seel110.dance.DanceFx.particles(level, BLOOD, player.getX(), player.getY() + 1, player.getZ(), 60, 2.5, 1.2, 2.5, 0.05);
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CHERRY_LEAVES, player.getX(), player.getY() + 1.5, player.getZ(), 40, 3, 1.5, 3, 0.05);
            level.playSound(null, player.blockPosition(), SoundEvents.CHERRY_LEAVES_BREAK, SoundSource.PLAYERS, 1.2f, 0.6f);
            Dances.say(player, "……血桜の夜が来る");
            io.github.seel110.playlog.PlayLog.count(player, "chizakura", "night", 1);
            return true;
        }
    });

    /** 夜が明ける：残った徒花を一斉に咲かせる */
    static void endNight(ServerPlayer player) {
        NIGHT.remove(player.getUUID());
        int n = ShadowDance.bloomAll(player, 1.0);
        io.github.seel110.dance.DanceFx.particles(player.serverLevel(), BLOOD, player.getX(), player.getY() + 1, player.getZ(), 40, 3, 1, 3, 0.08);
        Dances.say(player, n > 0 ? "夜が明ける――" + n + "の徒花が、いっせいに散った" : "夜が明ける");
    }

    // ===== 散り際 =====

    /** 喉笛でとどめを刺した（ShadowDance.onDeath から）。すぐ影へ戻り、次の敵の背後へ跳ぶ */
    static void onThroatKill(ServerPlayer player, LivingEntity dead) {
        if (!holds(player) || !ShadowDance.active(player)) {
            return;
        }
        ShadowDance.State s = ShadowDance.state(player);
        ShadowDance.enterShade(player, s);
        io.github.seel110.playlog.PlayLog.count(player, "chizakura", "chirigiwa", 1);
        Vec3 t = blinkDestination(player, dead);
        if (t != null) {
            ServerLevel level = player.serverLevel();
            Vec3 from = player.position();
            LivingEntity best = BLINK_TARGET;
            BLINK_TARGET = null;
            io.github.seel110.dance.DanceFx.particles(level, BLOOD_PALE, from.x, from.y + 1, from.z, 16, 0.3, 0.6, 0.3, 0.02);
            Vec3 face = best.getEyePosition().subtract(t.add(0, player.getEyeHeight(), 0));
            float yaw = (float) (Math.toDegrees(Math.atan2(-face.x, face.z)));
            float pitch = (float) (-Math.toDegrees(Math.atan2(face.y, Math.sqrt(face.x * face.x + face.z * face.z))));
            player.teleportTo(level, t.x, t.y, t.z, yaw, pitch);
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CHERRY_LEAVES, t.x, t.y + 1, t.z, 18, 0.5, 0.6, 0.5, 0.03);
            level.playSound(null, player.blockPosition(), SoundEvents.CHERRY_LEAVES_BREAK, SoundSource.PLAYERS, 0.9f, 1.8f);
            Dances.say(player, "散り際――次の喉笛へ");
            return;
        }
        Dances.say(player, "散り際――影へ還る");
    }


    /** 散り際で跳ぶ先に選んだ敵（blinkDestination が決める） */
    static LivingEntity BLINK_TARGET;

    /** 散り際の跳び先：見ている向きの、いちばん近い敵の背後（埋まるなら別の側）。なければ null */
    static Vec3 blinkDestination(ServerPlayer player, LivingEntity dead) {
        BLINK_TARGET = null;
        double range = copy(player) ? BLINK_COPY : BLINK_TRUE;
        Vec3 look = player.getLookAngle().normalize();
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : Targets.enemiesAround(player, player.position(), range)) {
            if (e == player || e == dead || !e.isAlive() || !player.hasLineOfSight(e)) {
                continue;
            }
            Vec3 to = e.position().subtract(player.position());
            double d = to.length();
            if (d < 1.0E-3) {
                continue;
            }
            double dot = look.dot(to.scale(1 / d));
            if (dot < 0.3) {
                continue;
            }
            double score = d * (2 - dot);
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        if (best == null) {
            return null;
        }
        Vec3 facing = Vec3.directionFromRotation(0, best.getYRot()).multiply(1, 0, 1);
        if (facing.lengthSqr() < 1.0E-4) {
            facing = best.position().subtract(player.position()).multiply(1, 0, 1);
        }
        facing = facing.normalize();
        Vec3 toward = best.position().subtract(player.position()).multiply(1, 0, 1);
        toward = toward.lengthSqr() < 1.0E-4 ? facing : toward.normalize();
        Vec3[] tries = {best.position().subtract(facing.scale(1.2)), best.position().add(facing.scale(1.2)), best.position().subtract(toward.scale(1.2))};
        ServerLevel level = player.serverLevel();
        for (Vec3 t : tries) {
            if (level.noCollision(player, player.getBoundingBox().move(t.subtract(player.position())))) {
                BLINK_TARGET = best;
                return t;
            }
        }
        return null;
    }

    // ===== 血吸い桜 =====

    /** 咲いた徒花が与えた傷（ShadowDance.bloom から）。命を吸って体力に変える */
    static void onBloomDamage(ServerPlayer player, float dealt) {
        if (dealt <= 0 || !holds(player)) {
            return;
        }
        boolean c = copy(player);
        double want = dealt * (c ? DRAIN_COPY : DRAIN_TRUE);
        double cap = c ? DRAIN_PER_SEC_COPY : DRAIN_PER_SEC_TRUE;
        long sec = player.level().getGameTime() / 20;
        long[] slot = DRAIN_SEC.computeIfAbsent(player.getUUID(), k -> new long[]{-1});
        if (slot[0] != sec) {
            slot[0] = sec;
            DRAINED.put(player.getUUID(), 0.0);
        }
        double used = DRAINED.getOrDefault(player.getUUID(), 0.0);
        double heal = Math.min(want, cap - used);
        if (heal <= 0) {
            return;
        }
        DRAINED.put(player.getUUID(), used + heal);
        player.heal((float) heal);
        io.github.seel110.dance.DanceFx.particles(player.serverLevel(), player, BLOOD, true, player.getX(), player.getY() + 1.1, player.getZ(), 3, 0.3, 0.4, 0.3, 0.01);
        io.github.seel110.playlog.PlayLog.count(player, "chizakura", "drain_hp_x10", (int) Math.round(heal * 10));
    }

    // ===== 毎tick =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        long now = player.level().getGameTime();
        // 冠（写し）を持つあいだだけ、血桜の夜の技能を持つ
        if (now % 40 == 0) {
            boolean has = holds(player);
            boolean skill = Profiles.get(player).skills().contains(NIGHT_SKILL.id());
            if (has && !skill) {
                Profiles.update(player, p -> p.withSkill(NIGHT_SKILL.id()));
            } else if (!has && skill) {
                Profiles.update(player, p -> p.withoutSkill(NIGHT_SKILL.id()));
            }
        }
        Long until = NIGHT.get(player.getUUID());
        if (until == null) {
            return;
        }
        if (now >= until || !player.isAlive() || !holds(player)) {
            endNight(player);
            return;
        }
        if (now % 4 == 0) {
            ServerLevel level = player.serverLevel();
            for (int i = 0; i < 3; i++) {
                double a = (now * 0.15 + i * 2.094);
                double r = 2.5 + 0.8 * Math.sin(now * 0.05 + i);
                io.github.seel110.dance.DanceFx.particles(level, BLOOD, player.getX() + Math.cos(a) * r, player.getY() + 0.6 + i * 0.5, player.getZ() + Math.sin(a) * r, 2, 0.2, 0.2, 0.2, 0.01);
            }
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CHERRY_LEAVES, player.getX(), player.getY() + 2, player.getZ(), 3, 3, 1, 3, 0.02);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        NIGHT.remove(id);
        DRAIN_SEC.remove(id);
        DRAINED.remove(id);
    }
}
