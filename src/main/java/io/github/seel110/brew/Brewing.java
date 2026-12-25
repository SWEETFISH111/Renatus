package io.github.seel110.brew;

import io.github.seel110.cook.CookItems;
import io.github.seel110.cook.Tastes;
import io.github.seel110.medicine.HerbTable;
import io.github.seel110.medicine.MedicineItems;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RaceStats;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 酒造りの決まり（2026-12-25。数値は仮）。
 * - 元になる材料で酒の種類が決まる：小麦→麦酒、リンゴ・ベリー・スイカ→果実酒、ハチミツ→蜂蜜酒
 * - できた酒や蒸留酒に果物を漬けると果実の漬け酒。ドワーフの酒樽で蒸留酒を寝かせると火酒
 * - 味付けの材料は料理人の味（甘・辛・酸・苦・旨）で、酒の効果を少し変える
 * - 寝かせる長さで質が決まる。ちょうどいい頃合いがあり、寝かせすぎると酸っぱくなる
 */
public final class Brewing {

    public static final int MAX_COUNT = 8;
    public static final int MAX_FLAVOURS = 4;

    private Brewing() {
    }

    /** 元になる材料なら酒の種類（なければ空） */
    public static String baseKind(ItemStack stack) {
        if (stack.is(Items.WHEAT)) {
            return "ale";
        }
        if (isFruit(stack)) {
            return "fruit";
        }
        if (stack.is(Items.HONEY_BOTTLE)) {
            return "mead";
        }
        if (stack.is(MedicineItems.SPIRITS.get())) {
            return "spirits";
        }
        if (stack.is(BrewItems.BREW.get()) && stack.has(BrewItems.BREW_DATA.get())
                && !stack.get(BrewItems.BREW_DATA.get()).kind().equals("fire")) {
            return "steep";
        }
        return "";
    }

    public static boolean isFruit(ItemStack stack) {
        return stack.is(Items.APPLE) || stack.is(Items.SWEET_BERRIES) || stack.is(Items.GLOW_BERRIES) || stack.is(Items.MELON_SLICE)
                || stack.is(Items.CHORUS_FRUIT) || stack.is(CookItems.SPIRIT_FRUIT.get());
    }

    /** 味付けの材料の味（料理人の味の表・薬草・花）。味付けにならなければ null */
    public static Tastes flavour(ItemStack stack) {
        if (stack.isEmpty() || stack.is(BrewItems.BREW.get()) || stack.is(MedicineItems.SPIRITS.get())) {
            return null;
        }
        Tastes t = stack.getItemHolder().getData(CookItems.TASTE);
        if (t != null) {
            return t;
        }
        if (HerbTable.isHerb(stack)) {
            return new Tastes(0, 1, 0, 2, 0);
        }
        if (stack.is(ItemTags.SMALL_FLOWERS)) {
            return new Tastes(1, 0, 0, 1, 0);
        }
        return null;
    }

    /** ちょうどいい頃合い（日） */
    public static double[] window(String kind) {
        return switch (kind) {
            case "ale" -> new double[]{1, 3};
            case "fruit" -> new double[]{2, 4};
            case "mead" -> new double[]{3, 6};
            case "liqueur" -> new double[]{2, 5};
            case "fire" -> new double[]{3, 6};
            default -> new double[]{1, 3};
        };
    }

    /** 熟成の具合：0＝まだ若い、1＝ちょうどいい、2＝寝かせすぎ、3＝酸っぱくなった */
    public static int stage(String kind, double days, boolean dwarf) {
        double[] w = window(kind);
        if (days < w[0]) {
            return 0;
        }
        if (days <= w[1]) {
            return 1;
        }
        return days > w[1] * (dwarf ? 2.5 : 2.0) ? 3 : 2;
    }

    public static String stageName(int stage) {
        return switch (stage) {
            case 0 -> "まだ若い";
            case 1 -> "ちょうどいい頃合い";
            case 2 -> "寝かせすぎ（質が落ちてきた）";
            default -> "酸っぱくなった";
        };
    }

    /** 寝かせた日数から質を出す */
    public static int quality(String kind, double days, boolean dwarf) {
        double[] w = window(kind);
        int stage = stage(kind, days, dwarf);
        int q = switch (stage) {
            case 0 -> 1;
            case 1 -> {
                double mid = (w[0] + w[1]) / 2;
                yield Math.abs(days - mid) <= (w[1] - w[0]) * 0.25 ? 3 : 2;
            }
            case 2 -> 2 - (int) Math.floor((days - w[1]) / w[1] * 2);
            default -> 0;
        };
        if (stage == 3) {
            return 0;
        }
        return Math.max(1, Math.min(5, q + (dwarf ? 1 : 0)));
    }

    public static boolean isDwarf(LivingEntity entity) {
        return Profiles.get(entity).body().race().map(id -> id.getPath().equals("dwarf")).orElse(false)
                || RaceStats.getRace(entity).map(r -> r.path().startsWith("dwarf")).orElse(false);
    }

    /** 飲んだとき */
    public static void drink(ServerPlayer player, BrewData data) {
        int q = data.quality();
        Tastes t = data.taste();
        double scale = data.soured() ? 0.5 : 1.0;
        if (t.sweet() >= 2) {
            scale *= 1.2;
        }
        int dur = (int) ((60 + 40 * q) * 20 * scale);
        int amp = q >= 4 ? 1 : 0;
        switch (data.kind()) {
            case "ale" -> player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, dur, amp));
            case "fruit" -> player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, dur, amp));
            case "mead" -> player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, dur / 3, amp));
            case "liqueur" -> {
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, dur * 3 / 5, 0));
                player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, dur / 5, 0));
            }
            case "fire" -> {
                player.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, dur, 0));
                player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, dur, 1));
                Drunk.warm(player, dur);
            }
            default -> {
            }
        }
        // 味付けで少し変わる
        if (t.spicy() >= 2) {
            player.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 600, 0));
        }
        if (t.sour() >= 2) {
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 600, 0));
        }
        if (t.umami() >= 2) {
            player.getFoodData().eat(3, 0.4f);
        }
        if (data.soured()) {
            player.addEffect(new MobEffectInstance(MobEffects.HUNGER, 200, 0));
        }
        double drunk = data.strength();
        if (t.bitter() >= 2) {
            drunk *= 0.7;
        }
        boolean dwarf = isDwarf(player);
        if (dwarf) {
            drunk *= 0.5;
        } else if (data.kind().equals("fire")) {
            drunk *= 2.5;
        }
        Drunk.add(player, drunk);
        player.displayClientMessage(Component.literal("《" + data.name() + "》を飲んだ　" + Drunk.label(player))
                .withStyle(ChatFormatting.GOLD), false);
    }
}
