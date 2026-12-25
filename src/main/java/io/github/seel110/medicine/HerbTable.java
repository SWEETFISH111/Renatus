package io.github.seel110.medicine;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.util.RandomSource;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 薬草の性質の表（ワールドごと）。design/renatus-medicine.md「薬草と配合」。
 *
 * - **ワールドごとに中身が変わる**（ワールドのシードから決める）
 * - **ある程度だけ論理的に導ける**：色や生えている場所の「傾向」があり、1つは傾向どおりの性質が出やすい。残りはランダム
 * - **スズランはどのワールドでも必ず毒**（現実でも毒のある花。現実の知識を持つ人が得をする仕掛け）
 *
 * 薬草はタグ renatus:herbs のアイテム。傾向はこのクラスの TENDENCIES で決める（なければ完全にランダム）。
 */
public final class HerbTable {

    public static final TagKey<Item> HERBS = TagKey.create(net.minecraft.core.registries.Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath("renatus", "herbs"));

    /** 傾向：出やすい性質と属性（色と場所から） */
    private record Tendency(List<MedProperty> props, List<Element> axesUp, List<Element> axesDown) {
    }

    private static final Map<String, Tendency> TENDENCIES = new HashMap<>();

    static {
        // 色：赤＝温める・止血
        Tendency red = new Tendency(List.of(MedProperty.WARM, MedProperty.HEMOSTASIS), List.of(Element.FIRE), List.of());
        TENDENCIES.put("minecraft:poppy", red);
        TENDENCIES.put("minecraft:red_tulip", red);
        TENDENCIES.put("minecraft:rose_bush", red);
        // 青＝冷やす・解熱
        Tendency blue = new Tendency(List.of(MedProperty.COOL, MedProperty.FEVER_REDUCE), List.of(Element.WATER), List.of(Element.FIRE));
        TENDENCIES.put("minecraft:cornflower", blue);
        // 黄＝滋養
        Tendency yellow = new Tendency(List.of(MedProperty.NOURISH), List.of(Element.EARTH, Element.LIGHTNING), List.of());
        TENDENCIES.put("minecraft:dandelion", yellow);
        TENDENCIES.put("minecraft:sunflower", yellow);
        // 白＝殺菌・鎮静
        Tendency white = new Tendency(List.of(MedProperty.DISINFECT, MedProperty.SEDATE), List.of(Element.HOLY), List.of());
        TENDENCIES.put("minecraft:oxeye_daisy", white);
        TENDENCIES.put("minecraft:azure_bluet", white);
        TENDENCIES.put("minecraft:white_tulip", white);
        // 紫＝魔素系
        Tendency purple = new Tendency(List.of(MedProperty.MANA_CALM, MedProperty.MANA_STIR), List.of(Element.DEMONIC, Element.SPIRIT), List.of());
        TENDENCIES.put("minecraft:allium", purple);
        TENDENCIES.put("minecraft:lilac", purple);
        // 橙・桃：興奮・鎮痛
        TENDENCIES.put("minecraft:orange_tulip", new Tendency(List.of(MedProperty.EXCITE, MedProperty.WARM), List.of(Element.FIRE), List.of()));
        TENDENCIES.put("minecraft:pink_tulip", new Tendency(List.of(MedProperty.PAIN_RELIEF, MedProperty.SEDATE), List.of(Element.WIND), List.of()));
        TENDENCIES.put("minecraft:peony", new Tendency(List.of(MedProperty.PAIN_RELIEF), List.of(Element.WIND), List.of()));
        // 場所：沼＝毒か解毒
        TENDENCIES.put("minecraft:blue_orchid", new Tendency(List.of(MedProperty.DETOX, MedProperty.TOXIC), List.of(Element.WATER), List.of()));
        // 洞窟＝魔素系
        Tendency cave = new Tendency(List.of(MedProperty.MANA_CALM, MedProperty.MANA_STIR), List.of(Element.SPIRIT, Element.EARTH), List.of());
        TENDENCIES.put("minecraft:glow_berries", cave);
        TENDENCIES.put("minecraft:moss_block", cave);
        TENDENCIES.put("minecraft:glow_lichen", cave);
        // ネザー＝温める・興奮
        Tendency nether = new Tendency(List.of(MedProperty.WARM, MedProperty.EXCITE), List.of(Element.FIRE, Element.DEMONIC), List.of(Element.WATER));
        TENDENCIES.put("minecraft:crimson_fungus", nether);
        TENDENCIES.put("minecraft:warped_fungus", nether);
        // キノコ・ベリー・海藻
        TENDENCIES.put("minecraft:brown_mushroom", new Tendency(List.of(MedProperty.NOURISH, MedProperty.DETOX), List.of(Element.EARTH), List.of()));
        TENDENCIES.put("minecraft:red_mushroom", new Tendency(List.of(MedProperty.TOXIC, MedProperty.EXCITE), List.of(Element.DEMONIC), List.of()));
        TENDENCIES.put("minecraft:sweet_berries", new Tendency(List.of(MedProperty.NOURISH), List.of(), List.of()));
        TENDENCIES.put("minecraft:kelp", new Tendency(List.of(MedProperty.NOURISH, MedProperty.COOL), List.of(Element.WATER), List.of()));
    }

    /** どのワールドでも必ず毒になる薬草 */
    private static final ResourceLocation LILY = ResourceLocation.withDefaultNamespace("lily_of_the_valley");

    private static long cachedSeed = Long.MIN_VALUE;
    private static final Map<ResourceLocation, HerbProfile> CACHE = new HashMap<>();

    private HerbTable() {
    }

    public static boolean isHerb(ItemStack stack) {
        return stack.is(HERBS);
    }

    /** そのワールドでの薬草の性質（サーバーでだけ呼ぶ） */
    public static HerbProfile profile(Level level, Item item) {
        if (!(level instanceof ServerLevel server)) {
            return HerbProfile.EMPTY;
        }
        long seed = server.getServer().overworld().getSeed();
        synchronized (CACHE) {
            if (seed != cachedSeed || CACHE.isEmpty()) {
                CACHE.clear();
                cachedSeed = seed;
                buildAll(seed);
            }
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            return CACHE.computeIfAbsent(id, key -> {
                Raw raw = generateRaw(seed, key);
                return HerbProfile.of(raw.props, raw.axes);
            });
        }
    }

    private record Raw(EnumMap<MedProperty, Integer> props, EnumMap<Element, Integer> axes) {
    }

    /** 珍しい・特別な薬草は「どの性質も必ずある」の受け皿にしない */
    private static boolean special(ResourceLocation id) {
        return id.equals(LILY) || id.getNamespace().equals("renatus");
    }

    /**
     * 薬草を全部まとめて決める。そのあとで、毒以外のどの性質も、どの属性の上げ下げも、
     * 少なくとも一つのふつうの薬草が持つように足す（2026-12-25 ちびちゃん：すべての効果が一種類ずつはあるように）。
     * 足すだけで、もともとの性質は変えない（同じワールドで調べた知識はそのまま正しい）。
     */
    private static void buildAll(long seed) {
        List<ResourceLocation> ids = new java.util.ArrayList<>();
        BuiltInRegistries.ITEM.getTagOrEmpty(HERBS).forEach(h -> ids.add(BuiltInRegistries.ITEM.getKey(h.value())));
        ids.sort(java.util.Comparator.comparing(ResourceLocation::toString));
        Map<ResourceLocation, Raw> raws = new java.util.LinkedHashMap<>();
        for (ResourceLocation id : ids) {
            raws.put(id, generateRaw(seed, id));
        }
        List<ResourceLocation> common = ids.stream().filter(id -> !special(id)).toList();
        if (!common.isEmpty()) {
            RandomSource random = RandomSource.create(seed ^ 0x5DEECE66DL);
            for (MedProperty p : MedProperty.values()) {
                if (p == MedProperty.TOXIC || raws.values().stream().anyMatch(r -> r.props.containsKey(p))) {
                    continue;
                }
                List<ResourceLocation> fit = common.stream().filter(id -> {
                    Raw r = raws.get(id);
                    return p.opposite().map(o -> !r.props.containsKey(o)).orElse(true);
                }).toList();
                List<ResourceLocation> preferred = fit.stream().filter(id -> {
                    Tendency t = TENDENCIES.get(id.toString());
                    return t != null && t.props().contains(p);
                }).toList();
                List<ResourceLocation> pool = preferred.isEmpty() ? fit : preferred;
                if (!pool.isEmpty()) {
                    raws.get(pool.get(random.nextInt(pool.size()))).props.put(p, 1 + random.nextInt(2));
                }
            }
            for (Element e : Element.values()) {
                for (int sign : new int[]{1, -1}) {
                    if (raws.values().stream().anyMatch(r -> r.axes.getOrDefault(e, 0) * sign > 0)) {
                        continue;
                    }
                    List<ResourceLocation> pool = common.stream().filter(id -> !raws.get(id).axes.containsKey(e)).toList();
                    if (!pool.isEmpty()) {
                        raws.get(pool.get(random.nextInt(pool.size()))).axes.put(e, sign * (1 + random.nextInt(2)));
                    }
                }
            }
        }
        raws.forEach((id, r) -> CACHE.put(id, HerbProfile.of(r.props, r.axes)));
    }

    private static Raw generateRaw(long seed, ResourceLocation id) {
        RandomSource random = RandomSource.create(seed ^ (id.toString().hashCode() * 0x9E3779B97F4A7C15L));
        EnumMap<MedProperty, Integer> props = new EnumMap<>(MedProperty.class);
        EnumMap<Element, Integer> axes = new EnumMap<>(Element.class);
        Tendency tendency = TENDENCIES.get(id.toString());
        // 1つは傾向どおり（傾向がなければランダム）
        if (tendency != null && !tendency.props().isEmpty()) {
            MedProperty p = tendency.props().get(random.nextInt(tendency.props().size()));
            props.put(p, 1 + random.nextInt(3));
        } else {
            props.put(randomProperty(random), 1 + random.nextInt(2));
        }
        // 残りはワールドごとにランダム（1〜2個）
        int extra = 1 + (random.nextFloat() < 0.35f ? 1 : 0);
        for (int i = 0; i < extra; i++) {
            MedProperty p = randomProperty(random);
            if (!props.containsKey(p) && p.opposite().map(o -> !props.containsKey(o)).orElse(true)) {
                props.put(p, 1 + random.nextInt(2));
            }
        }
        // 属性の軸（傾向があれば出やすい）
        if (tendency != null && !tendency.axesUp().isEmpty() && random.nextFloat() < 0.6f) {
            axes.put(tendency.axesUp().get(random.nextInt(tendency.axesUp().size())), 1 + random.nextInt(2));
        }
        if (tendency != null && !tendency.axesDown().isEmpty() && random.nextFloat() < 0.5f) {
            axes.put(tendency.axesDown().get(random.nextInt(tendency.axesDown().size())), -(1 + random.nextInt(2)));
        }
        if (random.nextFloat() < 0.35f) {
            Element e = Element.values()[random.nextInt(Element.values().length)];
            if (!axes.containsKey(e)) {
                axes.put(e, random.nextBoolean() ? 1 : -1);
            }
        }
        // スズランはどのワールドでも必ず強い毒
        if (id.equals(LILY)) {
            props.put(MedProperty.TOXIC, 3);
        }
        // 毒の素：どのワールドでも強い毒だけ
        if (id.equals(ResourceLocation.fromNamespaceAndPath("renatus", "venom"))) {
            props.clear();
            props.put(MedProperty.TOXIC, 3);
        }
        // 霊草：魔素を帯びて、どの性質も強く出る（毒にはならない）
        if (id.equals(ResourceLocation.fromNamespaceAndPath("renatus", "spirit_herb"))) {
            props.remove(MedProperty.TOXIC);
            props.replaceAll((p, v) -> 3);
            props.putIfAbsent(MedProperty.MANA_CALM, 2);
        }
        return new Raw(props, axes);
    }

    private static MedProperty randomProperty(RandomSource random) {
        // 毒性はランダムでは出にくくする
        MedProperty[] values = MedProperty.values();
        MedProperty p = values[random.nextInt(values.length)];
        if (p == MedProperty.TOXIC && random.nextFloat() < 0.6f) {
            p = values[random.nextInt(values.length - 1)];
        }
        return p;
    }
}
