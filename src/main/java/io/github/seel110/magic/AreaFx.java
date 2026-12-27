package io.github.seel110.magic;

import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 殲滅の魔法（降り注ぐ・渦・天崩・澱のあふれ）の見た目。2026-12-24 ちびちゃん：範囲が分かりにくく地味すぎる → 作り込み。
 *
 * - 範囲のふち：地面に属性の色の輪を、続いているあいだずっと出す
 * - 降り注ぐ：上に雲の層、そこから雨の筋が落ち、地面で跳ねる。属性ごとに中身を変える
 *   （火＝火の粉と溶岩のしずく、水＝しずくとしぶき、風＝斜めの筋と舞う風、土＝砂利と土ぼこり、空間＝ちらつく光、ほか）
 * - 渦：回りながら真ん中へ吸い込まれる腕と、ふちの輪、真ん中の柱
 * - 天崩：区画ごとの大きな爆ぜ（光の柱＋爆発＋属性の粒）
 * 粒の数はマルチを考えて控えめに。近く（32ブロック）のプレイヤーにだけ届く普通の送り方。
 */
public final class AreaFx {

    private AreaFx() {
    }

    /** 雨の筋の粒（重さで落ちるもの） */
    private static ParticleOptions drop(MagicElement e) {
        return switch (e) {
            case FIRE, EXPLOSION -> ParticleTypes.FALLING_LAVA;
            case WATER -> ParticleTypes.FALLING_WATER;
            case ICE -> ParticleTypes.SNOWFLAKE;
            case WIND -> ParticleTypes.WHITE_ASH;
            case EARTH -> new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.GRAVEL.defaultBlockState());
            case GRAVITY -> ParticleTypes.FALLING_OBSIDIAN_TEAR;
            case SPACE -> ParticleTypes.END_ROD;
            case LIGHTNING -> ParticleTypes.ELECTRIC_SPARK;
            case HOLY -> ParticleTypes.END_ROD;
            case DARK -> ParticleTypes.FALLING_OBSIDIAN_TEAR;
            // 混ぜた属性（虹色の魔導士）は、その属性らしい粒
            default -> e.particle();
        };
    }

    /** 地面で跳ねる粒 */
    private static ParticleOptions splash(MagicElement e) {
        return switch (e) {
            case FIRE -> ParticleTypes.SMALL_FLAME;
            case EXPLOSION -> ParticleTypes.LAVA;
            case WATER -> ParticleTypes.SPLASH;
            case ICE -> ParticleTypes.ITEM_SNOWBALL;
            case WIND -> ParticleTypes.CLOUD;
            case EARTH -> new BlockParticleOption(ParticleTypes.BLOCK, Blocks.COARSE_DIRT.defaultBlockState());
            case GRAVITY -> ParticleTypes.REVERSE_PORTAL;
            case SPACE -> ParticleTypes.REVERSE_PORTAL;
            case LIGHTNING -> ParticleTypes.WAX_OFF;
            case HOLY -> ParticleTypes.WAX_ON;
            case DARK -> ParticleTypes.SMOKE;
            default -> e.particle();
        };
    }

    /** 雲の層 */
    private static ParticleOptions cloud(MagicElement e) {
        return switch (e) {
            case FIRE, EXPLOSION, DARK -> ParticleTypes.LARGE_SMOKE;
            case SPACE, GRAVITY -> ParticleTypes.PORTAL;
            default -> ParticleTypes.CLOUD;
        };
    }

    /** 澱が濃いときに地面から立つもや */
    public static ParticleOptions mist(MagicElement e) {
        return switch (e) {
            case FIRE, EXPLOSION -> ParticleTypes.SMOKE;
            case WATER, ICE -> ParticleTypes.BUBBLE_POP;
            case WIND -> ParticleTypes.WHITE_ASH;
            case EARTH, GRAVITY -> ParticleTypes.ASH;
            case SPACE -> ParticleTypes.REVERSE_PORTAL;
            case LIGHTNING -> ParticleTypes.ELECTRIC_SPARK;
            case HOLY -> ParticleTypes.END_ROD;
            case DARK -> ParticleTypes.SQUID_INK;
            default -> e.particle();
        };
    }

    /** 範囲のふちの輪。ys は輪の点ごとの地面の高さ（null ならy一定） */
    public static void ring(ServerLevel level, MagicElement e, Vec3 center, double radius, double[] ys, long time, float scale) {
        int n = ys != null ? ys.length : Math.max(16, (int) (radius * Math.PI * 2 / 0.6));
        double spin = time * 0.02;
        for (int i = 0; i < n; i++) {
            double a = spin + i * Math.PI * 2 / n;
            double y = ys != null ? ys[i] : center.y;
            level.sendParticles(e.dust(scale), center.x + Math.cos(a) * radius, y + 0.12, center.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
    }

    /** 輪の点ごとの地面の高さを先に調べておく */
    public static double[] ringHeights(ServerLevel level, Vec3 center, double radius) {
        int n = Math.max(16, (int) (radius * Math.PI * 2 / 0.6));
        double[] ys = new double[n];
        for (int i = 0; i < n; i++) {
            double a = i * Math.PI * 2 / n;
            ys[i] = Residue.groundY(level, center.x + Math.cos(a) * radius, center.z + Math.sin(a) * radius, center.y + 4, (int) Math.floor(center.y));
        }
        return ys;
    }

    /** 降り注ぐの1tick分。ground は区画の真ん中（足もとの高さ） */
    public static void rain(ServerLevel level, MagicElement e, Vec3 center, double radius, java.util.List<Vec3> ground, long time) {
        RandomSource random = level.random;
        double top = center.y + 6;
        // 雲の層
        if (time % 2 == 0) {
            for (int i = 0; i < 3; i++) {
                double a = random.nextDouble() * Math.PI * 2;
                double r = Math.sqrt(random.nextDouble()) * radius;
                level.sendParticles(cloud(e), center.x + Math.cos(a) * r, top + random.nextDouble() * 0.6, center.z + Math.sin(a) * r, 1, 0.4, 0.1, 0.4, 0.002);
                level.sendParticles(e.dust(2.6f), center.x + Math.cos(a) * r, top + 0.3, center.z + Math.sin(a) * r, 1, 0.6, 0.15, 0.6, 0);
            }
        }
        // 雨の筋（色の筋＋落ちる粒）と、地面で跳ねる粒
        boolean slant = e.family() == MagicElement.WIND;
        for (int i = 0; i < 6 && !ground.isEmpty(); i++) {
            Vec3 g = ground.get(random.nextInt(ground.size()));
            double x = g.x + (random.nextDouble() - 0.5) * 2;
            double z = g.z + (random.nextDouble() - 0.5) * 2;
            double h = Math.max(2, top - g.y);
            double y0 = g.y + random.nextDouble() * h;
            for (int k = 0; k < 3; k++) {
                double dy = k * 0.45;
                double dx = slant ? k * 0.35 : 0;
                level.sendParticles(e.dust(0.7f), x - dx, y0 + dy, z, 1, 0, 0, 0, 0);
            }
            if (e == MagicElement.SPACE || e == MagicElement.HOLY || e == MagicElement.LIGHTNING) {
                // 光の粒はゆっくり落ちるように、下向きの速さで出す
                level.sendParticles(drop(e), x, y0, z, 0, 0, -1, 0, 0.12);
            } else if (slant) {
                level.sendParticles(drop(e), x, y0, z, 0, -0.6, -1, 0, 0.15);
            } else {
                level.sendParticles(drop(e), x, Math.min(top, y0 + 1.5), z, 1, 0.05, 0, 0.05, 0);
            }
            if (random.nextInt(2) == 0) {
                level.sendParticles(splash(e), x, g.y + 0.1, z, 2, 0.15, 0.02, 0.15, 0.02);
            }
        }
        // 風：渦を巻いて舞う風
        if (slant && time % 3 == 0) {
            double a = time * 0.3;
            double r = radius * 0.6;
            level.sendParticles(ParticleTypes.CLOUD, center.x + Math.cos(a) * r, center.y + 1 + (time % 20) / 10.0, center.z + Math.sin(a) * r, 0,
                    -Math.sin(a), 0.1, Math.cos(a), 0.15);
        }
        // 空間：ちらつく光
        if (e == MagicElement.SPACE && time % 2 == 0) {
            double a = random.nextDouble() * Math.PI * 2;
            double r = Math.sqrt(random.nextDouble()) * radius;
            level.sendParticles(ParticleTypes.PORTAL, center.x + Math.cos(a) * r, center.y + 1 + random.nextDouble() * 2, center.z + Math.sin(a) * r, 3, 0.2, 0.3, 0.2, 0.3);
        }
    }

    /** 渦の1tick分 */
    public static void vortex(ServerLevel level, MagicElement e, Vec3 center, double radius, long time) {
        int arms = 3;
        for (int arm = 0; arm < arms; arm++) {
            for (int k = 0; k < 7; k++) {
                double t = ((time * 0.06 + k / 7.0) % 1.0); // 0＝ふち → 1＝真ん中
                double r = radius * (1 - t) + 0.4;
                double a = time * 0.35 + arm * Math.PI * 2 / arms + t * Math.PI * 2.2;
                double y = center.y + 0.2 + t * 2.6;
                level.sendParticles(e.dust(1.1f + (float) t * 0.6f), center.x + Math.cos(a) * r, y, center.z + Math.sin(a) * r, 1, 0, 0, 0, 0);
            }
        }
        if (time % 2 == 0) {
            double a = time * 0.5;
            level.sendParticles(e.particle(), center.x + Math.cos(a) * 0.5, center.y + 0.5 + (time % 10) * 0.3, center.z + Math.sin(a) * 0.5, 1, 0.1, 0.1, 0.1, 0.01);
            level.sendParticles(ParticleTypes.CLOUD, center.x + Math.cos(a) * radius, center.y + 0.3, center.z + Math.sin(a) * radius, 0,
                    -Math.cos(a), 0.05, -Math.sin(a), 0.2);
        }
    }

    /** 爆ぜ（澱のあふれ・天崩）。big なら大きく */
    public static void burst(ServerLevel level, MagicElement e, Vec3 at, double radius, boolean big) {
        level.sendParticles(big ? ParticleTypes.EXPLOSION_EMITTER : ParticleTypes.EXPLOSION, at.x, at.y + 0.5, at.z, 1, 0, 0, 0, 0);
        level.sendParticles(e.dust(big ? 2.8f : 1.8f), at.x, at.y + 0.6, at.z, big ? 26 : 12, radius / 2, 0.5, radius / 2, 0);
        level.sendParticles(e.particle(), at.x, at.y + 0.4, at.z, big ? 14 : 6, radius / 3, 0.3, radius / 3, 0.08);
        if (big) {
            // 光の柱
            for (int k = 0; k < 10; k++) {
                level.sendParticles(e.dust(1.6f), at.x, at.y + k * 0.6, at.z, 1, 0.08, 0, 0.08, 0);
            }
            level.sendParticles(ParticleTypes.END_ROD, at.x, at.y + 0.5, at.z, 0, 0, 1, 0, 0.6);
        }
    }
}
