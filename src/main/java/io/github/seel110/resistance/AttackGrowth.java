package io.github.seel110.resistance;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.damage.DamageProfile;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import java.util.Map;

/**
 * 使って伸びる攻撃点（design/renatus-attack-growth.md。耐性の Exposure の鏡）。
 *
 * - 自分が**能動的に**当てた攻撃の、実際に通ったダメージ（相手の耐性で減らしたあと）を、属性の配分ごとに数える
 * - 数えるのは：素手・武器で殴った（player_attack で直接）／自分の撃った飛び道具／技能・詠唱・溜め・集中の発動中に出た傷／魂撃（soul_absolute）
 * - 数えないもの：毒・燃焼・浸食などの持続（発動の外で出る）、まとう力・とげ（発動の外）、痛みの共有・はね返し（発動の外）、
 *   使い魔・召喚獣（攻撃者が自分でない）、自分自身への傷（自傷を含む）、倍率0で通らなかった攻撃
 * - 要る量は耐性と同じ表。もとの属性（光・闇・空間）は×3、魂は×5
 * - 攻めの壁（DamageCalculator.attackWall）で止まる
 * - 保存は魂："atk_exp.〇〇" が貯まった量、"atk_grown.〇〇" が伸びた段階。修飾子 renatus:atk_growth
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class AttackGrowth {

    public static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "atk_growth");
    private static final ResourceKey<net.minecraft.world.damagesource.DamageType> SOUL_ABSOLUTE =
            ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                    ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_absolute"));

    /** 今、技能を発動している人（技能の中で出た傷は、その人の能動の攻撃） */
    private static ServerPlayer active;

    private AttackGrowth() {
    }

    public static <T> T during(ServerPlayer player, java.util.function.Supplier<T> call) {
        ServerPlayer before = active;
        active = player;
        try {
            return call.get();
        } finally {
            active = before;
        }
    }

    public static double need(ResistanceType type, int current) {
        double base = Exposure.need(current);
        if (type == ResistanceType.SOUL) {
            return base * 5;
        }
        if (type == ResistanceType.LIGHT || type == ResistanceType.DARK || type == ResistanceType.SPACE) {
            return base * 3;
        }
        return base;
    }

    public static int grown(LivingEntity entity, ResistanceType type) {
        return (int) Profiles.get(entity).soul().counter("atk_grown." + type.id());
    }

    /** RenatusStats.apply から呼ぶ */
    public static void apply(LivingEntity entity) {
        for (ResistanceType type : ResistanceType.values()) {
            var holder = RenatusAttributes.ATTACK_POINTS.get(type);
            if (holder == null) {
                continue;
            }
            AttributeInstance instance = entity.getAttribute(holder);
            if (instance == null) {
                continue;
            }
            instance.removeModifier(MODIFIER);
            int grown = grown(entity, type);
            if (grown != 0) {
                instance.addPermanentModifier(new AttributeModifier(MODIFIER, grown, AttributeModifier.Operation.ADD_VALUE));
            }
        }
    }

    private static int raw(LivingEntity entity, ResistanceType type) {
        var holder = RenatusAttributes.ATTACK_POINTS.get(type);
        AttributeInstance instance = holder == null ? null : entity.getAttribute(holder);
        return instance == null ? 0 : (int) Math.floor(instance.getValue());
    }

    /** 自分の能動の攻撃か */
    static boolean isActive(ServerPlayer player, DamageSource source) {
        if (source.is(SOUL_ABSOLUTE)) {
            return true;
        }
        if (active == player) {
            return true;
        }
        // 魔法は遅れて当たるもの（魔力弾・降り注ぐ・天崩など）も、自分の能動の攻撃（2027-01-01：数えられていなかった）
        if (io.github.seel110.magic.Aim.isMagic(source)) {
            return true;
        }
        if (source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() == player) {
            return true;
        }
        return source.getDirectEntity() instanceof Projectile p && p.getOwner() == player;
    }

    @SubscribeEvent
    public static void onDamage(LivingDamageEvent.Post event) {
        // 自傷（2027-01-01 ちびちゃん）：耐性と一緒に攻撃点も伸びる。持ち主なしの source で自分に当てている
        boolean selfHarm = io.github.seel110.magic.MageSkills.SELF_HARMING && event.getSource().getEntity() == null
                && event.getEntity() instanceof ServerPlayer;
        ServerPlayer player = selfHarm ? (ServerPlayer) event.getEntity()
                : event.getSource().getEntity() instanceof ServerPlayer p ? p : null;
        if (player == null || (!selfHarm && event.getEntity() == player)
                || event.getNewDamage() <= 0 || !Float.isFinite(event.getNewDamage())
                || event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)
                || (!selfHarm && !isActive(player, event.getSource()))) {
            return;
        }
        LivingEntity target = event.getEntity();
        DamageProfile profile = DamageCalculator.profileOf(target, event.getSource());
        float totalRatio = 0;
        for (DamageProfile.Component component : profile.components().values()) {
            totalRatio += component.ratio();
        }
        if (totalRatio <= 0) {
            return;
        }
        for (Map.Entry<ResistanceType, DamageProfile.Component> entry : profile.components().entrySet()) {
            ResistanceType type = entry.getKey();
            if (!type.isDamageType()) {
                continue;
            }
            int attack = Math.max(Math.max(entry.getValue().point(), DamageCalculator.attackPoint(player, type)), type.minTier());
            if (DamageCalculator.tierMultiplier(DamageCalculator.effectiveResistance(target, type), attack) <= 0) {
                continue; // 通らない相手を殴っても伸びない
            }
            use(player, type, io.github.seel110.damage.DamageSanity.record(target, event.getNewDamage()) * entry.getValue().ratio() / totalRatio);
        }
    }

    /** 効いている攻撃を part だけ当てた。伸びたら true */
    public static boolean use(ServerPlayer player, ResistanceType type, double part) {
        if (!type.hasAttackPoint() || part <= 0 || !Double.isFinite(part)) {
            return false;
        }
        int current = raw(player, type);
        // 下限のある属性（空間4・魂8）は、下限に届いてから伸びる
        if (current < type.minTier() || current >= DamageCalculator.attackWall(player, type)) {
            return false;
        }
        part = Math.min(part, Math.max(20, player.getMaxHealth()));
        String key = "atk_exp." + type.id();
        double before = Profiles.get(player).soul().counter(key);
        if (!Double.isFinite(before) || before < 0 || before > 1_000_000) {
            before = 0;
        }
        double progress = before + part;
        double need = need(type, current);
        if (progress < need) {
            Profiles.update(player, p -> p.withSoul(p.soul().withCounter(key, progress)));
            return false;
        }
        double rest = Math.min(progress - need, need(type, current + 1) - 1);
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(key, rest)
                .withCounterAdded("atk_grown." + type.id(), 1)));
        apply(player);
        player.sendSystemMessage(Component.literal("放ち続けた力が、手になじんできた――")
                .append(Component.translatable("attribute.renatus." + type.attackAttributeName()))
                .append(" " + current + " → " + (current + 1))
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        return true;
    }
}
