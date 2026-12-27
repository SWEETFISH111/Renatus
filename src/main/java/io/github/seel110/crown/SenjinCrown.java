package io.github.seel110.crown;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.dance.BladeDance;
import io.github.seel110.dance.BladeDancerSkills;
import io.github.seel110.dance.Dances;
import io.github.seel110.growth.Rank;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 千刃の冠（1.0.55。design/renatus-crown-senjin.md）。剣舞姫を極めた者に。真の冠は1、写しは {@link WorldCrowns#strength} の倍率。
 * - 刃の舞台：相方と二人だけの、宙に浮かぶ刃の輪。誰も入れず、外からの攻撃は届かず、二人は出られない。
 *   冠の持ち主は舞台の中では死なない：体力1で踏みとどまり、舞台が解ける（負けたときの唯一の結末）
 * - 加速する拍子：舞台の中で交刃するたびに拍子が重なる。8重までは攻撃の速さ、その先は純粋な威力
 * - 斬り取り：同格以上の相方を一騎打ちで倒すと、相手のいちばん高い攻撃点を+1（しばらく。3つまで）
 * - 満開：刃痕が上限に届いた瞬間、選んだ終の舞が熱気を問わずに放たれる（熱気が足りなければ威力5割）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SenjinCrown {

    public static final String ID = "senjin";

    // ===== 数値（たたき台） =====
    /** 舞台の半径 */
    public static final double RADIUS = 6.0;
    /** 舞台の長さ（tick）：真40秒・写し20秒 */
    public static final int STAGE_TRUE = 40 * 20, STAGE_COPY = 20 * 20;
    /** 舞台の再使用：真3分・写し5分 */
    public static final int COOLDOWN_TRUE = 3 * 60 * 20, COOLDOWN_COPY = 5 * 60 * 20;
    /** 拍子：この数までは攻撃の速さ */
    public static final int TEMPO_SPEED_STACKS = 8;
    /** 拍子の攻撃の速さの上限（真。写しは×倍率） */
    public static final double TEMPO_SPEED_CAP = 0.40;
    /** 上限を越えた拍子1つの威力（真。写しは×倍率） */
    public static final double TEMPO_DAMAGE_STEP = 0.03;
    /** ここから先の拍子は威力が半分ずつ（ゆるやかな上限） */
    public static final int TEMPO_SOFT = 30;
    /** 交刃がこれだけ途切れると拍子が散る */
    public static final int TEMPO_DECAY = 4 * 20;
    /** 斬り取り：真10分・写し5分、同時に3つまで */
    public static final int TAKE_TRUE = 10 * 60 * 20, TAKE_COPY = 5 * 60 * 20, TAKE_MAX = 3;
    /** 満開の再使用：真30秒・写し60秒 */
    public static final int BLOOM_TRUE = 30 * 20, BLOOM_COPY = 60 * 20;

    private static final ResourceLocation TEMPO_SPEED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "senjin_tempo");

    private SenjinCrown() {
    }

    public static void init() {
        BladeDance.onExchange(SenjinCrown::onExchange);
        BladeDance.onScarCap(SenjinCrown::onScarCap);
        BladeDance.onDuelKill(SenjinCrown::onDuelKill);
    }

    static double strength(LivingEntity e) {
        return WorldCrowns.strength(e, ID);
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY), true);
    }

    // ===== 刃の舞台 =====

    static final class Stage {
        final UUID caster;
        final UUID partner;
        final ResourceKey<Level> dim;
        final Vec3 center;
        final long end;

        Stage(UUID caster, UUID partner, ResourceKey<Level> dim, Vec3 center, long end) {
            this.caster = caster;
            this.partner = partner;
            this.dim = dim;
            this.center = center;
            this.end = end;
        }

        boolean inside(Entity e) {
            return e.getUUID().equals(caster) || e.getUUID().equals(partner);
        }

        UUID other(UUID id) {
            return id.equals(caster) ? partner : caster;
        }
    }

    /** 舞台（持ち主 → 舞台） */
    static final Map<UUID, Stage> STAGES = new HashMap<>();

    /** その者が立っている舞台（持ち主か相方として） */
    public static Stage stageOf(Entity e) {
        for (Stage s : STAGES.values()) {
            if (s.inside(e)) {
                return s;
            }
        }
        return null;
    }

    public static boolean inStage(Entity e) {
        return stageOf(e) != null;
    }

    public static final Skill STAGE = Skills.registerSkill(new Skill(Skills.id("senjin_stage"), 20, COOLDOWN_TRUE, false) {
        @Override
        public int cooldown(LivingEntity caster) {
            double st = strength(caster);
            return st > 0 && st < 1 ? COOLDOWN_COPY : COOLDOWN_TRUE;
        }

        @Override
        public boolean activate(ServerPlayer player) {
            double st = strength(player);
            if (st <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            if (STAGES.containsKey(player.getUUID())) {
                end(player.server, STAGES.get(player.getUUID()), "舞台を閉じた");
                return true;
            }
            LivingEntity partner = BladeDance.nearestPartner(player, 8);
            if (partner == null) {
                say(player, "踊る相方が、近くにいない");
                return false;
            }
            if (inStage(partner)) {
                say(player, "相方は、もう別の舞台に立っている");
                return false;
            }
            Vec3 c = player.position().add(partner.position()).scale(0.5);
            long now = player.serverLevel().getGameTime();
            Stage s = new Stage(player.getUUID(), partner.getUUID(), player.level().dimension(), c, now + (st >= 1 ? STAGE_TRUE : STAGE_COPY));
            STAGES.put(player.getUUID(), s);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.TRIDENT_RIPTIDE_3.value(), SoundSource.PLAYERS, 1f, 1.4f);
            say(player, "…ここから先は、二人だけの舞台だ");
            if (partner instanceof ServerPlayer p) {
                say(p, "刃の輪が、逃げ道を閉ざした");
            }
            io.github.seel110.playlog.PlayLog.count(player, "crown_senjin", "stage", 1);
            return true;
        }
    });

    static void end(net.minecraft.server.MinecraftServer server, Stage s, String why) {
        STAGES.remove(s.caster);
        ServerPlayer caster = server.getPlayerList().getPlayer(s.caster);
        if (caster != null) {
            say(caster, why);
            resetTempo(caster);
        }
        ServerPlayer partner = server.getPlayerList().getPlayer(s.partner);
        if (partner != null) {
            resetTempo(partner);
        }
    }

    static LivingEntity find(ServerLevel level, UUID id) {
        Entity e = level.getEntity(id);
        return e instanceof LivingEntity l && l.isAlive() ? l : null;
    }

    /** はるかに格上の相方は、輪を断ち切れる */
    static boolean canCut(ServerPlayer caster, LivingEntity partner) {
        return BladeDance.power(partner) > BladeDance.power(caster) * 3 || Rank.of(partner) >= Rank.of(caster) + 3;
    }

    private static final DustParticleOptions BLADE = new DustParticleOptions(new Vector3f(0.85f, 0.9f, 1.0f), 0.9f);

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        // 拍子：途切れたら散る・斬り取り：時が来たら返す
        tickTempoAndTakes(server);
        if (STAGES.isEmpty()) {
            return;
        }
        for (Stage s : new ArrayList<>(STAGES.values())) {
            ServerLevel level = server.getLevel(s.dim);
            ServerPlayer caster = server.getPlayerList().getPlayer(s.caster);
            if (level == null || caster == null || !caster.isAlive() || caster.level() != level) {
                STAGES.remove(s.caster);
                continue;
            }
            LivingEntity partner = find(level, s.partner);
            if (partner == null) {
                end(server, s, "舞台の幕が下りた");
                continue;
            }
            long now = level.getGameTime();
            if (now >= s.end) {
                end(server, s, "刃の輪が、ほどけていく");
                continue;
            }
            // 二人は出られない（はるかに格上は断ち切って出る）
            for (LivingEntity e : new LivingEntity[]{caster, partner}) {
                Vec3 d = e.position().subtract(s.center).multiply(1, 0, 1);
                if (d.length() > RADIUS - 0.3) {
                    if (e == partner && canCut(caster, partner)) {
                        end(server, s, "…輪を、断ち切られた");
                        break;
                    }
                    Vec3 back = s.center.add(d.normalize().scale(RADIUS - 0.8));
                    e.teleportTo(back.x, e.getY(), back.z);
                    e.setDeltaMovement(d.normalize().scale(-0.3));
                    e.hurtMarked = true;
                }
            }
            if (!STAGES.containsKey(s.caster)) {
                continue;
            }
            // 誰も入れない：輪の内へ入った者は外へ押し出す。外から飛んでくる物は輪で落ちる
            AABB box = new AABB(s.center, s.center).inflate(RADIUS + 3, 6, RADIUS + 3);
            for (Entity e : level.getEntities((Entity) null, box, x -> !s.inside(x))) {
                Vec3 d = e.position().subtract(s.center).multiply(1, 0, 1);
                double dist = d.length();
                if (e instanceof Projectile pr) {
                    Entity owner = pr.getOwner();
                    if (dist <= RADIUS + 0.5 && (owner == null || !s.inside(owner))) {
                        level.sendParticles(ParticleTypes.CRIT, e.getX(), e.getY(), e.getZ(), 4, 0.1, 0.1, 0.1, 0.05);
                        e.discard();
                    }
                    continue;
                }
                if (e instanceof LivingEntity && dist < RADIUS + 0.5) {
                    Vec3 out = dist < 1.0E-3 ? new Vec3(1, 0, 0) : d.normalize();
                    Vec3 to = s.center.add(out.scale(RADIUS + 1.0));
                    if (dist < RADIUS - 0.5) {
                        e.teleportTo(to.x, e.getY(), to.z);
                    }
                    e.setDeltaMovement(out.scale(0.6).add(0, 0.2, 0));
                    e.hurtMarked = true;
                }
            }
            // 宙に浮かぶ刃の輪
            if (now % 4 == 0) {
                int n = 28;
                for (int i = 0; i < n; i++) {
                    double a = i * Math.PI * 2 / n + now * 0.02;
                    double x = s.center.x + Math.cos(a) * RADIUS, z = s.center.z + Math.sin(a) * RADIUS;
                    double y = s.center.y + 1.0 + Math.sin(a * 3 + now * 0.1) * 0.35;
                    level.sendParticles(BLADE, x, y, z, 1, 0, 0, 0, 0);
                    if (i % 4 == 0) {
                        level.sendParticles(ParticleTypes.SWEEP_ATTACK, x, y + 0.4, z, 1, 0, 0, 0, 0);
                    }
                }
            }
        }
    }

    /** 舞台の二人は、外からの攻撃を受けない（二人のあいだの攻撃だけ届く）。拍子の威力もここで */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide() || STAGES.isEmpty()) {
            return;
        }
        Stage s = stageOf(victim);
        Entity attacker = event.getSource().getEntity();
        if (s != null && attacker != null && attacker != victim && !s.inside(attacker)) {
            event.setCanceled(true);
            return;
        }
        // 加速する拍子：上限を越えた分は純粋な威力
        if (attacker instanceof ServerPlayer player && s != null && s.inside(player) && s.other(player.getUUID()).equals(victim.getUUID())) {
            double bonus = tempoDamage(player);
            if (bonus > 0) {
                event.setAmount((float) (event.getAmount() * (1 + bonus)));
            }
        }
    }

    /** 冠の持ち主は、自分の舞台の中では死なない：体力1で踏みとどまり、舞台が解ける */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || STAGES.isEmpty()) {
            return;
        }
        Stage s = STAGES.get(player.getUUID());
        if (s == null || strength(player) <= 0) {
            return;
        }
        if (event.getNewDamage() >= player.getHealth()) {
            event.setNewDamage(Math.max(0, player.getHealth() - 1));
            dissolve(player, s);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || STAGES.isEmpty()) {
            return;
        }
        Stage s = STAGES.get(player.getUUID());
        if (s == null || strength(player) <= 0) {
            return;
        }
        event.setCanceled(true);
        player.setHealth(1);
        dissolve(player, s);
    }

    static void dissolve(ServerPlayer player, Stage s) {
        end(player.server, s, "…舞台が、解けた");
        resetTempo(player);
        player.invulnerableTime = 20;
        player.serverLevel().sendParticles(ParticleTypes.CHERRY_LEAVES, player.getX(), player.getY() + 1, player.getZ(), 40, 1.5, 0.8, 1.5, 0.02);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 1f, 0.8f);
        io.github.seel110.playlog.PlayLog.count(player, "crown_senjin", "dissolved", 1);
    }

    // ===== 加速する拍子 =====

    static final class Tempo {
        int stacks;
        long last;
    }

    static final Map<UUID, Tempo> TEMPO = new HashMap<>();

    static void onExchange(ServerPlayer player, LivingEntity partner) {
        double st = strength(player);
        Stage s = stageOf(player);
        if (st <= 0 || s == null || !s.inside(partner)) {
            return;
        }
        Tempo t = TEMPO.computeIfAbsent(player.getUUID(), k -> new Tempo());
        t.stacks++;
        t.last = player.serverLevel().getGameTime();
        applyTempoSpeed(player, t.stacks, st);
        if (t.stacks == TEMPO_SPEED_STACKS) {
            say(player, "拍子が、刃の重みに変わっていく");
        }
    }

    static void applyTempoSpeed(ServerPlayer player, int stacks, double st) {
        AttributeInstance a = player.getAttribute(Attributes.ATTACK_SPEED);
        if (a == null) {
            return;
        }
        a.removeModifier(TEMPO_SPEED);
        if (stacks > 0) {
            double v = TEMPO_SPEED_CAP * st * Math.min(stacks, TEMPO_SPEED_STACKS) / TEMPO_SPEED_STACKS;
            a.addTransientModifier(new AttributeModifier(TEMPO_SPEED, v, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        }
    }

    /** 上限を越えた拍子の威力（割合）。30重から先は半分ずつ */
    public static double tempoDamage(ServerPlayer player) {
        Tempo t = TEMPO.get(player.getUUID());
        if (t == null || t.stacks <= TEMPO_SPEED_STACKS) {
            return 0;
        }
        double st = strength(player);
        int e = t.stacks - TEMPO_SPEED_STACKS;
        double n = Math.min(e, TEMPO_SOFT) + 0.5 * Math.max(0, e - TEMPO_SOFT);
        return TEMPO_DAMAGE_STEP * st * n;
    }

    static void resetTempo(ServerPlayer player) {
        TEMPO.remove(player.getUUID());
        applyTempoSpeed(player, 0, 0);
    }

    // ===== 斬り取り =====

    record Take(ResistanceType type, long until) {
    }

    static final Map<UUID, List<Take>> TAKES = new HashMap<>();

    static ResourceLocation takeId(ResistanceType type) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "senjin_take_" + type.id());
    }

    static void onDuelKill(ServerPlayer player, LivingEntity dead) {
        double st = strength(player);
        if (st <= 0) {
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded("wcrown_senjin.duels", 1)));
        ResistanceType best = null;
        double bestValue = 0;
        for (ResistanceType type : ResistanceType.values()) {
            if (!type.hasAttackPoint() || RenatusAttributes.ATTACK_POINTS.get(type) == null) {
                continue;
            }
            AttributeInstance a = dead.getAttribute(RenatusAttributes.ATTACK_POINTS.get(type));
            double v = a == null ? 0 : a.getValue();
            if (v > bestValue) {
                bestValue = v;
                best = type;
            }
        }
        if (best == null || bestValue < 1) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        long until = now + (st >= 1 ? TAKE_TRUE : TAKE_COPY);
        List<Take> list = TAKES.computeIfAbsent(player.getUUID(), k -> new ArrayList<>());
        final ResistanceType chosen = best;
        list.removeIf(t -> t.type() == chosen);
        if (list.size() >= TAKE_MAX) {
            Take oldest = list.remove(0);
            removeTake(player, oldest.type());
        }
        list.add(new Take(best, until));
        AttributeInstance a = player.getAttribute(RenatusAttributes.ATTACK_POINTS.get(best));
        if (a != null) {
            a.removeModifier(takeId(best));
            a.addTransientModifier(new AttributeModifier(takeId(best), 1, AttributeModifier.Operation.ADD_VALUE));
        }
        player.sendSystemMessage(Component.literal("…その刃、もらい受けた（").append(Component.translatable("attribute.renatus.attack_point_" + best.id())).append("+1）").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY));
        player.serverLevel().sendParticles(ParticleTypes.SOUL, dead.getX(), dead.getY() + dead.getBbHeight() / 2, dead.getZ(), 12, 0.3, 0.4, 0.3, 0.05);
        io.github.seel110.playlog.PlayLog.count(player, "crown_senjin", "take", 1);
    }

    static void removeTake(ServerPlayer player, ResistanceType type) {
        var holder = RenatusAttributes.ATTACK_POINTS.get(type);
        AttributeInstance a = holder == null ? null : player.getAttribute(holder);
        if (a != null) {
            a.removeModifier(takeId(type));
        }
    }

    static void tickTempoAndTakes(net.minecraft.server.MinecraftServer server) {
        if (server.getTickCount() % 10 != 0) {
            return;
        }
        for (Iterator<Map.Entry<UUID, Tempo>> it = TEMPO.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            if (p.serverLevel().getGameTime() - e.getValue().last > TEMPO_DECAY || stageOf(p) == null) {
                it.remove();
                applyTempoSpeed(p, 0, 0);
            }
        }
        for (Iterator<Map.Entry<UUID, List<Take>>> it = TAKES.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            long now = p.serverLevel().getGameTime();
            e.getValue().removeIf(t -> {
                if (now >= t.until()) {
                    removeTake(p, t.type());
                    return true;
                }
                return false;
            });
            if (e.getValue().isEmpty()) {
                it.remove();
            }
        }
    }

    // ===== 満開 =====

    static final Map<UUID, Long> BLOOM_READY = new HashMap<>();

    static void onScarCap(ServerPlayer player, LivingEntity partner) {
        double st = strength(player);
        if (st <= 0) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        if (now < BLOOM_READY.getOrDefault(player.getUUID(), 0L)) {
            return;
        }
        Scheduler.later(1, () -> {
            if (!player.isAlive() || !partner.isAlive() || partner.distanceTo(player) > 8) {
                return;
            }
            double power = Dances.heat(player) >= BladeDance.finaleHeat(player) ? 1.0 : 0.5;
            if (BladeDancerSkills.forceFinale(player, power)) {
                BLOOM_READY.put(player.getUUID(), player.serverLevel().getGameTime() + (st >= 1 ? BLOOM_TRUE : BLOOM_COPY));
                say(player, "…満ちた。咲け");
                player.serverLevel().sendParticles(ParticleTypes.CHERRY_LEAVES, partner.getX(), partner.getY() + 1, partner.getZ(), 60, 1.2, 1, 1.2, 0.05);
                io.github.seel110.playlog.PlayLog.count(player, "crown_senjin", "bloom", 1);
            }
        });
    }

    // ===== 冠がある間だけ、舞台の技能を持つ =====

    @SubscribeEvent
    public static void onPlayerTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 40 != 0) {
            return;
        }
        boolean has = strength(player) > 0;
        boolean holds = Profiles.get(player).skills().contains(STAGE.id());
        if (has && !holds) {
            Profiles.update(player, p -> p.withSkill(STAGE.id()));
        } else if (!has && holds) {
            Profiles.update(player, p -> p.withoutSkill(STAGE.id()));
            Stage s = STAGES.get(player.getUUID());
            if (s != null) {
                end(player.server, s, "冠とともに、舞台も消えた");
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        STAGES.remove(id);
        STAGES.values().removeIf(s -> s.partner.equals(id));
        TEMPO.remove(id);
        TAKES.remove(id);
        if (event.getEntity() instanceof ServerPlayer p) {
            applyTempoSpeed(p, 0, 0);
            for (ResistanceType t : ResistanceType.values()) {
                if (t.hasAttackPoint()) {
                    removeTake(p, t);
                }
            }
        }
    }
}
