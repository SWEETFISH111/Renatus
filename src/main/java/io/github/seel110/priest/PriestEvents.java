package io.github.seel110.priest;

import io.github.seel110.Renatus;
import io.github.seel110.curse.CurseMarks;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.party.Party;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Channels;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 神官のパッシブ（聖なるオーラ）と、歌っているあいだの制限。
 *
 * 聖なるオーラ（祓い2段目）：神官はいつも聖の力をまとっている。強さ＝神官の聖の強さ（1＋聖の攻撃点）＋1。
 * - 周り（6ブロック）の魔のものは、力の差（オーラの強さ − 相手の格）で効き方が変わる
 *   - 差が3以上（ずっと格下）：動けなくなる（鈍足V・弱体化。狙いも外れる）
 *   - 差が1〜2：オーラの中で少しずつ焼ける（1秒に 差×1 の聖のダメージ）
 *   - 差が0以下：効かない
 * - 相手の格＝聖の耐性 ＋ 上位種なら2 ＋ ボスなら6 ＋ 最大HP/20
 * - 周りの仲間：聖と魔のダメージを15%軽くする（聖の耐性が少し上がるかわり。仮）。呪いもときどき1つ弱める
 * - 自分の近接攻撃：魔のものには+1.5、ほかには+0.5
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PriestEvents {

    private static final double AURA_RADIUS = 6;

    private PriestEvents() {
    }

    public static boolean hasAura(LivingEntity entity) {
        return Perks.priest(entity, "holy_aura");
    }

    /** オーラの強さ＝聖の強さ＋1（覚えたばかりでも、ゾンビのような弱いアンデッドは少し焼ける） */
    public static int auraStrength(LivingEntity priest) {
        return PriestSkills.holyStrength(priest) + 1;
    }

    /** 相手の格（聖なるオーラと比べる） */
    public static int tier(LivingEntity e) {
        int tier = DamageCalculator.effectiveResistance(e, ResistanceType.HOLY);
        if (MobVariants.of(e).isPresent()) {
            tier += 2;
        }
        if (e.getType().is(Tags.EntityTypes.BOSSES)) {
            tier += 6;
        }
        return tier + (int) (e.getMaxHealth() / 20);
    }

    private static boolean AURA_HIT = false;

    @SubscribeEvent
    public static void onKnockback(net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent event) {
        if (AURA_HIT) {
            event.setCanceled(true);
        }
    }

    /** オーラの1秒ぶんの働き（テストからも呼ぶ） */
    public static void pulseAura(ServerPlayer priest) {
        int strength = auraStrength(priest);
        ServerLevel level = priest.serverLevel();
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, priest.getBoundingBox().inflate(AURA_RADIUS),
                e -> e != priest && e.isAlive() && PriestSkills.isUnholy(e) && e.distanceTo(priest) <= AURA_RADIUS
                        && !Party.isAlly(priest, e))) {
            int diff = strength - tier(e);
            if (diff >= 3) {
                e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 4, false, true));
                e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 30, 1, false, true));
                if (e instanceof Mob mob) {
                    mob.getNavigation().stop();
                    mob.setTarget(null);
                }
                level.sendParticles(ParticleTypes.END_ROD, e.getX(), e.getY() + e.getBbHeight(), e.getZ(), 3, 0.2, 0.2, 0.2, 0.01);
            } else if (diff >= 1) {
                e.invulnerableTime = 0;
                // オーラのダメージでは吹き飛ばさない（2026-12-26 ちびちゃん）
                AURA_HIT = true;
                try {
                    e.hurt(PriestSkills.holy(priest), diff);
                } finally {
                    AURA_HIT = false;
                }
                level.sendParticles(ParticleTypes.WAX_OFF, e.getX(), e.getY() + 1, e.getZ(), 4, 0.3, 0.4, 0.3, 0.02);
            }
        }
    }

    /** オーラの中の仲間（自分を含む）の呪いを、ときどき（1秒に20%）1つ弱める */
    public static void cleanseAllies(ServerPlayer priest) {
        int strength = auraStrength(priest);
        for (Player ally : priest.serverLevel().getEntitiesOfClass(Player.class, priest.getBoundingBox().inflate(AURA_RADIUS),
                p -> p.distanceTo(priest) <= AURA_RADIUS && (p == priest || Party.isAlly(priest, p)))) {
            if (CurseMarks.isCursed(ally) && priest.getRandom().nextFloat() < 0.2f) {
                CurseMarks.weaken(ally, strength);
            }
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0 || !player.isAlive()
                || player.isSpectator() || !hasAura(player) || io.github.seel110.stats.Passives.off(player, "priest_aura")) {
            return;
        }
        pulseAura(player);
        cleanseAllies(player);
    }

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        var source = event.getSource();
        // 自分の近接攻撃に聖の力が少し乗る
        if (source.getEntity() instanceof ServerPlayer attacker && source.getDirectEntity() == attacker && hasAura(attacker)) {
            event.setAmount(event.getAmount() + (PriestSkills.isUnholy(victim) ? 1.5f : 0.5f));
        }
        // 周りの仲間は聖・魔に少し強くなる
        String path = source.typeHolder().unwrapKey().map(k -> k.location().getPath()).orElse("");
        if (victim instanceof Player && (path.startsWith("holy") || path.startsWith("dark"))) {
            boolean shielded = !victim.level().getEntitiesOfClass(Player.class, victim.getBoundingBox().inflate(AURA_RADIUS),
                    p -> p != source.getEntity() && hasAura(p) && (p == victim || Party.isAlly(p, victim))).isEmpty();
            if (shielded) {
                event.setAmount(event.getAmount() * 0.85f);
            }
        }
    }

    /** 歌っているあいだは攻撃できない */
    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && PriestSkills.isSinging(player)) {
            event.setCanceled(true);
            player.displayClientMessage(Component.literal("歌っているあいだは攻撃できない").withStyle(ChatFormatting.GRAY), true);
        }
    }

    /** 聖水の割れたところ：魔のものにすぐ聖のダメージ（6）を与えてアンデッドだけ燃やす。ほかの敵には2。周りの呪いを1つ弱める */
    public static void shatterHolyWater(ServerPlayer thrower, net.minecraft.world.phys.Vec3 at) {
        ServerLevel level = thrower.serverLevel();
        var box = new net.minecraft.world.phys.AABB(at, at).inflate(2.5);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, box, e -> e.isAlive() && e.position().distanceTo(at) <= 3)) {
            if (e == thrower || Party.isAlly(thrower, e)) {
                CurseMarks.weaken(e, 1);
                continue;
            }
            CurseMarks.weaken(e, 1);
            if (PriestSkills.isUnholy(e)) {
                e.invulnerableTime = 0;
                e.hurt(PriestSkills.holy(thrower), 6);
                if (e.getType().is(net.minecraft.tags.EntityTypeTags.UNDEAD)) {
                    e.igniteForSeconds(4);
                }
            } else if (e instanceof net.minecraft.world.entity.monster.Enemy || e instanceof Player) {
                e.invulnerableTime = 0;
                e.hurt(PriestSkills.holy(thrower), 2);
            }
        }
        level.sendParticles(ParticleTypes.SPLASH, at.x, at.y + 0.3, at.z, 40, 1.2, 0.3, 1.2, 0.2);
        level.sendParticles(ParticleTypes.END_ROD, at.x, at.y + 0.5, at.z, 20, 1.2, 0.5, 1.2, 0.05);
        level.playSound(null, net.minecraft.core.BlockPos.containing(at), net.minecraft.sounds.SoundEvents.SPLASH_POTION_BREAK,
                net.minecraft.sounds.SoundSource.PLAYERS, 1f, 1.2f);
    }

    static boolean channeling(ServerPlayer p) {
        return Channels.isChanneling(p);
    }
}
