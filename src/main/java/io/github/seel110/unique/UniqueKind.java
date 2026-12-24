package io.github.seel110.unique;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.Renatus;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.List;

/**
 * ユニーク個体になれるモブの種類と、生まれ持つ職業（Data Map の値）。
 *
 * data/renatus/data_maps/entity_type/unique_kind.json
 * <pre>
 * { "values": { "minecraft:zombie": { "jobs": ["renatus:swordsman", "renatus:knight"], "path": "both", "weight": 10 } } }
 * </pre>
 *
 * @param jobs   生まれたときに選ばれる職業の候補（体に合ったもの。ひとつがランダムに選ばれる）
 * @param path   "mimic"（模倣）・"aberrant"（異形）・"both"（生まれたときにどちらか）
 * @param weight 区画に種を置くとき、この種類が選ばれる重み
 * @param nether ネザーに生まれる種類か
 */
public record UniqueKind(List<ResourceLocation> jobs, String path, int weight, boolean nether) {

    public static final Codec<UniqueKind> CODEC = RecordCodecBuilder.create(i -> i.group(
            ResourceLocation.CODEC.listOf().fieldOf("jobs").forGetter(UniqueKind::jobs),
            Codec.STRING.optionalFieldOf("path", "both").forGetter(UniqueKind::path),
            Codec.intRange(0, 1000).optionalFieldOf("weight", 10).forGetter(UniqueKind::weight),
            Codec.BOOL.optionalFieldOf("nether", false).forGetter(UniqueKind::nether)
    ).apply(i, UniqueKind::new));

    public static final DataMapType<EntityType<?>, UniqueKind> KIND = DataMapType
            .builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "unique_kind"), Registries.ENTITY_TYPE, CODEC)
            .build();

    public static UniqueKind of(EntityType<?> type) {
        Holder<EntityType<?>> holder = BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(type);
        return holder.getData(KIND);
    }

    @EventBusSubscriber(modid = Renatus.MODID)
    public static final class Registration {
        private Registration() {
        }

        @SubscribeEvent
        public static void onRegister(RegisterDataMapTypesEvent event) {
            event.register(KIND);
        }
    }
}
