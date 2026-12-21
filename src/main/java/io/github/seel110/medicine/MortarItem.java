package io.github.seel110.medicine;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * すり鉢（design/renatus-medicine.md「すり鉢と調合台」）。
 * - **調べる**：反対の手に薬草を持って使うと、薬草を1つすりつぶして、その性質を1つはっきり知る
 * - **調合**：作業台ですり鉢と薬草1〜2つを並べると、飲み薬になる（強さ2まで）。すり鉢は残る
 */
public class MortarItem extends Item {

    public MortarItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack mortar = player.getItemInHand(hand);
        InteractionHand other = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack herb = player.getItemInHand(other);
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResultHolder.success(mortar);
        }
        if (!HerbTable.isHerb(herb)) {
            serverPlayer.displayClientMessage(Component.literal("反対の手に薬草を持って使うと、性質を調べられる"), true);
            return InteractionResultHolder.pass(mortar);
        }
        ResourceLocation herbId = BuiltInRegistries.ITEM.getKey(herb.getItem());
        HerbProfile profile = HerbTable.profile(level, herb.getItem());
        Knowledge knowledge = Knowledges.get(serverPlayer);
        List<String> unknown = new ArrayList<>();
        for (String key : profile.keys()) {
            if (!knowledge.knowsHerbKey(herbId, key)) {
                unknown.add(key);
            }
        }
        if (unknown.isEmpty()) {
            serverPlayer.displayClientMessage(Component.literal("この薬草からは、これ以上分かることはなさそうだ"), true);
            return InteractionResultHolder.pass(mortar);
        }
        String key = unknown.get(serverPlayer.getRandom().nextInt(unknown.size()));
        Knowledges.update(serverPlayer, k -> k.withHerbKey(herbId, key));
        herb.shrink(1); // クリエイティブでも消える（ちびちゃんの希望）
        mortar.hurtAndBreak(1, serverPlayer, hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
        level.playSound(null, player.blockPosition(), SoundEvents.GRINDSTONE_USE, SoundSource.PLAYERS, 0.6f, 1.4f);
        serverPlayer.sendSystemMessage(Component.literal("《").append(herb.getHoverName())
                .append("をすりつぶして調べた：").append(keyName(key)).append("》").withStyle(ChatFormatting.GREEN));
        return InteractionResultHolder.consume(mortar);
    }

    /** 知識のキー（"prop:detox"、"axis:fire+"）の表示名 */
    public static Component keyName(String key) {
        if (key.startsWith("prop:")) {
            return MedProperty.byName(key.substring(5)).map(MedProperty::displayName).orElse(Component.literal(key));
        }
        if (key.startsWith("axis:") && key.length() > 6) {
            String name = key.substring(5, key.length() - 1);
            boolean up = key.endsWith("+");
            return Element.byName(name).map(e -> (Component) e.displayName().copy().append(up ? "を補う" : "を鎮める"))
                    .orElse(Component.literal(key));
        }
        return Component.literal(key);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("反対の手に薬草を持って使う：性質を1つ調べる").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.literal("作業台で薬草1〜2つと並べる：飲み薬を作る").withStyle(ChatFormatting.GRAY));
    }
}
