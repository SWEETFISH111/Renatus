package io.github.seel110.damage;

import io.github.seel110.Renatus;
import io.github.seel110.skill.SkillPower;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * すべての生き物が受けるダメージに、耐性・攻撃点の計算を当てる。プレイヤーとモブを区別しない。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DamageEvents {

    /** 耐性で防げないダメージ（/kill、奈落、飢餓、溺れ） */
    public static final TagKey<DamageType> BYPASSES_RESISTANCE =
            TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "bypasses_resistance"));

    /** /renatus debug damage で、受けた・与えたダメージの内訳をチャットに出すプレイヤー */
    private static final Set<UUID> DEBUG = new HashSet<>();

    private DamageEvents() {
    }

    public static boolean toggleDebug(ServerPlayer player) {
        if (!DEBUG.remove(player.getUUID())) {
            DEBUG.add(player.getUUID());
            return true;
        }
        return false;
    }

    /** 魂の絶対のダメージ（2026-12-27 ちびちゃん） */
    public static final net.minecraft.resources.ResourceKey<DamageType> SOUL_ABSOLUTE =
            net.minecraft.resources.ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_absolute"));

    /** 攻撃のうち、魂の絶対のダメージとして届ける部分（攻撃した生き物の魂の攻撃点が8以上のときだけ。なければ0） */
    static float soulAbsolutePart(LivingEntity target, net.minecraft.world.damagesource.DamageSource source, float amount) {
        if (!(source.getEntity() instanceof LivingEntity attacker) || attacker == target) {
            return 0;
        }
        DamageProfile profile = DamageCalculator.profileOf(target, source);
        DamageProfile.Component soul = profile.components().get(io.github.seel110.resistance.ResistanceType.SOUL);
        if (soul == null) {
            return 0;
        }
        int point = Math.max(soul.point(), DamageCalculator.attackPoint(attacker, io.github.seel110.resistance.ResistanceType.SOUL));
        if (point < io.github.seel110.resistance.ResistanceType.SOUL.minTier()) {
            return 0;
        }
        float total = 0;
        for (DamageProfile.Component c : profile.components().values()) {
            total += c.ratio();
        }
        return total <= 0 ? 0 : amount * soul.ratio() / total;
    }

    /**
     * 絶対のダメージか：無敵を貫くもの（/kill の generic_kill・奈落の out_of_world など）と、
     * 防具・効果・耐性の効果をすべて無視する「真のダメージ」（ほかのModのボスに多い）
     */
    public static boolean isAbsolute(net.minecraft.world.damagesource.DamageSource source) {
        // Renatus 自身のダメージ（魔漏症など）は除く
        if (source.typeHolder().unwrapKey().map(k -> k.location().getNamespace().equals(Renatus.MODID)).orElse(false)) {
            return false;
        }
        return source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)
                || source.is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL)
                || source.is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD)
                || (source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_RESISTANCE)
                    && source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)
                    && source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_EFFECTS));
    }

    /** 絶対のダメージに効く魂の耐性：壁までの値（魂の下限8はここでは見ない）。技能の保証があればそれ以上 */
    public static int absoluteSoul(LivingEntity target) {
        var instance = target.getAttribute(io.github.seel110.RenatusAttributes.RESISTANCES.get(io.github.seel110.resistance.ResistanceType.SOUL));
        int raw = instance == null ? 0 : (int) Math.floor(instance.getValue());
        int soul = Math.min(raw, DamageCalculator.defenseWall(target, io.github.seel110.resistance.ResistanceType.SOUL));
        return Math.max(soul, DamageCalculator.floor(target, io.github.seel110.resistance.ResistanceType.SOUL));
    }

    /** 絶対のダメージの倍率（仮）：魂1〜3で9割、4〜6で7割、7で5割、8で3割、9で1.5割、10で無効 */
    public static float absoluteMultiplier(int soul) {
        if (soul >= 10) {
            return 0f;
        }
        return switch (soul) {
            case 9 -> 0.15f;
            case 8 -> 0.3f;
            case 7 -> 0.5f;
            case 4, 5, 6 -> 0.7f;
            default -> soul >= 1 ? 0.9f : 1f;
        };
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        // 魂の絶対のダメージ（魂の攻撃点8以上の魂の部分）：ほかの守りは貫くが、Renatus の魂の耐性とはふつうに比べる
        if (event.getSource().is(SOUL_ABSOLUTE)) {
            if (TrueKill.active(target)) {
                return;
            }
            LivingEntity attacker = event.getSource().getEntity() instanceof LivingEntity l ? l : null;
            int own = DamageCalculator.attackPoint(attacker, io.github.seel110.resistance.ResistanceType.SOUL);
            int attack = Math.max(own, io.github.seel110.resistance.ResistanceType.SOUL.minTier());
            int resist = DamageCalculator.effectiveResistance(target, io.github.seel110.resistance.ResistanceType.SOUL);
            float result = event.getAmount() * DamageCalculator.damageMultiplier(resist, attack, own);
            if (result <= 0) {
                event.setCanceled(true);
            } else {
                event.setAmount(result);
            }
            return;
        }
        // 絶対のダメージ（/kill・奈落・ほかのModの「真のダメージ」）は、魂の耐性だけで防げる
        if (target instanceof ServerPlayer player && !TrueKill.active(player) && isAbsolute(event.getSource())) {
            int soul = absoluteSoul(player);
            if (soul >= 1) {
                float amount = Math.min(event.getAmount(), Math.max(20f, 2f * player.getMaxHealth()));
                if (!Float.isFinite(amount)) {
                    amount = Math.max(20f, 2f * player.getMaxHealth());
                }
                float result = amount * absoluteMultiplier(soul);
                if (result <= 0) {
                    event.setCanceled(true);
                } else {
                    event.setAmount(result);
                }
                return;
            }
        }
        if (event.getSource().is(BYPASSES_RESISTANCE)) {
            return;
        }
        // 魔法系技能で撃ったもの（火球など）は、撃ったときの魔力を威力に掛ける
        double power = SkillPower.of(event.getSource().getDirectEntity());
        if (power != 1.0) {
            event.setAmount((float) (event.getAmount() * power));
        }
        // 魔法の鋭さ（2026-12-27）：込めた魔素×魔力 と 受ける側の今の魔素×魔力 を比べる。攻撃点の比べより前
        double sharp = io.github.seel110.magic.Sharpness.multiplier(target, event.getSource());
        if (sharp != 1.0) {
            event.setAmount((float) (event.getAmount() * sharp));
        }
        float before = event.getAmount();
        DamageCalculator.Result result = DamageCalculator.compute(target, event.getSource(), before);
        float finalAmount = result.amount();
        // 魂の攻撃点が8以上の攻撃：魂の部分は「魂の絶対のダメージ」として別に届ける（ほかのModの防具・耐性・無敵時間を貫く）
        float soulPart = soulAbsolutePart(target, event.getSource(), before);
        if (soulPart > 0) {
            LivingEntity attacker = (LivingEntity) event.getSource().getEntity();
            int own = DamageCalculator.attackPoint(attacker, io.github.seel110.resistance.ResistanceType.SOUL);
            int attack = Math.max(own, io.github.seel110.resistance.ResistanceType.SOUL.minTier());
            int resist = DamageCalculator.effectiveResistance(target, io.github.seel110.resistance.ResistanceType.SOUL);
            float soulDealt = soulPart * DamageCalculator.damageMultiplier(resist, attack, own);
            finalAmount = Math.max(0, finalAmount - soulDealt);
            var direct = event.getSource().getDirectEntity();
            io.github.seel110.skill.Scheduler.later(1, () -> {
                if (target.isAlive()) {
                    var holder = target.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(SOUL_ABSOLUTE);
                    target.hurt(new net.minecraft.world.damagesource.DamageSource(holder, direct, attacker), soulPart);
                }
            });
        }
        event.setAmount(finalAmount);
        MultiplierCap.mark(event, finalAmount);
        // 痛覚耐性が、この一撃のいちばん高い攻撃点に届いていれば、音も画面の揺れも出さない（2026-12-31）
        if (target instanceof ServerPlayer quietTarget) {
            int top = DamageCalculator.maxAttackPoint(target, event.getSource());
            if (top > 0 && DamageCalculator.effectiveResistance(target, io.github.seel110.resistance.ResistanceType.PAIN) >= top) {
                QuietHurt.mark(quietTarget);
            }
        }

        if (!DEBUG.isEmpty()) {
            String header = String.format("[Renatus] %s が %s：%.1f → %.1f%s",
                    target.getName().getString(), event.getSource().getMsgId(), before, result.amount(),
                    sharp != 1.0 ? String.format("（魔法の鋭さ ×%.2f のあと）", sharp) : "");
            for (ServerPlayer player : target.level().getServer().getPlayerList().getPlayers()) {
                boolean involved = player == target || player == event.getSource().getEntity();
                if (involved && DEBUG.contains(player.getUUID())) {
                    player.sendSystemMessage(Component.literal(header));
                    for (String line : result.breakdown()) {
                        player.sendSystemMessage(Component.literal("  " + line));
                    }
                }
            }
        }
    }
}
