package io.github.seel110.item;

import io.github.seel110.RenatusAttributes;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.component.ItemAttributeModifiers;

/**
 * ナイフ：剣より軽くて速い、狩人の武器。攻撃が当たると狩人の熟練度が貯まる（タグ renatus:knives）。
 * 物理の攻撃点を持つ（持っている間だけ。壁を越えることはない）。
 */
public class KnifeItem extends SwordItem {

    static final ResourceLocation ATTACK_POINT_ID = ResourceLocation.fromNamespaceAndPath("renatus", "weapon_attack_point");

    /**
     * @param damage       攻撃力の上乗せ（素手の1に足す）
     * @param speed        攻撃速度（バニラの剣は1.6。ナイフは速い）
     * @param attackPoint  物理の攻撃点の上乗せ
     */
    public KnifeItem(Tier tier, double damage, double speed, double attackPoint, Properties properties) {
        super(tier, properties.attributes(modifiers(damage, speed, attackPoint)));
    }

    private static ItemAttributeModifiers modifiers(double damage, double speed, double attackPoint) {
        return ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_ID, damage,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED, new AttributeModifier(BASE_ATTACK_SPEED_ID, speed - 4.0,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(RenatusAttributes.ATTACK_POINTS.get(ResistanceType.PHYSICAL), new AttributeModifier(ATTACK_POINT_ID,
                        attackPoint, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .build();
    }
}
