package io.github.seel110.growth;

import com.mojang.serialization.Codec;
import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import java.util.Map;

/**
 * モブの種類ごとの耐性・弱点（Data Map：data/renatus/data_maps/entity_type/resistances.json）と、
 * 攻撃点（data/renatus/data_maps/entity_type/attack_points.json）。
 *
 * <pre>
 * { "values": { "minecraft:zombie": { "holy": -2, "spirit": 1, "poison": 2 } } }
 * </pre>
 *
 * モブがワールドに入るたびに付け直すので、JSONを変えれば既にいるモブにも次の読み込みで反映される。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MobResistances {

    public static final ResourceLocation MODIFIER_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "mob_base");

    /** モブの種類ごとの攻撃点（data/renatus/data_maps/entity_type/attack_points.json）。形は耐性と同じ */
    public static final DataMapType<net.minecraft.world.entity.EntityType<?>, Map<ResistanceType, Integer>> MOB_ATTACK_POINTS =
            DataMapType.builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "attack_points"), Registries.ENTITY_TYPE,
                    Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(0, 10))).build();

    public static final DataMapType<net.minecraft.world.entity.EntityType<?>, Map<ResistanceType, Integer>> MOB_RESISTANCES =
            DataMapType.builder(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "resistances"), Registries.ENTITY_TYPE,
                    Codec.unboundedMap(ResistanceType.CODEC, Codec.intRange(-3, 10))).build();

    private MobResistances() {
    }

    @SubscribeEvent
    public static void onRegisterDataMaps(RegisterDataMapTypesEvent event) {
        event.register(MOB_RESISTANCES);
        event.register(MOB_ATTACK_POINTS);
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof LivingEntity living) || living instanceof Player) {
            return;
        }
        var holder = BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(living.getType());
        apply(living, holder.getData(MOB_RESISTANCES), RenatusAttributes.RESISTANCES);
        apply(living, holder.getData(MOB_ATTACK_POINTS), RenatusAttributes.ATTACK_POINTS);
    }

    private static void apply(LivingEntity living, Map<ResistanceType, Integer> resistances,
                              Map<ResistanceType, net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.ai.attributes.Attribute,
                                      net.minecraft.world.entity.ai.attributes.Attribute>> attributes) {
        for (Map.Entry<ResistanceType, net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.entity.ai.attributes.Attribute,
                net.minecraft.world.entity.ai.attributes.Attribute>> entry : attributes.entrySet()) {
            AttributeInstance instance = living.getAttribute(entry.getValue());
            if (instance == null) {
                continue;
            }
            instance.removeModifier(MODIFIER_ID);
            int tier = resistances == null ? 0 : resistances.getOrDefault(entry.getKey(), 0);
            if (tier != 0) {
                instance.addTransientModifier(new AttributeModifier(MODIFIER_ID, tier, AttributeModifier.Operation.ADD_VALUE));
            }
        }
    }
}
