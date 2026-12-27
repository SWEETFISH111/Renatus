package io.github.seel110.combat;

import io.github.seel110.Renatus;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 剣士の4列の「芯の仕組み」（design/renatus-swordsman.md）。数値はたたき台。
 *
 * - 閃＝拍子：攻撃のゲージが溜まった瞬間の「ちょうどいい間」に当てるとコンボが積まれる。早すぎても遅すぎても途切れる。
 *   3コンボ目から、途切れるまで毎回会心。「拍子」のマスで使えるようになる
 * - 剛＝崩し：重い一撃を当てるたびに相手が崩れていき、満タンで数秒よろめいて受けるダメージが増える。「溜め斬り」のマスから
 * - 流＝流れと印：受け流し・見切りでいなすたびに流れが溜まり、いなした相手に印。次に自分から斬ると、印の付いた相手すべてへ返し斬り。「受け流し」のマスから
 * - 不動＝根：動かずにいると根が張り、受けるダメージが減って吹き飛ばされにくくなる。歩くと抜け、走る・跳ぶと一気に抜ける。「踏みしめ」のマスから
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class SwordCore {

    private static final ResourceLocation ROOT_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "root");
    private static final ResourceLocation NIO_MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "nio");

    private static final class State {
        // 拍子
        long lastHit = -1000;
        int combo;
        // 流れと印
        int flow;
        final Map<UUID, Long> marks = new HashMap<>();
        long parryStart = -1000;
        long foresightUntil;
        long stanceUntil;
        int stanceCount;
        // 根
        int root;
        int stillTicks;
        int moveTicks;
        // 耐え忍ぶ
        long endureUntil;
        double deferred;
        // 仁王立ち
        long nioUntil;
        boolean nioSaved;
        // 崩し：直前の攻撃のゲージの溜まり具合
        float lastStrength = 1f;
        long lastStrengthAt;
    }

    private static final class Break {
        float gauge;
        long lastHit;
        long brokenUntil;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();
    private static final Map<UUID, Break> BREAKS = new HashMap<>();

    private SwordCore() {
    }

    private static State state(Entity entity) {
        return STATES.computeIfAbsent(entity.getUUID(), k -> new State());
    }

    private static long now(Entity entity) {
        return entity.level().getGameTime();
    }

    // =====================================================================
    // 拍子（閃）
    // =====================================================================

    public static int comboCap(ServerPlayer player) {
        return 5 + (Perks.sword(player, "keen_eye") ? 1 : 0);
    }

    /** ちょうどいい間（tick）：最初0.2秒、間合いの目・冴えで0.05秒ずつ広がる（0.3秒まで） */
    public static int rhythmWindow(ServerPlayer player) {
        return 4 + (Perks.sword(player, "keen_eye") ? 1 : 0) + (Perks.sword(player, "clarity") ? 1 : 0);
    }

    public static int combo(ServerPlayer player) {
        return state(player).combo;
    }

    public static void setCombo(ServerPlayer player, int combo) {
        State s = state(player);
        if (s.combo != combo) {
            s.combo = combo;
            CorePayloads.send(player, "combo", combo, comboCap(player));
        }
    }

    private static void rhythm(ServerPlayer player) {
        State s = state(player);
        long now = now(player);
        float delay = player.getCurrentItemAttackStrengthDelay();
        double sinceFull = now - s.lastHit - delay;
        // 早すぎ（ゲージが溜まりきる前）も、遅すぎも途切れる。通信のずれを見込んで1tickだけ早めを許す
        if (s.lastHit > 0 && sinceFull >= -1 && sinceFull <= rhythmWindow(player)) {
            setCombo(player, Math.min(comboCap(player), s.combo + 1));
        } else {
            setCombo(player, s.lastHit > 0 && sinceFull < -1 ? 0 : 1);
        }
        s.lastHit = now;
    }

    @SubscribeEvent
    public static void onCritical(CriticalHitEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !Perks.sword(player, "rhythm") || !katana(player)) {
            return;
        }
        if (state(player).combo >= 3) {
            event.setCriticalHit(true);
            float multiplier = 1.5f + (Perks.sword(player, "clarity") ? 0.25f : 0f);
            event.setDamageMultiplier(Math.max(event.getDamageMultiplier(), multiplier));
        }
    }

    // =====================================================================
    // 自分から攻撃したとき：拍子・返し斬り・崩しの準備
    // =====================================================================

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getTarget() instanceof LivingEntity target)) {
            return;
        }
        State s = state(player);
        s.lastStrength = player.getAttackStrengthScale(0.5f);
        s.lastStrengthAt = now(player);
        if (Perks.sword(player, "rhythm")) {
            if (katana(player)) {
                rhythm(player);
            } else if (state(player).combo > 0) {
                setCombo(player, 0);
            }
        }
        if (s.flow > 0 && !s.marks.isEmpty() && now(player) >= s.stanceUntil) {
            counterSlash(player, 0.6 + 0.25 * s.flow, target);
        }
    }

    // =====================================================================
    // 流れと印（流）
    // =====================================================================

    public static int flowCap(ServerPlayer player) {
        return 5 + (Perks.sword(player, "circulating_flow") ? 2 : 0);
    }

    private static void addFlow(ServerPlayer player, LivingEntity markTarget) {
        State s = state(player);
        s.flow = Math.min(flowCap(player), s.flow + 1);
        if (markTarget != null) {
            s.marks.put(markTarget.getUUID(), now(player) + 200);
        }
        CorePayloads.send(player, "flow", s.flow, flowCap(player));
        if (Perks.sword(player, "circulating_flow")) {
            Mana.set(player, Math.min(Mana.max(player), Mana.current(player) + 1.5));
        }
    }

    /** 返し斬り：印の付いた相手すべてへ。溜めた流れを全部使う */
    private static void counterSlash(ServerPlayer player, double multiplier, LivingEntity also) {
        State s = state(player);
        ServerLevel level = player.serverLevel();
        if (Perks.sword(player, "keen_senses")) {
            multiplier *= 1.25;
        }
        float damage = (float) (player.getAttributeValue(Attributes.ATTACK_DAMAGE) * multiplier);
        int hits = 0;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(10),
                e -> s.marks.containsKey(e.getUUID()) && e.isAlive() && e != also)) {
            target.invulnerableTime = 0;
            target.hurt(player.damageSources().playerAttack(player), damage);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, target.getX(), target.getY() + target.getBbHeight() / 2, target.getZ(), 1, 0, 0, 0, 0);
            hits++;
        }
        s.marks.clear();
        s.flow = 0;
        CorePayloads.send(player, "flow", 0, flowCap(player));
        if (hits > 0) {
            level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.9f, 1.5f);
        }
    }

    /** 受け流しの構え（JobSkills.PARRY から） */
    public static void startParry(ServerPlayer player) {
        state(player).parryStart = now(player);
    }

    /** いなせる間：0.3秒、研ぎ澄ました感覚で +0.05秒 */
    private static int parryWindow(ServerPlayer player) {
        return 6 + (Perks.sword(player, "keen_senses") ? 1 : 0);
    }

    public static void startForesight(ServerPlayer player, int ticks) {
        state(player).foresightUntil = now(player) + ticks;
    }

    public static void startStance(ServerPlayer player, int ticks) {
        State s = state(player);
        s.stanceUntil = now(player) + ticks;
        s.stanceCount = 0;
        s.marks.clear();
    }

    private static void endStance(ServerPlayer player) {
        State s = state(player);
        double multiplier = 1.0 + 0.25 * s.stanceCount + 0.2 * s.flow;
        player.serverLevel().sendParticles(ParticleTypes.SWEEP_ATTACK, player.getX(), player.getY() + 1, player.getZ(), 8, 2, 0.3, 2, 0);
        counterSlash(player, multiplier, null);
        s.stanceCount = 0;
    }

    // =====================================================================
    // 根（不動）
    // =====================================================================

    public static int rootCap(ServerPlayer player) {
        return 5 + (Perks.sword(player, "settled_hips") ? 2 : 0);
    }

    public static void setRoot(ServerPlayer player, int root) {
        State s = state(player);
        root = Math.max(0, Math.min(rootCap(player), root));
        if (s.root != root) {
            s.root = root;
            CorePayloads.send(player, "root", root, rootCap(player));
            var kb = player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (kb != null) {
                kb.removeModifier(ROOT_MODIFIER);
                if (root > 0) {
                    kb.addTransientModifier(new AttributeModifier(ROOT_MODIFIER, 0.1 * root, AttributeModifier.Operation.ADD_VALUE));
                }
            }
        }
    }

    private static void tickRoot(ServerPlayer player, State s) {
        if (!Perks.sword(player, "stomp")) {
            if (s.root > 0) {
                setRoot(player, 0);
            }
            return;
        }
        if (now(player) < s.nioUntil) {
            setRoot(player, rootCap(player));
            return;
        }
        double dx = player.getX() - player.xo;
        double dz = player.getZ() - player.zo;
        boolean still = dx * dx + dz * dz < 1.0E-4;
        if (player.isSprinting() || !player.onGround()) {
            s.stillTicks = 0;
            s.moveTicks = 0;
            if (s.root > 0 && (player.isSprinting() || player.getDeltaMovement().y > 0.1)) {
                setRoot(player, 0);
            }
            return;
        }
        if (still) {
            s.moveTicks = 0;
            s.stillTicks++;
            int interval = Perks.sword(player, "trained_legs") ? 16 : 20;
            if (s.stillTicks >= interval) {
                s.stillTicks = 0;
                setRoot(player, s.root + 1);
            }
        } else {
            s.stillTicks = 0;
            s.moveTicks++;
            int interval = Perks.sword(player, "settled_hips") ? 40 : 20;
            if (s.moveTicks >= interval) {
                s.moveTicks = 0;
                setRoot(player, s.root - 1);
            }
        }
        // 鋼の意志：根が最大のあいだ、自然回復が少し速い
        if (s.root >= rootCap(player) && Perks.sword(player, "iron_will") && player.tickCount % 40 == 0
                && player.getHealth() < player.getMaxHealth()) {
            player.heal(0.5f);
        }
    }

    public static void startEndure(ServerPlayer player, int ticks) {
        State s = state(player);
        s.endureUntil = now(player) + ticks;
    }

    public static void startNio(ServerPlayer player, int ticks) {
        State s = state(player);
        s.nioUntil = now(player) + ticks;
        s.nioSaved = false;
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(NIO_MODIFIER);
            speed.addTransientModifier(new AttributeModifier(NIO_MODIFIER, -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        setRoot(player, rootCap(player));
    }

    private static void endNio(ServerPlayer player) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(NIO_MODIFIER);
        }
    }

    // =====================================================================
    // 崩し（剛）
    // =====================================================================

    /** 崩れているか */
    public static boolean isBroken(LivingEntity target) {
        Break b = BREAKS.get(target.getUUID());
        return b != null && now(target) < b.brokenUntil;
    }

    /** 閃（拍子）は刀を持っているときだけ（2026-12-27 ちびちゃん） */
    public static boolean katana(LivingEntity entity) {
        return io.github.seel110.smith.GearTypes.weapon(entity.getMainHandItem()) == io.github.seel110.smith.GearTypes.Weapon.KATANA;
    }

    /** 崩し（剛）は大剣を持っているときだけ溜まる（2026-12-27 ちびちゃん） */
    public static boolean greatsword(LivingEntity entity) {
        return io.github.seel110.smith.GearTypes.weapon(entity.getMainHandItem()) == io.github.seel110.smith.GearTypes.Weapon.GREATSWORD;
    }

    /** 崩しを加える（1で満タン）。崩しは「溜め斬り」のマスを持っている人が、大剣を持っているときだけ溜められる */
    public static void addBreak(ServerPlayer attacker, LivingEntity target, float amount) {
        if (!Perks.sword(attacker, "charge_slash") || !greatsword(attacker)) {
            return;
        }
        addBreakForced(attacker, target, amount);
    }

    /** 崩しを加える（土を宿した武器など、マスがなくても溜まるもの） */
    public static void addBreakForced(ServerPlayer attacker, LivingEntity target, float amount) {
        if (amount <= 0) {
            return;
        }
        if (Perks.sword(attacker, "heavy_step")) {
            amount *= 1.3f;
        }
        Break b = BREAKS.computeIfAbsent(target.getUUID(), k -> new Break());
        long now = now(target);
        if (now < b.brokenUntil) {
            return;
        }
        b.gauge += amount;
        b.lastHit = now;
        if (b.gauge >= 1f) {
            b.gauge = 0;
            int ticks = Perks.sword(attacker, "crushing_force") ? 90 : 60;
            b.brokenUntil = now + ticks;
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 6, false, true));
            target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, ticks, 1, false, true));
            if (target instanceof Mob mob) {
                mob.getNavigation().stop();
            }
            ServerLevel level = attacker.serverLevel();
            level.playSound(null, target.blockPosition(), SoundEvents.SHIELD_BREAK, SoundSource.PLAYERS, 1f, 0.7f);
            level.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight(), target.getZ(), 16, 0.4, 0.3, 0.4, 0.2);
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(attacker, new CorePayloads.Gauge(target.getId(), 0, ticks));
        } else {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(attacker, new CorePayloads.Gauge(target.getId(), b.gauge, 0));
        }
    }

    /** 崩れた相手が受けるダメージの倍率 */
    private static float brokenMultiplier(Entity attacker) {
        return attacker != null && Perks.sword(attacker, "crushing_force") ? 1.5f : 1.3f;
    }

    // =====================================================================
    // ダメージを受けるとき
    // =====================================================================

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        DamageSource source = event.getSource();
        // 崩れている相手は受けるダメージが増える
        if (isBroken(target)) {
            event.setAmount(event.getAmount() * brokenMultiplier(source.getEntity()));
        }
        if (!(target instanceof ServerPlayer player)) {
            return;
        }
        State s = STATES.get(player.getUUID());
        if (s == null) {
            return;
        }
        long now = now(player);
        LivingEntity attacker = source.getEntity() instanceof LivingEntity living && living != player ? living : null;
        ServerLevel level = player.serverLevel();
        boolean bypass = source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY);

        // 流水の構え：構えているあいだ、受けた攻撃をすべて捌き、攻撃してきた相手に印
        if (now < s.stanceUntil && !bypass && (attacker != null || source.getDirectEntity() instanceof Projectile)) {
            event.setCanceled(true);
            s.stanceCount++;
            if (attacker != null) {
                s.marks.put(attacker.getUUID(), now + 200);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.6f, 1.6f);
            return;
        }
        // 見切り：飛んでくる矢や魔法を弾き落とす
        if (now < s.foresightUntil && source.getDirectEntity() instanceof Projectile projectile) {
            event.setCanceled(true);
            projectile.discard();
            addFlow(player, attacker);
            level.playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.8f, 1.8f);
            level.sendParticles(ParticleTypes.CRIT, player.getX(), player.getEyeY(), player.getZ(), 6, 0.3, 0.3, 0.3, 0.1);
            return;
        }
        // 受け流し：構えた直後の0.3秒は、何体から来ても・どの方向からでもいなす。外したら半分
        long sinceParry = now - s.parryStart;
        if (sinceParry >= 0 && sinceParry <= 20 && !bypass && (attacker != null || source.getDirectEntity() instanceof Projectile)) {
            if (sinceParry <= parryWindow(player)) {
                event.setCanceled(true);
                if (attacker != null) {
                    attacker.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 12, 4, false, false));
                    attacker.knockback(0.5, player.getX() - attacker.getX(), player.getZ() - attacker.getZ());
                }
                addFlow(player, attacker);
                level.playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 1.3f);
                level.sendParticles(ParticleTypes.CRIT, player.getX(), player.getY() + 1.2, player.getZ(), 10, 0.4, 0.4, 0.4, 0.2);
                return;
            }
            event.setAmount(event.getAmount() * 0.5f);
        }
        // 柳の身：受けたあと少しのあいだ足が速くなる
        if (Perks.sword(player, "willow") && attacker != null) {
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 40, 1, false, false, true));
        }
        if (bypass) {
            return;
        }
        // 根：1つにつき受けるダメージ −4%
        if (s.root > 0) {
            event.setAmount(event.getAmount() * (1f - 0.04f * s.root));
        }
        // 仁王立ち：受けるダメージを大きく減らす。一度だけ、倒れるはずの一撃をHP1で耐える
        if (now < s.nioUntil) {
            event.setAmount(event.getAmount() * 0.4f);
            if (!s.nioSaved && event.getAmount() >= player.getHealth()) {
                s.nioSaved = true;
                event.setAmount(Math.max(0, player.getHealth() - 1f));
                level.playSound(null, player.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.5f, 1.4f);
                player.displayClientMessage(Component.literal("《踏みとどまった》").withStyle(ChatFormatting.GOLD), true);
            }
        }
        // 耐え忍ぶ：受けたダメージの半分を、あとで少しずつ受ける
        if (now < s.endureUntil) {
            float half = event.getAmount() * 0.5f;
            s.deferred += half;
            event.setAmount(event.getAmount() - half);
        }
    }

    /** 崩しは、実際に入ったダメージの大きさで溜まる（軽い攻撃ではほとんど溜まらない） */
    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || event.getNewDamage() <= 0
                || !event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)) {
            return;
        }
        LivingEntity target = event.getEntity();
        State s = state(player);
        float strength = now(player) - s.lastStrengthAt <= 1 ? s.lastStrength : 1f;
        float weight = strength >= 0.9f ? 1f : 0.15f;
        float amount = weight * event.getNewDamage() / (10f + target.getMaxHealth() * 0.25f);
        addBreak(player, target, amount);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        BREAKS.remove(event.getEntity().getUUID());
        // 耐え忍ぶあいだに敵を倒すと、まだ受けていない分が消える
        if (event.getSource().getEntity() instanceof ServerPlayer player) {
            State s = STATES.get(player.getUUID());
            if (s != null && now(player) < s.endureUntil && s.deferred > 0) {
                s.deferred = 0;
                player.displayClientMessage(Component.literal("《痛みを振り払った》").withStyle(ChatFormatting.GREEN), true);
            }
        }
        if (event.getEntity() instanceof ServerPlayer player) {
            State s = STATES.get(player.getUUID());
            if (s != null) {
                s.deferred = 0;
                s.combo = 0;
                s.flow = 0;
                s.marks.clear();
                setRoot(player, 0);
            }
        }
    }

    // =====================================================================
    // 毎tick
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        State s = STATES.get(player.getUUID());
        if (s == null) {
            if (Perks.sword(player, "stomp")) {
                s = state(player);
            } else {
                return;
            }
        }
        long now = now(player);
        // コンボは3秒攻撃しないと途切れる
        if (s.combo > 0 && now - s.lastHit > 60) {
            setCombo(player, 0);
        }
        // 印は10秒で消える
        if (!s.marks.isEmpty() && player.tickCount % 20 == 0) {
            s.marks.values().removeIf(until -> until < now);
        }
        // 流水の構えが解けた瞬間に返し斬り
        if (s.stanceUntil > 0 && now >= s.stanceUntil) {
            s.stanceUntil = 0;
            endStance(player);
        }
        if (s.nioUntil > 0 && now >= s.nioUntil) {
            s.nioUntil = 0;
            endNio(player);
        }
        if (now < s.nioUntil && player.tickCount % 20 == 0) {
            // 周りの敵の狙いを自分に集める
            for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(12),
                    m -> m instanceof net.minecraft.world.entity.monster.Enemy && m.isAlive())) {
                mob.setTarget(player);
            }
        }
        tickRoot(player, s);
        // 耐え忍んだ分を、少しずつ受ける（0.5秒ごと）
        if (s.deferred > 0 && player.tickCount % 10 == 0) {
            if (Perks.sword(player, "thick_body")) {
                s.deferred *= 0.95; // 少しずつ減っていく
            }
            float take = (float) Math.min(s.deferred, 1.0);
            s.deferred -= take;
            if (s.deferred < 0.05) {
                s.deferred = 0;
            }
            if (player.getHealth() > take) {
                player.setHealth(player.getHealth() - take);
            } else {
                player.hurt(player.damageSources().generic(), take);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
        if (event.getEntity() instanceof ServerPlayer player) {
            endNio(player);
            var kb = player.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (kb != null) {
                kb.removeModifier(ROOT_MODIFIER);
            }
        }
    }

    // ===== 剛の溜め斬りの息切れ =====

    public static void breathless(ServerPlayer player) {
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 1, false, true));
        player.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 40, 1, false, true));
        player.displayClientMessage(Component.literal("《溜めすぎて息が切れた》").withStyle(ChatFormatting.GRAY), true);
    }

    /** 瞬閃などで使う：見ている先の相手か、近い敵を並べる */
    public static List<LivingEntity> nearbyEnemies(ServerPlayer player, double radius) {
        return Targets.enemiesNear(player, radius);
    }

    static Vec3 behind(LivingEntity target, Vec3 from) {
        Vec3 dir = target.position().subtract(from);
        Vec3 flat = new Vec3(dir.x, 0, dir.z);
        if (flat.lengthSqr() < 1.0E-4) {
            flat = new Vec3(1, 0, 0);
        }
        return target.position().add(flat.normalize().scale(target.getBbWidth() / 2 + 0.8));
    }
}
