package io.github.seel110.spirit;

import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * 精霊術師の見た目（2026-12-24 ちびちゃん：地味すぎる・範囲が分かりにくい）。
 * どれも粒子だけ。世界のブロックは変えない。マルチで重くならないよう、1回に出す数は数百までに抑える。
 * - ring：範囲のふち。地面に、場の色の粒で輪を描く（範囲の技は続くあいだずっと出す）
 * - flourish：場ごとの小さな見せ場（木＝葉と胞子、水＝泡としぶき、風＝雲の渦、土＝土埃と石の欠片、火＝炎と煙）
 * - 天変は種類ごとに大きな形：木＝葉と蔦の柱、水＝広がる波の壁、風＝背の高い竜巻、土＝放射状の地割れ、火＝噴火の柱
 */
public final class SpiritFx {

    private SpiritFx() {
    }

    static DustParticleOptions dust(FieldKind kind, float scale) {
        int c = kind.color;
        return new DustParticleOptions(new Vector3f(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f), scale);
    }

    static ParticleOptions secondary(FieldKind kind) {
        return switch (kind) {
            case WOOD -> new BlockParticleOption(ParticleTypes.BLOCK, Blocks.OAK_LEAVES.defaultBlockState());
            case WATER -> ParticleTypes.BUBBLE_POP;
            case WIND -> ParticleTypes.POOF;
            case EARTH -> new BlockParticleOption(ParticleTypes.BLOCK, Blocks.COARSE_DIRT.defaultBlockState());
            case FIRE -> ParticleTypes.SMOKE;
        };
    }

    static ParticleOptions accent(FieldKind kind) {
        return switch (kind) {
            case WOOD -> ParticleTypes.SPORE_BLOSSOM_AIR;
            case WATER -> ParticleTypes.FALLING_WATER;
            case WIND -> ParticleTypes.WHITE_ASH;
            case EARTH -> new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.GRAVEL.defaultBlockState());
            case FIRE -> ParticleTypes.LAVA;
        };
    }

    /** 範囲のふち：地面に輪を描く（points は粒の数。半径に合わせて自動で増える） */
    public static void ring(ServerLevel level, FieldKind kind, Vec3 center, double radius, double phase) {
        int points = (int) Math.max(16, Math.min(72, radius * 7));
        DustParticleOptions d = dust(kind, 1.4f);
        for (int i = 0; i < points; i++) {
            double a = i * Math.PI * 2 / points + phase;
            double x = center.x + Math.cos(a) * radius;
            double z = center.z + Math.sin(a) * radius;
            level.sendParticles(d, x, center.y + 0.15, z, 1, 0, 0, 0, 0);
            if (i % 4 == 0) {
                level.sendParticles(kind.particle(), x, center.y + 0.3, z, 1, 0.05, 0.1, 0.05, 0.0);
            }
        }
    }

    /** 場ごとの見せ場（at を中心に、size くらいの広がり） */
    public static void flourish(ServerLevel level, FieldKind kind, Vec3 at, double size, int amount) {
        RandomSource r = level.random;
        level.sendParticles(kind.particle(), at.x, at.y, at.z, amount, size, size * 0.6, size, 0.05);
        level.sendParticles(secondary(kind), at.x, at.y, at.z, amount / 2 + 1, size * 0.8, size * 0.5, size * 0.8, 0.08);
        level.sendParticles(dust(kind, 1.1f), at.x, at.y, at.z, amount / 2 + 1, size, size * 0.6, size, 0);
        switch (kind) {
            case WOOD -> level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, at.x, at.y + 0.5, at.z, amount / 3 + 1, size, size, size, 0);
            case WATER -> {
                level.sendParticles(ParticleTypes.SPLASH, at.x, at.y, at.z, amount, size, 0.2, size, 0.3);
                level.sendParticles(ParticleTypes.DRIPPING_WATER, at.x, at.y + size, at.z, amount / 3 + 1, size, 0.3, size, 0);
            }
            case WIND -> {
                // 横に払う筋
                for (int i = 0; i < 6; i++) {
                    double a = r.nextDouble() * Math.PI * 2;
                    level.sendParticles(ParticleTypes.CLOUD, at.x, at.y + r.nextDouble() * size, at.z, 0, Math.cos(a), 0.05, Math.sin(a), 0.35);
                }
            }
            case EARTH -> level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState()),
                    at.x, at.y, at.z, amount / 2 + 1, size, 0.3, size, 0.15);
            case FIRE -> {
                level.sendParticles(ParticleTypes.LAVA, at.x, at.y, at.z, amount / 4 + 1, size * 0.6, 0.2, size * 0.6, 0);
                level.sendParticles(ParticleTypes.LARGE_SMOKE, at.x, at.y + 0.5, at.z, amount / 4 + 1, size * 0.5, 0.4, size * 0.5, 0.02);
            }
        }
    }

    /** 術者から相手まで、場の粒が流れる線 */
    public static void stream(ServerLevel level, FieldKind kind, Vec3 from, Vec3 to) {
        Vec3 d = to.subtract(from);
        int steps = (int) Math.max(4, Math.min(40, d.length() * 2));
        DustParticleOptions dust = dust(kind, 1.0f);
        for (int i = 0; i <= steps; i++) {
            Vec3 p = from.add(d.scale(i / (double) steps));
            double wob = Math.sin(i * 0.9) * 0.15;
            level.sendParticles(dust, p.x + wob, p.y + wob, p.z - wob, 1, 0, 0, 0, 0);
            if (i % 3 == 0) {
                level.sendParticles(kind.particle(), p.x, p.y, p.z, 1, 0.05, 0.05, 0.05, 0);
            }
        }
    }

    /** 精霊が呼ばれる瞬間：地面の輪から光の柱が立ちのぼる */
    public static void summonPillar(ServerLevel level, FieldKind kind, Vec3 at, double radius, double height) {
        ring(level, kind, at, radius, 0);
        DustParticleOptions d = dust(kind, 1.3f);
        for (int i = 0; i < 24; i++) {
            double y = i * height / 24;
            double a = i * 0.7;
            level.sendParticles(d, at.x + Math.cos(a) * radius * 0.4, at.y + y, at.z + Math.sin(a) * radius * 0.4, 1, 0, 0, 0, 0);
            level.sendParticles(d, at.x - Math.cos(a) * radius * 0.4, at.y + y, at.z - Math.sin(a) * radius * 0.4, 1, 0, 0, 0, 0);
        }
        level.sendParticles(ParticleTypes.END_ROD, at.x, at.y + height * 0.5, at.z, 12, 0.2, height * 0.3, 0.2, 0.02);
        flourish(level, kind, at.add(0, 0.5, 0), radius * 0.5, 20);
    }

    // =====================================================================
    // 天変（1回の脈ごと。pulse は 0〜3）
    // =====================================================================

    public static void cataclysm(ServerLevel level, FieldKind kind, Vec3 c, double radius, int pulse) {
        RandomSource r = level.random;
        ring(level, kind, c, radius, pulse * 0.2);
        ring(level, kind, c, radius - 0.4, -pulse * 0.2);
        switch (kind) {
            case WOOD -> {
                // 大樹：真ん中から葉と蔦の柱が噴き上がり、てっぺんで傘のように広がる
                double top = 6 + pulse * 1.5;
                DustParticleOptions vine = new DustParticleOptions(new Vector3f(0.2f, 0.55f, 0.15f), 1.6f);
                for (int i = 0; i < 40; i++) {
                    double y = i * top / 40;
                    for (int k = 0; k < 3; k++) {
                        double a = y * 1.3 + k * Math.PI * 2 / 3;
                        double rr = 0.9 - y / top * 0.4;
                        level.sendParticles(vine, c.x + Math.cos(a) * rr, c.y + y, c.z + Math.sin(a) * rr, 1, 0, 0, 0, 0);
                    }
                }
                ParticleOptions leaves = secondary(kind);
                for (int i = 0; i < 60; i++) {
                    double a = r.nextDouble() * Math.PI * 2;
                    double rr = r.nextDouble() * 4;
                    level.sendParticles(leaves, c.x + Math.cos(a) * rr, c.y + top + r.nextDouble() * 1.5 - rr * 0.3, c.z + Math.sin(a) * rr, 1, 0, 0, 0, 0);
                }
                level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, c.x, c.y + top * 0.6, c.z, 40, radius * 0.6, top * 0.4, radius * 0.6, 0);
                // 地を這う蔦が外へ
                for (int k = 0; k < 8; k++) {
                    double a = k * Math.PI / 4 + pulse * 0.3;
                    for (double d = 1; d < radius; d += 0.6) {
                        level.sendParticles(vine, c.x + Math.cos(a + d * 0.15) * d, c.y + 0.2, c.z + Math.sin(a + d * 0.15) * d, 1, 0, 0, 0, 0);
                    }
                }
            }
            case WATER -> {
                // 大波：輪になった水の壁が外へ押し寄せる
                double wave = 1.5 + pulse * (radius - 1.5) / 3.0;
                int points = (int) (wave * 10);
                for (int i = 0; i < points; i++) {
                    double a = i * Math.PI * 2 / points;
                    double x = c.x + Math.cos(a) * wave;
                    double z = c.z + Math.sin(a) * wave;
                    for (int h = 0; h < 4; h++) {
                        level.sendParticles(ParticleTypes.SPLASH, x, c.y + h * 0.6, z, 2, 0.1, 0.1, 0.1, 0.2);
                    }
                    if (i % 2 == 0) {
                        level.sendParticles(ParticleTypes.FALLING_WATER, x, c.y + 2.6, z, 1, 0.1, 0, 0.1, 0);
                        level.sendParticles(ParticleTypes.BUBBLE_POP, x, c.y + 2.2, z, 1, 0.2, 0.2, 0.2, 0.02);
                    }
                    level.sendParticles(dust(kind, 1.8f), x, c.y + 1.2, z, 1, 0.05, 0.6, 0.05, 0);
                }
            }
            case WIND -> {
                // 竜巻：細い根本から、上ほど太く回る渦
                double height = 12;
                for (int i = 0; i < 90; i++) {
                    double y = i * height / 90;
                    double rr = 0.5 + y * 0.35;
                    double a = y * 1.6 + pulse * 1.1 + i * 0.05;
                    level.sendParticles(ParticleTypes.CLOUD, c.x + Math.cos(a) * rr, c.y + y, c.z + Math.sin(a) * rr, 0,
                            -Math.sin(a), 0.15, Math.cos(a), 0.25);
                    if (i % 3 == 0) {
                        level.sendParticles(dust(kind, 1.4f), c.x - Math.cos(a) * rr, c.y + y, c.z - Math.sin(a) * rr, 1, 0, 0, 0, 0);
                    }
                }
                level.sendParticles(ParticleTypes.WHITE_ASH, c.x, c.y + 4, c.z, 60, radius * 0.6, 4, radius * 0.6, 0.05);
            }
            case EARTH -> {
                // 地割れ：真ん中から放射状に裂け目が走り、石と土が跳ね上がる
                BlockParticleOption stone = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState());
                BlockParticleOption dirt = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.COARSE_DIRT.defaultBlockState());
                DustParticleOptions crack = new DustParticleOptions(new Vector3f(0.15f, 0.1f, 0.08f), 1.8f);
                for (int k = 0; k < 7; k++) {
                    double a = k * Math.PI * 2 / 7 + pulse * 0.45;
                    double len = Math.min(radius, 3 + pulse * 2);
                    for (double d = 0.5; d < len; d += 0.5) {
                        double zig = Math.sin(d * 2.3 + k) * 0.35;
                        double x = c.x + Math.cos(a) * d - Math.sin(a) * zig;
                        double z = c.z + Math.sin(a) * d + Math.cos(a) * zig;
                        level.sendParticles(crack, x, c.y + 0.1, z, 1, 0, 0, 0, 0);
                        if (r.nextInt(3) == 0) {
                            level.sendParticles(r.nextBoolean() ? stone : dirt, x, c.y + 0.3, z, 3, 0.1, 0.4, 0.1, 0.2);
                        }
                    }
                }
                level.sendParticles(new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.GRAVEL.defaultBlockState()),
                        c.x, c.y + 3, c.z, 40, radius * 0.5, 1.5, radius * 0.5, 0);
            }
            case FIRE -> {
                // 噴火：真ん中から炎の柱が噴き上がり、溶岩が降り、煙が立ちこめる
                for (int i = 0; i < 50; i++) {
                    level.sendParticles(ParticleTypes.FLAME, c.x + (r.nextDouble() - 0.5) * 1.2, c.y + 0.3, c.z + (r.nextDouble() - 0.5) * 1.2, 0,
                            (r.nextDouble() - 0.5) * 0.3, 1, (r.nextDouble() - 0.5) * 0.3, 0.6 + r.nextDouble() * 0.4);
                }
                level.sendParticles(ParticleTypes.LAVA, c.x, c.y + 1, c.z, 30, radius * 0.5, 1, radius * 0.5, 0.2);
                level.sendParticles(ParticleTypes.LARGE_SMOKE, c.x, c.y + 6, c.z, 30, 2, 2, 2, 0.03);
                level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, c.x, c.y + 2, c.z, 8, 1, 0.5, 1, 0.02);
                level.sendParticles(ParticleTypes.FLAME, c.x, c.y + 0.2, c.z, 60, radius * 0.6, 0.1, radius * 0.6, 0.02);
            }
        }
    }
}
