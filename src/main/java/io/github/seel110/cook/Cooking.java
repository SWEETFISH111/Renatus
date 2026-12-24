package io.github.seel110.cook;

import io.github.seel110.tree.Perks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 調理の式（たたき台）。中身は design/renatus-cook.md。
 * - 食材の味を足し合わせる（下ごしらえ・土づくり・〆の技で変わる。良質な食材は味が1.3倍）
 * - いちばん強い味が効果の種類。二番目の味が一番の6割以上なら、二つ目の効果も付く（効き目は半分）
 * - 釣り合い（いちばんの味が全体の半分くらい、味の種類が3つ以上だと良い）・濃さ（1つあたりの味の量）・良質な食材・食材の種類（3種類以上）で質が決まる。食材の数で上限（1つ＝並、2つ＝良、3つ＝上、4つ以上＝極）
 * - 質で強さ（1〜3）と長さが決まる。至高の一皿のマスがあり、質が極で、霊果か主の魚を使えば強さ4（壁を一つ越える）
 */
public final class Cooking {

    public static final TagKey<Item> HIDDEN_FLAVORS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("renatus", "hidden_flavors"));
    public static final int MAX_INGREDIENTS = 6;

    private Cooking() {
    }

    public static Tastes base(ItemStack stack) {
        Tastes t = stack.getItemHolder().getData(CookItems.TASTE);
        return t == null ? Tastes.NONE : t;
    }

    public static boolean isIngredient(ItemStack stack) {
        return !stack.isEmpty() && !stack.has(CookItems.MEAL.get()) && (stack.getItemHolder().getData(CookItems.TASTE) != null || stack.has(DataComponents.FOOD));
    }

    /** 食材一つの味（下ごしらえ・足された味・良質を含む） */
    public static Tastes taste(ItemStack stack) {
        Tastes t = base(stack);
        if (t.total() == 0 && stack.has(DataComponents.FOOD)) {
            t = new Tastes(0, 0, 0, 0, 1); // 表にない食べ物は、ほのかな旨味だけ
        }
        String prep = stack.get(CookItems.PREP.get());
        if (prep != null) {
            int[] a = t.array();
            switch (prep) {
                case "dried" -> { a[4] += 2; a[0] += 1; a[2] -= 1; }
                case "pickled" -> { a[2] += 3; a[4] += 1; a[0] -= 1; }
                case "smoked" -> { a[3] += 1; a[4] += 2; a[1] += 1; }
                default -> { }
            }
            t = Tastes.of(a);
        }
        Tastes bonus = stack.get(CookItems.TASTE_BONUS.get());
        if (bonus != null) {
            t = t.plus(bonus);
        }
        if (stack.has(CookItems.FINE.get())) {
            t = t.scaled(1.3);
        }
        return t;
    }

    public static String prepName(String prep) {
        return switch (prep) {
            case "dried" -> "干した";
            case "pickled" -> "漬けた";
            case "smoked" -> "燻した";
            default -> prep;
        };
    }

    /** 調理の結果（作れないときは空。理由は reason） */
    public record Result(Optional<ItemStack> dish, String reason) {
    }

    public static Result cook(ServerPlayer player, List<ItemStack> ingredients, boolean hiddenFlavor, boolean supremeEffort) {
        if (ingredients.isEmpty()) {
            return new Result(Optional.empty(), "食材がありません");
        }
        // 隠し味：隠し味になる食材を一つ選び、味の足し合わせから外して小さな二つ目の効果にする
        ItemStack hidden = ItemStack.EMPTY;
        if (hiddenFlavor && ingredients.size() >= 2) {
            for (ItemStack s : ingredients) {
                if (s.is(HIDDEN_FLAVORS)) {
                    hidden = s;
                    break;
                }
            }
        }
        Tastes sum = Tastes.NONE;
        int fine = 0;
        int nutrition = 0;
        boolean supreme = false;
        for (ItemStack s : ingredients) {
            if (s == hidden) {
                continue;
            }
            sum = sum.plus(taste(s));
            if (s.has(CookItems.FINE.get())) {
                fine++;
            }
            FoodProperties food = s.get(DataComponents.FOOD);
            nutrition += food != null ? food.nutrition() : 1;
            if (s.is(CookItems.SPIRIT_FRUIT.get()) || s.is(CookItems.LORD_FISH.get())) {
                supreme = true;
            }
        }
        int total = sum.total();
        if (total <= 0) {
            return new Result(Optional.empty(), "味のある食材を入れてください");
        }
        int count = ingredients.size() - (hidden.isEmpty() ? 0 : 1);
        int[] a = sum.array();
        int top = 0;
        for (int i = 1; i < 5; i++) {
            if (a[i] > a[top]) {
                top = i;
            }
        }
        int second = -1;
        for (int i = 0; i < 5; i++) {
            if (i != top && a[i] > 0 && (second < 0 || a[i] > a[second])) {
                second = i;
            }
        }
        int distinct = 0;
        for (int v : a) {
            if (v > 0) {
                distinct++;
            }
        }
        double topShare = a[top] / (double) total;
        double harmony = Math.max(0, 1 - Math.abs(topShare - 0.47) * 2);
        if (distinct >= 3) {
            harmony += 0.15;
        }
        if (distinct == 1) {
            harmony *= 0.5;
        }
        double richness = total / (double) Math.max(1, count);
        boolean steady = Perks.has(player, Perks.COOK, "sure_taste");
        long kinds = ingredients.stream().filter(s -> s != hidden0(ingredients, hiddenFlavor)).map(ItemStack::getItem).distinct().count();
        double score = harmony * 2.0 + Math.max(-0.5, Math.min(1.0, (richness - 2.5) * 0.4)) + fine * 0.4 + (steady ? 0.5 : 0) + (kinds >= 3 ? 0.3 : 0);
        int quality = (int) Math.max(0, Math.min(4, Math.round(score)));
        // 食材の数で質の上限：1つ＝並まで、2つ＝良まで、3つ＝上まで、4つ以上で極まで
        quality = Math.min(quality, Math.max(1, Math.min(4, count)));
        int strength = quality >= 4 ? 3 : quality >= 2 ? 2 : 1;
        if (quality >= 4 && supreme && supremeEffort) {
            strength = 4;
        }
        int minutes = (int) Math.round(30 * (0.75 + 0.125 * quality) * (steady ? 1.25 : 1.0));

        Optional<MealType> secondType = Optional.empty();
        int secondStrength = 0;
        if (second >= 0 && a[second] >= a[top] * 0.6) {
            secondType = Optional.of(MealType.ofTaste(second));
            secondStrength = strength;
        }
        if (!hidden.isEmpty()) {
            int[] h = taste(hidden).array();
            int ht = 0;
            for (int i = 1; i < 5; i++) {
                if (h[i] > h[ht]) {
                    ht = i;
                }
            }
            if (ht != top && secondType.isEmpty()) {
                secondType = Optional.of(MealType.ofTaste(ht));
                secondStrength = 1;
            }
        }
        MealType type = MealType.ofTaste(top);
        String name = autoName(top, second >= 0 && a[second] >= a[top] * 0.6 ? second : -1, count);
        MealData meal = new MealData(type, strength, quality, minutes, secondType, secondStrength,
                player.getUUID(), player.getGameProfile().getName(), name, sum,
                (Perks.cook(player, "hospitality") ? MealData.HOSPITALITY : 0) | (Perks.cook(player, "shared_table") ? MealData.SHARED_TABLE : 0)
                        | (Perks.cook(player, "lasting_fullness") ? MealData.LASTING : 0));
        ItemStack dish = new ItemStack(CookItems.DISH.get());
        dish.set(CookItems.MEAL.get(), meal);
        int n = Math.max(2, Math.min(20, (int) Math.round(nutrition * 0.8)));
        dish.set(DataComponents.FOOD, new FoodProperties.Builder().nutrition(n).saturationModifier(0.6f + 0.05f * quality).build());
        return new Result(Optional.of(dish), "");
    }

    private static ItemStack hidden0(List<ItemStack> ingredients, boolean hiddenFlavor) {
        if (hiddenFlavor && ingredients.size() >= 2) {
            for (ItemStack s : ingredients) {
                if (s.is(HIDDEN_FLAVORS)) {
                    return s;
                }
            }
        }
        return ItemStack.EMPTY;
    }

    private static final String[] TASTE_ADJ = {"甘い", "辛い", "酸っぱい", "ほろ苦い", "旨い"};

    private static String autoName(int top, int second, int count) {
        String dish = count <= 1 ? "焼き物" : count == 2 ? "和え物" : count <= 4 ? "煮込み" : "ご馳走";
        if (second >= 0) {
            return Tastes.NAMES[top] + Tastes.NAMES[second] + "の" + dish;
        }
        return TASTE_ADJ[top] + dish;
    }

    /** 料理帳の一部として、食材の品と下ごしらえを書き出す */
    public static List<Cookbook.Part> parts(List<ItemStack> ingredients) {
        List<Cookbook.Part> parts = new ArrayList<>();
        for (ItemStack s : ingredients) {
            parts.add(new Cookbook.Part(BuiltInRegistries.ITEM.getKey(s.getItem()), Optional.ofNullable(s.get(CookItems.PREP.get()))));
        }
        return parts;
    }
}
