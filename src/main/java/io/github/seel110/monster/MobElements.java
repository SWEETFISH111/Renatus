package io.github.seel110.monster;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.damage.DamageProfile;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.69（2026-12-30 ちびちゃん）：遠くのモンスターの属性攻撃と、バニラのボスの強さ。
 *
 * <pre>
 * 属性の割合：1500mまで0 → 1万mで40% → 2万mで60%（一撃のうち、その割合が属性のダメージになる。残りは物理）
 * 属性の点：物理の距離の点と同じ（floor(個体差−0.75)、ふつう3・3段目4〜5・4段目7まで）
 * ふつう：火・水・風・土から1つ（空間はなし）／アンデッドも同じ（聖はなし）／クリーパーの爆発：火と風
 * ストレイ：水と風／ボグド：毒／クモ・洞窟グモ：毒＋火・水・風・土から1つ
 * 魂：ふつうのモブと強化個体（上位種）は持たない。育ちきったユニーク（4段目）とボスだけ（壁も10まで）
 * </pre>
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MobElements {

    private static final String ELEM = "renatus_elem";
    private static final String SHARE = "renatus_elem_share";
    private static final String BOSS = "renatus_boss_tuned";
    private static final ResourceLocation BOSS_HP = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "boss_hp");
    private static final ResourceLocation BOSS_PT = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "boss_points");
    private static final ResistanceType[] BASIC = {ResistanceType.FIRE, ResistanceType.WATER, ResistanceType.WIND, ResistanceType.EARTH};

    private MobElements() {
    }

    // ===== 遠くのモンスターの属性 =====

    /** 属性の割合（0〜0.6） */
    public static double share(double d) {
        if (d < 1500) {
            return 0;
        }
        if (d < 10000) {
            return 0.4 * (d - 1500) / 8500.0;
        }
        return 0.4 + 0.2 * Danger.beyond(d);
    }

    /** 生まれたとき（MobVariants.onFinalizeSpawn から）。属性と割合を決めて体に残す */
    public static void roll(Mob mob, double d) {
        if (!(mob instanceof Enemy) || mob.getPersistentData().contains(ELEM) || isBoss(mob) || mob.getType() == EntityType.ENDERMAN) {
            return;
        }
        double sh = share(d);
        if (sh <= 0) {
            return;
        }
        var random = mob.getRandom();
        EntityType<?> t = mob.getType();
        List<ResistanceType> list = new ArrayList<>();
        if (t == EntityType.CREEPER) {
            list.add(ResistanceType.FIRE);
            list.add(ResistanceType.WIND);
        } else if (t == EntityType.STRAY) {
            list.add(ResistanceType.WATER);
            list.add(ResistanceType.WIND);
        } else if (t == EntityType.BOGGED) {
            list.add(ResistanceType.POISON);
        } else if (t == EntityType.SPIDER || t == EntityType.CAVE_SPIDER) {
            list.add(ResistanceType.POISON);
            list.add(BASIC[random.nextInt(BASIC.length)]);
        } else {
            // アンデッドも同じ顔ぶれ（聖・空間・魂はもともと入れない）
            list.add(BASIC[random.nextInt(BASIC.length)]);
        }
        StringBuilder sb = new StringBuilder();
        for (ResistanceType r : list) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(r.id());
        }
        mob.getPersistentData().putString(ELEM, sb.toString());
        mob.getPersistentData().putDouble(SHARE, sh);
    }

    /** 属性の点：物理の距離の点と同じ伸び（段で頭打ち） */
    static int point(Mob mob) {
        double v = MobVariants.vigor(mob);
        int bonus = Math.max(0, (int) Math.floor(v - 0.75));
        int tier = MobVariants.of(mob).map(MobVariant::tier).orElse(0);
        int cap = tier >= 4 ? 7 : tier == 3 ? (bonus >= 4 ? 5 : 4) : 3;
        return Math.max(1, Math.min(cap, bonus));
    }

    static List<ResistanceType> elements(Mob mob) {
        List<ResistanceType> out = new ArrayList<>();
        String s = mob.getPersistentData().getString(ELEM);
        if (s.isEmpty()) {
            return out;
        }
        for (String id : s.split(",")) {
            for (ResistanceType r : ResistanceType.values()) {
                if (r.id().equals(id)) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    /**
     * DamageCalculator.profileOf から：その一撃の属性の配分を差し替える。
     * ウォーデンの音波は魂（100）、遠くのモンスターは物理の一部を属性に（物理だけの一撃のときだけ）
     */
    public static DamageProfile adjust(DamageSource source, DamageProfile base) {
        if (source.is(DamageTypes.SONIC_BOOM)) {
            return new DamageProfile(Map.of(ResistanceType.SOUL, new DamageProfile.Component(0, 1.0f)));
        }
        Entity e = source.getEntity();
        if (!(e instanceof Mob mob) || base.components().size() != 1 || !base.components().containsKey(ResistanceType.PHYSICAL)) {
            return base;
        }
        List<ResistanceType> els = elements(mob);
        if (els.isEmpty()) {
            return base;
        }
        // クリーパーの属性は爆発のときだけ
        if (mob.getType() == EntityType.CREEPER && !source.is(DamageTypeTags.IS_EXPLOSION)) {
            return base;
        }
        float sh = (float) mob.getPersistentData().getDouble(SHARE);
        if (sh <= 0) {
            return base;
        }
        int pt = point(mob);
        DamageProfile.Component phys = base.components().get(ResistanceType.PHYSICAL);
        Map<ResistanceType, DamageProfile.Component> map = new LinkedHashMap<>();
        map.put(ResistanceType.PHYSICAL, new DamageProfile.Component(phys.point(), 1 - sh));
        for (ResistanceType r : els) {
            map.put(r, new DamageProfile.Component(pt, sh / els.size()));
        }
        return new DamageProfile(map);
    }

    // ===== ボスと、育ちきったユニーク =====

    public static boolean isBoss(Entity e) {
        return e instanceof EnderDragon || e instanceof WitherBoss || e instanceof Warden || e instanceof ElderGuardian;
    }

    /** 壁：ボスと育ちきったユニークは10まで（点が7を越えてよい） */
    public static int specialWall(LivingEntity e) {
        if (isBoss(e)) {
            return 10;
        }
        if (e instanceof Mob && io.github.seel110.unique.Uniques.record(e).map(r -> r.stage >= 4).orElse(false)) {
            return 10;
        }
        // 種類ごとの点（1.0.70）：エンダーマンの空間は8まで、アイアンゴーレムの物理は4まで届くように
        if (e.getType() == EntityType.ENDERMAN) {
            return 8;
        }
        if (e.getType() == EntityType.IRON_GOLEM) {
            return 4;
        }
        return 0;
    }

    // ===== 種類ごとのもとの点（1.0.70） =====

    private static final ResourceLocation DISTANCE_POINTS = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "distance_points");
    private static final ResourceLocation TYPE_BASE = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "type_base_points");

    /**
     * アイアンゴーレム：攻撃 物理4（ほか0）／耐性 物理4・精神−2・魂−2（魂に弱い）・ほか3。
     * エンダーマン：攻撃 空間4（距離で7まで。ほかの属性は持たない）／耐性 空間6（距離で8まで）・ダメージ系2・状態異常1。
     * 距離の点は、湧いた個体ならこの上に乗る（MobVariants の距離の点）
     */
    static void applyTypeBase(Mob mob) {
        EntityType<?> t = mob.getType();
        if (t != EntityType.IRON_GOLEM && t != EntityType.ENDERMAN) {
            return;
        }
        if (t == EntityType.IRON_GOLEM) {
            // どこで生まれても同じ（1.0.71）：前に付いた距離・個体差・上位種・属性を外す
            MobVariants.strip(mob);
            mob.getPersistentData().remove(ELEM);
            mob.getPersistentData().remove(SHARE);
            mob.getPersistentData().remove("renatus_variant_tech");
        }
        int bonus = t == EntityType.IRON_GOLEM ? 0 : Math.max(0, (int) Math.floor(MobVariants.vigor(mob) - 0.75));
        for (ResistanceType r : ResistanceType.values()) {
            int res;
            int atk;
            if (t == EntityType.IRON_GOLEM) {
                res = r == ResistanceType.PHYSICAL ? 4 : (r == ResistanceType.SPIRIT || r == ResistanceType.SOUL) ? -2 : 3;
                atk = r == ResistanceType.PHYSICAL ? 4 : 0;
            } else {
                res = r == ResistanceType.SPACE ? Math.min(8, 6 + bonus) : r.isDamageType() ? 2 : 1;
                atk = r == ResistanceType.SPACE ? Math.min(7, 4 + bonus) : 0;
            }
            base(mob, RenatusAttributes.RESISTANCES.get(r), res);
            if (r.hasAttackPoint()) {
                base(mob, RenatusAttributes.ATTACK_POINTS.get(r), atk);
            }
        }
    }

    private static void base(Mob mob, Holder<Attribute> attribute, int target) {
        if (attribute == null) {
            return;
        }
        AttributeInstance inst = mob.getAttribute(attribute);
        if (inst == null) {
            return;
        }
        inst.removeModifier(TYPE_BASE);
        // ほかのデータ（種族・モブの定め）の分は打ち消して、この値にそろえる。距離の点だけは上に残す
        var dist = inst.getModifier(DISTANCE_POINTS);
        double current = inst.getValue() - (dist == null || mob.getType() == EntityType.IRON_GOLEM ? 0 : dist.amount());
        double amount = target - current;
        if (amount != 0) {
            inst.addPermanentModifier(new AttributeModifier(TYPE_BASE, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    private record BossSpec(double hp, float damage, Map<ResistanceType, Integer> attack, Map<ResistanceType, Integer> resist, int others) {
    }

    private static Map<ResistanceType, Integer> m(Object... kv) {
        Map<ResistanceType, Integer> map = new EnumMap<>(ResistanceType.class);
        for (int i = 0; i < kv.length; i += 2) {
            map.put((ResistanceType) kv[i], (Integer) kv[i + 1]);
        }
        return map;
    }

    private static BossSpec spec(Entity e) {
        if (e instanceof ElderGuardian) {
            return new BossSpec(5, 2,
                    m(ResistanceType.WATER, 6, ResistanceType.PHYSICAL, 4),
                    m(ResistanceType.WATER, 6, ResistanceType.PHYSICAL, 4, ResistanceType.WIND, -1), 2);
        }
        if (e instanceof EnderDragon) {
            return new BossSpec(20, 4,
                    m(ResistanceType.SPACE, 8, ResistanceType.PHYSICAL, 7, ResistanceType.FIRE, 7, ResistanceType.DARK, 6),
                    m(ResistanceType.FIRE, 8, ResistanceType.SPACE, 7, ResistanceType.PHYSICAL, 6, ResistanceType.DARK, 6,
                            ResistanceType.SOUL, 8, ResistanceType.LIGHT, -1), 5);
        }
        if (e instanceof WitherBoss) {
            return new BossSpec(30, 5,
                    m(ResistanceType.DARK, 8, ResistanceType.SPIRIT, 8, ResistanceType.PHYSICAL, 6),
                    m(ResistanceType.DARK, 9, ResistanceType.SOUL, 8, ResistanceType.PHYSICAL, 7, ResistanceType.FIRE, 7,
                            ResistanceType.HOLY, -2), 5);
        }
        if (e instanceof Warden) {
            Map<ResistanceType, Integer> res = m(ResistanceType.PHYSICAL, 9, ResistanceType.FIRE, 8, ResistanceType.WATER, 8,
                    ResistanceType.WIND, 8, ResistanceType.EARTH, 8, ResistanceType.LIGHTNING, 8, ResistanceType.DARK, 7, ResistanceType.SOUL, 8);
            for (ResistanceType r : ResistanceType.values()) {
                if (!r.isDamageType()) {
                    res.put(r, 6);
                }
            }
            return new BossSpec(60, 5, m(ResistanceType.PHYSICAL, 10), res, 6);
        }
        return null;
    }

    /** 魂の耐性は、指定がなければ持たせない（「ほか」に魂は入れない） */
    private static int resistFor(BossSpec s, ResistanceType r) {
        if (s.resist().containsKey(r)) {
            return s.resist().get(r);
        }
        return r == ResistanceType.SOUL ? 0 : s.others();
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof Mob mob)) {
            return;
        }
        applyTypeBase(mob);
        if (!isBoss(mob)) {
            return;
        }
        BossSpec s = spec(mob);
        if (s == null) {
            return;
        }
        boolean first = !mob.getPersistentData().getBoolean(BOSS);
        AttributeInstance hp = mob.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) {
            hp.removeModifier(BOSS_HP);
            hp.addPermanentModifier(new AttributeModifier(BOSS_HP, s.hp() - 1, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        }
        for (ResistanceType r : ResistanceType.values()) {
            set(mob, RenatusAttributes.RESISTANCES.get(r), resistFor(s, r));
            if (r.hasAttackPoint()) {
                set(mob, RenatusAttributes.ATTACK_POINTS.get(r), s.attack().getOrDefault(r, 0));
            }
        }
        if (first) {
            mob.getPersistentData().putBoolean(BOSS, true);
            // ウィザーは生まれるとき体力の1/3から満ちていく（onTick で合わせる）。ほかは満タンから
            if (!(mob instanceof WitherBoss w && w.getInvulnerableTicks() > 0)) {
                mob.setHealth(mob.getMaxHealth());
            }
        }
    }

    private static void set(Mob mob, Holder<Attribute> attribute, int target) {
        if (attribute == null) {
            return;
        }
        AttributeInstance inst = mob.getAttribute(attribute);
        if (inst == null) {
            return;
        }
        inst.removeModifier(BOSS_PT);
        double amount = target - inst.getValue();
        if (amount != 0) {
            inst.addPermanentModifier(new AttributeModifier(BOSS_PT, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** ウィザーの目覚め：バニラは少しずつ癒えるだけで、大きな体力では満ちきらないので、割合で満たす */
    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof WitherBoss w && !w.level().isClientSide() && w.getInvulnerableTicks() > 0) {
            float f = 1f / 3f + 2f / 3f * (1f - w.getInvulnerableTicks() / 220f);
            w.setHealth(Math.max(w.getHealth(), w.getMaxHealth() * Math.min(1f, f)));
        }
    }

    /** ボスの一撃の重さ（Renatus の計算より前に掛ける）。ウォーデンの音波は100 */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onBossHit(LivingIncomingDamageEvent event) {
        DamageSource src = event.getSource();
        if (src.is(DamageTypes.SONIC_BOOM) && src.getEntity() instanceof Warden) {
            event.setAmount(100f);
            return;
        }
        Entity attacker = src.getEntity();
        if (attacker == null || !isBoss(attacker) || attacker == event.getEntity()) {
            return;
        }
        BossSpec s = spec(attacker);
        if (s != null) {
            event.setAmount(event.getAmount() * s.damage());
        }
    }

    /** /renatus の確かめ用 */
    public static String describe(Mob mob) {
        return "elem=" + mob.getPersistentData().getString(ELEM) + " share=" + mob.getPersistentData().getDouble(SHARE)
                + " pt=" + point(mob);
    }

    static boolean far(ServerLevel level, Mob mob) {
        return Danger.distance(level, mob.blockPosition()) > 1500;
    }

    // ===== エンダーマンの身のこなし（1.0.70） =====

    /**
     * バニラで矢をかわすのと同じように、Renatus の魔法にも身をかわす。
     * 弾速のある弾：かわして当たらない／広がる魔法（雨・澱・霧・陣・火の海など）：最初の一撃は当たり、すぐ転移／
     * 瞬時に届く魔法（魔弾・天穿ち・魔導玉の放ち・断ちなど）と武器に乗る一撃：ふだんどおり。
     * はるかに強い術者（強さ3倍より上）の魔法には、反応が間に合わない
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onEndermanMagic(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.world.entity.monster.EnderMan ender) || ender.level().isClientSide()
                || !io.github.seel110.magic.Aim.isMagic(event.getSource())) {
            return;
        }
        var d = io.github.seel110.magic.MagicEffects.delivery;
        if (d == io.github.seel110.magic.MagicEffects.Delivery.HITSCAN || d == io.github.seel110.magic.MagicEffects.Delivery.IMBUE) {
            return;
        }
        if (event.getSource().getEntity() instanceof LivingEntity caster
                && io.github.seel110.dance.BladeDance.power(caster) > io.github.seel110.dance.BladeDance.power(ender) * 3) {
            return;
        }
        if (d == io.github.seel110.magic.MagicEffects.Delivery.TRAVEL) {
            event.setCanceled(true);
            blink(ender);
        } else {
            // 最初の一撃は受けたうえで、その場から消える（ダメージはそのまま入る）
            blink(ender);
        }
    }

    /** バニラのエンダーマンの転移と同じ範囲（32ブロック四方）で、立てる場所へ */
    static boolean blink(net.minecraft.world.entity.monster.EnderMan e) {
        var r = e.getRandom();
        for (int i = 0; i < 16; i++) {
            double x = e.getX() + (r.nextDouble() - 0.5) * 64;
            double y = e.getY() + (r.nextInt(64) - 32);
            double z = e.getZ() + (r.nextDouble() - 0.5) * 64;
            if (e.randomTeleport(x, y, z, true)) {
                e.level().playSound(null, e.xo, e.yo, e.zo, net.minecraft.sounds.SoundEvents.ENDERMAN_TELEPORT, e.getSoundSource(), 1f, 1f);
                return true;
            }
        }
        return false;
    }
}
