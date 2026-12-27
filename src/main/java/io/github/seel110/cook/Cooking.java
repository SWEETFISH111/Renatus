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
        if (stack.is(net.minecraft.world.item.Items.BOWL)) {
            return true;   // 器：入れるとスープになる（2026-12-27）
        }
        return !stack.isEmpty() && !stack.has(CookItems.MEAL.get()) && (stack.getItemHolder().getData(CookItems.TASTE) != null || stack.has(DataComponents.FOOD));
    }

    // ===== 料理の型（2026-12-27） =====
    private static boolean any(ItemStack s, net.minecraft.world.item.Item... items) {
        for (net.minecraft.world.item.Item i : items) {
            if (s.is(i)) {
                return true;
            }
        }
        return false;
    }

    static boolean isMeat(ItemStack s) {
        return any(s, net.minecraft.world.item.Items.BEEF, net.minecraft.world.item.Items.COOKED_BEEF, net.minecraft.world.item.Items.PORKCHOP,
                net.minecraft.world.item.Items.COOKED_PORKCHOP, net.minecraft.world.item.Items.CHICKEN, net.minecraft.world.item.Items.COOKED_CHICKEN,
                net.minecraft.world.item.Items.MUTTON, net.minecraft.world.item.Items.COOKED_MUTTON, net.minecraft.world.item.Items.RABBIT,
                net.minecraft.world.item.Items.COOKED_RABBIT, net.minecraft.world.item.Items.ROTTEN_FLESH) || s.is(net.minecraft.tags.ItemTags.MEAT);
    }

    static boolean isFish(ItemStack s) {
        return s.is(net.minecraft.tags.ItemTags.FISHES) || any(s, CookItems.SILVER_SCALE.get(), CookItems.SWAMP_CATFISH.get(),
                CookItems.ICE_FISH.get(), CookItems.CAVE_BLINDFISH.get(), CookItems.LORD_FISH.get());
    }

    static boolean isGrain(ItemStack s) {
        return any(s, net.minecraft.world.item.Items.WHEAT, net.minecraft.world.item.Items.BREAD, net.minecraft.world.item.Items.COOKIE,
                net.minecraft.world.item.Items.CAKE, net.minecraft.world.item.Items.PUMPKIN_PIE);
    }

    static boolean isFruit(ItemStack s) {
        return any(s, net.minecraft.world.item.Items.APPLE, net.minecraft.world.item.Items.GOLDEN_APPLE, net.minecraft.world.item.Items.SWEET_BERRIES,
                net.minecraft.world.item.Items.GLOW_BERRIES, net.minecraft.world.item.Items.MELON_SLICE, net.minecraft.world.item.Items.CHORUS_FRUIT,
                CookItems.SPIRIT_FRUIT.get());
    }

    static boolean isMushroom(ItemStack s) {
        return any(s, net.minecraft.world.item.Items.BROWN_MUSHROOM, net.minecraft.world.item.Items.RED_MUSHROOM);
    }

    /** 野菜・果物・茸・海藻・薬草など、肉と魚と穀物と乳・卵・砂糖でない食材 */
    static boolean isPlant(ItemStack s) {
        if (isMeat(s) || isFish(s) || isGrain(s) || any(s, net.minecraft.world.item.Items.EGG, net.minecraft.world.item.Items.MILK_BUCKET,
                net.minecraft.world.item.Items.SUGAR, net.minecraft.world.item.Items.HONEY_BOTTLE, net.minecraft.world.item.Items.SPIDER_EYE,
                net.minecraft.world.item.Items.FERMENTED_SPIDER_EYE, net.minecraft.world.item.Items.BLAZE_POWDER, net.minecraft.world.item.Items.BOWL)) {
            return false;
        }
        return true;
    }

    static boolean isHerb(ItemStack s) {
        String path = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        return path.contains("herb") || path.contains("leaf") || path.contains("grass") || s.is(net.minecraft.world.item.Items.KELP)
                || s.is(net.minecraft.world.item.Items.DRIED_KELP);
    }

    /** 型を決める：器があればスープ。肉・魚が入れば多いほう。穀物があればパン。植物だけならサラダ。どれでもなければ型なし（前の料理） */
    static Optional<Course> courseOf(List<ItemStack> foods, boolean bowl) {
        if (foods.isEmpty()) {
            return Optional.empty();
        }
        if (bowl) {
            return Optional.of(Course.SOUP);
        }
        long meat = foods.stream().filter(Cooking::isMeat).count();
        long fish = foods.stream().filter(Cooking::isFish).count();
        if (meat > 0 || fish > 0) {
            return Optional.of(meat >= fish ? Course.MEAT : Course.FISH);
        }
        if (foods.stream().anyMatch(Cooking::isGrain)) {
            return Optional.of(Course.BREAD);
        }
        // 砂糖・蜂蜜・卵・乳は味つけとして混ぜてよい（植物が一つはいる）
        if (foods.stream().anyMatch(Cooking::isPlant) && foods.stream().allMatch(s -> isPlant(s) || any(s, net.minecraft.world.item.Items.SUGAR,
                net.minecraft.world.item.Items.HONEY_BOTTLE, net.minecraft.world.item.Items.EGG, net.minecraft.world.item.Items.MILK_BUCKET))) {
            return Optional.of(Course.SALAD);
        }
        return Optional.empty();
    }

    /** 見た目と名前の料理（型と主な食材で選ぶ）：[品のID, 料理の名] */
    static String[] variant(Course course, List<ItemStack> foods, int[] taste) {
        int top = 0;
        for (int i = 1; i < 5; i++) {
            if (taste[i] > taste[top]) {
                top = i;
            }
        }
        return switch (course) {
            case SOUP -> foods.stream().anyMatch(Cooking::isMeat) ? new String[]{"dish_stew", "煮込みシチュー"}
                    : foods.stream().anyMatch(Cooking::isMushroom) ? new String[]{"dish_mushroom_soup", "茸のスープ"}
                    : new String[]{"dish_vegetable_soup", "野菜のスープ"};
            case BREAD -> top == 0 ? new String[]{"dish_sweet_bread", "菓子パン"}
                    : foods.stream().filter(Cooking::isGrain).count() >= 3 ? new String[]{"dish_long_bread", "長いパン"}
                    : new String[]{"dish_round_bread", "丸パン"};
            case MEAT -> foods.stream().anyMatch(s -> any(s, net.minecraft.world.item.Items.CHICKEN, net.minecraft.world.item.Items.COOKED_CHICKEN))
                    ? new String[]{"dish_roast_chicken", "鶏の香草焼き"}
                    : foods.stream().anyMatch(s -> any(s, net.minecraft.world.item.Items.PORKCHOP, net.minecraft.world.item.Items.COOKED_PORKCHOP,
                    net.minecraft.world.item.Items.RABBIT, net.minecraft.world.item.Items.COOKED_RABBIT))
                    ? new String[]{"dish_bone_meat", "骨付き肉"} : new String[]{"dish_steak", "ステーキ"};
            case FISH -> foods.stream().anyMatch(s -> isPlant(s) || any(s, net.minecraft.world.item.Items.SALMON, net.minecraft.world.item.Items.COOKED_SALMON))
                    ? new String[]{"dish_herb_fish", "魚の香草焼き"} : new String[]{"dish_grilled_fish", "焼き魚"};
            case SALAD -> foods.stream().filter(Cooking::isFruit).count() * 2 >= foods.size() ? new String[]{"dish_fruit_salad", "果物の盛り合わせ"}
                    : foods.stream().anyMatch(Cooking::isHerb) ? new String[]{"dish_herb_salad", "香草のサラダ"}
                    : new String[]{"dish_green_salad", "野菜のサラダ"};
        };
    }

    /** 型の特性：甘・辛・酸・旨のうち一番強い味（同じなら旨を優先） */
    static int traitOf(int[] taste) {
        int best = 3;
        for (int k = 0; k < 4; k++) {
            if (taste[Course.FLAVOR_INDEX[k]] > taste[Course.FLAVOR_INDEX[best]]) {
                best = k;
            }
        }
        return best;
    }

    private static final String[] FLAVOR_ADJ = {"甘い", "ぴりっと辛い", "爽やかな", "旨みたっぷりの"};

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

    public static Result cook(ServerPlayer player, List<ItemStack> allItems, boolean hiddenFlavor, boolean supremeEffort) {
        // 器は味にも数にも入れない。入っていればスープになる
        boolean bowl = allItems.stream().anyMatch(s -> s.is(net.minecraft.world.item.Items.BOWL));
        List<ItemStack> ingredients = allItems.stream().filter(s -> !s.is(net.minecraft.world.item.Items.BOWL)).toList();
        if (ingredients.isEmpty()) {
            return new Result(Optional.empty(), bowl ? "器だけではスープになりません。食材も入れてください" : "食材がありません");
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
        // 匠の冠：極みの手（質が一段上がりやすい。2026-12-28）
        quality = io.github.seel110.crown.LastCrowns.takumiQuality(player, quality, 4);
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
        // 料理の型と特性（2026-12-27）。苦は効き目を長くする（苦1につき+5%、+50%まで）
        Optional<Course> course = courseOf(ingredients, bowl);
        int trait = traitOf(a);
        net.minecraft.world.item.Item dishItem = CookItems.DISH.get();
        if (course.isPresent()) {
            String[] v = variant(course.get(), ingredients, a);
            dishItem = CookItems.dishFor(v[0]);
            name = FLAVOR_ADJ[trait] + v[1];
            minutes = (int) Math.round(minutes * (1 + Math.min(0.5, a[3] * 0.05)));
        }
        MealData meal = new MealData(type, strength, quality, minutes, secondType, secondStrength,
                player.getUUID(), player.getGameProfile().getName(), name, sum,
                (Perks.cook(player, "hospitality") ? MealData.HOSPITALITY : 0) | (Perks.cook(player, "shared_table") ? MealData.SHARED_TABLE : 0)
                        | (Perks.cook(player, "lasting_fullness") ? MealData.LASTING : 0)
                        | io.github.seel110.crown.LastCrowns.bountyFlag(player), course, trait);
        io.github.seel110.crown.LastCrowns.onCooked(player, quality >= 4);
        ItemStack dish = new ItemStack(dishItem);
        dish.set(CookItems.MEAL.get(), meal);
        double nMult = course.map(c -> c == Course.BREAD ? 1.5 : 1.0).orElse(1.0);
        int n = Math.max(2, Math.min(20, (int) Math.round(nutrition * 0.8 * nMult)));
        float sat = 0.6f + 0.05f * quality + (course.orElse(null) == Course.BREAD ? 0.2f : 0f);
        dish.set(DataComponents.FOOD, new FoodProperties.Builder().nutrition(n).saturationModifier(sat).build());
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
