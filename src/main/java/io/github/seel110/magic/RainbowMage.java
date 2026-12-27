package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 虹色の魔導士（1.0.59。design/renatus-rainbow-mage.md）。魔術師の上位職・術の型＝放つ。
 *
 * ツリーがそのまま属性の地図：真ん中の「虹の理」から四つの属性の芯が斜めに伸び、
 * 芯の先に強化（爆炎・氷雪・雷・鋼）、となり合う芯のあいだに混ぜた属性（熔岩・泥沼・嵐・炎の渦）、
 * 向かい合う芯は仲立ちの属性を通って混ざる（蒸気・砂塵）。いちばん外に三つ混ぜ（噴火・吹雪・雷霆・白熱。二つまで）。
 *
 * 混ぜた属性のダメージは、もとの属性に分けて配られ（damage_profile）、それぞれの耐性・攻撃点と比べられる。
 * 一つの耐性だけが高い相手を崩せる（ダメージそのものは増えない）。
 * マスで得た属性は、魔術師のすべての形（魔弾・雨・陣・付与…）の素材になる（Elements.owned に後ろから並ぶ）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class RainbowMage {

    public static final ResourceLocation JOB = Perks.RAINBOW_MAGE;

    /** マス → そのマスで得る属性 */
    private static final Map<String, MagicElement> GRANTS = new LinkedHashMap<>();

    static {
        GRANTS.put("e_explosion", MagicElement.EXPLOSION);
        GRANTS.put("e_ice", MagicElement.ICE);
        GRANTS.put("e_lightning", MagicElement.LIGHTNING);
        GRANTS.put("e_steel", MagicElement.STEEL);
        GRANTS.put("m_magma", MagicElement.MAGMA);
        GRANTS.put("m_mire", MagicElement.MIRE);
        GRANTS.put("m_storm", MagicElement.STORM);
        GRANTS.put("m_vortex", MagicElement.VORTEX);
        GRANTS.put("m_steam", MagicElement.STEAM);
        GRANTS.put("m_dust", MagicElement.DUST);
        GRANTS.put("k_eruption", MagicElement.ERUPTION);
        GRANTS.put("k_blizzard", MagicElement.BLIZZARD);
        GRANTS.put("k_thunder", MagicElement.THUNDER);
        GRANTS.put("k_incand", MagicElement.INCANDESCENCE);
    }

    /** 属性 → その属性を深めるマス（+15%） */
    private static final Map<MagicElement, String> DEEPEN = Map.ofEntries(
            Map.entry(MagicElement.EXPLOSION, "d_explosion"), Map.entry(MagicElement.ICE, "d_ice"),
            Map.entry(MagicElement.LIGHTNING, "d_lightning"), Map.entry(MagicElement.STEEL, "d_steel"),
            Map.entry(MagicElement.MAGMA, "d_magma"), Map.entry(MagicElement.MIRE, "d_mire"),
            Map.entry(MagicElement.STORM, "d_storm"), Map.entry(MagicElement.VORTEX, "d_vortex"),
            Map.entry(MagicElement.STEAM, "d_steam"), Map.entry(MagicElement.DUST, "d_dust"));

    /** なる条件の数え値 */
    public static final String HITS = "rainbow.hits.";

    private RainbowMage() {
    }

    public static boolean has(Entity e, String node) {
        return Perks.has(e, JOB, node);
    }

    /** 仕組みが働いているか（根本を習得・型が合っている） */
    public static boolean active(LivingEntity entity) {
        if (!(entity instanceof Player) || !has(entity, "root")) {
            return false;
        }
        if (entity.level().isClientSide()) {
            return true;
        }
        return !io.github.seel110.job.PathLocks.isDormant(entity, JOB);
    }

    /** ツリーで得た属性（働いているあいだだけ）。純色を選ぶと、混ぜた属性は使えない */
    public static List<MagicElement> granted(LivingEntity entity) {
        List<MagicElement> list = new ArrayList<>();
        if (entity == null || !entity.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE) || !active(entity)) {
            return list;
        }
        boolean pure = has(entity, "k_pure");
        for (var e : GRANTS.entrySet()) {
            if (pure && e.getValue().isMix()) {
                continue;
            }
            if (has(entity, e.getKey())) {
                list.add(e.getValue());
            }
        }
        return list;
    }

    private static boolean isEnhance(MagicElement e) {
        return e == MagicElement.EXPLOSION || e == MagicElement.ICE || e == MagicElement.LIGHTNING || e == MagicElement.STEEL;
    }

    /** 魔素の重さ：混ぜた属性は1.25倍（三つ混ぜは1.4倍）、強化は1.1倍。混ぜの息で軽くなる */
    public static float costFactor(LivingEntity caster, MagicElement element) {
        if (!granted(caster).contains(element)) {
            return 1.0f;
        }
        float f = element.isDeep() ? 1.4f : element.isMix() ? 1.25f : isEnhance(element) ? 1.1f : 1.0f;
        if (has(caster, "u_flow")) {
            f *= 0.85f;
        }
        if (has(caster, "u_flow2")) {
            f *= 0.9f;
        }
        return f;
    }

    /** 最後に放った属性とその時（巡る虹） */
    private static final Map<UUID, Object[]> LAST = new HashMap<>();

    /** 威力の倍率（深めるマス・要石・巡る虹） */
    public static float damageFactor(ServerPlayer caster, MagicElement element) {
        if (!active(caster)) {
            return 1.0f;
        }
        float f = 1.0f;
        String deepen = DEEPEN.get(element);
        if (deepen != null && has(caster, deepen)) {
            f *= 1.15f;
        }
        if (element.isDeep() && has(caster, "crown")) {
            f *= 1.2f;
        }
        boolean base = element.family() == element && element != MagicElement.SPACE && !element.isMix();
        if (has(caster, "k_pure") && (base || isEnhance(element))) {
            f *= 1.25f;
        }
        if (has(caster, "k_iris") && element.isMix()) {
            f *= 1.15f;
        }
        // 巡る虹：4秒以内に、さっきと違う属性を放つと強くなる
        long now = caster.serverLevel().getGameTime();
        Object[] last = LAST.get(caster.getUUID());
        if (last != null && last[0] != element && now - (long) last[1] <= 80) {
            if (has(caster, "u_rot2")) {
                f *= 1.2f;
            } else if (has(caster, "u_rot")) {
                f *= 1.1f;
            }
        }
        LAST.put(caster.getUUID(), new Object[]{element, now});
        return f;
    }

    // =====================================================================
    // 当たったときの効き方（混ぜた属性）
    // =====================================================================

    private static float base(ServerPlayer caster) {
        return (float) (2.0 + 1.5 * Skill.magicPower(caster));
    }

    /** 相手が自分よりはるかに強いか（剣舞姫と同じ強さ） */
    private static boolean farStronger(ServerPlayer caster, LivingEntity target) {
        double mine = io.github.seel110.dance.BladeDance.power(caster);
        return mine > 0 && io.github.seel110.dance.BladeDance.power(target) / mine > 3.0;
    }

    private static int fieldBonus(ServerPlayer caster) {
        return has(caster, "f_field") ? 40 : 0;
    }

    public static void onHit(ServerPlayer caster, LivingEntity target, MagicElement element, MagicEffects.Form form) {
        ServerLevel level = caster.serverLevel();
        boolean light = form == MagicEffects.Form.AREA;
        double spread = has(caster, "f_spread") ? 1.3 : 1.0;
        Vec3 at = target.position();
        switch (element) {
            case STEEL -> level.sendParticles(ParticleTypes.CRIT, at.x, at.y + 1, at.z, 8, 0.3, 0.4, 0.3, 0.2);
            case MAGMA -> field(caster, element, at, (light ? 2.0 : 2.5) * spread, (light ? 40 : 80) + (has(caster, "d_magma") ? 40 : 0) + fieldBonus(caster));
            case MIRE -> field(caster, element, at, (light ? 2.0 : 3.0) * spread, (light ? 50 : 100) + (has(caster, "d_mire") ? 40 : 0) + fieldBonus(caster));
            case STEAM -> field(caster, element, at, (light ? 2.0 : 3.0) * spread, (light ? 40 : 80) + fieldBonus(caster));
            case STORM -> {
                Vec3 away = at.subtract(caster.position());
                double k = farStronger(caster, target) ? 0.4 : (light ? 0.5 : 1.4);
                target.knockback(k, -away.x, -away.z);
                target.setDeltaMovement(target.getDeltaMovement().add(0, light ? 0.15 : 0.4, 0));
                target.hurtMarked = true;
            }
            case VORTEX -> {
                float tick = base(caster) * 0.25f;
                for (int i = 1; i <= 4; i++) {
                    Scheduler.later(i * 10, () -> {
                        if (target.isAlive()) {
                            target.invulnerableTime = 0;
                            target.hurt(MagicElement.VORTEX.damage(caster, null), tick);
                            level.sendParticles(ParticleTypes.SMALL_FLAME, target.getX(), target.getY() + 1, target.getZ(), 10, 0.5, 0.5, 0.5, 0.05);
                        }
                    });
                }
                for (LivingEntity other : Targets.enemiesAround(caster, at, 3 * spread)) {
                    if (other != target && !farStronger(caster, other)) {
                        Vec3 pull = at.subtract(other.position()).normalize().scale(0.25);
                        other.setDeltaMovement(other.getDeltaMovement().add(pull));
                        other.hurtMarked = true;
                    }
                }
            }
            case DUST -> {
                for (LivingEntity other : Targets.enemiesAround(caster, at, (light ? 1.5 : 2.5) * spread)) {
                    timed(other, Attributes.ATTACK_DAMAGE, DUST_ID, farStronger(caster, other) ? -0.12 : -0.25, light ? 40 : 80);
                }
            }
            case ERUPTION -> Scheduler.later(20, () -> {
                level.sendParticles(ParticleTypes.LAVA, at.x, at.y + 0.2, at.z, 30, 1.2, 0.3, 1.2, 0.2);
                level.sendParticles(ParticleTypes.LARGE_SMOKE, at.x, at.y + 0.5, at.z, 20, 1.0, 0.8, 1.0, 0.05);
                for (LivingEntity other : Targets.enemiesAround(caster, at, (light ? 2.0 : 3.0) * spread)) {
                    other.invulnerableTime = 0;
                    other.hurt(MagicElement.ERUPTION.damage(caster, null), base(caster) * (light ? 0.5f : 0.8f));
                    other.igniteForSeconds(3);
                    if (!farStronger(caster, other)) {
                        other.setDeltaMovement(other.getDeltaMovement().add(0, 0.6, 0));
                        other.hurtMarked = true;
                    }
                }
            });
            case BLIZZARD -> {
                for (LivingEntity other : Targets.enemiesAround(caster, at, (light ? 2.5 : 4.0) * spread)) {
                    slow(other, farStronger(caster, other) ? -0.3 : -0.6, 60);
                    if (!(other instanceof Player)) {
                        other.setTicksFrozen(Math.max(other.getTicksFrozen(), 160));
                    }
                    if (other != target) {
                        other.invulnerableTime = 0;
                        other.hurt(MagicElement.BLIZZARD.damage(caster, null), base(caster) * 0.3f);
                    }
                }
                level.sendParticles(ParticleTypes.SNOWFLAKE, at.x, at.y + 1, at.z, 40, 2, 1, 2, 0.05);
            }
            case THUNDER -> {
                int chained = 0;
                for (LivingEntity other : Targets.enemiesAround(caster, at, 6 * spread)) {
                    if (other != target && chained++ < (light ? 2 : 5)) {
                        other.invulnerableTime = 0;
                        other.hurt(MagicElement.THUNDER.damage(caster, null), base(caster) * 0.5f);
                        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, other.getX(), other.getY() + 1, other.getZ(), 12, 0.2, 0.6, 0.2, 0.15);
                    }
                }
            }
            case INCANDESCENCE -> {
                target.igniteForSeconds(4);
                level.sendParticles(ParticleTypes.WAX_OFF, at.x, at.y + 1, at.z, 12, 0.3, 0.5, 0.3, 0.2);
            }
            default -> {
            }
        }
    }

    /** 威力の倍率（属性そのもの：鋼・白熱は重い） */
    public static float elementMultiplier(MagicElement element) {
        return switch (element) {
            case STEEL -> 1.1f;
            case INCANDESCENCE -> 1.25f;
            case ERUPTION, BLIZZARD, THUNDER -> 1.15f;
            default -> 1.0f;
        };
    }

    // =====================================================================
    // 場（熔岩の地面・泥沼・蒸気）
    // =====================================================================

    private record Field(UUID caster, ServerLevel level, Vec3 center, double radius, MagicElement element, long until) {
    }

    private static final List<Field> FIELDS = new ArrayList<>();

    private static void field(ServerPlayer caster, MagicElement element, Vec3 center, double radius, int ticks) {
        if (FIELDS.size() > 64) {
            FIELDS.remove(0);
        }
        FIELDS.add(new Field(caster.getUUID(), caster.serverLevel(), center, radius, element, caster.serverLevel().getGameTime() + ticks));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        long tickCount = event.getServer().getTickCount();
        if (tickCount % 10 == 0) {
            Iterator<Field> it = FIELDS.iterator();
            while (it.hasNext()) {
                Field f = it.next();
                long now = f.level().getGameTime();
                if (now > f.until() || !(f.level().getPlayerByUUID(f.caster()) instanceof ServerPlayer caster)) {
                    it.remove();
                    continue;
                }
                tickField(caster, f, tickCount % 20 == 0);
            }
        }
        tickTimed(event.getServer(), tickCount);
        tickMists(tickCount);
    }

    private static void tickField(ServerPlayer caster, Field f, boolean second) {
        ServerLevel level = f.level();
        Vec3 c = f.center();
        double r = f.radius();
        for (int i = 0; i < 8; i++) {
            double a = level.random.nextDouble() * Math.PI * 2;
            double d = level.random.nextDouble() * r;
            level.sendParticles(f.element().particle(), c.x + Math.cos(a) * d, c.y + 0.1, c.z + Math.sin(a) * d, 1, 0, 0.05, 0, 0.01);
        }
        for (LivingEntity e : Targets.enemiesAround(caster, c.add(0, 0.5, 0), r)) {
            switch (f.element()) {
                case MAGMA -> {
                    if (second) {
                        e.igniteForSeconds(2);
                        e.invulnerableTime = 0;
                        e.hurt(MagicElement.MAGMA.damage(caster, null), base(caster) * 0.35f);
                    }
                }
                case MIRE -> slow(e, farStronger(caster, e) ? -0.2 : -0.45, 20);
                case STEAM -> {
                    // 白い蒸気に紛れる：中のモンスターは、術者と仲間を見失う（画面には何もしない）
                    if (e instanceof Mob mob && mob.getTarget() != null
                            && io.github.seel110.party.Party.isAlly(caster, mob.getTarget()) && !farStronger(caster, e)) {
                        mob.setTarget(null);
                    }
                }
                default -> {
                }
            }
        }
    }

    // =====================================================================
    // しばらくだけ効く修正（鈍らせる・狙いを狂わせる）。鈍足の効果は使わない（視野が縮まないように）
    // =====================================================================

    private static final ResourceLocation SLOW_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "rainbow/slow");
    private static final ResourceLocation DUST_ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "rainbow/dust");

    private record Timed(LivingEntity entity, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
                         ResourceLocation id, long until) {
    }

    private static final Map<String, Timed> TIMED = new HashMap<>();

    /** 鈍らせる（動く速さ。強い方の値が残る） */
    public static void slow(LivingEntity e, double amount, int ticks) {
        timed(e, Attributes.MOVEMENT_SPEED, SLOW_ID, amount, ticks);
    }

    private static void timed(LivingEntity e, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
                              ResourceLocation id, double amount, int ticks) {
        AttributeInstance inst = e.getAttribute(attribute);
        if (inst == null || !(e.level() instanceof ServerLevel level)) {
            return;
        }
        AttributeModifier old = inst.getModifier(id);
        if (old == null || old.amount() > amount) {
            inst.removeModifier(id);
            inst.addTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        String key = e.getUUID() + "|" + id;
        long until = level.getGameTime() + ticks;
        Timed prev = TIMED.get(key);
        if (prev == null || prev.until() < until) {
            TIMED.put(key, new Timed(e, attribute, id, until));
        }
    }

    private static void tickTimed(net.minecraft.server.MinecraftServer server, long tickCount) {
        if (TIMED.isEmpty() || tickCount % 5 != 0) {
            return;
        }
        Iterator<Timed> it = TIMED.values().iterator();
        while (it.hasNext()) {
            Timed t = it.next();
            if (t.entity().isRemoved() || t.entity().level().getGameTime() >= t.until()) {
                AttributeInstance inst = t.entity().getAttribute(t.attribute());
                if (inst != null) {
                    inst.removeModifier(t.id());
                }
                it.remove();
            }
        }
    }

    // =====================================================================
    // なる条件：四つの属性で当てた数（最初から数える）
    // =====================================================================

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer caster) || event.getNewDamage() <= 0) {
            return;
        }
        for (MagicElement e : MagicElement.values()) {
            if (event.getSource().is(e.damageKey())) {
                MagicElement fam = e.family();
                if (fam == MagicElement.FIRE || fam == MagicElement.WIND || fam == MagicElement.EARTH || fam == MagicElement.WATER) {
                    Profiles.update(caster, p -> p.withSoul(p.soul().withCounterAdded(HITS + fam.id, 1)));
                    if (e.isMix() || isEnhance(e)) {
                        io.github.seel110.playlog.PlayLog.count(caster, "rainbow_mage", e.id, 1);
                    }
                }
                return;
            }
        }
    }

    // =====================================================================
    // 混ぜ合わせの表（重ね充填・混ぜ霧が使う）
    // =====================================================================

    private static boolean pair(MagicElement a, MagicElement b, MagicElement x, MagicElement y) {
        return (a == x && b == y) || (a == y && b == x);
    }

    private static boolean pairFam(MagicElement a, MagicElement b, MagicElement x, MagicElement famY) {
        return (a == x && !b.isMix() && b.family() == famY) || (b == x && !a.isMix() && a.family() == famY);
    }

    /** a と b を混ぜたら何になるか（覚えていない混ぜ方なら null） */
    public static MagicElement mix(LivingEntity caster, MagicElement a, MagicElement b) {
        MagicElement out = mixRaw(a, b);
        return out != null && granted(caster).contains(out) ? out : null;
    }

    /** 混ぜ合わせの表そのもの（覚えているかは見ない） */
    public static MagicElement mixRaw(MagicElement a, MagicElement b) {
        if (a == null || b == null || a == b) {
            return null;
        }
        MagicElement out = null;
        if (pairFam(a, b, MagicElement.MAGMA, MagicElement.WIND)) {
            out = MagicElement.ERUPTION;
        } else if (pair(a, b, MagicElement.STORM, MagicElement.ICE)) {
            out = MagicElement.BLIZZARD;
        } else if (pair(a, b, MagicElement.STORM, MagicElement.LIGHTNING)) {
            out = MagicElement.THUNDER;
        } else if (pair(a, b, MagicElement.EXPLOSION, MagicElement.STEEL)) {
            out = MagicElement.INCANDESCENCE;
        } else if (!a.isMix() && !b.isMix()) {
            MagicElement x = a.family();
            MagicElement y = b.family();
            if (pair(x, y, MagicElement.FIRE, MagicElement.EARTH)) {
                out = MagicElement.MAGMA;
            } else if (pair(x, y, MagicElement.EARTH, MagicElement.WATER)) {
                out = MagicElement.MIRE;
            } else if (pair(x, y, MagicElement.WATER, MagicElement.WIND)) {
                out = MagicElement.STORM;
            } else if (pair(x, y, MagicElement.WIND, MagicElement.FIRE)) {
                out = MagicElement.VORTEX;
            } else if (pair(x, y, MagicElement.FIRE, MagicElement.WATER)) {
                out = MagicElement.STEAM;
            } else if (pair(x, y, MagicElement.EARTH, MagicElement.WIND)) {
                out = MagicElement.DUST;
            }
        }
        return out;
    }

    // =====================================================================
    // 重ね充填（虹色だけの魔法の形・その一）：過剰充填のあいだに属性を持ち替えると、重なる
    // =====================================================================

    /** 重ねの層（最初の属性から順に） */
    private static final Map<UUID, List<MagicElement>> LAYERS = new HashMap<>();
    /** 一層ごとの威力 */
    public static final double LAYER_POWER = 1.25;
    /** 一層ごとに、暴発しやすくなる割合 */
    public static final double LAYER_MISFIRE = 0.6;

    /** 属性を持ち替えた（Elements.select から） */
    public static void onSelect(ServerPlayer player, MagicElement before, MagicElement after) {
        if (!active(player) || !has(player, "f_layer") || before == after
                || !io.github.seel110.skill.SkillActions.isOvercharging(player)) {
            return;
        }
        List<MagicElement> layers = LAYERS.computeIfAbsent(player.getUUID(), k -> new ArrayList<>(List.of(before)));
        int cap = has(player, "f_layer2") ? 3 : 2;
        if (layers.size() >= cap || layers.contains(after)) {
            return;
        }
        layers.add(after);
        MagicElement result = resolve(player, layers);
        StringBuilder sb = new StringBuilder("重ね：");
        for (int i = 0; i < layers.size(); i++) {
            sb.append(i == 0 ? "" : "＋").append(layers.get(i).label);
        }
        sb.append(" → ").append(result.label).append("（×").append(String.format("%.2f", layerPower(player))).append("）");
        player.displayClientMessage(net.minecraft.network.chat.Component.literal(sb.toString()).withColor(result.color), true);
        player.serverLevel().playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_CLUSTER_PLACE,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.8f, 0.8f + 0.3f * layers.size());
    }

    /** 層を順に混ぜた結果（混ざらなければ、新しい方が残る） */
    public static MagicElement resolve(LivingEntity caster, List<MagicElement> layers) {
        MagicElement cur = layers.get(0);
        for (int i = 1; i < layers.size(); i++) {
            MagicElement m = mix(caster, cur, layers.get(i));
            cur = m != null ? m : layers.get(i);
        }
        return cur;
    }

    public static int layers(ServerPlayer player) {
        List<MagicElement> l = LAYERS.get(player.getUUID());
        return l == null ? 1 : l.size();
    }

    public static double layerPower(ServerPlayer player) {
        return Math.pow(LAYER_POWER, layers(player) - 1);
    }

    /** 暴発の確率の倍率（層が増えるほど暴発しやすい） */
    public static double misfireFactor(ServerPlayer player) {
        return 1.0 + LAYER_MISFIRE * (layers(player) - 1);
    }

    /** 放つ瞬間：重なった属性に差し替える。戻り値は威力の倍率（層がなければ1） */
    public static double beginRelease(ServerPlayer player) {
        List<MagicElement> l = LAYERS.remove(player.getUUID());
        if (l == null || l.size() < 2) {
            RELEASING.remove(player.getUUID());
            return 1.0;
        }
        Elements.override(player, resolve(player, l));
        RELEASING.put(player.getUUID(), l.size());
        io.github.seel110.playlog.PlayLog.count(player, "rainbow_mage", "layered_" + l.size(), 1);
        return Math.pow(LAYER_POWER, l.size() - 1);
    }

    public static void endRelease(ServerPlayer player) {
        if (RELEASING.remove(player.getUUID()) != null) {
            Elements.clearOverride(player);
        }
    }

    public static void clearLayers(ServerPlayer player) {
        LAYERS.remove(player.getUUID());
    }

    /** 今放っている重ね充填の層の数（放っているあいだだけ） */
    private static final Map<UUID, Integer> RELEASING = new HashMap<>();

    public static int releasingLayers(ServerPlayer player) {
        return RELEASING.getOrDefault(player.getUUID(), 0);
    }

    // =====================================================================
    // 混ぜ霧（虹色だけの魔法の形・その二）：無色の霧に魔法を撃ち込むと染まり、二つ目で混ざる
    // =====================================================================

    private static final class Mist {
        final UUID owner;
        final ServerLevel level;
        final Vec3 center;
        final double radius;
        long until;
        MagicElement element;

        Mist(UUID owner, ServerLevel level, Vec3 center, double radius, long until) {
            this.owner = owner;
            this.level = level;
            this.center = center;
            this.radius = radius;
            this.until = until;
        }

        boolean contains(Vec3 p) {
            return p.distanceToSqr(center) <= radius * radius;
        }
    }

    private static final List<Mist> MISTS = new ArrayList<>();

    public static int mistCap(LivingEntity caster) {
        return has(caster, "w_mist_cap") ? 2 : 1;
    }

    public static final Skill MIST = io.github.seel110.skill.Skills.registerSkill(new Skill(io.github.seel110.skill.Skills.id("rb_mist"), 20, 200, false) {
        {
            magical();
        }

        @Override
        public boolean activate(ServerPlayer player) {
            if (!active(player)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("この肉体では、虹の術は眠っている"), true);
                return false;
            }
            Vec3 at = aimPoint(player, 16);
            double radius = 4 + (has(player, "w_mist_wide") ? 1.5 : 0);
            int ticks = 300 + (has(player, "w_mist_long") ? 200 : 0);
            List<Mist> mine = new ArrayList<>();
            for (Mist m : MISTS) {
                if (m.owner.equals(player.getUUID())) {
                    mine.add(m);
                }
            }
            if (mine.size() >= mistCap(player)) {
                MISTS.remove(mine.get(0));
            }
            MISTS.add(new Mist(player.getUUID(), player.serverLevel(), at, radius, player.serverLevel().getGameTime() + ticks));
            player.serverLevel().playSound(null, BlockPosOf(at), net.minecraft.sounds.SoundEvents.BREEZE_IDLE_GROUND,
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.8f, 0.6f);
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("…色のない霧を広げた。魔法を撃ち込めば染まる"), true);
            io.github.seel110.playlog.PlayLog.count(player, "rainbow_mage", "mist", 1);
            return true;
        }
    });

    private static net.minecraft.core.BlockPos BlockPosOf(Vec3 v) {
        return net.minecraft.core.BlockPos.containing(v);
    }

    private static Vec3 aimPoint(ServerPlayer player, double range) {
        Vec3 from = player.getEyePosition();
        Vec3 to = from.add(player.getLookAngle().scale(range));
        var hit = player.serverLevel().clip(new net.minecraft.world.level.ClipContext(from, to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        Vec3 end = hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? to : hit.getLocation();
        return end.subtract(player.getLookAngle().scale(0.3));
    }

    /**
     * 魔法が霧に入った（魔弾が通った・霧の中の相手に当たった）。
     * 霧の持ち主か、その仲間の魔法なら、霧を染める・混ぜる。重ね充填の魔法なら（霧に重ねる）、霧がはじける。
     *
     * @return 染めたか
     */
    public static boolean intoMist(ServerPlayer caster, MagicElement element, Vec3 pos, int layered) {
        boolean any = false;
        for (Mist m : new ArrayList<>(MISTS)) {
            if (m.level != caster.serverLevel() || !m.contains(pos)) {
                continue;
            }
            if (!(m.level.getPlayerByUUID(m.owner) instanceof ServerPlayer owner) || !io.github.seel110.party.Party.isAlly(owner, caster)) {
                continue;
            }
            MagicElement before = m.element;
            if (before == null) {
                m.element = element;
            } else if (before != element) {
                MagicElement mixed = mix(owner, before, element);
                m.element = mixed != null ? mixed : element;
            }
            any = true;
            if (m.element != before) {
                m.level.sendParticles(m.element.dust(2.0f), m.center.x, m.center.y + 0.5, m.center.z, 40, m.radius / 2, 0.6, m.radius / 2, 0);
                owner.displayClientMessage(net.minecraft.network.chat.Component.literal("霧が染まった：" + m.element.label).withColor(m.element.color), true);
            }
            if (layered >= 2 && has(owner, "x_mist_layer")) {
                burst(owner, m, layered);
                MISTS.remove(m);
            }
        }
        return any;
    }

    /** 霧に重ねる：霧が一度に大きくはじける。威力 = 基礎 ×（1.5 ＋ 0.75 × 層の数） */
    private static void burst(ServerPlayer owner, Mist m, int layered) {
        float dmg = base(owner) * (1.5f + 0.75f * layered);
        m.level.sendParticles(m.element.dust(3.0f), m.center.x, m.center.y + 0.5, m.center.z, 120, m.radius / 2, 1.0, m.radius / 2, 0);
        m.level.sendParticles(ParticleTypes.EXPLOSION, m.center.x, m.center.y + 0.5, m.center.z, 3, m.radius / 3, 0.5, m.radius / 3, 0);
        for (LivingEntity e : Targets.enemiesAround(owner, m.center.add(0, 0.5, 0), m.radius)) {
            e.invulnerableTime = 0;
            e.hurt(m.element.damage(owner, null), farStronger(owner, e) ? dmg * 0.5f : dmg);
        }
        owner.displayClientMessage(net.minecraft.network.chat.Component.literal("…霧に重ねた。はじけろ").withColor(m.element.color), true);
        io.github.seel110.playlog.PlayLog.count(owner, "rainbow_mage", "mist_burst", 1);
    }

    private static void tickMists(long tickCount) {
        if (MISTS.isEmpty() || tickCount % 10 != 0) {
            return;
        }
        Iterator<Mist> it = MISTS.iterator();
        while (it.hasNext()) {
            Mist m = it.next();
            if (m.level.getGameTime() > m.until || !(m.level.getPlayerByUUID(m.owner) instanceof ServerPlayer owner)) {
                it.remove();
                continue;
            }
            var dust = m.element == null ? new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.9f, 0.9f, 0.95f), 1.6f)
                    : m.element.dust(1.6f);
            for (int i = 0; i < 14; i++) {
                double a = m.level.random.nextDouble() * Math.PI * 2;
                double d = Math.sqrt(m.level.random.nextDouble()) * m.radius;
                m.level.sendParticles(dust, m.center.x + Math.cos(a) * d, m.center.y + m.level.random.nextDouble() * 1.6, m.center.z + Math.sin(a) * d, 1, 0, 0, 0, 0);
            }
            if (m.element == null) {
                continue;
            }
            boolean second = tickCount % 20 == 0;
            // 霧の場の効き方は、熔岩・泥沼・蒸気の場と同じ
            tickField(owner, new Field(m.owner, m.level, m.center, m.radius, m.element, m.until), second);
            if (second && m.element != MagicElement.MAGMA) {
                float dmg = base(owner) * 0.3f;
                for (LivingEntity e : Targets.enemiesAround(owner, m.center.add(0, 0.5, 0), m.radius)) {
                    e.invulnerableTime = 0;
                    e.hurt(m.element.damage(owner, null), farStronger(owner, e) ? dmg * 0.5f : dmg);
                }
            }
        }
    }

    /** テスト・ほかの仕組み用：その位置の霧の属性（無色なら null、霧がなければ empty） */
    public static java.util.Optional<MagicElement> mistAt(ServerLevel level, Vec3 pos) {
        for (Mist m : MISTS) {
            if (m.level == level && m.contains(pos)) {
                return java.util.Optional.ofNullable(m.element);
            }
        }
        return java.util.Optional.empty();
    }

    public static boolean hasMistAt(ServerLevel level, Vec3 pos) {
        for (Mist m : MISTS) {
            if (m.level == level && m.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    public static void init() {
    }
}
