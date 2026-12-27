package io.github.seel110.artifice;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 通行証（2026-12-27 ちびちゃん）：結界を張った人が、結界の波長と「受けない力」を書き込む。
 * 手に持っているあいだ（利き手か反対の手）、その波長の結界の、書き込まれた力を受けない。
 * ただの「もの」なので、奪われたら奪った人も通れる。張った人が波長を変えると、前の通行証は使えなくなる
 */
public class PassItem extends Item {

    public PassItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        var pass = Barriers.passData(stack);
        if (pass == null) {
            tooltip.add(Component.literal("まだ何も書かれていない。結界を張った人が、核の画面で書き込む").withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(Component.literal(pass.getString("owner_name") + "の結界の波長が刻まれている").withStyle(ChatFormatting.LIGHT_PURPLE));
        StringBuilder names = new StringBuilder();
        for (String id : Barriers.passPowers(pass)) {
            Barriers.Power.byId(id).ifPresent(p -> names.append(names.length() == 0 ? "" : "・").append(p.label));
        }
        tooltip.add(Component.literal("手に持っているあいだ受けない：" + (names.length() == 0 ? "なし" : names)).withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.literal("波長を変えられると、もう通じない").withStyle(ChatFormatting.DARK_GRAY));
    }
}
