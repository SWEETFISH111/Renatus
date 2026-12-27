package io.github.seel110.death;

import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 瀕死（design/renatus-medicine.md「瀕死」）。プレイヤーだけ。
 * - HPが0になると瀕死になる。30秒で死ぬ。Gキー（諦める）でいつでもそのまま死ねるので、ソロは今と変わらない
 * - 這うことしかできない（攻撃・アイテム・ブロックの操作もできない）。自然回復しない
 * - モブは瀕死の人に興味を失い、攻撃もしない。ただし溶岩や爆発のような周りのダメージは受ける（受けたら死ぬ）
 * - PvP：瀕死の相手にとどめを刺せる（刺されたらその場で死ぬ）
 * - 助け起こし：誰でもできる。何も持たずに瀕死の人を右クリックし続ける（3秒）と、HPが少し戻って起き上がる
 * - /kill や奈落のような、無敵を貫くダメージでは瀕死にならずにそのまま死ぬ
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Downed {

    public static final int DOWNED_TICKS = 600;
    public static final int REVIVE_TICKS = 60;
    private static final ResourceLocation SLOW = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "downed");

    private record State(int ticks, DamageSource source) {
    }

    private record Revive(UUID target, int progress, long last) {
    }

    private static final Map<UUID, State> DOWNED = new HashMap<>();
    private static final Map<UUID, Revive> REVIVING = new HashMap<>();
    /** 本当に死なせるときの目印（LivingDeathEvent を通す） */
    private static final java.util.Set<UUID> DYING = new java.util.HashSet<>();

    private Downed() {
    }

    public static boolean isDowned(LivingEntity entity) {
        return DOWNED.containsKey(entity.getUUID());
    }

    /** 瀕死の残りtick（瀕死でなければ0） */
    public static int ticksLeft(LivingEntity entity) {
        State state = DOWNED.get(entity.getUUID());
        return state == null ? 0 : Math.max(1, state.ticks());
    }

    /** 救命の手：自分で起き上がった時刻（10分に一度だけ） */
    private static final Map<UUID, Long> SELF_RISE = new HashMap<>();

    /** 瀕死の残り時間を延ばす（医師の「延命」）。延ばせたら true */
    public static boolean extend(ServerPlayer player, int ticks) {
        State state = DOWNED.get(player.getUUID());
        if (state == null) {
            return false;
        }
        DOWNED.put(player.getUUID(), new State(Math.min(DOWNED_TICKS * 3, state.ticks() + ticks), state.source()));
        broadcast(player, state.ticks() + ticks);
        return true;
    }

    /** 助け起こす（ほかの仕組みから） */
    public static void rise(ServerPlayer player, float health) {
        if (!isDowned(player)) {
            return;
        }
        clear(player);
        io.github.seel110.gift.GiftCounters.add(player, "rose_from_downed", 1);
        player.setHealth(Math.min(player.getMaxHealth(), health));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6f, 1.4f);
    }

    // ===== 瀕死になる =====

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isSpectator()) {
            return;
        }
        UUID id = player.getUUID();
        if (DYING.remove(id) || DOWNED.containsKey(id)) {
            clear(player);
            return; // 本当に死ぬ
        }
        DamageSource source = event.getSource();
        // 無敵を貫くダメージでは瀕死にならない（魂の絶対のダメージは除く：対人でも瀕死を経る）
        if ((source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && !source.is(io.github.seel110.damage.DamageEvents.SOUL_ABSOLUTE))
                || player.isCreative() || io.github.seel110.damage.TrueKill.active(player)) {
            return;
        }
        event.setCanceled(true);
        // 残命の異能：一日に一度、瀕死になる瞬間に踏みとどまる
        if (io.github.seel110.gift.GiftEffects.lastBreath(player)) {
            return;
        }
        player.setHealth(1.0f);
        DOWNED.put(id, new State(io.github.seel110.gift.Gifts.has(player, "indomitable") ? DOWNED_TICKS * 3 / 2 : DOWNED_TICKS, source));
        io.github.seel110.gift.GiftEffects.onAllyDowned(player);
        io.github.seel110.gift.Crowns.onDowned(player, source);
        player.setForcedPose(Pose.SWIMMING);
        player.stopUsingItem();
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(SLOW);
            speed.addTransientModifier(new AttributeModifier(SLOW, -0.75, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        var jump = player.getAttribute(Attributes.JUMP_STRENGTH);
        if (jump != null) {
            jump.removeModifier(SLOW);
            jump.addTransientModifier(new AttributeModifier(SLOW, -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        // 狙っていたモブは興味を失う
        for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(32), m -> m.getTarget() == player)) {
            mob.setTarget(null);
        }
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_HURT, SoundSource.PLAYERS, 1f, 0.6f);
        player.sendSystemMessage(Component.literal("《意識が遠のいていく……》").withStyle(ChatFormatting.DARK_RED));
        broadcast(player, DOWNED_TICKS);
        // 周りのプレイヤーに知らせる
        for (ServerPlayer other : player.serverLevel().players()) {
            if (other != player && other.distanceTo(player) < 64) {
                other.sendSystemMessage(Component.empty().append(player.getDisplayName())
                        .append(" が瀕死です（何も持たずに右クリックし続けると助け起こせる）").withStyle(ChatFormatting.RED));
            }
        }
    }

    private static void broadcast(ServerPlayer player, int ticks) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, new DeathPayloads.DownedState(player.getId(), ticks));
    }

    private static void clear(ServerPlayer player) {
        DOWNED.remove(player.getUUID());
        player.setForcedPose(null);
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(SLOW);
        }
        var jump = player.getAttribute(Attributes.JUMP_STRENGTH);
        if (jump != null) {
            jump.removeModifier(SLOW);
        }
        broadcast(player, 0);
    }

    /** 本当に死なせる（時間切れ・諦める・ログアウト） */
    private static void die(ServerPlayer player) {
        State state = DOWNED.get(player.getUUID());
        DamageSource source = state != null ? state.source() : player.damageSources().generic();
        clear(player);
        DYING.add(player.getUUID());
        player.setHealth(0.0f);
        player.die(source);
        DYING.remove(player.getUUID());
    }

    public static void giveUp(ServerPlayer player) {
        if (isDowned(player)) {
            die(player);
        }
    }

    // ===== 瀕死のあいだ =====

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        State state = DOWNED.get(player.getUUID());
        if (state == null) {
            return;
        }
        // 蘇生の冠：魂の灯（近くの冠の持ち主が、瀕死の時間をゆっくりにする）
        if (player.isAlive() && io.github.seel110.crown.ReworkedCrowns.holdsDowned(player)) {
            return;
        }
        int ticks = state.ticks() - 1;
        if (ticks <= 0 || !player.isAlive()) {
            die(player);
            return;
        }
        // 救命の手：瀕死になって5秒後、20%の確率で自分で起き上がる（HP1）。一度起き上がったら10分は起きない
        if (ticks == DOWNED_TICKS - 100 && io.github.seel110.tree.Perks.doctor(player, "lifesaver")) {
            long now = player.serverLevel().getGameTime();
            Long last = SELF_RISE.get(player.getUUID());
            if ((last == null || now - last >= 12000) && player.getRandom().nextFloat() < 0.2f) {
                SELF_RISE.put(player.getUUID(), now);
                rise(player, 1.0f);
                player.sendSystemMessage(Component.literal("《医師の体が覚えていた。自分で起き上がった》").withStyle(ChatFormatting.GREEN));
                return;
            }
        }
        // 不屈の異能：10秒ごとに1割の確率で、自分で起き上がる（体力4）
        if (ticks % 200 == 0 && io.github.seel110.gift.Gifts.has(player, "indomitable") && player.getRandom().nextFloat() < 0.1f) {
            rise(player, 4.0f);
            player.sendSystemMessage(Component.literal("《まだ倒れない》").withStyle(ChatFormatting.GREEN));
            return;
        }
        DOWNED.put(player.getUUID(), new State(ticks, state.source()));
        player.setForcedPose(Pose.SWIMMING);
        if (ticks % 20 == 0) {
            broadcast(player, ticks);
        }
    }

    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (isDowned(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !isDowned(player)) {
            return;
        }
        var attacker = event.getSource().getEntity();
        if (attacker instanceof Player) {
            // とどめ（2026-12-27）：前は Float.MAX のダメージを通していて、それが受けた・与えたダメージの記録や
            // 耐性・攻撃点の伸び、プレイログに無限大として残っていた。ダメージは通さず、その場で倒す
            event.setCanceled(true);
            DamageSource finishing = event.getSource();
            player.setHealth(0);
            player.die(finishing);
        } else if (attacker instanceof LivingEntity) {
            event.setCanceled(true); // モブは瀕死の人を攻撃しない
        }
        // それ以外（溶岩・爆発・落下など）はそのまま受ける → HPが0になれば死ぬ
    }

    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        if (event.getNewAboutToBeSetTarget() != null && isDowned(event.getNewAboutToBeSetTarget())
                && !(event.getEntity() instanceof Player)) {
            event.setCanceled(true);
        }
    }

    // 瀕死のあいだは何もできない
    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (isDowned(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseItem(PlayerInteractEvent.RightClickItem event) {
        if (isDowned(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseBlock(PlayerInteractEvent.RightClickBlock event) {
        if (isDowned(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onBreakBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (isDowned(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && isDowned(player)) {
            die(player);
        }
        REVIVING.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target && isDowned(target) && event.getEntity() instanceof ServerPlayer watcher) {
            PacketDistributor.sendToPlayer(watcher, new DeathPayloads.DownedState(target.getId(), DOWNED.get(target.getUUID()).ticks()));
        }
    }

    // ===== 助け起こし =====

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !(event.getTarget() instanceof ServerPlayer target)
                || !(event.getEntity() instanceof ServerPlayer helper) || isDowned(helper) || helper.isShiftKeyDown()
                || !helper.getMainHandItem().isEmpty()) {
            return;
        }
        if (!isDowned(target)) {
            return;
        }
        event.setCanceled(true);
        long now = helper.serverLevel().getGameTime();
        Revive revive = REVIVING.get(helper.getUUID());
        int progress = 0;
        if (revive != null && revive.target().equals(target.getUUID()) && now - revive.last() <= 10) {
            progress = revive.progress() + (int) (now - revive.last());
        }
        // 救命の手：助け起こす時間が半分になり、起き上がったときのHPが多くなる
        boolean lifesaver = io.github.seel110.tree.Perks.doctor(helper, "lifesaver");
        int needed = lifesaver ? REVIVE_TICKS / 2 : REVIVE_TICKS;
        if (progress >= needed) {
            REVIVING.remove(helper.getUUID());
            clear(target);
            io.github.seel110.gift.GiftCounters.add(target, "rose_from_downed", 1);
            io.github.seel110.playlog.PlayLog.count(helper, "downed", "revived_others", 1);
            io.github.seel110.playlog.PlayLog.count(target, "downed", "revived_by_others", 1);
            io.github.seel110.playlog.EventLog.revived(helper, target);
            target.setHealth(Math.min(target.getMaxHealth(), lifesaver ? 12.0f : 6.0f));
            target.serverLevel().playSound(null, target.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6f, 1.4f);
            Component text = Component.empty().append(helper.getDisplayName()).append(" が ").append(target.getDisplayName())
                    .append(" を助け起こした").withStyle(ChatFormatting.GREEN);
            helper.sendSystemMessage(text);
            target.sendSystemMessage(text);
            return;
        }
        REVIVING.put(helper.getUUID(), new Revive(target.getUUID(), progress, now));
        int bars = Math.min(10, progress * 10 / needed);
        Component bar = Component.literal("助け起こしています  " + "█".repeat(bars) + "░".repeat(10 - bars)).withStyle(ChatFormatting.GREEN);
        helper.displayClientMessage(bar, true);
        target.displayClientMessage(bar, true);
    }
}
