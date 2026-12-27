package io.github.seel110.death;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;

/**
 * デスペナルティの重さ（design/renatus-medicine.md「デスペナルティ」）。
 * ゲームルール renatusDeathPenalty で選ぶ：0＝おまかせ（既定）、1＝なし、2＝軽い、3＝標準、4＝肉体完全ロスト、5＝魂まで完全ロスト。
 * おまかせ：ハードコアなら魂まで完全ロスト、難易度イージー以下なら軽い、それ以外は標準。
 */
public final class DeathRules {

    public enum Penalty {
        /** 死んでも何も失わない */
        NONE,
        /** 死ぬたびに器にひびが入るが、1日でひとつ直る。砕けない（3つで止まる） */
        LIGHT,
        /** ひびはゲーム内2日でひとつ癒える。3つまでは耐えられ、4つ目で器が砕けて今の姿を失う（1.0.51） */
        STANDARD,
        /** 死ぬたびに肉体を失い、そのまま転生 */
        BODY_LOSS,
        /** 魂まで失う（観戦モードで漂う。輪廻に身を任せればまっさらな魂から生まれ直せる） */
        SOUL_LOSS
    }

    public static final GameRules.Key<GameRules.IntegerValue> DEATH_PENALTY =
            GameRules.register("renatusDeathPenalty", GameRules.Category.PLAYER, GameRules.IntegerValue.create(0));

    /** 「標準」で砕けるひびの数 */
    public static final int SHATTER = 4;
    /** ひび1つで下がる最大HP */
    public static final double HEALTH_PER_CRACK = 2.0;
    /** 「軽い」でひびが1つ直るまでの時間（ゲーム内1日） */
    public static final long LIGHT_HEAL_TICKS = 24000L;
    /** 「標準」でひびが1つ直るまでの時間（ゲーム内2日。1.0.51） */
    public static final long STANDARD_HEAL_TICKS = 48000L;
    /** 標準で器が砕けたときに下がるレベル */
    public static final int SHATTER_LEVEL_LOSS = 10;

    private DeathRules() {
    }

    /** Renatus のコンストラクタから呼んで、ゲームルールを登録させる */
    public static void init() {
    }

    public static Penalty penalty(ServerLevel level) {
        int value = level.getGameRules().getInt(DEATH_PENALTY);
        return switch (value) {
            case 1 -> Penalty.NONE;
            case 2 -> Penalty.LIGHT;
            case 3 -> Penalty.STANDARD;
            case 4 -> Penalty.BODY_LOSS;
            case 5 -> Penalty.SOUL_LOSS;
            default -> {
                if (level.getLevelData().isHardcore()) {
                    yield Penalty.SOUL_LOSS;
                }
                yield level.getDifficulty().getId() <= Difficulty.EASY.getId() ? Penalty.LIGHT : Penalty.STANDARD;
            }
        };
    }

    public static DeathState state(net.minecraft.world.entity.player.Player player) {
        return player.getData(io.github.seel110.profile.RenatusAttachments.DEATH_STATE);
    }

    public static void setState(net.minecraft.world.entity.player.Player player, DeathState state) {
        player.setData(io.github.seel110.profile.RenatusAttachments.DEATH_STATE, state);
    }
}
