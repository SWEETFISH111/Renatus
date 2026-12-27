package io.github.seel110.cook;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 食事の効果を効かせる。ふつうは一つだけ（新しく食べると入れ替わる）。大宴の客のあいだは二つまで。
 * 効き目：甘＝5秒ごとに体力が戻り魔素の回復が速い、辛＝攻撃力、酸＝攻撃の速さ、苦＝受けるダメージが減る、旨＝体力の上限
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Meals {

    private static final ResourceLocation MOD_ATTACK = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "meal_attack");
    private static final ResourceLocation MOD_SPEED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "meal_attack_speed");
    private static final ResourceLocation MOD_HEALTH = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "meal_health");
    private static final ResourceLocation MOD_MANA = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "meal_mana_regen");

    private Meals() {
    }

    public static MealState state(ServerPlayer player) {
        return player.getData(CookItems.MEAL_STATE.get());
    }

    /**
     * 一皿を食べた
     * @param mult     効き目の倍率（もてなしの心・囲む食卓）
     * @param durMult  長さの倍率（祝い膳・腹持ち・料理人のボーナス）
     * @param platter  大皿から食べたときの場所
     */
    public static void eat(ServerPlayer player, MealData meal, double mult, double durMult, Optional<BlockPos> platter) {
        long now = player.serverLevel().getGameTime();
        // 型のある料理（2026-12-27）：主な効き目は型の特性。味の効き目は半分にする
        double tasteMult = meal.course().isPresent() ? 0.5 : 1.0;
        double base = meal.type().value(meal.strength()) * tasteMult;
        double baseSecond = meal.second().map(t -> t.value(meal.secondStrength()) * 0.5).orElse(0.0) * tasteMult;
        long until = now + Math.round(meal.minutes() * 1200L * durMult);
        MealState.Active active = new MealState.Active(meal.type(), base * mult, meal.second(), baseSecond * mult, until,
                meal.name(), platter.map(BlockPos::asLong), base, baseSecond, meal.course(), meal.trait(), meal.strength() * mult);
        // パン：食べたときの満腹度と隠し満腹度
        if (meal.course().orElse(null) == Course.BREAD) {
            var food = player.getFoodData();
            double sv = meal.strength() * mult;
            if (meal.trait() == 2) {
                food.setFoodLevel(Math.min(20, food.getFoodLevel() + (int) Math.round(2 * sv)));
            } else if (meal.trait() == 0) {
                food.setSaturation((float) Math.min(food.getFoodLevel(), food.getSaturationLevel() + 1.5 * sv));
            }
        }
        MealState state = state(player);
        List<MealState.Active> list = new ArrayList<>();
        boolean twoSlots = now < state.secondSlotUntil();
        if (twoSlots) {
            for (MealState.Active a : state.meals()) {
                if (a.until() > now && a.type() != meal.type()) {
                    list.add(a);
                }
            }
            while (list.size() > 1) {
                list.remove(list.size() - 1);
            }
        }
        list.add(0, active);
        player.setData(CookItems.MEAL_STATE.get(), new MealState(list, state.secondSlotUntil()));
        refresh(player);
        player.displayClientMessage(Component.literal("《" + meal.name() + "》 " + describe(active)).withStyle(ChatFormatting.GOLD), true);
    }

    public static String describe(MealState.Active a) {
        if (a.course().isPresent()) {
            Course c = a.course().get();
            int t = Math.max(0, Math.min(3, a.trait()));
            return c.label + "・" + c.traits[t] + "：" + c.describe(t, a.courseValue()) + "／" + a.type().label + "：" + a.type().describe(a.value());
        }
        String s = a.type().label + "：" + a.type().describe(a.value());
        if (a.second().isPresent()) {
            s += "／" + a.second().get().label + "：" + a.second().get().describe(a.secondValue());
        }
        return s;
    }

    /** 大宴の客：この時刻まで二つ持てる */
    public static void grantSecondSlot(ServerPlayer player, long until) {
        MealState s = state(player);
        if (s.secondSlotUntil() < until) {
            player.setData(CookItems.MEAL_STATE.get(), new MealState(s.meals(), until));
        }
    }

    /** 大皿（囲む食卓）：その大皿から食べた人の効き目を、倍率に合わせて直す */
    public static void rescalePlatter(ServerPlayer player, long platterPos, double mult) {
        MealState s = state(player);
        boolean changed = false;
        List<MealState.Active> list = new ArrayList<>();
        for (MealState.Active a : s.meals()) {
            if (a.platter().isPresent() && a.platter().get() == platterPos) {
                double prevMult = a.baseValue() > 0 ? a.value() / a.baseValue() : 1.0;
                a = new MealState.Active(a.type(), a.baseValue() * mult, a.second(), a.baseSecond() * mult, a.until(), a.name(), a.platter(),
                        a.baseValue(), a.baseSecond(), a.course(), a.trait(), prevMult > 0 ? a.courseValue() / prevMult * mult : a.courseValue());
                changed = true;
            }
            list.add(a);
        }
        if (changed) {
            player.setData(CookItems.MEAL_STATE.get(), new MealState(list, s.secondSlotUntil()));
            refresh(player);
        }
    }

    private static Map<MealType, Double> totals(ServerPlayer player) {
        Map<MealType, Double> map = new EnumMap<>(MealType.class);
        long now = player.serverLevel().getGameTime();
        for (MealState.Active a : state(player).meals()) {
            if (a.until() <= now) {
                continue;
            }
            map.merge(a.type(), a.value(), Double::sum);
            a.second().ifPresent(t -> map.merge(t, a.secondValue(), Double::sum));
        }
        return map;
    }

    /** 型の特性の強さの合計：[型][特性] */
    static double[][] courseTotals(ServerPlayer player) {
        double[][] out = new double[Course.values().length][4];
        long now = player.serverLevel().getGameTime();
        for (MealState.Active a : state(player).meals()) {
            if (a.until() > now && a.course().isPresent()) {
                out[a.course().get().ordinal()][Math.max(0, Math.min(3, a.trait()))] += a.courseValue();
            }
        }
        return out;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    /** 型の特性のうち、属性で効くもの */
    private static void refreshCourses(ServerPlayer player) {
        double[][] c = courseTotals(player);
        double[] soup = c[Course.SOUP.ordinal()], meat = c[Course.MEAT.ordinal()], fish = c[Course.FISH.ordinal()], salad = c[Course.SALAD.ordinal()];
        set(player, Attributes.BLOCK_BREAK_SPEED, id("course_soup_mining"), 0.08 * soup[0], AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.MOVEMENT_SPEED, id("course_soup_speed"), 0.03 * soup[2], AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.KNOCKBACK_RESISTANCE, id("course_meat_knockback"), Math.min(0.6, 0.08 * meat[0]), AttributeModifier.Operation.ADD_VALUE);
        set(player, Attributes.ATTACK_DAMAGE, id("course_meat_attack"), 0.04 * meat[1], AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.ATTACK_SPEED, id("course_meat_speed"), 0.04 * meat[2], AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.ARMOR, id("course_meat_armor"), 1.5 * meat[3], AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.MANA_REGEN, id("course_fish_regen"), 0.15 * fish[0], AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.MAGIC_POWER, id("course_fish_power"), 0.08 * fish[1], AttributeModifier.Operation.ADD_VALUE);
        set(player, net.neoforged.neoforge.common.NeoForgeMod.SWIM_SPEED, id("course_fish_swim"), 0.15 * fish[2], AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.OXYGEN_BONUS, id("course_fish_breath"), fish[2], AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.MAX_MANA, id("course_fish_mana"), 8 * fish[3], AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.RESISTANCES.get(io.github.seel110.resistance.ResistanceType.DISEASE), id("course_salad_disease"),
                salad[0] <= 0 ? 0 : salad[0] >= 3 ? 2 : 1, AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.RESISTANCES.get(io.github.seel110.resistance.ResistanceType.POISON), id("course_salad_poison"),
                salad[1] <= 0 ? 0 : salad[1] >= 3 ? 2 : 1, AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.RESISTANCES.get(io.github.seel110.resistance.ResistanceType.DEBILITY), id("course_salad_debility"),
                salad[2] <= 0 ? 0 : salad[2] >= 3 ? 2 : 1, AttributeModifier.Operation.ADD_VALUE);
    }

    /** サラダ（旨）：新しくかかる病気を、強さ×12%で寄せつけない（Ailments.inflict から呼ぶ） */
    public static boolean wardsDisease(net.minecraft.world.entity.LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player)) {
            return false;
        }
        double v = courseTotals(player)[Course.SALAD.ordinal()][3];
        return v > 0 && player.getRandom().nextDouble() < Math.min(0.6, 0.12 * v);
    }

    /** スープ（辛）：寒さの不調にかからない（Ailments.inflict から呼ぶ） */
    public static boolean warm(net.minecraft.world.entity.LivingEntity entity) {
        return entity instanceof ServerPlayer player && courseTotals(player)[Course.SOUP.ordinal()][1] > 0;
    }

    /** 効き目（属性の上乗せ）と、食事のアイコンを付け直す */
    public static void refresh(ServerPlayer player) {
        refreshCourses(player);
        Map<MealType, Double> t = totals(player);
        set(player, Attributes.ATTACK_DAMAGE, MOD_ATTACK, t.getOrDefault(MealType.SPICY, 0.0), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.ATTACK_SPEED, MOD_SPEED, t.getOrDefault(MealType.SOUR, 0.0), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        set(player, Attributes.MAX_HEALTH, MOD_HEALTH, t.getOrDefault(MealType.UMAMI, 0.0), AttributeModifier.Operation.ADD_VALUE);
        set(player, RenatusAttributes.MANA_REGEN, MOD_MANA, t.getOrDefault(MealType.SWEET, 0.0) * 0.1, AttributeModifier.Operation.ADD_VALUE);
        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
        long now = player.serverLevel().getGameTime();
        long last = 0;
        for (MealState.Active a : state(player).meals()) {
            last = Math.max(last, a.until() - now);
        }
        if (last > 0) {
            MobEffectInstance cur = player.getEffect(CookItems.MEAL_EFFECT);
            if (cur == null || Math.abs(cur.getDuration() - last) > 40) {
                player.addEffect(new MobEffectInstance(CookItems.MEAL_EFFECT, (int) Math.min(Integer.MAX_VALUE, last), 0, false, false, true));
            }
        } else if (player.hasEffect(CookItems.MEAL_EFFECT)) {
            player.removeEffect(CookItems.MEAL_EFFECT);
        }
    }

    private static void set(ServerPlayer player, Holder<Attribute> attribute, ResourceLocation id, double value, AttributeModifier.Operation op) {
        AttributeInstance inst = player.getAttribute(attribute);
        if (inst == null) {
            return;
        }
        AttributeModifier cur = inst.getModifier(id);
        if (value <= 0) {
            if (cur != null) {
                inst.removeModifier(id);
            }
            return;
        }
        if (cur != null && Math.abs(cur.amount() - value) < 1e-6) {
            return;
        }
        inst.addOrReplacePermanentModifier(new AttributeModifier(id, value, op));
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        MealState s = state(player);
        if (s.meals().isEmpty()) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        List<MealState.Active> alive = new ArrayList<>();
        for (MealState.Active a : s.meals()) {
            if (a.until() > now) {
                alive.add(a);
            }
        }
        if (alive.size() != s.meals().size()) {
            player.setData(CookItems.MEAL_STATE.get(), new MealState(alive, s.secondSlotUntil()));
            if (alive.isEmpty()) {
                player.displayClientMessage(Component.literal("食事の効果が切れた").withStyle(ChatFormatting.GRAY), true);
            }
        }
        refresh(player);
        if (player.tickCount % 100 == 0) {
            double heal = totals(player).getOrDefault(MealType.SWEET, 0.0);
            if (heal > 0 && player.getHealth() < player.getMaxHealth()) {
                player.heal((float) heal);
            }
        }
        // 型の特性（毎秒）
        double[][] c = courseTotals(player);
        double[] soup = c[Course.SOUP.ordinal()], bread = c[Course.BREAD.ordinal()];
        if (soup[1] > 0 && player.getTicksFrozen() > 0) {
            player.setTicksFrozen(0);   // 体が温まる：凍えない
        }
        if (soup[3] > 0) {
            player.addEffect(new MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION, 15 * 20, 0, true, false, true));
        }
        if (bread[1] > 0) {
            var food = player.getFoodData();
            food.setExhaustion(Math.max(0, food.getExhaustionLevel() - (float) (0.03 * bread[1])));
        }
        if (bread[3] > 0 && player.tickCount % 200 == 0 && player.getFoodData().getFoodLevel() >= 18 && player.getHealth() < player.getMaxHealth()) {
            player.heal((float) (0.5 * bread[3]));
        }
    }

    /** 苦：受けるダメージが減る */
    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        double r = totals(player).getOrDefault(MealType.BITTER, 0.0);
        if (r > 0) {
            event.setAmount((float) (event.getAmount() * (1 - Math.min(0.5, r))));
        }
    }

    /** 料理を食べ終えた。霊果はそのまま食べると魔素が戻る */
    @SubscribeEvent
    public static void onFinish(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack stack = event.getItem();
        MealData meal = stack.get(CookItems.MEAL.get());
        if (meal != null) {
            eat(player, meal, hospitality(player, meal), CookSkills.feastDuration(player, meal, false), Optional.empty());
        } else if (stack.is(CookItems.SPIRIT_FRUIT.get())) {
            Mana.set(player, Mana.current(player) + 15);
        }
    }

    /** もてなしの心：作り手がマスを持っていて（作ったときに記録）、食べた人が別の人なら効き目+15% */
    public static double hospitality(ServerPlayer eater, MealData meal) {
        double h = !meal.maker().equals(eater.getUUID()) && meal.has(MealData.HOSPITALITY) ? 1.15 : 1.0;
        // 豊穣の冠：育む手（持ち主が作った料理は効き目が上がる。写しは控えめ）
        return h * (meal.has(MealData.BOUNTY) ? 1.25 : meal.has(MealData.BOUNTY_COPY) ? 1.15 : 1.0);
    }
}
