package io.github.seel110.job;

import io.github.seel110.Renatus;
import io.github.seel110.brew.BrewData;
import io.github.seel110.brew.BrewItems;
import io.github.seel110.medicine.MedicineData;
import io.github.seel110.medicine.MedicineItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.AnvilRepairEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * バニラの作業台・かまど・金床でする生産の仕事を、作業の名前つきで熟練度と糧に数える（2026-12-25）。
 * 専用の台（錬金台・調理台・鍛冶の炉・調合台など）の仕事は、それぞれの場所から ProficiencyEvents.onWork を呼ぶ。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class WorkEvents {

    private WorkEvents() {
    }

    private static final TagKey<Item> INGOTS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "ingots"));
    private static final TagKey<Item> FOODS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "foods"));

    /** 作業台で作った：すり鉢で薬を練った・蒸留した */
    @SubscribeEvent
    public static void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack made = event.getCrafting();
        MedicineData medicine = made.get(MedicineItems.MEDICINE.get());
        if (medicine != null && medicine.method() == MedicineData.Method.MORTAR) {
            ProficiencyEvents.onWork(player, "medicine.mortar", made, 0.6 + 0.2 * Math.min(4, medicine.herbs().size()));
            return;
        }
        BrewData brew = made.get(BrewItems.BREW_DATA.get());
        if (made.is(MedicineItems.SPIRITS.get()) || (brew != null && brew.kind().equals("spirits"))) {
            ProficiencyEvents.onWork(player, "brew.distill", made, 1.5);
        }
    }

    /** かまどから取り出した：金属を溶かす（鍛冶）・食べ物を焼く（料理） */
    @SubscribeEvent
    public static void onSmelted(PlayerEvent.ItemSmeltedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack made = event.getSmelting();
        int count = Math.max(1, made.getCount());
        if (made.is(INGOTS)) {
            ProficiencyEvents.onWork(player, "smith.smelt", made, Math.min(3.0, 0.3 * count));
        } else if (made.is(FOODS)) {
            ProficiencyEvents.onWork(player, "cook.roast", made, Math.min(2.0, 0.2 * count));
        }
    }

    /** 金床で直した・仕上げた */
    @SubscribeEvent
    public static void onAnvil(AnvilRepairEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.getOutput().isEmpty()) {
            ProficiencyEvents.onWork(player, "smith.repair", event.getOutput(), 0.8);
        }
    }
}
