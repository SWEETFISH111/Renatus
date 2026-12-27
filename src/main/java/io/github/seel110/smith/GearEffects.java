package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.Holder;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 武器の種類・盾・防具の揃いの効き目（2026-12-27。数値はClaudeの仮）。
 * - 合う職業：その職業のマスを1つでも持つ人が、その種類の武器を持つと、与えるダメージ（技能も）×1.1
 * - 槍：走っている・乗っているときの一撃×1.5（突進）。届く+1.5
 * - 大剣：当てた相手の周り2.5の敵にも40%
 * - 短剣：背後からの一撃×1.5
 * - 刀：溜めきった一撃は25%で会心
 * - 戦鎚：硬い相手（防具8以上）・骨の体に×1.3
 * - 鎖鎌・鉄扇：舞っているあいだ、当てると熱気+3
 * - 大盾：構えていると、周り3ブロックの仲間（自分以外）の受けるダメージ×0.7
 * - 弓：鍛冶師が打った弓の矢は、鋭さ×0.5の上乗せ、凍えも乗る
 * - 防具の揃い（4つ）：革＝動きの速さ+5%・足音が小さい／錬成布＝魔素の戻り+0.5・詠唱×0.9／鎖＝切る・突く（近接と矢）×0.9／
 *   板金＝守り+4・吹き飛ばされにくさ+0.3／鱗＝素材の属性よけが倍
 * - 重さ：板金は1つにつき動きの速さ−4%、鎖は−1.5%（揃いでなくても）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GearEffects {

    public static final double JOB_BONUS = 1.1;

    private static final ThreadLocal<Boolean> SWEEPING = ThreadLocal.withInitial(() -> false);

    private GearEffects() {
    }

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "gear_" + name);
    }

    /** 揃いの数（頭・胸・脚・足） */
    public static Map<GearTypes.Set, Integer> sets(LivingEntity entity) {
        Map<GearTypes.Set, Integer> map = new EnumMap<>(GearTypes.Set.class);
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            GearTypes.Set s = GearTypes.set(entity.getItemBySlot(slot));
            if (s != null) {
                map.merge(s, 1, Integer::sum);
            }
        }
        return map;
    }

    public static boolean fullSet(LivingEntity entity, GearTypes.Set set) {
        return sets(entity).getOrDefault(set, 0) >= 4;
    }

    /** 静けさの上乗せ（革の揃い） */
    public static int quietBonus(LivingEntity entity) {
        return fullSet(entity, GearTypes.Set.LEATHER) ? 1 : 0;
    }

    /** 詠唱の速さ（錬成布の揃い） */
    public static double castFactor(LivingEntity entity) {
        return fullSet(entity, GearTypes.Set.CLOTH) ? 0.9 : 1.0;
    }

    /** 重さ：板金・鎖は品そのものに速さの下げを持たせる */
    @SubscribeEvent
    public static void onModifiers(ItemAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        GearTypes.Set set = GearTypes.set(stack);
        if (set == null || !(stack.getItem() instanceof ArmorItem armor)) {
            return;
        }
        double slow = switch (set) {
            case PLATE -> -0.04;
            case CHAIN -> -0.015;
            default -> 0;
        };
        if (slow != 0) {
            EquipmentSlotGroup slot = EquipmentSlotGroup.bySlot(armor.getEquipmentSlot());
            event.addModifier(Attributes.MOVEMENT_SPEED, new AttributeModifier(id("weight_" + slot.getSerializedName()), slow,
                    AttributeModifier.Operation.ADD_MULTIPLIED_BASE), slot);
        }
    }

    private static void setModifier(LivingEntity e, Holder<Attribute> attr, String name, double value, AttributeModifier.Operation op) {
        AttributeInstance inst = e.getAttribute(attr);
        if (inst == null) {
            return;
        }
        ResourceLocation rid = id(name);
        AttributeModifier old = inst.getModifier(rid);
        if (value == 0) {
            if (old != null) {
                inst.removeModifier(rid);
            }
            return;
        }
        if (old != null && old.amount() == value) {
            return;
        }
        inst.removeModifier(rid);
        inst.addTransientModifier(new AttributeModifier(rid, value, op));
    }

    /** 揃いの効き目（1秒ごと） */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 3) {
            return;
        }
        Map<GearTypes.Set, Integer> sets = sets(player);
        boolean leather = sets.getOrDefault(GearTypes.Set.LEATHER, 0) >= 4;
        boolean cloth = sets.getOrDefault(GearTypes.Set.CLOTH, 0) >= 4;
        boolean plate = sets.getOrDefault(GearTypes.Set.PLATE, 0) >= 4;
        boolean scale = sets.getOrDefault(GearTypes.Set.SCALE, 0) >= 4;
        setModifier(player, Attributes.MOVEMENT_SPEED, "set_leather", leather ? 0.05 : 0, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        setModifier(player, RenatusAttributes.MANA_REGEN, "set_cloth", cloth ? 0.5 : 0, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.ARMOR, "set_plate", plate ? 4 : 0, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.KNOCKBACK_RESISTANCE, "set_plate_kb", plate ? 0.3 : 0, AttributeModifier.Operation.ADD_VALUE);
        // 鱗：素材の属性よけ（ward_〇〇）を、揃いでもう一度
        Map<ResistanceType, Integer> wards = new EnumMap<>(ResistanceType.class);
        if (scale) {
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                Forging.data(player.getItemBySlot(slot)).ifPresent(d -> d.properties().forEach((k, v) -> {
                    String t = k.startsWith("ward_") ? k.substring(5) : "flame_ward".equals(k) ? "fire" : null;
                    if (t != null) {
                        for (ResistanceType rt : ResistanceType.values()) {
                            if (rt.getSerializedName().equals(t)) {
                                wards.merge(rt, v, Integer::sum);
                            }
                        }
                    }
                }));
            }
        }
        for (ResistanceType rt : ResistanceType.values()) {
            if (RenatusAttributes.RESISTANCES.containsKey(rt)) {
                setModifier(player, RenatusAttributes.RESISTANCES.get(rt), "set_scale_" + rt.getSerializedName(),
                        wards.getOrDefault(rt, 0) * 0.25, AttributeModifier.Operation.ADD_VALUE);
            }
        }
    }

    /** その種類の武器に合う職業か（その職業のマスを1つでも持つ） */
    public static boolean matches(LivingEntity e, List<ResourceLocation> jobs) {
        if (!(e instanceof Player) || !e.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)) {
            return false;
        }
        var soul = Profiles.get(e).soul();
        for (ResourceLocation job : jobs) {
            if (!soul.learnedIn(job).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static List<ResourceLocation> jobsOf(ItemStack weapon) {
        GearTypes.Weapon w = GearTypes.weapon(weapon);
        if (w != null) {
            return w.jobs;
        }
        if (weapon.getItem() instanceof BowItem) {
            return List.of(io.github.seel110.tree.Perks.HUNTER);
        }
        if (weapon.getItem() instanceof io.github.seel110.item.StaffItem) {
            return List.of(io.github.seel110.tree.Perks.MAGE, io.github.seel110.tree.Perks.PRIEST);
        }
        if (GearTypes.shield(weapon) != null) {
            return List.of(io.github.seel110.tree.Perks.KNIGHT);
        }
        return List.of();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        float amount = event.getAmount();
        var source = event.getSource();
        if (source.getEntity() instanceof LivingEntity attacker && attacker != target) {
            ItemStack weapon = attacker.getMainHandItem();
            List<ResourceLocation> jobs = jobsOf(weapon);
            if (!jobs.isEmpty() && matches(attacker, jobs)) {
                amount *= (float) JOB_BONUS;
            }
            boolean melee = source.getDirectEntity() == attacker;
            GearTypes.Weapon w = GearTypes.weapon(weapon);
            if (melee && w != null && !SWEEPING.get()) {
                switch (w) {
                    case SPEAR -> {
                        if (attacker.isSprinting() || attacker.isPassenger()) {
                            amount *= 1.5f;
                        }
                    }
                    case DAGGER -> {
                        Vec3 look = target.getViewVector(1f).multiply(1, 0, 1).normalize();
                        Vec3 toAttacker = attacker.position().subtract(target.position()).multiply(1, 0, 1).normalize();
                        if (look.dot(toAttacker) < -0.3) {
                            amount *= 1.5f;
                        }
                    }
                    case WARHAMMER -> {
                        if (target.getArmorValue() >= 8 || target.getType().is(EntityTypeTags.SKELETONS)) {
                            amount *= 1.3f;
                        }
                    }
                    case GREATSWORD -> sweep(attacker, target, amount * 0.4f, source);
                    case CHAIN_SICKLE, WAR_FAN -> {
                        if (attacker instanceof Player p && io.github.seel110.dance.Dances.isDancing(p)) {
                            io.github.seel110.dance.Dances.addHeat(p, 3);
                        }
                    }
                    default -> {
                    }
                }
            }
            // 鍛冶師の弓の矢
            if (source.getDirectEntity() instanceof AbstractArrow arrow && attacker.getMainHandItem().getItem() instanceof BowItem) {
                Forging.data(attacker.getMainHandItem()).ifPresent(d -> {
                    if (d.property("chill") > 0) {
                        target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 20 * d.property("chill"), 0));
                    }
                });
                amount += 0.5f * Forging.data(attacker.getMainHandItem()).map(d -> d.property("keen")).orElse(0);
            }
        }
        // 鎖帷子の揃い：近接と矢
        if ((source.getDirectEntity() instanceof LivingEntity || source.getDirectEntity() instanceof AbstractArrow)
                && fullSet(target, GearTypes.Set.CHAIN)) {
            amount *= 0.9f;
        }
        // 大盾：構えている仲間がそばにいる
        if (target instanceof Player tp) {
            for (Player other : tp.level().players()) {
                if (other != tp && other.isBlocking() && "large".equals(GearTypes.shield(other.getUseItem()))
                        && other.distanceToSqr(tp) <= 9 && io.github.seel110.party.Party.sameParty(other.getUUID(), tp.getUUID())) {
                    amount *= 0.7f;
                    break;
                }
            }
        }
        if (amount != event.getAmount()) {
            event.setAmount(amount);
        }
    }

    private static void sweep(LivingEntity attacker, LivingEntity target, float amount, net.minecraft.world.damagesource.DamageSource source) {
        if (amount <= 0) {
            return;
        }
        SWEEPING.set(true);
        try {
            for (LivingEntity other : target.level().getEntitiesOfClass(LivingEntity.class, target.getBoundingBox().inflate(2.5))) {
                if (other == attacker || other == target || !other.isAlive()) {
                    continue;
                }
                if (other instanceof Player op && attacker instanceof Player ap && io.github.seel110.party.Party.sameParty(op.getUUID(), ap.getUUID())) {
                    continue;
                }
                if (other instanceof net.minecraft.world.entity.TamableAnimal t && t.isOwnedBy(attacker)) {
                    continue;
                }
                other.hurt(source, amount);
            }
        } finally {
            SWEEPING.set(false);
        }
    }

    /** 刀：溜めきった一撃は25%で会心 */
    @SubscribeEvent
    public static void onCrit(CriticalHitEvent event) {
        if (!event.isCriticalHit() && GearTypes.weapon(event.getEntity().getMainHandItem()) == GearTypes.Weapon.KATANA
                && event.getEntity().getAttackStrengthScale(0.5f) >= 0.9f && event.getEntity().getRandom().nextFloat() < 0.25f) {
            event.setCriticalHit(true);
        }
    }
}
