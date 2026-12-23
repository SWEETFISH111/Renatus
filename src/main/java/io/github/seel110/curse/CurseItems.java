package io.github.seel110.curse;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 呪詛師の道具（design/renatus-curser.md「形代」）。
 * - 毛髪：ハサミでモブやプレイヤーから取れる（誰でも）。取った相手（その個体）と結びついている
 * - 藁人形：呪詛師の「藁人形」で作る。毛髪を込める（反対の手に毛髪を持って使う）と、その相手の形代になる
 * - 形代の縁は1日（20分）で切れる（PvPの歯止め）
 */
public final class CurseItems {

    /** 形代の縁が切れるまで（tick） */
    public static final long BOND_TICKS = 24000;

    public static final DeferredItem<Item> HAIR = Renatus.ITEMS.register("hair", () -> new BondItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<StrawDollItem> STRAW_DOLL = Renatus.ITEMS.register("straw_doll",
            () -> new StrawDollItem(new Item.Properties().stacksTo(1)));

    private CurseItems() {
    }

    public static void init() {
    }

    public static List<DeferredItem<? extends Item>> all() {
        return List.of(HAIR, STRAW_DOLL);
    }

    /** 縁（だれと結びついているか） */
    public record Bond(UUID id, String name, long at) {
    }

    public static Optional<Bond> bond(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return Optional.empty();
        }
        CompoundTag tag = data.copyTag();
        if (!tag.hasUUID("renatus_bond")) {
            return Optional.empty();
        }
        return Optional.of(new Bond(tag.getUUID("renatus_bond"), tag.getString("renatus_bond_name"), tag.getLong("renatus_bond_at")));
    }

    public static void setBond(ItemStack stack, Bond bond) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putUUID("renatus_bond", bond.id());
            tag.putString("renatus_bond_name", bond.name());
            tag.putLong("renatus_bond_at", bond.at());
        });
    }

    public static void clearBond(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.remove("renatus_bond");
            tag.remove("renatus_bond_name");
            tag.remove("renatus_bond_at");
        });
    }

    /** 縁の付いた道具（毛髪）：だれのものか見える */
    public static class BondItem extends Item {
        public BondItem(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            bond(stack).ifPresent(b -> tooltip.add(Component.literal(b.name() + " のもの").withStyle(ChatFormatting.DARK_PURPLE)));
        }
    }
}
