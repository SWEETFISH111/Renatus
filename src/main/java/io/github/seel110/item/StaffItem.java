package io.github.seel110.item;

import io.github.seel110.RenatusAttributes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.ItemAttributeModifiers;

/**
 * 杖：手に持っている間、魔力・魔素のリジェネ・最大魔素量が上がる。殴る武器としては弱い。
 * 右クリックすると魔術師の熟練度が貯まる（タグ renatus:staves）。
 */
public class StaffItem extends Item {

    private static final ResourceLocation MAGIC_POWER_ID = ResourceLocation.fromNamespaceAndPath("renatus", "staff_magic_power");
    private static final ResourceLocation MANA_REGEN_ID = ResourceLocation.fromNamespaceAndPath("renatus", "staff_mana_regen");
    private static final ResourceLocation MAX_MANA_ID = ResourceLocation.fromNamespaceAndPath("renatus", "staff_max_mana");

    /**
     * @param magicPower 魔力の上乗せ
     * @param manaRegen  魔素のリジェネの上乗せ（1秒あたり）
     * @param maxMana    最大魔素量の上乗せ
     */
    public StaffItem(double magicPower, double manaRegen, double maxMana, Properties properties) {
        super(properties.stacksTo(1).attributes(modifiers(magicPower, manaRegen, maxMana)));
    }

    private static ItemAttributeModifiers modifiers(double magicPower, double manaRegen, double maxMana) {
        ItemAttributeModifiers.Builder builder = ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_ID, 1.0,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED, new AttributeModifier(BASE_ATTACK_SPEED_ID, -2.6,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(RenatusAttributes.MAGIC_POWER, new AttributeModifier(MAGIC_POWER_ID, magicPower,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(RenatusAttributes.MANA_REGEN, new AttributeModifier(MANA_REGEN_ID, manaRegen,
                        AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        if (maxMana > 0) {
            builder.add(RenatusAttributes.MAX_MANA, new AttributeModifier(MAX_MANA_ID, maxMana,
                    AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        }
        return builder.build();
    }
}
