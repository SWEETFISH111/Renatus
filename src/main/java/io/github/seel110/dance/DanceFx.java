package io.github.seel110.dance;

import io.github.seel110.dance.Dances.Dance;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 踊り子の見た目（2026-12-24 ちびちゃん：舞っている実感が薄い）。どれも粒子だけ。
 * - 舞っているあいだ、体のまわりを2本の光の帯（リボン）がらせんに巡り、動いた跡に花びらや音符が残る
 * - 熱気が高いほど、帯が太く・多く・明るくなり、きらめきが混ざる
 * - くるっと向きを変えたり、攻撃をかわしたりすると、腰のまわりに輪が弾ける
 * - 舞いごとに色と模様：鼓舞＝あたたかい金、幻惑＝紫と桃、舞台＝明るい紙吹雪
 */
public final class DanceFx {

    private DanceFx() {
    }

    /** 舞いの系統ごとの色（帯の内側→外側）と、跡に残すもの */
    enum Motif {
        RALLY(0xFFD24A, 0xFFF1A8, ParticleTypes.NOTE),
        ALLURE(0xB36BFF, 0xFF7AD9, ParticleTypes.CHERRY_LEAVES),
        STAGE(0xFF5FA2, 0x5FD3FF, ParticleTypes.HAPPY_VILLAGER),
        /** 剣舞姫の舞（1.0.39）：鋼と血の色 */
        BLADE(0xC8102E, 0xE0E6F0, ParticleTypes.CRIT),
        /** 影舞の舞（1.0.41）：夜と花の色。影の中では何も見せない */
        SHADE(0x2A2238, 0xFFB0C8, ParticleTypes.CHERRY_LEAVES);

        final int from;
        final int to;
        final ParticleOptions trail;

        Motif(int from, int to, ParticleOptions trail) {
            this.from = from;
            this.to = to;
            this.trail = trail;
        }
    }

    static Motif motif(Dance dance) {
        return switch (dance) {
            case LIGHT, HASTEN, CYCLE -> Motif.RALLY;
            case BEWILDER, ENTRANCE, FRENZY -> Motif.ALLURE;
            case CELEBRATION -> Motif.STAGE;
            case DUEL, BLOODMIST, BLOOM, CHALLENGE -> Motif.BLADE;
            case SCATTER, DEEPSHADE, FEAST -> Motif.SHADE;
        };
    }

    static Vector3f rgb(int c) {
        return new Vector3f(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f);
    }

    /** 紙吹雪の色 */
    private static final int[] CONFETTI = {0xFF4D6D, 0xFFD24A, 0x5FD35A, 0x4AB8F5, 0xB36BFF, 0xFFFFFF, 0xFF9A3C};

    static DustParticleOptions confetti(RandomSource r, float scale) {
        return new DustParticleOptions(rgb(CONFETTI[r.nextInt(CONFETTI.length)]), scale);
    }

    private static final Map<UUID, Float> LAST_YAW = new HashMap<>();

    static void forget(UUID id) {
        LAST_YAW.remove(id);
    }

    /** 舞っているあいだ毎tick：帯・跡・回転の弾け */
    static void trail(ServerPlayer player, Dance dance, double heat, int ticks) {
        ServerLevel level = player.serverLevel();
        RandomSource r = level.random;
        Motif m = motif(dance);
        // 影の中で舞う影舞は、所在を悟らせない（舞の帯も跡も出さない）
        if (ShadowDance.inShade(player) && (m == Motif.SHADE || ShadowDance.active(player))) {
            return;
        }
        double h = Math.max(0, Math.min(1, heat / 100));
        float scale = (float) (0.8 + 0.8 * h);
        DustColorTransitionOptions ribbon = new DustColorTransitionOptions(rgb(m.from), rgb(m.to), scale);
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        // 2本の帯が逆向きのらせんで体を巡る。熱気が高いと3本目が加わる
        int strands = h >= 0.6 ? 3 : 2;
        double speed = 0.28 + 0.12 * h;
        for (int k = 0; k < strands; k++) {
            double a = ticks * speed * (k % 2 == 0 ? 1 : -1) + k * Math.PI * 2 / strands;
            double rise = (Math.sin(ticks * 0.11 + k * 1.7) + 1) / 2;
            double rad = 0.75 + 0.15 * Math.sin(ticks * 0.2 + k);
            io.github.seel110.dance.DanceFx.particles(level, ribbon, x + Math.cos(a) * rad, y + 0.2 + rise * 1.6, z + Math.sin(a) * rad, 1, 0, 0, 0, 0);
            // 帯の尾：少し遅れた位置にもう一粒
            double b = a - 0.35 * (k % 2 == 0 ? 1 : -1);
            io.github.seel110.dance.DanceFx.particles(level, ribbon, x + Math.cos(b) * rad, y + 0.2 + rise * 1.6 - 0.05, z + Math.sin(b) * rad, 1, 0, 0, 0, 0);
        }
        // 動いた跡に花びら・音符・紙吹雪
        double moved = player.position().subtract(player.xo, player.yo, player.zo).horizontalDistance();
        if (moved > 0.08 && ticks % 3 == 0) {
            if (m == Motif.STAGE) {
                io.github.seel110.dance.DanceFx.particles(level, confetti(r, 1.0f), player.xo, y + 0.3, player.zo, 2, 0.25, 0.1, 0.25, 0);
            }
            io.github.seel110.dance.DanceFx.particles(level, m.trail, player.xo, y + (m.trail == ParticleTypes.NOTE ? 1.2 : 0.4), player.zo, 1, 0.2, 0.1, 0.2, m.trail == ParticleTypes.NOTE ? r.nextDouble() : 0);
        }
        // 熱気が高いほど、きらめきが混ざる
        if (h >= 0.4 && r.nextDouble() < h * 0.5) {
            io.github.seel110.dance.DanceFx.particles(level, m == Motif.ALLURE ? ParticleTypes.WITCH : ParticleTypes.END_ROD, x, y + 1, z, 1, 0.5, 0.6, 0.5, 0.01);
        }
        if (m == Motif.STAGE && ticks % 4 == 0) {
            io.github.seel110.dance.DanceFx.particles(level, confetti(r, 1.2f), x, y + 2.3, z, 2, 0.6, 0.2, 0.6, 0);
        }
        // くるっと回ったら、腰のまわりに輪が弾ける
        Float last = LAST_YAW.put(player.getUUID(), player.getYRot());
        if (last != null && Math.abs(Mth.wrapDegrees(player.getYRot() - last)) > 35) {
            spin(level, m, player.position().add(0, 0.9, 0), 0.9, scale, r);
        }
    }

    /** 腰のまわりに弾ける輪 */
    static void spin(ServerLevel level, Motif m, Vec3 at, double radius, float scale, RandomSource r) {
        DustColorTransitionOptions d = new DustColorTransitionOptions(rgb(m.from), rgb(m.to), scale + 0.3f);
        for (int i = 0; i < 16; i++) {
            double a = i * Math.PI / 8;
            io.github.seel110.dance.DanceFx.particles(level, d, at.x + Math.cos(a) * radius, at.y, at.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
        if (m == Motif.STAGE) {
            io.github.seel110.dance.DanceFx.particles(level, confetti(r, 1.2f), at.x, at.y, at.z, 6, radius * 0.6, 0.2, radius * 0.6, 0);
        } else {
            io.github.seel110.dance.DanceFx.particles(level, m.trail, at.x, at.y, at.z, 3, radius * 0.6, 0.2, radius * 0.6, 0);
        }
    }

    /** 攻撃をかわしたとき */
    public static void dodge(ServerPlayer player) {
        Dance d = Dances.current(player);
        Motif m = d == null ? Motif.RALLY : motif(d);
        spin(player.serverLevel(), m, player.position().add(0, 0.9, 0), 1.1, 1.2f, player.getRandom());
        io.github.seel110.dance.DanceFx.particles(player.serverLevel(), ParticleTypes.CLOUD, player.getX(), player.getY() + 0.1, player.getZ(), 4, 0.3, 0.05, 0.3, 0.02);
    }

    /** 群舞に乗った仲間：踊り子と同じ色の帯を細く */
    static void partner(ServerPlayer player, Dance dance, int ticks) {
        Motif m = motif(dance);
        DustColorTransitionOptions d = new DustColorTransitionOptions(rgb(m.from), rgb(m.to), 0.7f);
        double a = ticks * 0.3;
        double rise = (Math.sin(ticks * 0.11) + 1) / 2;
        io.github.seel110.dance.DanceFx.particles(player.serverLevel(), d, player.getX() + Math.cos(a) * 0.6, player.getY() + 0.3 + rise * 1.4, player.getZ() + Math.sin(a) * 0.6, 1, 0, 0, 0, 0);
    }

    /** 拍子が合った瞬間（群舞・手拍子） */
    static void beat(ServerPlayer player, Dance dance) {
        Motif m = dance == null ? Motif.RALLY : motif(dance);
        spin(player.serverLevel(), m, player.position().add(0, 0.1, 0), 0.7, 1.0f, player.getRandom());
    }

    // =====================================================================
    // 技の見せ場
    // =====================================================================

    /** ステップ：踏み切った場所と着いた場所に残像の輪、あいだに帯 */
    public static void step(ServerPlayer player, Vec3 from) {
        ServerLevel level = player.serverLevel();
        Dance d = Dances.current(player);
        Motif m = d == null ? Motif.RALLY : motif(d);
        DustColorTransitionOptions dust = new DustColorTransitionOptions(rgb(m.from), rgb(m.to), 1.1f);
        Vec3 to = player.position();
        for (int i = 0; i <= 10; i++) {
            Vec3 p = from.lerp(to, i / 10.0);
            io.github.seel110.dance.DanceFx.particles(level, dust, p.x, p.y + 0.5 + Math.sin(i * 0.6) * 0.3, p.z, 1, 0, 0, 0, 0);
        }
        spin(level, m, from.add(0, 0.1, 0), 0.6, 1.0f, player.getRandom());
    }

    /** 舞い斬り：体のまわりに刃の軌跡が二重の輪で走る */
    public static void spinSlash(ServerPlayer player, double radius) {
        ServerLevel level = player.serverLevel();
        Dance d = Dances.current(player);
        Motif m = d == null ? Motif.RALLY : motif(d);
        DustColorTransitionOptions dust = new DustColorTransitionOptions(rgb(m.from), new Vector3f(1, 1, 1), 1.3f);
        Vec3 c = player.position();
        for (int i = 0; i < 28; i++) {
            double a = i * Math.PI * 2 / 28;
            io.github.seel110.dance.DanceFx.particles(level, dust, c.x + Math.cos(a) * radius, c.y + 0.9 + Math.sin(a * 2) * 0.15, c.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
            io.github.seel110.dance.DanceFx.particles(level, dust, c.x + Math.cos(a) * radius * 0.6, c.y + 1.3, c.z + Math.sin(a) * radius * 0.6, 1, 0, 0, 0, 0);
        }
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CRIT, c.x, c.y + 1, c.z, 12, radius * 0.6, 0.3, radius * 0.6, 0.2);
    }

    /** 影踏み：元の場所に影が残り、背後へ紫の帯が滑り込む */
    public static void shadowStep(ServerPlayer player, Vec3 from) {
        ServerLevel level = player.serverLevel();
        DustColorTransitionOptions dust = new DustColorTransitionOptions(rgb(0x2A1A3A), rgb(0xB36BFF), 1.2f);
        Vec3 to = player.position();
        for (int i = 0; i <= 14; i++) {
            Vec3 p = from.lerp(to, i / 14.0);
            io.github.seel110.dance.DanceFx.particles(level, dust, p.x, p.y + 0.2 + i * 0.04, p.z, 1, 0.05, 0.05, 0.05, 0);
        }
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.LARGE_SMOKE, from.x, from.y + 1, from.z, 6, 0.2, 0.5, 0.2, 0.01);
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.REVERSE_PORTAL, to.x, to.y + 1, to.z, 16, 0.3, 0.5, 0.3, 0.05);
    }

    /** 喝采：決めポーズで紙吹雪が弾ける */
    public static void applause(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        RandomSource r = level.random;
        for (int i = 0; i < 50; i++) {
            double a = r.nextDouble() * Math.PI * 2;
            double up = 0.3 + r.nextDouble() * 0.5;
            io.github.seel110.dance.DanceFx.particles(level, confetti(r, 1.3f), player.getX(), player.getY() + 2, player.getZ(), 0, Math.cos(a) * 0.4, up, Math.sin(a) * 0.4, 0.6);
        }
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.FIREWORK, player.getX(), player.getY() + 2.2, player.getZ(), 20, 0.3, 0.3, 0.3, 0.15);
    }

    /** 大団円：踊り子から仲間へ金の帯が伸び、頭上で花火 */
    public static void finale(ServerPlayer player, Iterable<? extends net.minecraft.world.entity.LivingEntity> allies) {
        ServerLevel level = player.serverLevel();
        DustColorTransitionOptions gold = new DustColorTransitionOptions(rgb(0xFFD24A), rgb(0xFFFFFF), 1.3f);
        Vec3 from = player.position().add(0, 1.2, 0);
        for (var ally : allies) {
            if (ally == player) {
                continue;
            }
            Vec3 to = ally.position().add(0, 1.2, 0);
            for (int i = 0; i <= 16; i++) {
                Vec3 p = from.lerp(to, i / 16.0);
                io.github.seel110.dance.DanceFx.particles(level, gold, p.x, p.y + Math.sin(i / 16.0 * Math.PI) * 1.2, p.z, 1, 0, 0, 0, 0);
            }
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.TOTEM_OF_UNDYING, to.x, to.y, to.z, 10, 0.3, 0.5, 0.3, 0.1);
        }
        spin(level, Motif.RALLY, player.position().add(0, 0.1, 0), 2.5, 1.5f, player.getRandom());
        applause(player);
    }

    /** 千の舞：舞っているあいだずっと、刃の輪が速く巡る */
    public static void thousand(ServerPlayer player, int tick) {
        ServerLevel level = player.serverLevel();
        DustColorTransitionOptions dust = new DustColorTransitionOptions(rgb(0xFF5FA2), rgb(0xFFF1A8), 1.2f);
        Vec3 c = player.position();
        for (int k = 0; k < 3; k++) {
            double a = tick * 0.9 + k * Math.PI * 2 / 3;
            double rad = 1.6;
            io.github.seel110.dance.DanceFx.particles(level, dust, c.x + Math.cos(a) * rad, c.y + 0.6 + k * 0.4, c.z + Math.sin(a) * rad, 1, 0, 0, 0, 0);
            io.github.seel110.dance.DanceFx.particles(level, dust, c.x + Math.cos(a - 0.3) * rad, c.y + 0.6 + k * 0.4, c.z + Math.sin(a - 0.3) * rad, 1, 0, 0, 0, 0);
        }
        if (tick % 4 == 0) {
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.CHERRY_LEAVES, c.x, c.y + 1.5, c.z, 3, 1.2, 0.5, 1.2, 0);
        }
    }

    /** 大舞台：舞台のふち（半径8）に光の柱が並ぶ */
    public static void stage(ServerLevel level, Vec3 c, long t) {
        RandomSource r = level.random;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4 + t * 0.01;
            double x = c.x + Math.cos(a) * 8;
            double z = c.z + Math.sin(a) * 8;
            io.github.seel110.dance.DanceFx.particles(level, confetti(r, 1.2f), x, c.y + 0.3 + (t % 20) / 20.0 * 2.5, z, 1, 0, 0, 0, 0);
        }
        if (t % 10 == 0) {
            io.github.seel110.dance.DanceFx.particles(level, confetti(r, 1.0f), c.x, c.y + 3.5, c.z, 6, 4, 0.5, 4, 0);
        }
    }

    // ===== 舞の粒を、見たくない人には送らない（2026-12-31 ちびちゃん：自分の画面だけ。他人の見え方は変えない） =====

    /** その人の画面では、舞の粒を出さない（誰の舞でも） */
    public static boolean hides(net.minecraft.server.level.ServerPlayer viewer) {
        return io.github.seel110.stats.Passives.off(viewer, "dance_fx");
    }

    /** 近くの皆に送る（ServerLevel.sendParticles の代わり）。隠している人には送らない */
    public static <T extends net.minecraft.core.particles.ParticleOptions> int particles(net.minecraft.server.level.ServerLevel level, T type,
            double x, double y, double z, int count, double dx, double dy, double dz, double speed) {
        int sent = 0;
        for (net.minecraft.server.level.ServerPlayer p : level.players()) {
            if (!hides(p) && level.sendParticles(p, type, false, x, y, z, count, dx, dy, dz, speed)) {
                sent++;
            }
        }
        return sent;
    }

    /** 一人に送る（ServerLevel.sendParticles(player, …) の代わり） */
    public static <T extends net.minecraft.core.particles.ParticleOptions> boolean particles(net.minecraft.server.level.ServerLevel level,
            net.minecraft.server.level.ServerPlayer viewer, T type, boolean force,
            double x, double y, double z, int count, double dx, double dy, double dz, double speed) {
        return !hides(viewer) && level.sendParticles(viewer, type, force, x, y, z, count, dx, dy, dz, speed);
    }
}
