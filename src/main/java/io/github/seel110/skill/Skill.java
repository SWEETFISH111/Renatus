package io.github.seel110.skill;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * スキル1つの定義。
 *
 * スキルは「効果」をJavaで書く必要があるので、種族や職業と違いJSONではなくコードで登録する（Skills）。
 * どのスキルを誰が覚えるかは、職業ツリーのJSON（ノードの "skill"）や今後のユニークスキルの取得条件で決める。
 *
 * - アクティブスキル：スキルバーに入れて、キーで発動する
 * - パッシブスキル：持っているだけで効果がある（スキルバーには入れられない）
 */
public abstract class Skill {

    private final ResourceLocation id;
    private final double manaCost;
    private final int cooldownTicks;
    private final boolean passive;

    protected Skill(ResourceLocation id, double manaCost, int cooldownTicks, boolean passive) {
        this.id = id;
        this.manaCost = manaCost;
        this.cooldownTicks = cooldownTicks;
        this.passive = passive;
    }

    public ResourceLocation id() {
        return id;
    }

    /** 発動に必要な魔素 */
    public double manaCost() {
        return manaCost;
    }

    /** 再使用までの時間（tick。20tick＝1秒） */
    public int cooldownTicks() {
        return cooldownTicks;
    }

    public boolean isPassive() {
        return passive;
    }

    /**
     * アクティブスキルの効果。魔素の消費とクールダウンは呼び出し側（SkillActions）で行う。
     *
     * @return 実際に発動したら true（対象がいないなどで不発なら false。魔素は消費されない）
     */
    public boolean activate(ServerPlayer player) {
        return false;
    }
}
