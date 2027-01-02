package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.List;

/** 魔石と刻印の説明（ツールチップ） */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ArtificeText {

    private ArtificeText() {
    }

    @SubscribeEvent
    public static void onTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        List<Component> lines = event.getToolTip();
        Player player = event.getEntity();
        if (Stones.is(stack)) {
            StoneData d = Stones.get(stack);
            String name = d.tierName() + (d.clear() ? "（澄んだ石）" : d.polished() ? "（磨いた）" : "");
            lines.add(1, Component.literal(name + "　強さ" + d.tier()).withStyle(d.tier() >= 5 ? ChatFormatting.GOLD : ChatFormatting.LIGHT_PURPLE));
            boolean eye = player != null && Perks.artificer(player, "mana_eye");
            if (eye || d.mana() > 0) {
                lines.add(2, Component.literal(eye ? "魔素：" + d.mana() + " / " + d.capacity() : (d.full() ? "魔素：満ちている" : "魔素が入っている"))
                        .withStyle(ChatFormatting.BLUE));
            }
            d.element().flatMap(MagicElement::byId).ifPresent(e -> lines.add(Component.literal("染め：" + e.label)
                    .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(e.color))));
        }
        for (Engraving e : Engravings.list(stack)) {
            String state = e.off() ? "（切ってある）" : e.mana() <= 0 ? "（止まっています：魔素切れ）" : "　蓄え" + e.mana() + "/" + e.max();
            lines.add(Component.literal("刻印：" + Engravings.label(e.element()) + "・強さ" + e.strength() + state)
                    .withStyle(e.worn() ? ChatFormatting.DARK_GRAY : ChatFormatting.AQUA));
            if (!e.maker().isEmpty()) {
                lines.add(Component.literal("　刻んだ人：" + e.maker()).withStyle(ChatFormatting.DARK_AQUA));
            }
        }
    }
}
