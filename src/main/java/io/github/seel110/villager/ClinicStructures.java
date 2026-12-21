package io.github.seel110.villager;

import com.mojang.datafixers.util.Pair;
import io.github.seel110.Renatus;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorList;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 村に診療所を建てる。平原・砂漠・サバンナ・タイガ・雪原の村の「家」の候補に、診療所（data/renatus/structure/village/〇〇/clinic.nbt）を足す。
 * 診療所には調合台とベッドがあり、村人が1人わく（その村人が医者になる）。
 * 形はバニラの平原の小さな家を元に、白い壁と緑の十字で診療所らしくしたもの（Claudeのたたき台。ゲームの中で見てもらって直す）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ClinicStructures {

    /** 出やすさ（バニラの平原の家は全部で87。図書館が5、普通の家が2） */
    private static final int WEIGHT = 6;
    private static final String[] BIOMES = {"plains", "desert", "savanna", "taiga", "snowy"};

    private ClinicStructures() {
    }

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        var access = event.getServer().registryAccess();
        Registry<StructureTemplatePool> pools = access.registryOrThrow(Registries.TEMPLATE_POOL);
        Registry<StructureProcessorList> processors = access.registryOrThrow(Registries.PROCESSOR_LIST);
        Holder<StructureProcessorList> empty = processors.getHolderOrThrow(ResourceKey.create(Registries.PROCESSOR_LIST,
                ResourceLocation.withDefaultNamespace("empty")));
        for (String biome : BIOMES) {
            ResourceLocation poolId = ResourceLocation.withDefaultNamespace("village/" + biome + "/houses");
            StructureTemplatePool pool = pools.get(poolId);
            if (pool == null) {
                continue;
            }
            StructurePoolElement element = StructurePoolElement.legacy(Renatus.MODID + ":village/" + biome + "/clinic", empty)
                    .apply(StructureTemplatePool.Projection.RIGID);
            add(pool, element, WEIGHT);
        }
    }

    @SuppressWarnings("unchecked")
    private static void add(StructureTemplatePool pool, StructurePoolElement element, int weight) {
        try {
            Field templates = StructureTemplatePool.class.getDeclaredField("templates");
            templates.setAccessible(true);
            ObjectArrayList<StructurePoolElement> list = (ObjectArrayList<StructurePoolElement>) templates.get(pool);
            for (int i = 0; i < weight; i++) {
                list.add(element);
            }
            Field raw = StructureTemplatePool.class.getDeclaredField("rawTemplates");
            raw.setAccessible(true);
            List<Pair<StructurePoolElement, Integer>> rawList = new ArrayList<>((List<Pair<StructurePoolElement, Integer>>) raw.get(pool));
            rawList.add(Pair.of(element, weight));
            raw.set(pool, rawList);
        } catch (ReflectiveOperationException e) {
            Renatus.LOGGER.error("診療所を村に足せませんでした", e);
        }
    }
}
