package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.monster.MobVariant;
import io.github.seel110.monster.MobVariants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 段4の素材：上位種の系統ごとの落とし物（2026-12-27 ちびちゃん決定。design/renatus-blacksmith-content.md）。
 * - 系統ごとに2つ。1つ目は2段目（2段までの系統は1段目）、2つ目は3段目より深い段（2段までの系統は2段目）が落とす。25%
 * - 4段目の上位種は、必ず核（核の石＝魔石の強さ5）を落とす。3段までの系統は核を落とさず、2つ目の素材が少し強い
 * - どれも鍛冶の素材の段4（極の一振り・不壊の鎧に使える）。性質は forge_material/〇〇.json
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class VariantMaterials {

    private static final List<DeferredItem<Item>> ALL = new ArrayList<>();

    private static DeferredItem<Item> reg(String name) {
        DeferredItem<Item> item = Renatus.ITEMS.registerSimpleItem(name, new Item.Properties().stacksTo(64));
        ALL.add(item);
        return item;
    }

    public static final DeferredItem<Item> ROTTEN_GLUE = reg("rotten_glue");
    public static final DeferredItem<Item> HERD_FANG = reg("herd_fang");
    public static final DeferredItem<Item> DRY_BANDAGE = reg("dry_bandage");
    public static final DeferredItem<Item> TOMB_GOLD = reg("tomb_gold");
    public static final DeferredItem<Item> TIDE_SCALE = reg("tide_scale");
    public static final DeferredItem<Item> ABYSS_SHELL = reg("abyss_shell");
    public static final DeferredItem<Item> OLD_BONE = reg("old_bone");
    public static final DeferredItem<Item> GENERAL_BONE = reg("general_bone");
    public static final DeferredItem<Item> FROST_FLETCH = reg("frost_fletch");
    public static final DeferredItem<Item> FROST_CORE = reg("frost_core");
    public static final DeferredItem<Item> STRONG_SILK = reg("strong_silk");
    public static final DeferredItem<Item> GREAT_SILK = reg("great_silk");
    public static final DeferredItem<Item> SPORE_DUST = reg("spore_dust");
    public static final DeferredItem<Item> BLASTTREE_BARK = reg("blasttree_bark");
    public static final DeferredItem<Item> BOG_MUD = reg("bog_mud");
    public static final DeferredItem<Item> WITCH_EYE = reg("witch_eye");
    public static final DeferredItem<Item> SHADOW_SHARD = reg("shadow_shard");
    public static final DeferredItem<Item> HOLLOW_SHARD = reg("hollow_shard");
    public static final DeferredItem<Item> AXE_EDGE = reg("axe_edge");
    public static final DeferredItem<Item> CAPTAIN_CREST = reg("captain_crest");
    public static final DeferredItem<Item> EMBER_ROD = reg("ember_rod");
    public static final DeferredItem<Item> SEARING_CORE = reg("searing_core");
    public static final DeferredItem<Item> BLACKBONE_SHARD = reg("blackbone_shard");
    public static final DeferredItem<Item> EXECUTIONER_STEEL = reg("executioner_steel");

    /** 元のモブ → [1つ目, 2つ目] */
    @SuppressWarnings("unchecked")
    private static final Map<String, DeferredItem<Item>[]> LINEAGES = new HashMap<>();

    /** 系統のいちばん深い段 */
    private static final Map<String, Integer> DEPTH = Map.of("minecraft:vindicator", 2, "minecraft:wither_skeleton", 2,
            "minecraft:witch", 3, "minecraft:enderman", 3, "minecraft:blaze", 3);

    static {
        LINEAGES.put("minecraft:zombie", new DeferredItem[]{ROTTEN_GLUE, HERD_FANG});
        LINEAGES.put("minecraft:husk", new DeferredItem[]{DRY_BANDAGE, TOMB_GOLD});
        LINEAGES.put("minecraft:drowned", new DeferredItem[]{TIDE_SCALE, ABYSS_SHELL});
        LINEAGES.put("minecraft:skeleton", new DeferredItem[]{OLD_BONE, GENERAL_BONE});
        LINEAGES.put("minecraft:stray", new DeferredItem[]{FROST_FLETCH, FROST_CORE});
        LINEAGES.put("minecraft:spider", new DeferredItem[]{STRONG_SILK, GREAT_SILK});
        LINEAGES.put("minecraft:creeper", new DeferredItem[]{SPORE_DUST, BLASTTREE_BARK});
        LINEAGES.put("minecraft:witch", new DeferredItem[]{BOG_MUD, WITCH_EYE});
        LINEAGES.put("minecraft:enderman", new DeferredItem[]{SHADOW_SHARD, HOLLOW_SHARD});
        LINEAGES.put("minecraft:vindicator", new DeferredItem[]{AXE_EDGE, CAPTAIN_CREST});
        LINEAGES.put("minecraft:blaze", new DeferredItem[]{EMBER_ROD, SEARING_CORE});
        LINEAGES.put("minecraft:wither_skeleton", new DeferredItem[]{BLACKBONE_SHARD, EXECUTIONER_STEEL});
    }

    public static final float DROP_CHANCE = 0.25f;

    private VariantMaterials() {
    }

    public static void init() {
    }

    public static List<DeferredItem<Item>> all() {
        return ALL;
    }

    /** その上位種が落とす素材（なければ空） */
    public static Optional<Item> materialOf(MobVariant variant) {
        String base = variant.base().toString();
        DeferredItem<Item>[] pair = LINEAGES.get(base);
        if (pair == null) {
            return Optional.empty();
        }
        int depth = DEPTH.getOrDefault(base, 4);
        int tier = variant.tier();
        if (depth <= 2) {
            return Optional.of(tier >= 2 ? pair[1].get() : pair[0].get());
        }
        if (tier >= 3) {
            return Optional.of(pair[1].get());
        }
        return tier == 2 ? Optional.of(pair[0].get()) : Optional.empty();
    }

    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        LivingEntity dead = event.getEntity();
        if (!(event.getSource().getEntity() instanceof ServerPlayer)) {
            return;
        }
        Optional<MobVariant> variant = MobVariants.of(dead);
        if (variant.isEmpty()) {
            return;
        }
        materialOf(variant.get()).ifPresent(item -> {
            if (dead.getRandom().nextFloat() < DROP_CHANCE) {
                event.getDrops().add(new ItemEntity(dead.level(), dead.getX(), dead.getY(), dead.getZ(), new ItemStack(item)));
            }
        });
        if (variant.get().tier() >= 4) {
            event.getDrops().add(new ItemEntity(dead.level(), dead.getX(), dead.getY(), dead.getZ(),
                    io.github.seel110.artifice.Stones.makeFull(5)));
        }
    }
}
