package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.tree.Perks;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 鍛冶師の武器の種類・盾・防具の揃い（2026-12-27 ちびちゃん決定。design/renatus-blacksmith-content.md）。
 * 品のIDの頭（iron_・diamond_・netherite_・alchemic_cloth_）で素材の性質が乗る（ForgeMaterial.ofGear）。
 * 作業台で作れば、鍛冶師の腕が乗る（量産）。鍛冶台の一点打ちもそのまま使える。
 */
public final class GearTypes {

    public static final DeferredRegister<ArmorMaterial> ARMOR_MATERIALS = DeferredRegister.create(Registries.ARMOR_MATERIAL, Renatus.MODID);

    /** 武器の種類：手触り（攻撃力の上乗せ・攻撃の速さ・届く距離の上乗せ）と、合う職業 */
    public enum Weapon {
        SPEAR("spear", "槍", "Spear", 3, -2.6f, 1.5, List.of(Perks.KNIGHT, Perks.HUNTER)),
        GREATSWORD("greatsword", "大剣", "Greatsword", 5, -3.0f, 0.5, List.of(Perks.SWORDSMAN)),
        DAGGER("dagger", "短剣", "Dagger", 1, -1.6f, -0.5, List.of(Perks.HUNTER, Perks.CURSER)),
        KATANA("katana", "刀", "Katana", 3, -2.2f, 0.25, List.of(Perks.SWORDSMAN)),
        WARHAMMER("warhammer", "戦鎚", "Warhammer", 6, -3.2f, 0, List.of(Perks.KNIGHT)),
        CHAIN_SICKLE("chain_sickle", "鎖鎌", "Chain Sickle", 2, -2.0f, 1.0, List.of(Perks.DANCER)),
        WAR_FAN("war_fan", "鉄扇", "War Fan", 1, -1.4f, 0, List.of(Perks.DANCER));

        public final String id;
        public final String ja;
        public final String en;
        final int damage;
        final float speed;
        final double reach;
        public final List<ResourceLocation> jobs;

        Weapon(String id, String ja, String en, int damage, float speed, double reach, List<ResourceLocation> jobs) {
            this.id = id;
            this.ja = ja;
            this.en = en;
            this.damage = damage;
            this.speed = speed;
            this.reach = reach;
            this.jobs = jobs;
        }
    }

    /** 武器の素材：IDの頭と、バニラの段 */
    public static final Map<String, Tier> METALS = Map.of("iron", Tiers.IRON, "diamond", Tiers.DIAMOND, "netherite", Tiers.NETHERITE);
    public static final List<String> METAL_ORDER = List.of("iron", "diamond", "netherite");

    /** 防具の揃い */
    public enum Set {
        LEATHER("leather", "革鎧", "Leather"),
        CLOTH("cloth", "錬成布の衣", "Alchemic Cloth"),
        CHAIN("chain", "鎖帷子", "Chainmail"),
        PLATE("plate", "板金鎧", "Plate"),
        SCALE("scale", "鱗鎧", "Scale");

        public final String id;
        public final String ja;
        public final String en;

        Set(String id, String ja, String en) {
            this.id = id;
            this.ja = ja;
            this.en = en;
        }
    }

    public static final List<DeferredItem<? extends Item>> ALL = new ArrayList<>();
    /** 品 → 武器の種類（判定用。サーバー起動後に埋まる） */
    private static final Map<String, Weapon> WEAPON_IDS = new HashMap<>();
    private static final Map<String, Set> SET_IDS = new HashMap<>();
    private static final Map<String, String> SHIELD_IDS = new HashMap<>();

    static {
        for (String metal : METAL_ORDER) {
            for (Weapon w : Weapon.values()) {
                String name = metal + "_" + w.id;
                Tier tier = METALS.get(metal);
                DeferredItem<Item> item = Renatus.ITEMS.registerItem(name, props -> new SwordItem(tier, props.attributes(attributes(tier, w))));
                ALL.add(item);
                WEAPON_IDS.put(name, w);
            }
        }
    }

    private static ItemAttributeModifiers attributes(Tier tier, Weapon w) {
        ItemAttributeModifiers base = SwordItem.createAttributes(tier, w.damage, w.speed);
        if (w.reach == 0) {
            return base;
        }
        return base.withModifierAdded(Attributes.ENTITY_INTERACTION_RANGE,
                new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "weapon_reach"), w.reach, AttributeModifier.Operation.ADD_VALUE),
                EquipmentSlotGroup.MAINHAND);
    }

    public static final DeferredItem<Item> SMALL_SHIELD = shield("iron_small_shield", 200, "small");
    public static final DeferredItem<Item> LARGE_SHIELD = shield("iron_large_shield", 500, "large");

    private static DeferredItem<Item> shield(String name, int durability, String kind) {
        DeferredItem<Item> item = Renatus.ITEMS.registerItem(name, props -> new ShieldItem(props.durability(durability)));
        ALL.add(item);
        SHIELD_IDS.put(name, kind);
        return item;
    }

    private static Holder<ArmorMaterial> material(String name, int[] defense, int ench, float toughness, float kb, String layer,
                                                  java.util.function.Supplier<Ingredient> repair) {
        return ARMOR_MATERIALS.register(name, () -> {
            EnumMap<ArmorItem.Type, Integer> map = new EnumMap<>(ArmorItem.Type.class);
            map.put(ArmorItem.Type.BOOTS, defense[0]);
            map.put(ArmorItem.Type.LEGGINGS, defense[1]);
            map.put(ArmorItem.Type.CHESTPLATE, defense[2]);
            map.put(ArmorItem.Type.HELMET, defense[3]);
            map.put(ArmorItem.Type.BODY, defense[2]);
            return new ArmorMaterial(map, ench, SoundEvents.ARMOR_EQUIP_IRON, repair,
                    List.of(new ArmorMaterial.Layer(ResourceLocation.withDefaultNamespace(layer))), toughness, kb);
        });
    }

    /** 錬成布：とても軽い（守りは革並み、魔素がよく通る）。板金：重い（守りは鉄より厚い）。鱗：鉄並み、素材の属性に強い */
    public static final Holder<ArmorMaterial> CLOTH_MAT = material("alchemic_cloth", new int[]{1, 2, 3, 1}, 20, 0, 0, "leather",
            () -> Ingredient.of(io.github.seel110.alchemy.AlchemyItems.ALCHEMIC_CLOTH.get()));
    public static final Holder<ArmorMaterial> PLATE_MAT = material("plate", new int[]{3, 6, 8, 3}, 8, 1.0f, 0.05f, "iron",
            () -> Ingredient.of(Items.IRON_INGOT));
    public static final Holder<ArmorMaterial> SCALE_MAT = material("scale", new int[]{2, 5, 6, 2}, 12, 0.5f, 0, "diamond",
            () -> Ingredient.of(VariantMaterials.TIDE_SCALE.get()));

    static {
        armorSet("alchemic_cloth", CLOTH_MAT, Set.CLOTH, 6);
        armorSet("iron_plate", PLATE_MAT, Set.PLATE, 20);
        armorSet("scale", SCALE_MAT, Set.SCALE, 22);
    }

    private static void armorSet(String prefix, Holder<ArmorMaterial> mat, Set set, int durabilityFactor) {
        for (ArmorItem.Type type : new ArmorItem.Type[]{ArmorItem.Type.HELMET, ArmorItem.Type.CHESTPLATE, ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS}) {
            String name = prefix + "_" + type.getName();
            DeferredItem<Item> item = Renatus.ITEMS.registerItem(name,
                    props -> new ArmorItem(mat, type, props.durability(type.getDurability(durabilityFactor))));
            ALL.add(item);
            SET_IDS.put(name, set);
        }
    }

    private GearTypes() {
    }

    public static void init() {
    }

    private static String path(ItemStack stack) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
    }

    private static boolean renatus(ItemStack stack) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals(Renatus.MODID);
    }

    /** 武器の種類（なければ null） */
    public static Weapon weapon(ItemStack stack) {
        return stack.isEmpty() || !renatus(stack) ? null : WEAPON_IDS.get(path(stack));
    }

    /** 盾の種類（small・large。なければ null） */
    public static String shield(ItemStack stack) {
        return stack.isEmpty() || !renatus(stack) ? null : SHIELD_IDS.get(path(stack));
    }

    /** 防具の揃い（バニラの革・鎖も数える） */
    public static Set set(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        if (stack.getItem() instanceof ArmorItem a) {
            if (a.getMaterial().is(net.minecraft.world.item.ArmorMaterials.LEATHER)) {
                return Set.LEATHER;
            }
            if (a.getMaterial().is(net.minecraft.world.item.ArmorMaterials.CHAIN)) {
                return Set.CHAIN;
            }
        }
        return renatus(stack) ? SET_IDS.get(path(stack)) : null;
    }
}
