package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.AilmentInstance;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 毒（2026-12-27 作り直し。design/renatus-poison.md）。
 * プレイヤーにかかるバニラの「毒」の効果は、すべて不調「毒」（renatus:toxin。強さ＝困難さ）に置き換える。モブはバニラのまま。
 * - 強さごとに、まばらに削る：1＝4秒ごと・2＝2.5秒ごと・3＝1.5秒ごと・4以上＝1秒ごとに1.5（それ以外は1）
 * - 毒の耐性：実際の強さを「耐性2つにつき−1」、間隔を「耐性1つにつき+25%」。強さ1〜2では死なない（体力1で止まる）。
 *   3以上でも、耐性が元の強さ以上なら死なない
 * - 強さ1は30秒、2は60秒で自然に抜ける。3以上は治療しないと抜けない（解毒の薬・医師の手当て）
 * - 牛乳：強さ1なら治る。2以上は60秒のあいだ毒の回りが半分になる（間隔が2倍）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PoisonAilment {

    private static final ResourceKey<DamageType> POISON = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "poison"));
    private static final String ON = "renatus_poison_on";
    private static final String NEXT = "renatus_poison_next";
    private static final String MILK = "renatus_poison_milk";

    private PoisonAilment() {
    }

    /** 毒の強さ（かかっていなければ0） */
    public static int strength(ServerPlayer player) {
        AilmentInstance inst = Ailments.of(player).get(Poisons.TOXIN);
        return inst == null ? 0 : Math.max(1, inst.difficulty());
    }

    static int baseInterval(int s) {
        return switch (s) {
            case 1 -> 80;
            case 2 -> 50;
            case 3 -> 30;
            default -> 20;
        };
    }

    /** 自然に抜けるまでの時間（tick）。強さ3以上は抜けない（−1） */
    public static long naturalTicks(int s) {
        return s <= 1 ? 600 : s == 2 ? 1200 : -1;
    }

    /** 毒の経過を0に戻す */
    static void restart(ServerPlayer player) {
        AilmentInstance inst = Ailments.of(player).get(Poisons.TOXIN);
        if (inst == null) {
            return;
        }
        var map = new java.util.HashMap<>(Ailments.of(player));
        map.put(Poisons.TOXIN, new AilmentInstance(inst.difficulty(), 0L, inst.drained()));
        io.github.seel110.profile.Profiles.update(player, p -> p.withAilments(map));
        player.getPersistentData().putBoolean(ON, true);
    }

    /** バニラの毒の効果を、不調の毒に置き換える（プレイヤーだけ） */
    @SubscribeEvent
    public static void onApplicable(MobEffectEvent.Applicable event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getEffectInstance() == null
                || !event.getEffectInstance().is(MobEffects.POISON)) {
            return;
        }
        event.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
        MobEffectInstance e = event.getEffectInstance();
        int s = e.getAmplifier() + 1 + (e.getDuration() >= 600 ? 1 : 0);
        if (io.github.seel110.gift.Gifts.has(player, "allpoison")) {
            s = Math.max(1, s - 1);
        }
        int current = strength(player);
        boolean took = Ailments.inflict(player, Poisons.TOXIN, s);
        if (took || current > 0 && current >= s) {
            // かけ直されたら、自然に抜けるまでの時間を数え直す（不調の経過を0に戻す。画面にも出る）
            restart(player);
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive()) {
            return;
        }
        CompoundTag tag = player.getPersistentData();
        int s = strength(player);
        long now = player.serverLevel().getGameTime();
        if (s <= 0) {
            if (tag.getBoolean(ON)) {
                tag.putBoolean(ON, false);
            }
            return;
        }
        if (!tag.getBoolean(ON)) {
            tag.putBoolean(ON, true);
            tag.putLong(NEXT, now + baseInterval(s));
        }
        // 弱い毒は、しばらくで自然に抜ける（経過は不調の ticks で数える）
        long natural = naturalTicks(s);
        AilmentInstance inst = Ailments.of(player).get(Poisons.TOXIN);
        if (natural > 0 && inst != null && inst.ticks() >= natural) {
            Ailments.cure(player, Poisons.TOXIN);
            tag.putBoolean(ON, false);
            player.displayClientMessage(Component.literal("《毒が抜けていった》").withStyle(ChatFormatting.GRAY), true);
            return;
        }
        if (now < tag.getLong(NEXT)) {
            return;
        }
        int res = Math.max(0, DamageCalculator.effectiveResistance(player, ResistanceType.POISON));
        int eff = s - res / 2;
        double interval = baseInterval(Math.max(1, eff)) * (1 + 0.25 * res)
                * (now < tag.getLong(MILK) ? 2 : 1)
                * (io.github.seel110.gift.Gifts.has(player, "allpoison") ? 2 : 1);
        tag.putLong(NEXT, now + Math.max(10, Math.round(interval)));
        if (eff <= 0) {
            return; // 耐性で毒の回りを抑えている
        }
        float dmg = eff >= 4 ? 1.5f : 1.0f;
        boolean lethal = eff >= 3 && res < s;
        if (!lethal) {
            dmg = Math.min(dmg, player.getHealth() - 1.0f);
            if (dmg <= 0) {
                return;
            }
        }
        DamageSource src = new DamageSource(player.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(POISON));
        player.invulnerableTime = 0;
        player.hurt(src, dmg);
    }

    /** 牛乳：強さ1の毒なら治る。2以上は60秒、毒の回りが半分になる */
    @SubscribeEvent
    public static void onDrink(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !event.getItem().is(Items.MILK_BUCKET)) {
            return;
        }
        int s = strength(player);
        if (s <= 0) {
            return;
        }
        if (s == 1) {
            Ailments.cure(player, Poisons.TOXIN);
            player.displayClientMessage(Component.literal("《牛乳で毒が抜けた》").withStyle(ChatFormatting.GRAY), true);
        } else {
            player.getPersistentData().putLong(MILK, player.serverLevel().getGameTime() + 1200);
            player.displayClientMessage(Component.literal("《牛乳で毒の回りが少し鈍った。治すには解毒の薬が要る》").withStyle(ChatFormatting.GRAY), true);
        }
    }
}
