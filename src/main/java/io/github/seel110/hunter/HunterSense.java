package io.github.seel110.hunter;

import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.growth.Growth;
import io.github.seel110.growth.Rank;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 狩人の勘（根本）：手に持った武器と見ている相手（32ブロック）から、一撃で入るダメージの見込みを照準の下に出す。
 * サーバーで、耐性・攻撃点（DamageCalculator）→ 防具 → 耐性の効果 → ダメージ軽減のエンチャント、まで通して計算する。
 * - 剣やナイフ：ゲージが溜まりきった一撃（会心は入れない）
 * - 弓：弓と矢を別々の手に持って、最大まで引き絞っているとき。頭に当たったときの値も並べる
 * - 格上には通らない（「？？？」）：
 *   - プレイヤー：魂の格が上か、レベルが10より多く上
 *   - モンスター：倒したときに上がる格（ボス）が自分の魂の格より上か、EP（変異体は倍率込み）が 40＋レベル×8＋格×300 より多い
 * 見落としていること（簡易版）：ほかのModの補正、相手が盾を構えているか、会心、矢の会心のランダム分
 */
public final class HunterSense {

    private static final Set<UUID> SHOWING = new HashSet<>();

    private HunterSense() {
    }

    static void update(ServerPlayer player) {
        Optional<LivingEntity> looked = Skills.lookedAt(player, 32);
        Optional<HunterPayloads.Preview> preview = looked.flatMap(t -> estimate(player, t));
        if (preview.isPresent()) {
            SHOWING.add(player.getUUID());
            PacketDistributor.sendToPlayer(player, preview.get());
        } else if (SHOWING.remove(player.getUUID())) {
            PacketDistributor.sendToPlayer(player, new HunterPayloads.Preview(-1, 0, 0, false));
        }
    }

    static Optional<HunterPayloads.Preview> estimate(ServerPlayer player, LivingEntity target) {
        boolean bow = drawnBow(player);
        if (!bow && player.distanceTo(target) > player.entityInteractionRange() + 1) {
            return Optional.empty();
        }
        if (hidden(player, target)) {
            return Optional.of(new HunterPayloads.Preview(target.getId(), 0, 0, true));
        }
        if (bow) {
            ItemStack bowStack = player.getUseItem();
            double base = 2.0;
            var power = player.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(Enchantments.POWER);
            int level = power.map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, bowStack)).orElse(0);
            if (level > 0) {
                base += level * 0.5 + 0.5;
            }
            double speed = 3.0;
            if (Perks.hunter(player, "strong_string")) {
                base *= 1.2;
                speed *= 1.15;
            }
            if (Perks.hunter(player, "silent_bow")) {
                base *= 1.15;
            }
            float raw = (float) Math.ceil(Math.min(base * speed, Integer.MAX_VALUE));
            raw *= HunterEvents.habitMultiplier(player, target);
            float body = afterDefense(target, player.damageSources().arrow(null, player), raw);
            float head = Perks.hunter(player, "vital_shot") ? afterDefense(target, player.damageSources().arrow(null, player), raw * 2) : body;
            return Optional.of(new HunterPayloads.Preview(target.getId(), body, head, false));
        }
        DamageSource source = player.damageSources().playerAttack(player);
        float raw = (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE);
        raw = EnchantmentHelper.modifyDamage(player.serverLevel(), player.getMainHandItem(), target, source, raw);
        if (HunterSkills.knife(player) && Perks.hunter(player, "blade_handling")) {
            raw *= 1.2f;
        }
        raw *= HunterEvents.habitMultiplier(player, target);
        float body = afterDefense(target, source, raw);
        return Optional.of(new HunterPayloads.Preview(target.getId(), body, body, false));
    }

    /** 弓と矢を別々の手に持ち、最大まで引き絞っている */
    static boolean drawnBow(ServerPlayer player) {
        if (!player.isUsingItem() || !(player.getUseItem().getItem() instanceof BowItem) || player.getTicksUsingItem() < 20) {
            return false;
        }
        InteractionHand other = player.getUsedItemHand() == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        return player.getItemInHand(other).is(ItemTags.ARROWS);
    }

    static float afterDefense(LivingEntity target, DamageSource source, float amount) {
        float a = DamageCalculator.compute(target, source, amount).amount();
        if (!source.is(DamageTypeTags.BYPASSES_ARMOR)) {
            a = CombatRules.getDamageAfterAbsorb(target, a, source, target.getArmorValue(), (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
        }
        var resistance = target.getEffect(MobEffects.DAMAGE_RESISTANCE);
        if (resistance != null && !source.is(DamageTypeTags.BYPASSES_RESISTANCE)) {
            a *= Math.max(0, 1 - 0.2f * (resistance.getAmplifier() + 1));
        }
        if (target.level() instanceof net.minecraft.server.level.ServerLevel level && !source.is(DamageTypeTags.BYPASSES_ENCHANTMENTS)) {
            a = CombatRules.getDamageAfterMagicAbsorb(a, EnchantmentHelper.getDamageProtection(level, target, source));
        }
        return Math.max(0, a);
    }

    /** 格上か */
    static boolean hidden(ServerPlayer player, LivingEntity target) {
        int rank = io.github.seel110.growth.Rank.of(player);
        int level = Growth.level(player);
        if (target instanceof Player other) {
            return io.github.seel110.growth.Rank.of(other) > rank || Growth.level(other) > level + 10;
        }
        Rank.Reward reward = BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(target.getType()).getData(Rank.REWARD);
        if (reward != null && reward.rank() > rank) {
            return true;
        }
        if (target.getType().is(Tags.EntityTypes.BOSSES) && rank < 3) {
            return true;
        }
        return Growth.epOf(target) > 40 + level * 8 + rank * 300;
    }

    static void forget(ServerPlayer player) {
        SHOWING.remove(player.getUUID());
    }
}
