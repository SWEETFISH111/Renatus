package io.github.seel110.artifice;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Equipable;

/** 頭にかぶる魔道具（夜目の眼鏡）。かぶっているあいだだけ効く */
public class WearableDeviceItem extends DeviceItem implements Equipable {

    public WearableDeviceItem(Properties properties, Kind kind) {
        super(properties, kind);
    }

    @Override
    public EquipmentSlot getEquipmentSlot() {
        return EquipmentSlot.HEAD;
    }
}
