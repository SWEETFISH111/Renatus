package io.github.seel110.combat;

import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.TridentItem;

/**
 * 素手とみなす手か（1.0.133）：何も持っていないか、武器でも道具でもない品（拾った豚肉など）を持っている。
 * 倒した数を数えるときに一度だけ見る。素手の強化（徒手・魔素流しなど）は今までどおり空の手だけ
 */
public final class BareHand {

    private BareHand() {
    }

    public static boolean counts(ItemStack held) {
        if (held.isEmpty()) {
            return true;
        }
        var item = held.getItem();
        if (item instanceof TieredItem || item instanceof ProjectileWeaponItem || item instanceof TridentItem
                || item instanceof ShieldItem || item instanceof io.github.seel110.item.StaffItem) {
            return false;
        }
        // ほかのModの武器も、攻撃力の上乗せがあれば武器とみなす
        return held.getAttributeModifiers().modifiers().stream().noneMatch(e -> e.attribute().is(Attributes.ATTACK_DAMAGE));
    }
}
