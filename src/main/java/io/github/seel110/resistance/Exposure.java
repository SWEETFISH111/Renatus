package io.github.seel110.resistance;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.damage.DamageProfile;
import io.github.seel110.profile.Profiles;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import java.util.Map;

/**
 * 浴びて身につく耐性（design/renatus-abilities-v2.md「耐性の伸び方と壁越え」。ちびちゃんの案）。
 *
 * - 今いる壁の内側なら、その属性を繰り返し受けるほど耐性が伸びる
 * - 伸びるのは**効いている攻撃**を受けたときだけ（自分の耐性で無効になった分＝倍率0は数えない）。
 *   数えるのは、耐性で減らしたあとに実際に受けた量。だから強い相手と戦わないと伸びない（世界が強くなると自分も強くなる）
 * - 壁の上限（3・7・10。DamageCalculator.defenseWall）で止まる。鍵は上限を開くだけで、中は自分で伸ばす
 * - 保存は魂（経験の記録 counters）："res_exp.〇〇" が貯まった量、"res_grown.〇〇" が伸びた段階。
 *   転生・進化しても残り、魂まで失うと消える。ステータスには修飾子 renatus:exposure で足す
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Exposure {

    public static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "exposure");

    /**
     * 今の段階 → 一段伸びるまでに受ける量（耐性で減らしたあとの量。仮）。
     * 1〜3はひと晩しっかり戦えば一段（体力20の人がその属性で10回倒れるくらい）。壁の向こうはずっと長い
     */
    // 2026-12-27 ちびちゃん：上がりやすすぎる → 4倍に
    private static final double[] NEED = {800, 1200, 1600, 6000, 8000, 10000, 12000, 32000, 40000, 48000};

    private Exposure() {
    }

    public static double need(int current) {
        return NEED[Math.max(0, Math.min(NEED.length - 1, current))];
    }

    public static int grown(LivingEntity entity, ResistanceType type) {
        return (int) Profiles.get(entity).soul().counter("res_grown." + type.id());
    }

    /** RenatusStats.apply から呼ぶ：伸びた分をステータスに付け直す */
    public static void apply(LivingEntity entity) {
        // 壊れた値（無限・とても大きい）を直す
        var soul = Profiles.get(entity).soul();
        for (ResistanceType type : ResistanceType.values()) {
            double v = soul.counter("res_exp." + type.id());
            if (!Double.isFinite(v) || v < 0 || v > 100000) {
                String key = "res_exp." + type.id();
                entity.setData(io.github.seel110.profile.RenatusAttachments.PROFILE,
                        Profiles.get(entity).withSoul(Profiles.get(entity).soul().withCounter(key, 0)));
            }
        }
        for (ResistanceType type : ResistanceType.values()) {
            AttributeInstance instance = entity.getAttribute(RenatusAttributes.RESISTANCES.get(type));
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
        AttributeInstance instance = entity.getAttribute(RenatusAttributes.RESISTANCES.get(type));
        return instance == null ? 0 : (int) Math.floor(instance.getValue());
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getNewDamage() <= 0
                || !Float.isFinite(event.getNewDamage())
                || event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return; // /kill・奈落などの、無敵を貫く・無限のダメージは数えない（2026-12-26：/kill で値が壊れた）
        }
        DamageProfile profile = DamageCalculator.profileOf(player, event.getSource());
        float totalRatio = 0;
        for (DamageProfile.Component component : profile.components().values()) {
            totalRatio += component.ratio();
        }
        if (totalRatio <= 0) {
            return;
        }
        LivingEntity attacker = DamageCalculator.attackerOf(event.getSource());
        for (Map.Entry<ResistanceType, DamageProfile.Component> entry : profile.components().entrySet()) {
            ResistanceType type = entry.getKey();
            int current = raw(player, type);
            int cap = DamageCalculator.defenseWall(player, type);
            if (current >= cap) {
                continue;
            }
            int attack = Math.max(Math.max(entry.getValue().point(), DamageCalculator.attackPoint(attacker, type)), type.minTier());
            if (DamageCalculator.tierMultiplier(DamageCalculator.effectiveResistance(player, type), attack) <= 0) {
                continue; // 無効になるほど弱い攻撃では伸びない
            }
            expose(player, type, event.getNewDamage() * entry.getValue().ratio() / totalRatio);
        }
    }

    /** 効いている攻撃を part だけ受けた：その属性の耐性が伸びに近づく。伸びたら true */
    public static boolean expose(ServerPlayer player, ResistanceType type, double part) {
        int current = raw(player, type);
        if (current >= DamageCalculator.defenseWall(player, type) || part <= 0 || !Double.isFinite(part)) {
            return false;
        }
        // 一度に数えるのは、最大体力ぶんまで
        part = Math.min(part, Math.max(20, player.getMaxHealth()));
        String key = "res_exp." + type.id();
        double before = Profiles.get(player).soul().counter(key);
        if (!Double.isFinite(before) || before < 0) {
            before = 0;
        }
        double progress = before + part;
        double need = need(current);
        if (progress < need) {
            Profiles.update(player, p -> p.withSoul(p.soul().withCounter(key, progress)));
            return false;
        }
        // 次の段に持ち越すのは、次の段に要る量の手前まで（一度に何段も伸びない）
        double rest = Math.min(progress - need, need(current + 1) - 1);
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(key, rest)
                .withCounterAdded("res_grown." + type.id(), 1)));
        apply(player);
        player.sendSystemMessage(Component.literal("浴び続けた力に、体がなじんできた――")
                .append(Component.translatable("attribute.renatus.resistance_" + type.id()))
                .append(" " + current + " → " + (current + 1))
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        return true;
    }
}
