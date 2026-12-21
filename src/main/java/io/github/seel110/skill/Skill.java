package io.github.seel110.skill;

import io.github.seel110.resistance.ResistanceType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * スキル1つの定義。
 *
 * スキルは「効果」をJavaで書く必要があるので、種族や職業と違いJSONではなくコードで登録する（Skills）。
 * どのスキルを誰が覚えるかは、職業ツリーのJSON（ノードの "skill"）や、スキル獲得条件のJSON（skill_acquisition）で決める。
 *
 * - アクティブスキル：スキルバーに入れて、キーで発動する
 * - パッシブスキル：持っているだけで効果がある（スキルバーには入れられない）
 *
 * 等級と壁（設計メモ 7章）：
 * - ユニークスキルは、関連する属性（related）の壁を3 → 7に上げる
 * - アルティメットスキルは、関連する属性の壁を10に上げる
 * - さらに、耐性の段階を一定以上に保証できる（floor）。例：物理耐性を最低4にする
 */
public abstract class Skill {

    /** スキルの等級 */
    public enum Rarity {
        COMMON("コモン", 0xFFFFFF, 3),
        EXTRA("エクストラ", 0x7FD3FF, 3),
        UNIQUE("ユニーク", 0xFFB040, 7),
        ULTIMATE("アルティメット", 0xFF5050, 10);

        public final String label;
        public final int color;
        /** 関連する属性の壁をいくつまで上げるか */
        public final int wall;

        Rarity(String label, int color, int wall) {
            this.label = label;
            this.color = color;
            this.wall = wall;
        }
    }

    /** スキルが肉体と魂のどちらに付くか（転生で消えるかどうか） */
    public enum Binding {
        /** 肉体に付く：転生すると消える（種族が持つ生まれつきの能力など） */
        BODY,
        /** 魂に付く：転生しても残る（職業で覚えたもの、ユニーク、アルティメット） */
        SOUL
    }

    private final ResourceLocation id;
    private final double manaCost;
    private final int cooldownTicks;
    private final boolean passive;

    private Rarity rarity = Rarity.COMMON;
    private Binding binding = Binding.SOUL;
    private final Set<ResistanceType> related = EnumSet.noneOf(ResistanceType.class);
    private final Map<ResistanceType, Integer> floors = new EnumMap<>(ResistanceType.class);

    protected Skill(ResourceLocation id, double manaCost, int cooldownTicks, boolean passive) {
        this.id = id;
        this.manaCost = manaCost;
        this.cooldownTicks = cooldownTicks;
        this.passive = passive;
    }

    // ===== 定義を書くときに使う（Skills の中で続けて呼ぶ） =====

    public Skill rarity(Rarity value) {
        this.rarity = value;
        return this;
    }

    public Skill binding(Binding value) {
        this.binding = value;
        return this;
    }

    /** このスキルが壁を上げる属性 */
    public Skill related(ResistanceType... types) {
        related.addAll(Set.of(types));
        return this;
    }

    /** 耐性をこの段階以上に保証する */
    public Skill floor(ResistanceType type, int tier) {
        floors.put(type, tier);
        return this;
    }

    // ===== 読み取り =====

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

    public Rarity rarity() {
        return rarity;
    }

    public Binding binding() {
        return binding;
    }

    /** この属性の壁をいくつまで上げるか（関係なければ0） */
    public int wallFor(ResistanceType type) {
        return related.contains(type) ? rarity.wall : 0;
    }

    /** この属性の耐性をいくつ以上に保証するか（なければ0） */
    public int floorFor(ResistanceType type) {
        return floors.getOrDefault(type, 0);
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
