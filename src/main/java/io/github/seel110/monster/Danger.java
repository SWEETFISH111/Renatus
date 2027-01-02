package io.github.seel110.monster;

import com.mojang.brigadier.context.CommandContext;
import io.github.seel110.Renatus;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 拠点（世界のスポーン地点）から離れるほど、モンスターが凶悪になる（2026-12-26 ちびちゃん。design/renatus-danger-distance.md）。
 * 距離はユニークと同じ測り方（オーバーワールドのスポーン地点から。ネザーは座標×8）。数値はすべて仮。
 *
 * - 個体差の平均：300ブロックまで1.0 → 2000で約1.8 → 5000で約2.6 → 10000で約3.3（上限5.0）
 *   y = ln(1 + (距離−300)/1000)、底上げ = 0.807 × y^1.236
 * - 強い個体の確率：4% + 11% × y（10000で約30%、上限30%）。強い個体は「1.5〜2.0＋底上げ」
 * - 上位種の確率の倍率：500ブロックまで×1 → 2000で×4 → 5000で×8（上限×8）
 *   z = ln(1 + (距離−500)/1000)、倍率 = 1 + 3.38 × z^1.364
 *   一つの元のモブが上位種になる確率の合計は60%まで
 * - バイオームごとの危険度（biomeFactor）：今はどこでも1.0。底上げと倍率の伸び分に掛ける（あとでバイオームの偏りを入れる口）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Danger {

    /** 1.0.26：10000から20000まで、さらに伸び続ける（ちびちゃん：メルキアさんが10000を楽々越えた） */
    public static final double VIGOR_CAP = 7.0;
    /** 1.0.69：2万mでの個体差の上限（体力×25・攻撃×約20）。1万mまでは7のまま、そこから2万mへまっすぐ伸びる */
    public static final double VIGOR_CAP_FAR = 25.0;

    /** 1.0.132：1万〜2万mの底上げの曲がり方（大きいほど入り口がなだらか。2万mの強さは変わらない） */
    public static final double FAR_CURVE = 2.0;

    /** その距離での個体差の上限（1万mまで7 → 2万mで25） */
    public static double vigorCap(double d) {
        return VIGOR_CAP + (VIGOR_CAP_FAR - VIGOR_CAP) * beyond(d);
    }
    public static final double VARIANT_TOTAL_CAP_NEAR = 0.60;
    public static final double VARIANT_TOTAL_CAP = 0.75;

    /** 10000から20000までの伸び（0〜1） */
    public static double beyond(double d) {
        return ramp(d, 10000, 10000);
    }

    /** 上位種になる確率の合計の上限（10000まで60%、20000で75%） */
    public static double variantTotalCap(double d) {
        return VARIANT_TOTAL_CAP_NEAR + (VARIANT_TOTAL_CAP - VARIANT_TOTAL_CAP_NEAR) * beyond(d);
    }

    private Danger() {
    }

    /** エンドはどこでも20000m扱い（2026-12-30 ちびちゃん） */
    public static final double END_DISTANCE = 20000;

    public static double distance(ServerLevel level, BlockPos pos) {
        if (level.dimension() == Level.END) {
            return END_DISTANCE;
        }
        BlockPos spawn = level.getServer().overworld().getSharedSpawnPos();
        double scale = level.dimension() == Level.NETHER ? 8 : 1;
        double dx = pos.getX() * scale - spawn.getX();
        double dz = pos.getZ() * scale - spawn.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static double y(double d) {
        return Math.log(1 + Math.max(0, d - 300) / 1000.0);
    }

    /**
     * バイオームごとの危険度（底上げと倍率の伸び分に掛ける。仮）。
     * ディープダーク1.6、エンド1.3、荒野1.3、山1.25、暗い森1.2、ネザー1.2、ジャングル1.15、沼1.1、ほかは1.0
     */
    public static double biomeFactor(ServerLevel level, BlockPos pos) {
        var biome = level.getBiome(pos);
        if (biome.is(net.minecraft.world.level.biome.Biomes.DEEP_DARK)) {
            return 1.6;
        }
        if (level.dimension() == Level.END) {
            return 1.3;
        }
        if (biome.is(net.minecraft.tags.BiomeTags.IS_BADLANDS)) {
            return 1.3;
        }
        if (biome.is(net.minecraft.tags.BiomeTags.IS_MOUNTAIN)) {
            return 1.25;
        }
        if (biome.is(net.minecraft.world.level.biome.Biomes.DARK_FOREST)) {
            return 1.2;
        }
        if (level.dimension() == Level.NETHER) {
            return 1.2;
        }
        if (biome.is(net.minecraft.tags.BiomeTags.IS_JUNGLE)) {
            return 1.15;
        }
        if (biome.is(net.minecraft.world.level.biome.Biomes.SWAMP) || biome.is(net.minecraft.world.level.biome.Biomes.MANGROVE_SWAMP)) {
            return 1.1;
        }
        return 1.0;
    }

    private static double ramp(double d, double start, double span) {
        return Math.max(0, Math.min(1, (d - start) / span));
    }

    /**
     * 上位種の段ごとの湧きやすさ（仮）。1段目はどこでも（遠くでは少し減って深い段に譲る）、
     * 2段目は800から（2300で満）、3段目は2500から（5000で満）、4段目は6000から（10000で満）
     */
    public static double tierFactor(int tier, double d) {
        return switch (tier) {
            case 1 -> 1.0 - 0.5 * ramp(d, 3000, 5000);
            case 2 -> ramp(d, 800, 1500);
            case 3 -> ramp(d, 2500, 2500) * (1 + 0.2 * beyond(d));
            default -> ramp(d, 6000, 4000) * (1 + 0.5 * beyond(d));
        };
    }

    /** 個体差の平均の底上げ */
    public static double vigorShift(double d) {
        // 1.0.69：1万mから先は、2万mで上限（25）に届くまで大きく伸びる（ちびちゃん：育ちきった人を脅かせない）
        // 1.0.132：指数 1.2 → 2.0。1万mを越えたとたんに跳ね上がっていたので、入り口をなだらかに（1万mまでと2万mの強さは同じ）
        return 0.807 * Math.pow(y(d), 1.236) + 20.5 * Math.pow(beyond(d), FAR_CURVE);
    }

    /** 強い個体の確率 */
    public static double strongChance(double d) {
        return Math.min(0.30, 0.04 + 0.11 * y(d)) + 0.15 * beyond(d);
    }

    /** 上位種の確率の倍率 */
    public static double variantMultiplier(double d) {
        if (d <= 500) {
            return 1.0;
        }
        return Math.min(8.0, 1 + 3.38 * Math.pow(Math.log(1 + (d - 500) / 1000.0), 1.364)) + 4.0 * beyond(d);
    }

    // ===== 確かめる用：/renatus danger =====

    @SubscribeEvent
    public static void onRegister(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus").requires(s -> s.hasPermission(2))
                .then(Commands.literal("danger").executes(Danger::show)));
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        ServerLevel level = ctx.getSource().getLevel();
        BlockPos pos = BlockPos.containing(ctx.getSource().getPosition());
        double d = distance(level, pos);
        double b = biomeFactor(level, pos);
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(
                "[Renatus] ここの危険度：スポーン地点から %.0f ブロック／個体差の平均 %.2f／強い個体 %.1f%%／上位種の確率 ×%.2f（バイオーム ×%.2f）",
                d, Math.min(vigorCap(d), 1.0 + vigorShift(d) * b), strongChance(d) * 100, 1 + (variantMultiplier(d) - 1) * b, b)), false);
        return 1;
    }
}
