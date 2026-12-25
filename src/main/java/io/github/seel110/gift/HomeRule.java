package io.github.seel110.gift;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;

/**
 * 寝床の近くでだけ決められること（design/renatus-abilities-v2.md。ちびちゃんの決定）：
 * 魂の異能の灯し替え・職業の変更・自分からの転生。死んだあとの転生はどこでも起きる。
 * 寝床＝リスポーン地点（ベッド・リスポーンアンカー）。なければ世界の初期スポーン。そこから8ブロック以内。
 * ゲームルール renatusHomeRule を false にすると、どこでもできる。
 */
public final class HomeRule {

    public static final double RANGE = 8.0;

    public static final GameRules.Key<GameRules.BooleanValue> RULE =
            GameRules.register("renatusHomeRule", GameRules.Category.PLAYER, GameRules.BooleanValue.create(true));

    private HomeRule() {
    }

    /** Renatus のコンストラクタから呼んで、ゲームルールを登録させる */
    public static void init() {
    }

    public static boolean nearHome(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        if (!level.getGameRules().getBoolean(RULE)) {
            return true;
        }
        BlockPos home = player.getRespawnPosition();
        if (home == null) {
            if (level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
                return false;
            }
            home = level.getSharedSpawnPos();
        } else if (player.getRespawnDimension() != level.dimension()) {
            return false;
        }
        return player.position().distanceToSqr(home.getX() + 0.5, home.getY() + 0.5, home.getZ() + 0.5) <= RANGE * RANGE;
    }

    public static Component refusal(String what) {
        return Component.literal(what + "のは、寝床の近く（" + (int) RANGE + "ブロック以内）でだけできる").withStyle(ChatFormatting.RED);
    }
}
