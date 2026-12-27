package io.github.seel110.space;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.List;

/** 小界の術師の道具：位相の部品（魔道具師の結界の核にはめる。1.0.43） */
public final class SpaceItems {

    public static final DeferredItem<Item> PHASE_SEAL_PART = Renatus.ITEMS.register("phase_seal_part",
            () -> new PartItem(new Item.Properties().stacksTo(16), "転移封じ（位相）"));
    public static final DeferredItem<Item> PHASE_GATE_PART = Renatus.ITEMS.register("phase_gate_part",
            () -> new PartItem(new Item.Properties().stacksTo(16), "内部転移（位相）"));

    /** 箱庭開きの黒い球（見た目だけ。1.0.54） */
    public static final net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.EntityType<?>, net.minecraft.world.entity.EntityType<HakoniwaSphere>> SPHERE =
            io.github.seel110.death.DeathItems.ENTITY_TYPES.register("hakoniwa_sphere",
                    () -> net.minecraft.world.entity.EntityType.Builder.<HakoniwaSphere>of(HakoniwaSphere::new, net.minecraft.world.entity.MobCategory.MISC)
                            .sized(0.1f, 0.1f).clientTrackingRange(10).updateInterval(20).noSave().fireImmune().build("hakoniwa_sphere"));

    private SpaceItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<? extends Item>> all() {
        return List.of(PHASE_SEAL_PART, PHASE_GATE_PART);
    }

    /** 深い位相で作った部品：はめた結界の空間の強さを上げる */
    public static int depth(ItemStack stack) {
        CustomData d = stack.get(DataComponents.CUSTOM_DATA);
        return d == null ? 0 : d.copyTag().getInt("renatus_phase_depth");
    }

    public static ItemStack make(Item item, int depth) {
        ItemStack s = new ItemStack(item);
        if (depth > 0) {
            CustomData.update(DataComponents.CUSTOM_DATA, s, t -> t.putInt("renatus_phase_depth", depth));
        }
        return s;
    }

    static final class PartItem extends Item {
        private final String power;

        PartItem(Properties p, String power) {
            super(p);
            this.power = power;
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.literal("魔道具師の大結界の核に右クリックではめる（張った人だけ）").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("はめると、結界の力に「" + power + "」が加わる").withStyle(ChatFormatting.LIGHT_PURPLE));
            int d = depth(stack);
            if (d > 0) {
                tooltip.add(Component.literal("深い位相：結界の空間の強さ+" + d).withStyle(ChatFormatting.DARK_PURPLE));
            }
        }
    }
}
