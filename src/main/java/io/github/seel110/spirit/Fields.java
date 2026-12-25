package io.github.seel110.spirit;

import io.github.seel110.network.CorePayloads;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 場の力（design/renatus-spiritist.md）。
 *
 * - 周りのバイオームと、近くのブロック（木の幹や葉・水・石・溶岩など）の数、高さで、5つの種類の濃さ（0〜1）を決める。1秒に一度だけ調べる
 * - 同じ場所（16ブロック四方）で使い続けると薄れ、少しずつ戻る（1秒に0.02。場への親しみで2倍、薄れ方は0.6倍）
 * - 場を呼ぶ：しばらく、自分の周りを選んだ場にする（濃さ0.8）。世界のブロックは変えない
 * - 精霊化：自分の中にいつもその精霊の場がある（濃さ0.6以上）
 */
public final class Fields {

    /** 今の場：いちばん濃い種類と、2番目の種類（移ろい） */
    public record Reading(FieldKind main, double strength, FieldKind second, double secondStrength) {
    }

    private record Cached(long time, BlockPos pos, Map<FieldKind, Double> raw) {
    }

    private record Override(FieldKind kind, long until) {
    }

    private static final Map<UUID, Cached> CACHE = new HashMap<>();
    /** 人ごと：場所（16ブロック四方）→ 薄れ（0〜1） */
    private static final Map<UUID, Map<Long, double[]>> DEPLETION = new HashMap<>();
    private static final Map<UUID, Override> CALLED = new HashMap<>();
    private static final Map<UUID, String> HUD_KEY = new HashMap<>();

    private Fields() {
    }

    private static long cell(BlockPos pos) {
        return BlockPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }

    /** 周りの場の濃さ（薄れを入れる前） */
    static Map<FieldKind, Double> sample(ServerLevel level, BlockPos center) {
        int wood = 0, water = 0, earth = 0, fire = 0, air = 0, total = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -6; dx <= 6; dx += 2) {
            for (int dy = -4; dy <= 6; dy += 2) {
                for (int dz = -6; dz <= 6; dz += 2) {
                    m.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    BlockState s = level.getBlockState(m);
                    total++;
                    if (s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES) || s.is(BlockTags.SAPLINGS) || s.is(BlockTags.FLOWERS)
                            || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN) || s.is(Blocks.VINE) || s.is(Blocks.MOSS_BLOCK)) {
                        wood++;
                    } else if (s.getFluidState().is(FluidTags.WATER)) {
                        water++;
                    } else if (s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.MAGMA_BLOCK) || s.is(BlockTags.FIRE) || s.is(Blocks.NETHERRACK)) {
                        fire++;
                    } else if (s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.DIRT) || s.is(Blocks.GRAVEL) || s.is(Blocks.SAND)
                            || s.is(BlockTags.COAL_ORES) || s.is(BlockTags.IRON_ORES) || s.is(Blocks.SANDSTONE)) {
                        earth++;
                    } else if (s.isAir()) {
                        air++;
                    }
                }
            }
        }
        var biome = level.getBiome(center);
        boolean sky = level.canSeeSky(center.above());
        Map<FieldKind, Double> out = new EnumMap<>(FieldKind.class);
        double w = wood / 25.0 + (biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_JUNGLE) || biome.is(BiomeTags.IS_TAIGA) ? 0.4 : 0);
        double wa = water / 30.0 + (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER) || biome.is(BiomeTags.IS_BEACH) ? 0.4 : 0)
                + (level.isRainingAt(center.above()) ? 0.15 : 0);
        double wi = Math.max(0, (center.getY() - 80) / 80.0) + (biome.is(BiomeTags.IS_MOUNTAIN) || biome.is(BiomeTags.IS_HILL) ? 0.3 : 0)
                + (sky ? 0.1 + 0.3 * air / Math.max(1.0, total) : 0);
        double e = earth / 60.0 + (sky ? 0 : 0.3);
        double f = fire / 8.0 + (biome.is(BiomeTags.IS_NETHER) ? 0.5 : 0);
        out.put(FieldKind.WOOD, clamp(w));
        out.put(FieldKind.WATER, clamp(wa));
        out.put(FieldKind.WIND, clamp(wi));
        out.put(FieldKind.EARTH, clamp(e));
        out.put(FieldKind.FIRE, clamp(f));
        return out;
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static Map<FieldKind, Double> raw(ServerPlayer player) {
        long now = player.serverLevel().getGameTime();
        Cached c = CACHE.get(player.getUUID());
        if (c == null || now - c.time() >= 20 || c.pos().distSqr(player.blockPosition()) > 9) {
            c = new Cached(now, player.blockPosition(), sample(player.serverLevel(), player.blockPosition()));
            CACHE.put(player.getUUID(), c);
        }
        return c.raw();
    }

    private static double depletion(ServerPlayer player) {
        double[] d = DEPLETION.getOrDefault(player.getUUID(), Map.of()).get(cell(player.blockPosition()));
        if (d == null) {
            return 0;
        }
        long now = player.serverLevel().getGameTime();
        double rate = 0.02 * (Perks.has(player, Perks.SPIRITIST, "field_affinity") ? 2 : 1)
                * io.github.seel110.job.JobBonus.boost(player, io.github.seel110.job.JobBonus.Bonus.FIELD_RECOVERY);
        d[0] = Math.max(0, d[0] - rate * (now - d[1]) / 20.0);
        d[1] = now;
        return d[0];
    }

    /** 今の場 */
    public static Reading read(ServerPlayer player) {
        Map<FieldKind, Double> raw = new EnumMap<>(raw(player));
        double depl = depletion(player);
        raw.replaceAll((k, v) -> v * (1 - depl));
        Override o = CALLED.get(player.getUUID());
        FieldKind forced = null;
        if (o != null) {
            if (player.serverLevel().getGameTime() > o.until()) {
                CALLED.remove(player.getUUID());
            } else {
                forced = o.kind();
                raw.put(forced, Math.max(raw.get(forced), 0.8 * (1 - depl * 0.5)));
            }
        }
        // 大樹のエルフの「森を呼ぶ」の中は、木の場が濃い
        if (io.github.seel110.race.RaceZones.inAnyZone(player, "forest")) {
            raw.put(FieldKind.WOOD, Math.max(raw.get(FieldKind.WOOD), 0.85));
        }
        FieldKind inner = SpiritPacts.spiritized(player);
        if (inner != null) {
            raw.put(inner, Math.max(raw.get(inner), 0.6));
        }
        FieldKind best = forced != null ? forced : FieldKind.WOOD;
        if (forced == null) {
            for (FieldKind k : FieldKind.values()) {
                if (raw.get(k) > raw.get(best)) {
                    best = k;
                }
            }
        }
        FieldKind second = null;
        for (FieldKind k : FieldKind.values()) {
            if (k != best && (second == null || raw.get(k) > raw.get(second))) {
                second = k;
            }
        }
        return new Reading(best, raw.get(best), second, raw.get(second));
    }

    /**
     * 場の力を借りる（amount は濃さの割合、0〜1）。足りなければ借りずに false。
     * 深い交感：借りた分の3割を魔素に変える。
     */
    public static boolean draw(ServerPlayer player, double need, double amount) {
        Reading r = read(player);
        if (r.strength() < need) {
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("場の力が足りない（" + r.main().label + "の場："
                    + Math.round(r.strength() * 100) + "％）"), true);
            return false;
        }
        drain(player, amount);
        if (Perks.has(player, Perks.SPIRITIST, "deep_communion")) {
            Mana.set(player, Math.min(Mana.max(player), Mana.current(player) + amount * 30 * 0.3));
        }
        return true;
    }

    public static void drain(ServerPlayer player, double amount) {
        double scale = (Perks.has(player, Perks.SPIRITIST, "field_affinity") ? 0.6 : 1.0)
                * io.github.seel110.job.JobBonus.reduce(player, io.github.seel110.job.JobBonus.Bonus.FIELD_DEPLETION);
        depletion(player);
        double[] d = DEPLETION.computeIfAbsent(player.getUUID(), k -> new HashMap<>())
                .computeIfAbsent(cell(player.blockPosition()), k -> new double[]{0, player.serverLevel().getGameTime()});
        d[0] = Math.min(1, d[0] + amount * scale);
        d[1] = player.serverLevel().getGameTime();
    }

    /** 場を呼ぶ */
    /** 場を呼ぶで呼んでいる場（なければ null） */
    public static FieldKind called(ServerPlayer player) {
        Override o = CALLED.get(player.getUUID());
        return o == null || player.serverLevel().getGameTime() > o.until() ? null : o.kind();
    }

    public static void call(ServerPlayer player, FieldKind kind, int ticks) {
        CALLED.put(player.getUUID(), new Override(kind, player.serverLevel().getGameTime() + ticks));
    }

    /** 照準の横に、今の場の濃さを出す（場の読みがあれば種類も） */
    static void hud(ServerPlayer player) {
        Reading r = read(player);
        String key = Perks.has(player, Perks.SPIRITIST, "field_reading") ? "field_" + r.main().id : "field";
        String old = HUD_KEY.put(player.getUUID(), key);
        if (old != null && !old.equals(key)) {
            CorePayloads.send(player, old, 0, 10);
        }
        CorePayloads.send(player, key, Math.max(1, (int) Math.round(r.strength() * 10)), 10);
    }

    static void clearHud(ServerPlayer player) {
        String old = HUD_KEY.remove(player.getUUID());
        if (old != null) {
            CorePayloads.send(player, old, 0, 10);
        }
    }

    static void forget(UUID id) {
        CACHE.remove(id);
        DEPLETION.remove(id);
        CALLED.remove(id);
        HUD_KEY.remove(id);
    }
}
