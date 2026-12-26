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

    public static final double VIGOR_CAP = 5.0;
    public static final double VARIANT_TOTAL_CAP = 0.60;

    private Danger() {
    }

    public static double distance(ServerLevel level, BlockPos pos) {
        BlockPos spawn = level.getServer().overworld().getSharedSpawnPos();
        double scale = level.dimension() == Level.NETHER ? 8 : 1;
        double dx = pos.getX() * scale - spawn.getX();
        double dz = pos.getZ() * scale - spawn.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static double y(double d) {
        return Math.log(1 + Math.max(0, d - 300) / 1000.0);
    }

    /** バイオームごとの危険度（今はどこでも1.0。あとでバイオームの偏りを入れる） */
    public static double biomeFactor(ServerLevel level, BlockPos pos) {
        return 1.0;
    }

    /** 個体差の平均の底上げ */
    public static double vigorShift(double d) {
        return 0.807 * Math.pow(y(d), 1.236);
    }

    /** 強い個体の確率 */
    public static double strongChance(double d) {
        return Math.min(0.30, 0.04 + 0.11 * y(d));
    }

    /** 上位種の確率の倍率 */
    public static double variantMultiplier(double d) {
        if (d <= 500) {
            return 1.0;
        }
        return Math.min(8.0, 1 + 3.38 * Math.pow(Math.log(1 + (d - 500) / 1000.0), 1.364));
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
                d, Math.min(VIGOR_CAP, 1.0 + vigorShift(d) * b), strongChance(d) * 100, 1 + (variantMultiplier(d) - 1) * b, b)), false);
        return 1;
    }
}
