package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 薬草まわりのできごと。
 * - しゃがんで薬草を空に向けて使うと**食べる**：ぼんやりした手がかりが分かる。毒草に当たることもある
 * - すり鉢で薬を作ったら手帳に記録する
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MedicineEvents {

    private MedicineEvents() {
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        ItemStack stack = event.getItemStack();
        if (!event.getEntity().isShiftKeyDown() || !HerbTable.isHerb(stack)) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(event.getLevel().isClientSide()));
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ResourceLocation herbId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        HerbProfile profile = HerbTable.profile(player.level(), stack.getItem());
        stack.shrink(1); // クリエイティブでも消える（ちびちゃんの希望）
        player.level().playSound(null, player.blockPosition(), SoundEvents.GENERIC_EAT, SoundSource.PLAYERS, 0.8f, 1.2f);
        // いちばん強い性質ほど感じ取りやすい
        List<MedProperty> candidates = new ArrayList<>();
        for (Map.Entry<MedProperty, Integer> entry : profile.properties().entrySet()) {
            for (int i = 0; i < entry.getValue(); i++) {
                candidates.add(entry.getKey());
            }
        }
        if (candidates.isEmpty()) {
            player.sendSystemMessage(Component.literal("《特に何も感じない》").withStyle(ChatFormatting.GRAY));
            return;
        }
        MedProperty felt = candidates.get(player.getRandom().nextInt(candidates.size()));
        Knowledges.update(player, k -> k.withHint(herbId, felt.getSerializedName()));
        player.sendSystemMessage(Component.literal("《").append(stack.getHoverName()).append("を食べた……")
                .append(felt.hint()).append("》").withStyle(ChatFormatting.GREEN));
        int toxic = profile.properties().getOrDefault(MedProperty.TOXIC, 0);
        if (toxic >= 2 || (toxic == 1 && player.getRandom().nextFloat() < 0.5f)) {
            Ailments.inflict(player, Ailments.DRUG_POISONING, Math.min(3, toxic));
        }
    }

    @SubscribeEvent
    public static void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        ItemStack crafted = event.getCrafting();
        MedicineData data = crafted.get(MedicineItems.MEDICINE.get());
        if (data != null && crafted.getItem() instanceof MedicineItem medicine && event.getEntity() instanceof ServerPlayer player) {
            Knowledges.update(player, k -> k.withMix(new Knowledge.Treat(data.herbs(), medicine.form().id)));
        }
    }
}
