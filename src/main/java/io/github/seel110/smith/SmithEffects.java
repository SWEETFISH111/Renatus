package io.github.seel110.smith;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 鍛冶の品の効き目：質と性質によるステータス、退魔・爆ぜよけ・寸法合わせ・揃いの作り、研いだ刃、
 * 壁を一つ越える（極の一振り・不壊の鎧）、使うほど溜まる経験。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SmithEffects {

    private SmithEffects() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "forged_" + path);
    }

    private static void add(ItemAttributeModifierEvent event, Holder<Attribute> attribute, String name, double value,
                            EquipmentSlotGroup slot) {
        if (Math.abs(value) < 1e-6) {
            return;
        }
        event.addModifier(attribute, new AttributeModifier(id(name + "_" + slot.getSerializedName()), value,
                AttributeModifier.Operation.ADD_VALUE), slot);
    }

    /** 質ごとの、持ち主の攻撃力の伸び（粗2%・並5%・良8%・上12%・特16%・極25%） */
    public static final double[] ATTACK_PERCENT = {0.02, 0.05, 0.08, 0.12, 0.16, 0.25};

    /** 素材の性質の、質による伸び（2026-12-31 ちびちゃん：極ならそこそこ強く）。粗・並・良・上・特・極 */
    public static final double[] PROPERTY_MULT = {0.5, 1.0, 1.5, 2.5, 4.0, 6.0};
    /** 属性（刃・守り・火よけ）は耐性と攻撃点の比べに直に効くので、伸びを控えめに（魔道具師の刻印を喰わない） */
    public static final double[] ELEMENT_MULT = {0.5, 1.0, 1.0, 1.5, 2.0, 3.0};

    public static double propertyMult(int quality) {
        return PROPERTY_MULT[Math.max(0, Math.min(PROPERTY_MULT.length - 1, quality))];
    }

    public static double elementMult(int quality) {
        return ELEMENT_MULT[Math.max(0, Math.min(ELEMENT_MULT.length - 1, quality))];
    }

    public static double attackPercent(int quality) {
        return ATTACK_PERCENT[Math.max(0, Math.min(ATTACK_PERCENT.length - 1, quality))];
    }

    @SubscribeEvent
    public static void onModifiers(ItemAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        ForgeData data = stack.get(SmithItems.FORGED.get());
        if (data == null) {
            return;
        }
        boolean awakenedSharp = data.awakened().filter("sharp"::equals).isPresent();
        boolean awakenedSturdy = data.awakened().filter("sturdy"::equals).isPresent();
        boolean familiar = data.awakened().filter("familiar"::equals).isPresent();
        switch (Forging.kind(stack)) {
            case WEAPON -> {
                EquipmentSlotGroup slot = EquipmentSlotGroup.MAINHAND;
                // 質の伸びは割合だけ（ForgedScaling。2026-12-30）。ここは性質や銘の上乗せ
                double pm = propertyMult(data.quality());
                double damage = data.property("keen") * 0.5 * pm
                        + (data.has("masterwork") ? 0.5 : 0) + (awakenedSharp ? 1.0 : 0) + (familiar ? 0.5 : 0);
                add(event, Attributes.ATTACK_DAMAGE, "damage", damage, slot);
                add(event, Attributes.ATTACK_SPEED, "speed", data.property("light") * 0.05 * pm
                        + (data.awakened().filter("gale"::equals).isPresent() ? 0.3 : 0), slot);
                add(event, RenatusAttributes.MAGIC_POWER, "magic", data.property("conductive") * 0.05 * pm, slot);
                if (data.has("beyond")) {
                    add(event, RenatusAttributes.ATTACK_POINTS.get(ResistanceType.PHYSICAL), "point", 4, slot);
                }
                // 段4の素材の性質（2026-12-27）：属性の刃（edge_属性）＝その属性の攻撃点、届く手（reach）
                elementProps(event, data, "edge_", slot, true);
                add(event, Attributes.ENTITY_INTERACTION_RANGE, "reach", data.property("reach") * 0.25 * pm, slot);
            }
            case ARMOR -> {
                EquipmentSlotGroup slot = EquipmentSlotGroup.bySlot(((ArmorItem) stack.getItem()).getEquipmentSlot());
                double armor = (data.has("masterwork") ? 0.5 : 0)
                        + (awakenedSturdy ? 1.0 : 0) + (familiar ? 0.5 : 0);
                add(event, Attributes.ARMOR, "armor", armor, slot);
                double pmA = propertyMult(data.quality());
                add(event, Attributes.ARMOR_TOUGHNESS, "toughness",
                        data.property("hard") * 0.5 * pmA + (data.has("layered") ? 0.5 : 0) + (awakenedSturdy ? 0.5 : 0), slot);
                // 魔素の戻り：導き2の極で 1つ約1（2026-12-31）
                add(event, RenatusAttributes.MANA_REGEN, "mana", data.property("conductive") * 0.08 * pmA, slot);
                add(event, RenatusAttributes.RESISTANCES.get(ResistanceType.FIRE), "fire", data.property("flame_ward") * 0.25 * elementMult(data.quality()), slot);
                if (data.has("beyond")) {
                    add(event, RenatusAttributes.RESISTANCES.get(ResistanceType.PHYSICAL), "physical", 0.5, slot);
                }
                // 段4の素材の性質：属性の守り（ward_属性）＝その属性の耐性、息の長さ（breath）
                elementProps(event, data, "ward_", slot, false);
                add(event, Attributes.OXYGEN_BONUS, "breath", data.property("breath") * 0.5 * pmA, slot);
                // 体力の性質（vigor。2026-12-30）：最大体力 +2×強さ
                add(event, Attributes.MAX_HEALTH, "vigor", data.property("vigor") * 2.0 * pmA, slot);
            }
            default -> {
            }
        }
    }

    /** edge_属性（武器：攻撃点 +0.5×強さ）・ward_属性（防具：耐性 +0.25×強さ。火よけと同じ量） */
    private static void elementProps(ItemAttributeModifierEvent event, ForgeData data, String prefix, EquipmentSlotGroup slot, boolean attack) {
        for (var e : data.properties().entrySet()) {
            if (!e.getKey().startsWith(prefix)) {
                continue;
            }
            String id = e.getKey().substring(prefix.length());
            for (ResistanceType type : ResistanceType.values()) {
                if (!type.getSerializedName().equals(id)) {
                    continue;
                }
                if (attack && type.hasAttackPoint() && RenatusAttributes.ATTACK_POINTS.containsKey(type)) {
                    add(event, RenatusAttributes.ATTACK_POINTS.get(type), "edge_" + id, e.getValue() * 0.5 * elementMult(data.quality()), slot);
                } else if (!attack && RenatusAttributes.RESISTANCES.containsKey(type)) {
                    add(event, RenatusAttributes.RESISTANCES.get(type), "ward_" + id, e.getValue() * 0.25 * elementMult(data.quality()), slot);
                }
            }
        }
    }

    // =====================================================================
    // 壁を一つ越える
    // =====================================================================

    /** 攻撃の壁の上乗せ：極の一振りを利き手に持っていれば物理の壁が1つ上がる */
    public static int weaponWallBonus(LivingEntity entity, ResistanceType type) {
        if (type != ResistanceType.PHYSICAL || entity == null) {
            return 0;
        }
        return Forging.data(entity.getMainHandItem()).filter(d -> d.has("beyond")).isPresent()
                && Forging.kind(entity.getMainHandItem()) == Forging.Kind.WEAPON ? 1 : 0;
    }

    /** 守りの壁の上乗せ：不壊の鎧を2つ以上着ていれば物理の壁が1つ上がる */
    public static int armorWallBonus(LivingEntity entity, ResistanceType type) {
        if (type != ResistanceType.PHYSICAL || entity == null) {
            return 0;
        }
        int count = 0;
        for (ItemStack armor : entity.getArmorSlots()) {
            if (Forging.data(armor).filter(d -> d.has("beyond")).isPresent()) {
                count++;
            }
        }
        return count >= 2 ? 1 : 0;
    }

    // =====================================================================
    // 戦いでの効き目
    // =====================================================================

    /** 攻撃の溜め（重撃・疾風の記録に使う。攻撃の直前に読む） */
    private static final Map<UUID, Float> LAST_CHARGE = new HashMap<>();

    /** 振る前の溜め（攻撃を始めたとき。攻撃の中ではもう0に戻っているので、ここで読む） */
    @SubscribeEvent
    public static void onAttackEntity(net.neoforged.neoforge.event.entity.player.AttackEntityEvent event) {
        LAST_CHARGE.put(event.getEntity().getUUID(), event.getEntity().getAttackStrengthScale(0.5f));
    }

    /** 竜（エンダードラゴンと、竜人の系統） */
    static boolean isDragon(LivingEntity e) {
        if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon) {
            return true;
        }
        return e instanceof Player p && io.github.seel110.race.Dragonkin.isDragonkin(p);
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        float amount = event.getAmount();
        if (event.getSource().getEntity() instanceof LivingEntity attacker && event.getSource().getDirectEntity() == attacker) {
            ItemStack weapon = attacker.getMainHandItem();
            Optional<ForgeData> data = Forging.data(weapon);
            if (data.isPresent() && target.getType().is(EntityTypeTags.UNDEAD)) {
                int pure = data.get().property("pure") + (data.get().awakened().filter("banish"::equals).isPresent() ? 2 : 0);
                amount *= 1 + 0.15f * pure;
            }
            // 砕き（crush）：硬い相手（防具8以上）に強い
            if (data.isPresent() && data.get().property("crush") > 0 && target.getArmorValue() >= 8) {
                amount *= 1 + 0.08f * data.get().property("crush");
            }
            if (data.isPresent()) {
                var aw = data.get().awakened();
                if (aw.filter("dragonslayer"::equals).isPresent() && isDragon(target)) {
                    amount *= 1.5f;
                }
                if (aw.filter("heavy"::equals).isPresent() && attacker instanceof Player p && LAST_CHARGE.getOrDefault(p.getUUID(), 0f) >= 0.95f) {
                    amount += 1.5f;
                }
            }
            // 生きた武具：持ち主でない人が振ると、ほとんど通らない（持ち主より魂の格が上なら無理やり使える）
            if (!LivingWeapons.obeys(attacker, weapon)) {
                amount *= LivingWeapons.REFUSE_FACTOR;
            }
            Integer sharp = weapon.get(SmithItems.SHARPENED.get());
            if (sharp != null && sharp > 0 && !attacker.level().isClientSide()) {
                amount += 1.5f;
                if (sharp <= 1) {
                    weapon.remove(SmithItems.SHARPENED.get());
                } else {
                    weapon.set(SmithItems.SHARPENED.get(), sharp - 1);
                }
            }
        }
        if (target instanceof Player player) {
            float reduce = 0;
            int blast = 0;
            UUID setMaker = null;
            int setPieces = 0;
            boolean mixed = false;
            for (ItemStack armor : player.getArmorSlots()) {
                ForgeData d = armor.get(SmithItems.FORGED.get());
                if (d == null) {
                    mixed = true;
                    continue;
                }
                blast += d.property("blast_ward");
                if (d.fitted().filter(player.getUUID()::equals).isPresent()) {
                    reduce += 0.04f;
                }
                if (d.has("set") && d.makerId().isPresent()) {
                    if (setMaker == null) {
                        setMaker = d.makerId().get();
                    }
                    if (setMaker.equals(d.makerId().get())) {
                        setPieces++;
                    } else {
                        mixed = true;
                    }
                } else {
                    mixed = true;
                }
            }
            if (!mixed && setPieces == 4) {
                reduce += 0.08f;
            }
            if (blast > 0 && event.getSource().is(DamageTypeTags.IS_EXPLOSION)) {
                reduce += Math.min(0.5f, 0.05f * blast);
            }
            amount *= Math.max(0.3f, 1 - reduce);
        }
        if (amount != event.getAmount()) {
            event.setAmount(amount);
        }
    }

    // =====================================================================
    // 経験：使うほど品に溜まる（品の書き換えを減らすため、10ずつまとめて書く）
    // =====================================================================

    private static final class Pending {
        int exp;
        final Map<String, Integer> usage = new HashMap<>();
    }

    private static final Map<UUID, IdentityHashMap<ItemStack, Pending>> PENDING = new HashMap<>();

    public static void record(Player player, ItemStack stack, int exp, String usage) {
        exp = (int) Math.round(exp * (1 + 0.25 * GrowingGear.power(stack, "familiar"))); // 馴染み
        if (player.level().isClientSide() || !stack.has(SmithItems.FORGED.get())) {
            return;
        }
        var map = PENDING.computeIfAbsent(player.getUUID(), k -> new IdentityHashMap<>());
        Pending pending = map.computeIfAbsent(stack, k -> new Pending());
        pending.exp += exp;
        if (usage != null) {
            pending.usage.merge(usage, 1, Integer::sum);
        }
        if (pending.exp >= 10) {
            flush(player, stack, pending);
            map.remove(stack);
        }
    }

    private static void flush(Player player, ItemStack stack, Pending pending) {
        ForgeData data = stack.get(SmithItems.FORGED.get());
        if (data != null && (pending.exp > 0 || !pending.usage.isEmpty())) {
            stack.set(SmithItems.FORGED.get(), data.addUsage(pending.exp, pending.usage));
            GrowingGear.grow(player, stack); // 育つ品（2027-01-02）
        }
    }

    public static void flushAll(Player player) {
        var map = PENDING.remove(player.getUUID());
        if (map != null) {
            map.forEach((stack, pending) -> flush(player, stack, pending));
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % 200 == 0) {
            flushAll(player);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        flushAll(event.getEntity());
    }

    @SubscribeEvent
    public static void onCrit(CriticalHitEvent event) {
        if (event.isCriticalHit()) {
            record(event.getEntity(), event.getEntity().getMainHandItem(), 0, "crit");
        }
    }

    @SubscribeEvent
    public static void onDamage(LivingDamageEvent.Post event) {
        if (event.getNewDamage() <= 0) {
            return;
        }
        if (event.getSource().getEntity() instanceof Player attacker && event.getSource().getDirectEntity() == attacker) {
            ItemStack weapon = attacker.getMainHandItem();
            record(attacker, weapon, 1, "use");
            LivingEntity target = event.getEntity();
            if (isDragon(target)) {
                record(attacker, weapon, 0, "dragon");
            }
            if (attacker.getHealth() <= attacker.getMaxHealth() * 0.5f) {
                record(attacker, weapon, 0, "lowhp");
            }
            float charge = LAST_CHARGE.getOrDefault(attacker.getUUID(), 1f);
            if (charge >= 0.95f && event.getNewDamage() >= 6) {
                record(attacker, weapon, 0, "heavy");
            } else if (charge < 0.7f) {
                record(attacker, weapon, 0, "swift");
            }
            Optional<ForgeData> wd = Forging.data(weapon);
            // 啜り（drain）：与えたダメージの2%×強さを戻す（1回に1まで）
            if (wd.isPresent() && wd.get().property("drain") > 0) {
                attacker.heal(Math.min(1f, event.getNewDamage() * 0.02f * wd.get().property("drain")));
            }
            // 凍え（chill）：当てた相手を少し鈍らせる（1秒×強さ）
            if (wd.isPresent() && wd.get().property("chill") > 0) {
                event.getEntity().addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 20 * wd.get().property("chill"), 0));
            }
            // 吸命：与えたダメージの5%を戻す（1回に1まで）
            if (Forging.data(weapon).flatMap(ForgeData::awakened).filter("lifedrink"::equals).isPresent()) {
                attacker.heal(Math.min(1f, event.getNewDamage() * 0.05f));
            }
        }
        if (event.getEntity() instanceof Player player) {
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                record(player, player.getItemBySlot(slot), 1, "guard");
            }
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof Player killer && event.getEntity().getType().is(EntityTypeTags.UNDEAD)) {
            record(killer, killer.getMainHandItem(), 3, "undead");
        }
    }

    @SubscribeEvent
    public static void onBlock(LivingShieldBlockEvent event) {
        if (event.getBlocked() && event.getEntity() instanceof Player player) {
            record(player, player.getUseItem(), 1, "guard");
        }
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        record(event.getPlayer(), event.getPlayer().getMainHandItem(), 1, "use");
    }
}
