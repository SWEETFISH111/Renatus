package io.github.seel110.smith;

import io.github.seel110.Renatus;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 鍛冶師の品の割合の伸び（2026-12-30 ちびちゃん）。
 * 本人の能力も含めた合計に質の割合を掛ける。ただし伸びる量は、品のグレード（素材）ごとの上限まで。
 * - 武器：攻撃力 × 質の割合
 * - 防具1つ：守り × 質の割合÷4、最大体力 × 質の割合÷4
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ForgedScaling {

    /** グレード：0 革・石・金・銅、1 鉄・鎖、2 ダイヤ、3 ネザライト、4 段5 */
    public static final double[] ATTACK_CAP = {4, 10, 20, 35, 60};
    public static final double[] ARMOR_CAP = {1, 3, 6, 10, 15};
    public static final double[] HEALTH_CAP = {4, 10, 20, 35, 60};

    public static final ResourceLocation ATTACK_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "forged_scaling_attack");
    public static final ResourceLocation ARMOR_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "forged_scaling_armor");
    public static final ResourceLocation HEALTH_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "forged_scaling_health");

    private ForgedScaling() {
    }

    public static boolean isScaling(ResourceLocation id) {
        return id.equals(ATTACK_ID) || id.equals(ARMOR_ID) || id.equals(HEALTH_ID);
    }

    public static int grade(net.minecraft.core.RegistryAccess access, ItemStack stack) {
        if (ForgeMaterial.ofGear(access, stack).map(ForgeMaterial::tier).orElse(1) >= 5) {
            return 4;
        }
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (path.contains("netherite")) {
            return 3;
        }
        if (path.contains("diamond") || path.startsWith("scale_")) {
            return 2;
        }
        if (path.contains("iron") || path.contains("chain")) {
            return 1;
        }
        return 0;
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 10 != 3) {
            return;
        }
        var access = player.registryAccess();
        double attackPct = 0;
        double attackCap = 0;
        ItemStack main = player.getMainHandItem();
        var weapon = Forging.data(main);
        if (weapon.isPresent() && Forging.kind(main) == Forging.Kind.WEAPON) {
            attackPct = SmithEffects.attackPercent(weapon.get().quality());
            attackCap = ATTACK_CAP[grade(access, main)];
        }
        // 防具は1つずつ上限があるので、それぞれの伸びを足す
        double armorBonus = 0;
        double healthBonus = 0;
        AttributeInstance armor = player.getAttribute(Attributes.ARMOR);
        AttributeInstance health = player.getAttribute(Attributes.MAX_HEALTH);
        double armorTotal = armor == null ? 0 : without(armor, ARMOR_ID);
        double healthTotal = health == null ? 0 : without(health, HEALTH_ID);
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack piece = player.getItemBySlot(slot);
            var data = Forging.data(piece);
            if (data.isEmpty() || Forging.kind(piece) != Forging.Kind.ARMOR) {
                continue;
            }
            double pct = SmithEffects.attackPercent(data.get().quality()) / 4;
            int g = grade(access, piece);
            armorBonus += Math.min(armorTotal * pct, ARMOR_CAP[g]);
            healthBonus += Math.min(healthTotal * pct, HEALTH_CAP[g]);
        }
        AttributeInstance attack = player.getAttribute(Attributes.ATTACK_DAMAGE);
        double attackBonus = attack == null ? 0 : Math.min(without(attack, ATTACK_ID) * attackPct, attackCap);
        set(attack, ATTACK_ID, attackBonus);
        set(armor, ARMOR_ID, armorBonus);
        float ratio = player.getHealth() / Math.max(1, player.getMaxHealth());
        boolean changed = set(health, HEALTH_ID, healthBonus);
        if (changed && healthBonus > 0 && ratio >= 0.999f) {
            player.setHealth(player.getMaxHealth());
        }
    }

    /** その伸びを除いた合計 */
    private static double without(AttributeInstance instance, ResourceLocation id) {
        AttributeModifier own = instance.getModifier(id);
        double value = instance.getValue();
        return own == null ? value : value - own.amount();
    }

    private static boolean set(AttributeInstance instance, ResourceLocation id, double amount) {
        if (instance == null) {
            return false;
        }
        AttributeModifier old = instance.getModifier(id);
        if (old != null && Math.abs(old.amount() - amount) < 0.01) {
            return false;
        }
        if (old != null) {
            instance.removeModifier(id);
        }
        if (amount > 0.001) {
            instance.addTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_VALUE));
        }
        return true;
    }

    static Holder<Attribute> unused() {
        return Attributes.ARMOR;
    }
}
