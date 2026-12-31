package io.github.seel110.skill;

import io.github.seel110.RenatusAttributes;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 技能1つの定義。
 *
 * 技能は「効果」をJavaで書く必要があるので、種族や職業と違いJSONではなくコードで登録する（Skills）。
 * どの技能を誰が覚えるかは、職業ツリーのJSON（ノードの "skill"）や、技能獲得条件のJSON（skill_acquisition）で決める。
 *
 * - アクティブ技能：技能バーに入れて、キーで発動する
 * - パッシブ技能：持っているだけで効果がある（技能バーには入れられない）
 *
 * 等級と壁（設計メモ 7章）：
 * - 冠は、関連する属性（related）の壁を3 → 7に上げる
 * - 王冠は、関連する属性の壁を10に上げる
 * - さらに、耐性の段階を一定以上に保証できる（floor）。例：物理耐性を最低4にする
 *
 * 魔法系の技能（magical）と魔力（設計メモ：魔力は出力と発動までの時間に影響）：
 * - 威力 × 魔力
 * - 詠唱時間 ÷ 魔力（魔力2なら半分）。詠唱中にダメージを受けると中断される
 */
public abstract class Skill {

    /** 技能の等級 */
    public enum Rarity {
        /** 職業で手に入る技能 */
        TECHNIQUE("技能", 0xFFFFFF, 3),
        /** 異能：世界に適応して、内側から目覚める力。いくつでも持てて、持っていれば常に効く。壁は越えない（1〜3） */
        GIFT("異能", 0x7FD3FF, 3),
        /** 冠：世界の祝福を受けて得る、一つの世界に一つだけの異能。関連する属性の壁を7まで開く */
        CROWN("冠", 0xFFB040, 7),
        /** 王冠：冠が一段上に変わった姿。関連する属性の壁を10まで開く */
        HIGH_CROWN("王冠", 0xFF5050, 10),
        /** 魂の異能：願いを魂で形にした力（2026-12-25）。灯せる数は魂の格で決まる。壁を7まで開く */
        SOUL_GIFT("魂の異能", 0xC890FF, 7),
        /** 根源の異能：魂の異能を灯し続けて極めた先。壁を10まで開く */
        ROOT_GIFT("根源の異能", 0xFF80C8, 10),
        /** 冠の写し：世界に唯一の冠に、二番目以降にたどり着いた者が受け取る弱い写し（2026-12-28）。壁は開かない（定義で開けることもできる） */
        CROWN_COPY("冠の写し", 0xD9A35A, 3);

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

    /** 技能が肉体と魂のどちらに付くか（転生で消えるかどうか） */
    public enum Binding {
        /** 肉体に付く：転生すると消える（種族が持つ生まれつきの能力など） */
        BODY,
        /** 魂に付く：転生しても残る（職業で覚えた技能、異能、冠） */
        SOUL
    }

    private final ResourceLocation id;
    private final double manaCost;
    private final int cooldownTicks;
    private final boolean passive;

    private Rarity rarity = Rarity.TECHNIQUE;
    private Binding binding = Binding.SOUL;
    private final Set<ResistanceType> related = EnumSet.noneOf(ResistanceType.class);
    private final Map<ResistanceType, Integer> floors = new EnumMap<>(ResistanceType.class);
    /** 攻めだけ・守りだけの壁を開く属性（境越えの魂の異能。2026-12-27） */
    private final Set<ResistanceType> attackOnly = EnumSet.noneOf(ResistanceType.class);
    private final Set<ResistanceType> defenseOnly = EnumSet.noneOf(ResistanceType.class);
    private int castTicks = 0;
    private boolean magical = false;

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

    /** attackWalls・defenseWalls で開く壁の高さ（0＝珍しさの壁。境越えの異能は7。2026-12-27） */
    private int openWall;

    public Skill openWall(int wall) {
        this.openWall = wall;
        return this;
    }

    /** この技能が壁を上げる属性 */
    public Skill attackWalls(ResistanceType... types) {
        attackOnly.addAll(Set.of(types));
        return this;
    }

    public Skill defenseWalls(ResistanceType... types) {
        defenseOnly.addAll(Set.of(types));
        return this;
    }

    public Skill related(ResistanceType... types) {
        related.addAll(Set.of(types));
        return this;
    }

    /** 耐性をこの段階以上に保証する */
    public Skill floor(ResistanceType type, int tier) {
        floors.put(type, tier);
        return this;
    }

    /** 詠唱時間（tick。魔力1のとき）。0なら即発動 */
    public Skill cast(int ticks) {
        this.castTicks = ticks;
        return this;
    }

    /** 魔法系の技能にする（威力と詠唱時間が魔力の影響を受ける） */
    public Skill magical() {
        this.magical = true;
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

    /** その人が使うときの魔素（マスの効果で軽くなるものは上書きする） */
    public double cost(LivingEntity caster) {
        return manaCost;
    }

    /** 再使用の待ち中でも押せるか（開いたものを閉じる技など。2026-12-31） */
    public boolean usableDuringCooldown(net.minecraft.server.level.ServerPlayer caster) {
        return false;
    }

    /** その人が使うときの再使用までの時間（マスの効果で短くなるものは上書きする） */
    public int cooldown(LivingEntity caster) {
        return cooldownTicks;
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

    public boolean isMagical() {
        return magical;
    }

    /** 魔力1のときの詠唱時間 */
    public int baseCastTicks() {
        return castTicks;
    }

    /** 魔力を反映した詠唱時間（魔法系だけ短くなる） */
    public int castTicks(LivingEntity caster) {
        if (castTicks <= 0) {
            return 0;
        }
        if (!magical) {
            return castTicks;
        }
        double gift = io.github.seel110.gift.Gifts.has(caster, "fastchant") ? 0.9 : 1.0;
        return (int) Math.round(castTicks * gift / Math.max(0.1, magicPower(caster)));
    }

    /** 威力の倍率（魔法系なら魔力、そうでなければ1。過剰充填の上乗せも含む） */
    public double power(LivingEntity caster) {
        double base = magical ? magicPower(caster) : 1.0;
        // 過剰充填・ストックによる上乗せ（発動中だけ1以外になる）
        return base * SkillActions.currentMultiplier(caster);
    }

    public static double magicPower(LivingEntity entity) {
        var instance = entity.getAttribute(RenatusAttributes.MAGIC_POWER);
        return instance == null ? 1.0 : instance.getValue();
    }

    /** この属性の壁をいくつまで上げるか（関係なければ0） */
    public int wallFor(ResistanceType type) {
        return related.contains(type) ? rarity.wall : 0;
    }

    /** 攻めの壁（攻撃点）をいくつまで上げるか */
    public int attackWallFor(ResistanceType type) {
        return Math.max(wallFor(type), attackOnly.contains(type) ? Math.max(rarity.wall, openWall) : 0);
    }

    /** 守りの壁（耐性）をいくつまで上げるか */
    public int defenseWallFor(ResistanceType type) {
        return Math.max(wallFor(type), defenseOnly.contains(type) ? Math.max(rarity.wall, openWall) : 0);
    }

    /**
     * 持ち主を見た壁（2026-12-28 不具合：冠が王冠になっても壁が7のままだった）。
     * 冠が王冠に変わっていれば、冠の壁（7）を王冠の壁（10）として数える
     */
    private int upgrade(net.minecraft.world.entity.LivingEntity holder, int wall) {
        if (wall > 0 && rarity == Rarity.CROWN && wall < Rarity.HIGH_CROWN.wall
                && io.github.seel110.gift.Crowns.keyOf(id).map(k -> io.github.seel110.gift.Crowns.isHigh(holder, k)).orElse(false)) {
            return Rarity.HIGH_CROWN.wall;
        }
        return wall;
    }

    public int wallFor(net.minecraft.world.entity.LivingEntity holder, ResistanceType type) {
        return upgrade(holder, wallFor(type));
    }

    public int attackWallFor(net.minecraft.world.entity.LivingEntity holder, ResistanceType type) {
        return upgrade(holder, attackWallFor(type));
    }

    public int defenseWallFor(net.minecraft.world.entity.LivingEntity holder, ResistanceType type) {
        return upgrade(holder, defenseWallFor(type));
    }

    /** この属性の耐性をいくつ以上に保証するか（なければ0） */
    public int floorFor(ResistanceType type) {
        return floors.getOrDefault(type, 0);
    }

    /**
     * アクティブ技能の効果。魔素の消費とクールダウンは呼び出し側（SkillActions）で行う。
     *
     * @return 実際に発動したら true（対象がいないなどで不発なら false。魔素は消費されない）
     */
    public boolean activate(ServerPlayer player) {
        return false;
    }
}
