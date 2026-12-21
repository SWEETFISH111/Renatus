package io.github.seel110.villager;

import com.google.common.collect.ImmutableSet;
import io.github.seel110.Renatus;
import io.github.seel110.medicine.MedicineItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.village.VillagerTradesEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

/**
 * 村人の医者（design/renatus-medicine.md「村人の医者」）。作業場所は調合台。
 * - 普通に右クリック：診療所の画面（診察 → 治療の選択肢）
 * - しゃがんで右クリック：バニラの取引（包帯や薬の材料を売り買いする）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class RenatusVillagers {

    public static final DeferredRegister<PoiType> POI_TYPES = DeferredRegister.create(Registries.POINT_OF_INTEREST_TYPE, Renatus.MODID);
    public static final DeferredRegister<VillagerProfession> PROFESSIONS = DeferredRegister.create(Registries.VILLAGER_PROFESSION, Renatus.MODID);

    public static final DeferredHolder<PoiType, PoiType> DOCTOR_POI = POI_TYPES.register("doctor",
            () -> new PoiType(ImmutableSet.copyOf(MedicineItems.MEDICINE_TABLE.get().getStateDefinition().getPossibleStates()), 1, 1));

    public static final ResourceKey<PoiType> DOCTOR_POI_KEY = ResourceKey.create(Registries.POINT_OF_INTEREST_TYPE,
            ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "doctor"));

    public static final DeferredHolder<VillagerProfession, VillagerProfession> DOCTOR = PROFESSIONS.register("doctor",
            () -> new VillagerProfession("doctor", holder -> holder.is(DOCTOR_POI_KEY), holder -> holder.is(DOCTOR_POI_KEY),
                    ImmutableSet.of(), ImmutableSet.of(), SoundEvents.VILLAGER_WORK_CLERIC));

    private RenatusVillagers() {
    }

    public static boolean isDoctor(Villager villager) {
        return villager.getVillagerData().getProfession() == DOCTOR.get();
    }

    /** 医者の取引（しゃがんで右クリック）。値段は仮 */
    @SubscribeEvent
    public static void onTrades(VillagerTradesEvent event) {
        if (event.getType() != DOCTOR.get()) {
            return;
        }
        var trades = event.getTrades();
        trades.get(1).add((trader, random) -> new MerchantOffer(new ItemCost(Items.EMERALD, 1), new ItemStack(MedicineItems.BANDAGE.get(), 3), 12, 2, 0.05f));
        trades.get(1).add((trader, random) -> new MerchantOffer(new ItemCost(Items.PAPER, 16), new ItemStack(Items.EMERALD), 16, 2, 0.05f));
        trades.get(2).add((trader, random) -> new MerchantOffer(new ItemCost(Items.EMERALD, 2), new ItemStack(MedicineItems.SPLINT.get(), 2), 12, 5, 0.05f));
        trades.get(2).add((trader, random) -> new MerchantOffer(new ItemCost(Items.EMERALD, 1), new ItemStack(MedicineItems.POULTICE.get(), 2), 12, 5, 0.05f));
        trades.get(3).add((trader, random) -> new MerchantOffer(new ItemCost(Items.HONEY_BOTTLE, 2), new ItemStack(Items.EMERALD), 12, 10, 0.05f));
        trades.get(3).add((trader, random) -> new MerchantOffer(new ItemCost(Items.EMERALD, 3), new ItemStack(MedicineItems.SPIRITS.get(), 2), 12, 10, 0.05f));
        trades.get(4).add((trader, random) -> new MerchantOffer(new ItemCost(Items.EMERALD, 4), new ItemStack(MedicineItems.MORTAR.get()), 6, 15, 0.05f));
        trades.get(5).add((trader, random) -> new MerchantOffer(new ItemCost(Items.EMERALD, 12), new ItemStack(MedicineItems.DIAGNOSIS_LENS.get()), 3, 30, 0.05f));
    }

    public static List<DeferredRegister<?>> registers() {
        return List.of(POI_TYPES, PROFESSIONS);
    }
}
