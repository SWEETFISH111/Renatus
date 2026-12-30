package io.github.seel110.damage;

import io.github.seel110.RenatusAttributes;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 耐性・攻撃点によるダメージ計算（設計メモ 7章、案B）。
 *
 * 流れ：ダメージを属性ごとに配分 → 各属性の攻撃点と耐性を求める → 倍率表 × 弱点倍率 → 合計
 *
 * 攻撃点：ダメージの種類の攻撃点と、攻撃した本人の攻撃点（Attribute。壁で頭打ち）の高い方
 *
 * 耐性を求めるときに入るもの：
 * - 壁（上限）：ふつうは3。鍵（関連する魂の異能・冠・壁越えの装備）で7、根源の異能・王冠で10。
 *   鍵は重ならない（いちばん高い上限だけが効く）。2026-12-25 の作り直し（design/renatus-abilities-v2.md）
 * - 技能による保証：特定の技能があれば、壁や種族に関係なくその段階以上になる
 * - 下限のある属性（空間4・魂8）：下限未満のプラスの耐性は「持っていない」扱い
 * - 魔素枯渇：魔素の最大量を持つ者が魔素0なら、耐性を2段階下げる
 */
public final class DamageCalculator {

    /** 壁：技能なしで届く耐性の上限 */
    public static final int WALL_COMMON = 3;
    /** 一つ目の壁を越える鍵（魂の異能・冠・壁越えの装備）で開く上限 */
    public static final int WALL_KEY = 7;
    /** 二つ目の壁を越える鍵（根源の異能・王冠）で開く上限 */
    public static final int WALL_TOP = 10;
    /** 魔素枯渇で下がる耐性の段階 */
    public static final int DEPLETION_PENALTY = 2;

    private DamageCalculator() {
    }

    /** 計算の結果（デバッグ表示用の内訳つき） */
    public record Result(float amount, List<String> breakdown) {
    }

    /** 差 g = 耐性 − 攻撃点 による倍率（耐性側に+1の有利を組み込んだ表） */
    public static float tierMultiplier(int resist, int attack) {
        int g = Math.max(resist, 0) - attack;
        if (g <= -1) {
            return 1.0f;
        }
        if (g >= 3) {
            return 0.0f;
        }
        return 0.75f - 0.25f * g;
    }

    /** 壁越しの差（2026-12-27）：差1あたりの上乗せ（差3から）。数値は調整用 */
    public static float OVERPOWER_STEP = 0.15f;
    /** 壁越しの差が始まる差 */
    public static int OVERPOWER_MIN_GAP = 3;
    /** 壁を1つ隔てたときの上限 */
    public static float OVERPOWER_CAP_ONE = 1.5f;
    /** 壁を2つ隔てたときの上限 */
    public static float OVERPOWER_CAP_TWO = 2.0f;

    /** 点の領域：3以下は0、4〜7は1、8以上は2（壁 3 / 7 / 10） */
    public static int band(int point) {
        if (point <= WALL_COMMON) {
            return 0;
        }
        return point <= WALL_KEY ? 1 : 2;
    }

    /**
     * 壁越しの差：攻撃点と耐性が壁を隔て、差が3以上なら攻撃側のダメージが100%を超える。
     * 1 + 0.15 ×（差 − 2）。壁1つ隔てなら1.5倍まで、2つなら2倍まで。耐性のマイナス（弱点）はここでは0として数える
     */
    public static float overpowerMultiplier(int resist, int attack) {
        int r = Math.max(resist, 0);
        int bands = band(attack) - band(r);
        int gap = attack - r;
        if (bands <= 0 || gap < OVERPOWER_MIN_GAP) {
            return 1.0f;
        }
        float m = 1.0f + OVERPOWER_STEP * (gap - (OVERPOWER_MIN_GAP - 1));
        return Math.min(m, bands >= 2 ? OVERPOWER_CAP_TWO : OVERPOWER_CAP_ONE);
    }

    /** ダメージに掛ける倍率の全部：段階の表 × 壁越しの差 × 弱点 */
    public static float damageMultiplier(int resist, int attack) {
        return damageMultiplier(resist, attack, attack);
    }

    /**
     * gapAttack：壁越しの差に数える攻撃点。上位属性の下限（空間4・魂8など）で底上げされた分は数えない（2026-12-27 案A）。
     * 自分の点やその攻撃そのものの点で下限以上に届いているときだけ、上乗せが付く
     */
    public static float damageMultiplier(int resist, int attack, int gapAttack) {
        return tierMultiplier(resist, attack) * overpowerMultiplier(resist, gapAttack) * weaknessMultiplier(resist);
    }

    /** 弱点（マイナスの耐性）による追加倍率。数値は仮 */
    public static float weaknessMultiplier(int resist) {
        if (resist >= 0) {
            return 1.0f;
        }
        return switch (resist) {
            case -1 -> 1.25f;
            case -2 -> 1.5f;
            default -> 2.0f;
        };
    }

    /** 雪玉・ソウルファイアなど、バニラでは区別されないダメージに使う配分のID */
    public static final ResourceLocation SNOWBALL = ResourceLocation.fromNamespaceAndPath(io.github.seel110.Renatus.MODID, "snowball");
    public static final ResourceLocation SOUL_FIRE = ResourceLocation.fromNamespaceAndPath(io.github.seel110.Renatus.MODID, "soul_fire");

    /** ソウルファイアで燃えているかの印（燃えている間だけ有効） */
    private static final String SOUL_BURNING = "renatus_soul_burning";

    public static DamageProfile profileOf(LivingEntity target, DamageSource source) {
        // 1.0.69：遠くのモンスターの属性攻撃・ウォーデンの音波（魂）
        return io.github.seel110.monster.MobElements.adjust(source, baseProfileOf(target, source));
    }

    private static DamageProfile baseProfileOf(LivingEntity target, DamageSource source) {
        Registry<DamageProfile> registry = target.registryAccess().registry(RenatusRegistries.DAMAGE_PROFILE).orElse(null);
        if (registry == null) {
            return DamageProfile.DEFAULT;
        }
        // 雪玉：バニラでは「投げ物」として卵などと同じ扱いなので、ここで水属性に差し替える
        if (source.getDirectEntity() instanceof Snowball) {
            Optional<DamageProfile> snowball = registry.getOptional(SNOWBALL);
            if (snowball.isPresent()) {
                return snowball.get();
            }
        }
        // ソウルファイア：バニラでは普通の炎と同じ扱いなので、ソウル系の炎に触れていたら火＋精神に差し替える
        if (isSoulFire(target, source)) {
            Optional<DamageProfile> soulFire = registry.getOptional(SOUL_FIRE);
            if (soulFire.isPresent()) {
                return soulFire.get();
            }
        }
        return source.typeHolder().unwrapKey()
                .flatMap(key -> registry.getOptional(key.location()))
                .orElse(DamageProfile.DEFAULT);
    }

    /**
     * ソウル系の炎によるダメージか。
     * 炎の中にいるときは足元を見て判定し、その結果を「燃えている間」覚えておく（炎から出たあとの燃焼ダメージ用）。
     */
    private static boolean isSoulFire(LivingEntity target, DamageSource source) {
        boolean inFire = source.is(DamageTypes.IN_FIRE) || source.is(DamageTypes.CAMPFIRE);
        if (inFire) {
            BlockPos pos = target.blockPosition();
            boolean soul = isSoulFireBlock(target.level().getBlockState(pos))
                    || isSoulFireBlock(target.level().getBlockState(pos.below()));
            target.getPersistentData().putBoolean(SOUL_BURNING, soul);
            return soul;
        }
        if (source.is(DamageTypes.ON_FIRE)) {
            return target.getRemainingFireTicks() > 0 && target.getPersistentData().getBoolean(SOUL_BURNING);
        }
        return false;
    }

    private static boolean isSoulFireBlock(BlockState state) {
        return state.is(Blocks.SOUL_FIRE) || state.is(Blocks.SOUL_CAMPFIRE);
    }

    /** 実効の耐性：Attribute → 下限 → 壁 → 技能による保証 → 魔素枯渇 の順に当てる */
    /** 霊の体（亡霊の系統）の物理の耐性：いつも10で固定（2026-12-30 ちびちゃん：特別な無効ではなく、共通の比べに任せる） */
    public static final int GHOST_PHYSICAL = 10;

    static boolean ghostBody(LivingEntity target) {
        if (!io.github.seel110.race.RaceMechanics.has(target, "ghost")) {
            return false;
        }
        return !(target instanceof net.minecraft.server.level.ServerPlayer sp && io.github.seel110.race.Possession.possessing(sp));
    }

    public static int effectiveResistance(LivingEntity target, ResistanceType type) {
        if (type == ResistanceType.PHYSICAL && ghostBody(target)) {
            return GHOST_PHYSICAL;
        }
        AttributeInstance instance = target.getAttribute(RenatusAttributes.RESISTANCES.get(type));
        int raw = instance == null ? 0 : (int) Math.floor(instance.getValue());

        // 下限のある属性：下限に届かないプラスの耐性は持っていない扱い
        if (raw > 0 && raw < type.minTier()) {
            raw = 0;
        }
        // 壁：関連技能がなければ3まで（職業・種族の分も含めて頭打ち）
        int resist = Math.min(raw, defenseWall(target, type));
        // 技能による保証（例：物理耐性を最低4に）
        // 保証がないとき（0）は何もしない。弱点（マイナスの耐性）を0に戻してしまっていた（1.0.70で修正）
        int fl = floor(target, type);
        if (fl > 0) {
            resist = Math.max(resist, fl);
        }
        // 魔素枯渇
        if (isDepleted(target)) {
            resist -= DEPLETION_PENALTY;
        }
        // 耐性を溶かされている（喰らうスライムから先）：壁の内側の耐性だけ一段下がる
        if (resist > 0 && resist <= WALL_COMMON && io.github.seel110.race.Melt.active(target)) {
            resist -= 1;
        }
        // 自分で決めた上限（2026-12-27）：下げるだけ。伸びの計算は素の値のまま
        resist = Math.min(resist, io.github.seel110.stats.StatLimits.cap(target, false, type));
        return Math.max(-3, resist);
    }

    /** 壁の高さ（技能の鍵だけ）：関連する魂の異能・冠があれば7、根源の異能・王冠があれば10。重ならない */
    public static int wall(LivingEntity target, ResistanceType type) {
        int wall = WALL_COMMON;
        for (Skill skill : skillsOf(target)) {
            wall = Math.max(wall, skill.wallFor(target, type));
        }
        // 深い段の上位種（3段目は5・4段目は7。2026-12-27）
        wall = Math.max(wall, io.github.seel110.monster.MobVariants.tierWall(target));
        // ボスと、育ちきったユニーク（1.0.69）
        wall = Math.max(wall, io.github.seel110.monster.MobElements.specialWall(target));
        // 竜装（竜の化身の本当の姿）：壁越えの鍵の一つ（7まで。ほかの鍵とは重ならない）
        if (io.github.seel110.race.Dragonkin.inGuise(target)) {
            wall = Math.max(wall, WALL_KEY);
        }
        return wall;
    }

    /** 守りの壁：技能の鍵と、壁越えの防具（不壊の鎧を2つ以上）のうち高いほう */
    public static int defenseWall(LivingEntity target, ResistanceType type) {
        int wall = wall(target, type);
        for (Skill skill : skillsOf(target)) {
            wall = Math.max(wall, skill.defenseWallFor(target, type));
        }
        if (io.github.seel110.smith.SmithEffects.armorWallBonus(target, type) > 0
                || (type == ResistanceType.PHYSICAL && io.github.seel110.artifice.Engravings.sealedArmor(target))) {
            wall = Math.max(wall, WALL_KEY);
        }
        // 1.0.51：刻印（到達の印）を2つ使って開けた守りの壁（鍵の一つ。7まで、ほかの鍵とは重ならない）
        if (io.github.seel110.death.Kokuin.wallOpened(target, type)) {
            wall = Math.max(wall, WALL_KEY);
        }
        // 格に釣り合う肉体：この姿が開く壁（鍛えた壁と重なると一つ上へ）
        return io.github.seel110.race.BodyWalls.combine(wall, io.github.seel110.race.BodyWalls.wall(target, false, type));
    }

    /** 攻めの壁：技能の鍵と、壁越えの武器（極の一振り）のうち高いほう */
    public static int attackWall(LivingEntity attacker, ResistanceType type) {
        int wall = wall(attacker, type);
        for (Skill skill : skillsOf(attacker)) {
            wall = Math.max(wall, skill.attackWallFor(attacker, type));
        }
        if (io.github.seel110.smith.SmithEffects.weaponWallBonus(attacker, type) > 0
                || (type == ResistanceType.PHYSICAL && io.github.seel110.artifice.Engravings.sealedWeapon(attacker))) {
            wall = Math.max(wall, WALL_KEY);
        }
        return io.github.seel110.race.BodyWalls.combine(wall, io.github.seel110.race.BodyWalls.wall(attacker, true, type));
    }

    /** 技能による耐性の保証（いちばん高いもの） */
    public static int floor(LivingEntity target, ResistanceType type) {
        int floor = 0;
        for (Skill skill : skillsOf(target)) {
            floor = Math.max(floor, skill.floorFor(type));
        }
        return floor;
    }

    private static List<Skill> skillsOf(LivingEntity target) {
        if (!target.hasData(RenatusAttachments.PROFILE)) {
            return List.of();
        }
        List<Skill> list = new ArrayList<>();
        for (var id : target.getData(RenatusAttachments.PROFILE).skills()) {
            // 魂の異能・根源の異能は、灯しているときだけ働く
            // 自分で止めている異能（壁越えなど）は働かない
            Skills.get(id).filter(skill -> io.github.seel110.gift.SoulGifts.active(target, skill))
                    .filter(skill -> !io.github.seel110.stats.StatLimits.giftOff(target, id)).ifPresent(list::add);
        }
        return list;
    }

    private static boolean isDepleted(LivingEntity target) {
        // モブは魔素を持たされた敵（monster/MobPower）だけ。ほかのモブは最大魔素があっても今の魔素を持たないので数えない
        if (!(target instanceof net.minecraft.world.entity.player.Player) && !target.getPersistentData().contains("renatus_mob_power")) {
            return false;
        }
        return target.hasData(RenatusAttachments.PROFILE) && Mana.max(target) > 0 && Mana.isDepleted(target);
    }

    /**
     * 攻撃した本人が出せる攻撃点（Attribute → 壁で頭打ち）。攻撃者がいなければ0。
     * ダメージの種類の攻撃点と比べて高い方が使われる（足し合わせない。仮）。
     */
    public static int attackPoint(LivingEntity attacker, ResistanceType type) {
        if (attacker == null || !type.hasAttackPoint()) {
            return 0;
        }
        AttributeInstance instance = attacker.getAttribute(RenatusAttributes.ATTACK_POINTS.get(type));
        int raw = instance == null ? 0 : (int) Math.floor(instance.getValue());
        if (raw <= 0) {
            return 0;
        }
        // 下限のある属性（空間4・魂8）：下限に届かない攻撃点は持っていない扱い
        if (raw < type.minTier()) {
            return 0;
        }
        return Math.min(Math.min(raw, attackWall(attacker, type)), io.github.seel110.stats.StatLimits.cap(attacker, true, type));
    }

    /** 自傷のあいだ、持ち主のいない属性ダメージを自分の攻撃点で数えるための人（MageSkills.SELF_HARM） */
    private static LivingEntity selfAttacker;

    /** 自傷：持ち主なしの source で自分を打つ（味方討ち・PvP の設定に止められない）。攻撃点は自分のものを使う */
    public static boolean hurtSelf(LivingEntity self, DamageSource ownerless, float amount) {
        LivingEntity before = selfAttacker;
        selfAttacker = self;
        try {
            return self.hurt(ownerless, amount);
        } finally {
            selfAttacker = before;
        }
    }

    /** そのダメージを出した生き物（自傷なら自分） */
    public static LivingEntity attackerOf(DamageSource source) {
        if (source.getEntity() instanceof LivingEntity living) {
            return living;
        }
        return source.getEntity() == null ? selfAttacker : null;
    }

    /** その一撃に含まれる、いちばん高い攻撃点（配分のない一撃は0） */
    public static int maxAttackPoint(LivingEntity target, DamageSource source) {
        DamageProfile profile = profileOf(target, source);
        LivingEntity attacker = attackerOf(source);
        int max = 0;
        for (Map.Entry<ResistanceType, DamageProfile.Component> entry : profile.components().entrySet()) {
            if (entry.getValue().ratio() <= 0) {
                continue;
            }
            ResistanceType type = entry.getKey();
            int own = Math.max(entry.getValue().point(), attackPoint(attacker, type));
            max = Math.max(max, Math.max(own, type.minTier()));
        }
        return max;
    }

    public static Result compute(LivingEntity target, DamageSource source, float amount) {
        DamageProfile profile = profileOf(target, source);
        LivingEntity attacker = attackerOf(source);
        float totalRatio = 0;
        for (DamageProfile.Component component : profile.components().values()) {
            totalRatio += component.ratio();
        }
        if (totalRatio <= 0) {
            return new Result(amount, List.of("配分なし：そのまま " + amount));
        }

        float total = 0;
        List<String> breakdown = new ArrayList<>();
        for (Map.Entry<ResistanceType, DamageProfile.Component> entry : profile.components().entrySet()) {
            ResistanceType type = entry.getKey();
            DamageProfile.Component component = entry.getValue();
            float part = amount * component.ratio() / totalRatio;
            int own = Math.max(component.point(), attackPoint(attacker, type));
            int attack = Math.max(own, type.minTier());
            int resist = effectiveResistance(target, type);
            // 真眼の冠：暴いた相手の耐性を1点すり抜ける（2026-12-28）
            resist = io.github.seel110.crown.ReworkedCrowns.pierce(attacker, target, resist);
            int gapAttack = own >= type.minTier() ? own : 0;
            float over = overpowerMultiplier(resist, gapAttack);
            float multiplier = damageMultiplier(resist, attack, gapAttack);
            total += part * multiplier;
            breakdown.add(String.format("%s：%.1f × %.0f%%（攻撃点%d / 耐性%d）%s",
                    type.id(), part, multiplier * 100, attack, resist,
                    over > 1.0f ? String.format("・壁越しの差 ×%.2f", over) : ""));
        }
        return new Result(total, breakdown);
    }
}
