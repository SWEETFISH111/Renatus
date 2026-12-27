package io.github.seel110.death;

import io.github.seel110.Renatus;
import io.github.seel110.medicine.Knowledge;
import io.github.seel110.medicine.MedicineItems;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

public final class DeathItems {

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, Renatus.MODID);

    public static final Supplier<DataComponentType<Knowledge>> KNOWLEDGE_RECORD = MedicineItems.COMPONENTS.registerComponentType(
            "knowledge_record", builder -> builder.persistent(Knowledge.CODEC).networkSynchronized(ByteBufCodecs.fromCodecWithRegistries(Knowledge.CODEC)));

    public static final DeferredItem<NotebookRecordItem> NOTEBOOK_RECORD = Renatus.ITEMS.register("notebook_record",
            () -> new NotebookRecordItem(new Item.Properties().stacksTo(1).fireResistant().rarity(Rarity.EPIC)));

    /** 還魂の灯（1.0.51）：刻印を持たないときに、失った姿を一つ取り戻す儀式の品 */
    public static final DeferredItem<SoulLampItem> SOUL_LAMP = Renatus.ITEMS.register("soul_lamp",
            () -> new SoulLampItem(new Item.Properties().stacksTo(1).fireResistant().rarity(Rarity.EPIC)));

    public static final DeferredHolder<EntityType<?>, EntityType<Remains>> REMAINS = ENTITY_TYPES.register("remains",
            () -> EntityType.Builder.<Remains>of(Remains::new, MobCategory.MISC).sized(1.2f, 0.5f).clientTrackingRange(8)
                    .fireImmune().build("remains"));

    private DeathItems() {
    }

    public static void init() {
    }
}
