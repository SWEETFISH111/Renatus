package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.item.StaffItem;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * 杖の魔法の倍率（2026-12-27 ちびちゃん：杖の役割を太く。ほかの仕組みと掛け算になるので控えめに）。
 * - 杖を手に持っているあいだ、自分の魔法のダメージ ×（質で 並1.1・良1.2・上1.3・特1.4・極1.5。粗1.05。打っていない杖は並と同じ1.1）
 * - 目覚め「魔通し」：さらに +0.1
 * - 素材の属性が魔法と同じなら +0.05×その強さ（いまは火の守り＝火だけ。段4の属性の素材が入ったら増やす）
 * - 詠唱が少し速い（×0.9。極は×0.85）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class StaffPower {

    private StaffPower() {
    }

    /** 手に持っている杖（利き手を先に） */
    public static ItemStack staff(LivingEntity entity) {
        if (entity.getMainHandItem().getItem() instanceof StaffItem) {
            return entity.getMainHandItem();
        }
        if (entity.getOffhandItem().getItem() instanceof StaffItem) {
            return entity.getOffhandItem();
        }
        return ItemStack.EMPTY;
    }

    public static double multiplier(LivingEntity caster, String element) {
        ItemStack staff = staff(caster);
        if (staff.isEmpty() || staff.getItem() instanceof StaffItem) {
            return 1.0; // 2026-12-31：杖の固定の倍率はやめた（魔力を割合で伸ばす。item/StaffMemory）
        }
        var data = Forging.data(staff);
        double m = data.map(d -> d.quality() <= 0 ? 1.05 : 1.0 + 0.1 * Math.min(5, d.quality())).orElse(1.1);
        if (data.flatMap(ForgeData::awakened).filter("magic"::equals).isPresent()) {
            m += 0.1;
        }
        if (element != null && data.isPresent()) {
            // 素材の属性：火よけ（火）・その属性の刃（edge_属性）・その属性よけ（ward_属性）の高いもの
            int aff = Math.max(data.get().property("edge_" + element), data.get().property("ward_" + element));
            if ("fire".equals(element)) {
                aff = Math.max(aff, data.get().property("flame_ward"));
            }
            m += 0.05 * aff;
        }
        return m;
    }

    public static double castFactor(LivingEntity caster) {
        double cloth = GearEffects.castFactor(caster); // 錬成布の衣の揃い ×0.9
        ItemStack staff = staff(caster);
        if (staff.isEmpty()) {
            return cloth;
        }
        return cloth * (io.github.seel110.item.StaffMemory.grade(staff) >= 5 ? 0.85 : 0.9);
    }

    /** 魔法の属性（ダメージの種類の id の「〇〇_magic」の〇〇） */
    static String element(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> {
            String p = k.location().getPath();
            return p.endsWith("_magic") ? p.substring(0, p.length() - 6) : null;
        }).orElse(null);
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!(event.getSource().getEntity() instanceof Player caster) || !io.github.seel110.magic.Aim.isMagic(event.getSource())) {
            return;
        }
        double m = multiplier(caster, element(event.getSource()));
        if (m != 1.0) {
            event.setAmount((float) (event.getAmount() * m));
        }
    }
}
