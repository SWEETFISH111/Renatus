package io.github.seel110.artifice;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.growth.Rank;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.PastForms;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.Optional;

/**
 * 持ち主を選ぶ刻印（2026-12-27 ちびちゃん。design/renatus-engravings-bound.md）。
 * - 聖具：聖のダメージが乗り、アンデッド・魔の存在にさらに強い。持つ人の聖の攻撃点と聖の耐性の高いほうが刻印の強さに届かないと、
 *   持っている（手か身に着けている）あいだ、1秒ごとに 1×足りない差 の聖のダメージ（聖の耐性で軽くなる）
 * - 魔具：魔のダメージが乗り、聖なる存在（神官の聖の攻撃点を持つ者・アンデッドでない村人や人）にさらに強い。届かないと魔のダメージ
 * - 系統縛り：刻んだ人の系統（1段目の種族）以外が持つと、その品の刻印は効かず、1秒ごとに1のダメージ。
 *   持つ人の魂の格が刻んだ人の格（刻印の強さ）より上なら、縛りを無視できる（常に強さ比べ）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class BoundRelics {

    /** 聖具・魔具：上乗せ（強さ×1）、相性のいい相手にさらに×1.25 */
    public static final float RELIC_BONUS = 1.0f;
    public static final float RELIC_FAVORED = 1.25f;

    private BoundRelics() {
    }

    /** 今の姿の系統（1段目の種族の ID の path）。種族がなければ空 */
    public static String lineage(LivingEntity entity) {
        Optional<ResourceLocation> race = Profiles.get(entity).body().race();
        if (race.isEmpty()) {
            return "";
        }
        return entity.registryAccess().registry(RenatusRegistries.RACE)
                .map(reg -> PastForms.root(reg, race.get()).getPath()).orElse(race.get().getPath());
    }

    public static String lineageLabel(String path) {
        return Component.translatable("race.renatus." + path).getString();
    }

    /** この品を、この人が刻印ごと扱えるか（系統縛り） */
    public static boolean allowed(LivingEntity holder, ItemStack stack) {
        for (Engraving e : Engravings.list(stack)) {
            if (!e.element().startsWith(EngravingKind.BOUND.id) || e.worn()) {
                continue;
            }
            String need = e.element().substring(EngravingKind.BOUND.id.length());
            if (!need.equals(lineage(holder)) && Rank.of(holder) <= e.strength()) {
                return false;
            }
        }
        return true;
    }

    /** 聖具（魔具）を持つのに要る強さと、持つ人の強さの差（足りなければ正） */
    private static int lack(LivingEntity holder, ItemStack stack, String id, ResistanceType type) {
        int need = Engravings.strengthOf(stack, id);
        if (need <= 0) {
            return 0;
        }
        int have = Math.max(DamageCalculator.attackPoint(holder, type), DamageCalculator.effectiveResistance(holder, type));
        return Math.max(0, need - have);
    }

    private static DamageSource source(ServerLevel level, String type) {
        var reg = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
        ResourceKey<DamageType> key = ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, type));
        return reg.getHolder(key).map(DamageSource::new).orElse(level.damageSources().magic());
    }

    /** 持っている品を見て、1秒ごとに傷つける */
    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity holder) || !(holder.level() instanceof ServerLevel level)
                || holder.tickCount % 20 != 7 || !holder.isAlive()) {
            return;
        }
        if (!(holder instanceof Player) && holder.getMainHandItem().isEmpty()) {
            return;
        }
        float holy = 0, demon = 0, bound = 0;
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = holder.getItemBySlot(slot);
            if (stack.isEmpty() || !stack.has(ArtificeItems.ENGRAVINGS.get())) {
                continue;
            }
            if (!allowed(holder, stack)) {
                bound += 1;
                continue;
            }
            holy += lack(holder, stack, EngravingKind.HOLY_RELIC.id, ResistanceType.HOLY);
            demon += lack(holder, stack, EngravingKind.DEMON_RELIC.id, ResistanceType.DEMONIC);
        }
        if (holy > 0) {
            holder.hurt(source(level, "holy_magic"), holy);
            warn(holder, "聖具に拒まれている（聖の攻撃点か聖の耐性が足りない）");
        }
        if (demon > 0) {
            holder.hurt(source(level, "dark_magic"), demon);
            warn(holder, "魔具に蝕まれている（魔の攻撃点か魔の耐性が足りない）");
        }
        if (bound > 0) {
            holder.hurt(level.damageSources().magic(), bound);
            warn(holder, "系統縛りの品が、持ち主の系統でないと拒んでいる");
        }
    }

    private static void warn(LivingEntity holder, String text) {
        if (holder instanceof ServerPlayer sp && holder.tickCount % 100 == 7) {
            sp.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.DARK_PURPLE), true);
        }
    }

    /** 聖なる存在（魔具がよく効く）：聖の攻撃点か聖の耐性が2以上、または村人 */
    static boolean holyBeing(LivingEntity e) {
        return e instanceof AbstractVillager || DamageCalculator.attackPoint(e, ResistanceType.HOLY) >= 2
                || DamageCalculator.effectiveResistance(e, ResistanceType.HOLY) >= 2;
    }

    /** 魔の存在（聖具がよく効く）：アンデッド、魔の攻撃点が2以上 */
    static boolean demonBeing(LivingEntity e) {
        return e.getType().is(EntityTypeTags.UNDEAD) || DamageCalculator.attackPoint(e, ResistanceType.DEMONIC) >= 2
                || e.getType().is(Engravings.MAGICAL_BEINGS);
    }

    /** 武器の聖具・魔具：近接の一撃に上乗せ（相手の聖・魔の耐性と比べる）。系統縛りで拒まれた品は刻印すべてが効かない */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onHit(LivingIncomingDamageEvent event) {
        if (!(event.getSource().getEntity() instanceof LivingEntity attacker) || event.getSource().getDirectEntity() != attacker
                || attacker.level().isClientSide()) {
            return;
        }
        ItemStack weapon = attacker.getMainHandItem();
        if (!Engravings.isWeapon(weapon) || Engravings.list(weapon).isEmpty() || !allowed(attacker, weapon)) {
            return;
        }
        LivingEntity target = event.getEntity();
        int holy = Engravings.strengthOf(weapon, EngravingKind.HOLY_RELIC.id);
        int demon = Engravings.strengthOf(weapon, EngravingKind.DEMON_RELIC.id);
        float add = 0;
        if (holy > 0 && lack(attacker, weapon, EngravingKind.HOLY_RELIC.id, ResistanceType.HOLY) == 0) {
            add += RELIC_BONUS * holy * Engravings.against(target, ResistanceType.HOLY, holy) * (demonBeing(target) ? RELIC_FAVORED : 1f);
            Engravings.wear(weapon, EngravingKind.HOLY_RELIC.id, 1);
        }
        if (demon > 0 && lack(attacker, weapon, EngravingKind.DEMON_RELIC.id, ResistanceType.DEMONIC) == 0) {
            add += RELIC_BONUS * demon * Engravings.against(target, ResistanceType.DEMONIC, demon) * (holyBeing(target) ? RELIC_FAVORED : 1f);
            Engravings.wear(weapon, EngravingKind.DEMON_RELIC.id, 1);
        }
        if (add > 0) {
            event.setAmount(event.getAmount() + add);
        }
    }
}
