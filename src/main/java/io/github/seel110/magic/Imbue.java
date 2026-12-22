package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 付与（整×深）の仕組み：武器への付与・守りへの付与・化身と、預け。
 *
 * - 武器への付与：手に持った武器に属性を宿す（武器に書き込むので、持ち替えても武器に残る）。その武器で殴ると属性が乗る
 * - **付与したら、その属性の攻撃点を持つ**（ちびちゃんの決定）。武器に宿せばその武器を持っているあいだ、化身なら自分の攻撃すべてに。
 *   攻撃点は2から（深い宿しで+1。壁は普段どおり3まで）
 * - 守りへの付与：体に属性の守りを宿す。その属性の耐性が上がり、殴られたときに属性の反応がある
 * - 二重の宿し：1つの武器や体に2つまで。**2つの効果が並んで出るだけ**で、派生属性にはならない（ちびちゃんの線引き）
 * - 預け（付与の芯）：付与しているあいだ、付与した人の最大魔素が預けた分だけ減る。切れると戻る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Imbue {

    private static final String WEAPON_KEY = "renatus_imbue";
    private static final ResourceLocation ATTACK_POINT = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "imbue");
    private static final ResourceLocation RESIST = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "imbue_guard");
    private static final ResourceLocation DEPOSIT = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "deposit");

    private record Guard(MagicElement element, long until, double power) {
    }

    private record Deposit(double amount, long until) {
    }

    private record Avatar(MagicElement element, long until, double power) {
    }

    private static final Map<UUID, List<Guard>> GUARDS = new HashMap<>();
    private static final Map<UUID, List<Deposit>> DEPOSITS = new HashMap<>();
    private static final Map<UUID, Avatar> AVATARS = new HashMap<>();

    private Imbue() {
    }

    private static long now(Entity entity) {
        return entity.level().getGameTime();
    }

    public static int maxStack(ServerPlayer caster) {
        return Perks.mage(caster, "double_imbue") ? 2 : 1;
    }

    public static int attackPoint(ServerPlayer caster) {
        return 2 + (Perks.mage(caster, "deep_imbue") ? 1 : 0);
    }

    /** 付与が続く時間（遠い手で延びる） */
    public static int duration(ServerPlayer caster) {
        return Perks.mage(caster, "far_hand") ? 1800 : 1200;
    }

    /** 付与で預ける魔素（馴染む魔素で少なくなる） */
    public static double depositAmount(ServerPlayer caster) {
        return Perks.mage(caster, "familiar_mana") ? 10 : 15;
    }

    /** 効き目の強さ（深い宿しで強くなる） */
    private static double strength(ServerPlayer caster) {
        return io.github.seel110.skill.Skill.magicPower(caster) * (Perks.mage(caster, "deep_imbue") ? 1.3 : 1.0)
                * io.github.seel110.skill.SkillActions.currentMultiplier(caster);
    }

    // ===== 預け =====

    public static void deposit(ServerPlayer caster, int ticks) {
        DEPOSITS.computeIfAbsent(caster.getUUID(), k -> new ArrayList<>()).add(new Deposit(depositAmount(caster), now(caster) + ticks));
        updateDeposit(caster);
    }

    private static void updateDeposit(ServerPlayer caster) {
        List<Deposit> list = DEPOSITS.get(caster.getUUID());
        long now = now(caster);
        double total = 0;
        if (list != null) {
            list.removeIf(d -> d.until() <= now);
            for (Deposit d : list) {
                total += d.amount();
            }
            if (list.isEmpty()) {
                DEPOSITS.remove(caster.getUUID());
            }
        }
        AttributeInstance max = caster.getAttribute(RenatusAttributes.MAX_MANA);
        if (max != null) {
            AttributeModifier current = max.getModifier(DEPOSIT);
            double before = current == null ? 0 : -current.amount();
            if (Math.abs(before - total) > 1.0E-6) {
                max.removeModifier(DEPOSIT);
                if (total > 0) {
                    max.addTransientModifier(new AttributeModifier(DEPOSIT, -total, AttributeModifier.Operation.ADD_VALUE));
                }
                if (Mana.current(caster) > Mana.max(caster)) {
                    Mana.set(caster, Mana.max(caster));
                }
                CorePayloads.send(caster, "deposit", list == null ? 0 : list.size(), 0);
            }
        }
    }

    // ===== 武器への付与 =====

    private static ListTag weaponList(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return new ListTag();
        }
        CompoundTag tag = data.copyTag();
        return tag.getList(WEAPON_KEY, Tag.TAG_COMPOUND);
    }

    /** 武器に属性を宿す。重ねられる数を越えたら古いものと入れ替わる */
    public static boolean imbueWeapon(ServerPlayer caster, LivingEntity holder, MagicElement element) {
        ItemStack stack = holder.getMainHandItem();
        if (stack.isEmpty()) {
            caster.displayClientMessage(Component.literal("手に何も持っていません"), true);
            return false;
        }
        long now = now(holder);
        int ticks = duration(caster);
        ListTag old = weaponList(stack);
        ListTag list = new ListTag();
        for (Tag t : old) {
            CompoundTag c = (CompoundTag) t;
            if (c.getLong("until") > now && !c.getString("element").equals(element.id)) {
                list.add(c);
            }
        }
        while (list.size() >= maxStack(caster)) {
            list.remove(0);
        }
        CompoundTag entry = new CompoundTag();
        entry.putString("element", element.id);
        entry.putLong("until", now + ticks);
        entry.putDouble("power", strength(caster));
        entry.putInt("point", attackPoint(caster));
        list.add(entry);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.put(WEAPON_KEY, list));
        deposit(caster, ticks);
        return true;
    }

    private record WeaponImbue(MagicElement element, double power, int point) {
    }

    private static List<WeaponImbue> activeWeapon(LivingEntity holder) {
        ItemStack stack = holder.getMainHandItem();
        List<WeaponImbue> result = new ArrayList<>();
        if (stack.isEmpty()) {
            return result;
        }
        long now = now(holder);
        for (Tag t : weaponList(stack)) {
            CompoundTag c = (CompoundTag) t;
            if (c.getLong("until") > now) {
                MagicElement.byId(c.getString("element")).ifPresent(e -> result.add(new WeaponImbue(e, c.getDouble("power"), c.getInt("point"))));
            }
        }
        return result;
    }

    // ===== 守りへの付与 =====

    public static void imbueGuard(ServerPlayer caster, LivingEntity target, MagicElement element) {
        List<Guard> list = GUARDS.computeIfAbsent(target.getUUID(), k -> new ArrayList<>());
        long now = now(target);
        list.removeIf(g -> g.until() <= now || g.element() == element);
        while (list.size() >= maxStack(caster)) {
            list.remove(0);
        }
        int ticks = duration(caster);
        list.add(new Guard(element, now + ticks, strength(caster)));
        deposit(caster, ticks);
        updateGuard(target);
    }

    private static void updateGuard(LivingEntity target) {
        List<Guard> list = GUARDS.getOrDefault(target.getUUID(), List.of());
        long now = now(target);
        Map<io.github.seel110.resistance.ResistanceType, Integer> bonus = new HashMap<>();
        for (Guard g : list) {
            if (g.until() > now) {
                bonus.merge(g.element().resistance, 1, Integer::sum);
            }
        }
        Avatar avatar = AVATARS.get(target.getUUID());
        if (avatar != null && avatar.until() > now) {
            bonus.merge(avatar.element().resistance, 2, Integer::sum);
        }
        for (var entry : RenatusAttributes.RESISTANCES.entrySet()) {
            AttributeInstance instance = target.getAttribute(entry.getValue());
            if (instance == null) {
                continue;
            }
            int value = bonus.getOrDefault(entry.getKey(), 0);
            AttributeModifier current = instance.getModifier(RESIST);
            if ((current == null ? 0 : (int) current.amount()) != value) {
                instance.removeModifier(RESIST);
                if (value > 0) {
                    instance.addTransientModifier(new AttributeModifier(RESIST, value, AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }
    }

    // ===== 化身 =====

    public static void avatar(ServerPlayer player, MagicElement element, int ticks) {
        AVATARS.put(player.getUUID(), new Avatar(element, now(player) + ticks, strength(player)));
        updateGuard(player);
        player.sendSystemMessage(Component.literal("《" + element.label + "の化身となった》").withColor(element.color));
    }

    /** 化身のあいだの属性 */
    public static Optional<MagicElement> avatarElement(LivingEntity entity) {
        Avatar avatar = AVATARS.get(entity.getUUID());
        if (avatar == null || entity.level().getGameTime() >= avatar.until()) {
            return Optional.empty();
        }
        return Optional.of(avatar.element());
    }

    // ===== 当たったとき・受けたとき =====

    /** 宿した武器・化身で殴ると、属性が乗る */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer attacker) || !event.getSource().is(DamageTypes.PLAYER_ATTACK)
                || event.getNewDamage() <= 0) {
            return;
        }
        LivingEntity target = event.getEntity();
        for (WeaponImbue imbue : activeWeapon(attacker)) {
            MagicEffects.strike(attacker, target, imbue.element(), (float) (1.5 * imbue.power()), MagicEffects.Form.IMBUE);
        }
        Avatar avatar = AVATARS.get(attacker.getUUID());
        if (avatar != null && now(attacker) < avatar.until()) {
            MagicEffects.strike(attacker, target, avatar.element(), (float) (2.0 * avatar.power()), MagicEffects.Form.IMBUE);
        }
    }

    /** 守りへの付与の、属性ごとの反応 */
    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        List<Guard> list = GUARDS.get(target.getUUID());
        if (list == null || target.level().isClientSide()) {
            return;
        }
        long now = now(target);
        Entity attacker = event.getSource().getEntity();
        for (Guard g : list) {
            if (g.until() <= now) {
                continue;
            }
            switch (g.element().family()) {
                case FIRE -> {
                    if (attacker instanceof LivingEntity living && attacker != target) {
                        living.igniteForSeconds(3);
                    }
                }
                case WATER -> {
                    if (target.getRandom().nextFloat() < 0.5f) {
                        target.heal((float) (0.5 * g.power()));
                    }
                }
                case WIND -> {
                    if (target.getRandom().nextFloat() < 0.12f) {
                        event.setCanceled(true);
                        target.level().playSound(null, target.blockPosition(), net.minecraft.sounds.SoundEvents.BREEZE_DEFLECT,
                                net.minecraft.sounds.SoundSource.PLAYERS, 0.7f, 1.4f);
                        return;
                    }
                }
                case EARTH -> event.setAmount(event.getAmount() * 0.85f);
                case SPACE -> {
                    if (target.getRandom().nextFloat() < 0.07f) {
                        event.setCanceled(true);
                        ((ServerLevel) target.level()).sendParticles(net.minecraft.core.particles.ParticleTypes.PORTAL,
                                target.getX(), target.getY() + 1, target.getZ(), 20, 0.4, 0.6, 0.4, 0.3);
                        return;
                    }
                }
                default -> {
                }
            }
        }
    }

    // ===== 毎tick：攻撃点・耐性・預けの付け直し、化身の見た目 =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        long now = now(player);
        Avatar avatar = AVATARS.get(player.getUUID());
        if (avatar != null) {
            if (now >= avatar.until()) {
                AVATARS.remove(player.getUUID());
                updateGuard(player);
                player.displayClientMessage(Component.literal("化身が解けた").withStyle(ChatFormatting.GRAY), true);
            } else {
                if (player.tickCount % 3 == 0) {
                    player.serverLevel().sendParticles(avatar.element().particle(), player.getX(), player.getY() + 1, player.getZ(),
                            3, 0.4, 0.6, 0.4, 0.01);
                    player.serverLevel().sendParticles(avatar.element().dust(1.4f), player.getX(), player.getY() + 1, player.getZ(),
                            4, 0.5, 0.7, 0.5, 0);
                }
                // 深い宿し：化身のあいだ、魔素の回復が速い
                if (player.tickCount % 20 == 0 && Perks.mage(player, "deep_imbue")) {
                    Mana.set(player, Math.min(Mana.max(player), Mana.current(player) + 2));
                }
            }
        }
        if (player.tickCount % 10 != 0) {
            return;
        }
        // 宿した武器を持っているあいだ・化身のあいだは、その属性の攻撃点を持つ
        Map<io.github.seel110.resistance.ResistanceType, Integer> points = new HashMap<>();
        for (WeaponImbue imbue : activeWeapon(player)) {
            points.merge(imbue.element().resistance, imbue.point(), Math::max);
        }
        if (avatar != null && now < avatar.until()) {
            points.merge(avatar.element().resistance, attackPoint(player), Math::max);
        }
        for (var entry : RenatusAttributes.ATTACK_POINTS.entrySet()) {
            AttributeInstance instance = player.getAttribute(entry.getValue());
            if (instance == null) {
                continue;
            }
            int value = points.getOrDefault(entry.getKey(), 0);
            AttributeModifier current = instance.getModifier(ATTACK_POINT);
            if ((current == null ? 0 : (int) current.amount()) != value) {
                instance.removeModifier(ATTACK_POINT);
                if (value > 0) {
                    instance.addTransientModifier(new AttributeModifier(ATTACK_POINT, value, AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }
        if (GUARDS.containsKey(player.getUUID())) {
            GUARDS.get(player.getUUID()).removeIf(g -> g.until() <= now);
            updateGuard(player);
        }
        if (DEPOSITS.containsKey(player.getUUID())) {
            updateDeposit(player);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        DEPOSITS.remove(id);
        AVATARS.remove(id);
        GUARDS.remove(id);
        if (event.getEntity() instanceof ServerPlayer player) {
            AttributeInstance max = player.getAttribute(RenatusAttributes.MAX_MANA);
            if (max != null) {
                max.removeModifier(DEPOSIT);
            }
        }
    }
}
