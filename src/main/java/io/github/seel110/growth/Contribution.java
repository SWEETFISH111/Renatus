package io.github.seel110.growth;

import io.github.seel110.Renatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 貢献度（2026-12-26 ちびちゃん：とどめ以外でも、貢献に応じて糧が入るように）。design/renatus-contribution.md。
 *
 * モブごとに「誰がどれだけ貢献したか」を覚えておき、倒れたときに糧を貢献の割合で分ける。メモリにだけ持ち、
 * 30秒なにも起きなければ忘れる。数値はすべて仮。
 *
 * - 与えたダメージ：その量がそのまま重み
 * - 自分が動かしたモブのダメージ：味方モブ（飼い慣らした動物・精霊・錬成生命・手下）、魅了・狂騒で操ったモブ → 持ち主・踊り子に
 * - 弱らせた：技能・舞いで相手に悪い効果を与えた（効果1つにつき 2＋長さ3秒ごとに1、最大10）。惑わし・見とれの舞は1秒ごとに1.5
 * - 支えた：仲間を強める・癒すと、しばらく（効果の長さ、癒しは10秒）その仲間が与えたダメージの3割が支えた人にも入る
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Contribution {

    /** 何もなければ忘れるまでの時間（tick） */
    private static final long EXPIRE = 600;
    /** 支えた人に入る割合 */
    public static final double SUPPORT_SHARE = 0.3;
    /** とどめを刺した人の上乗せ（糧の山に対する割合） */
    public static final double LAST_HIT_BONUS = 0.2;
    /** 貢献した人がもらえる最低の割合（糧の山に対して） */
    public static final double MIN_SHARE = 0.05;

    private static final class Entry {
        final Map<UUID, Double> weights = new LinkedHashMap<>();
        long last;
    }

    private record Link(UUID player, long until) {
    }

    private static final Map<UUID, Entry> ENTRIES = new HashMap<>();
    /** モブ → それを操っている人（狂騒など。魅了は Dances.CHARMER を見る） */
    private static final Map<UUID, Link> INFLUENCE = new HashMap<>();
    /** 仲間 → 支えている人 */
    private static final Map<UUID, Link> SUPPORT = new HashMap<>();
    /** いま技能・舞いを使っている人（そのあいだに付いた効果・癒しは、この人のしたこと） */
    private static ServerPlayer actor;

    /** いま技能・舞いを使っている人（いなければ null） */
    public static ServerPlayer actor() {
        return actor;
    }

    private Contribution() {
    }

    // ===== 記録する =====

    public static void add(LivingEntity victim, UUID player, double weight) {
        if (weight <= 0 || victim instanceof Player || victim.level().isClientSide()) {
            return;
        }
        Entry e = ENTRIES.computeIfAbsent(victim.getUUID(), k -> new Entry());
        e.weights.merge(player, weight, Double::sum);
        e.last = victim.level().getGameTime();
    }

    /** 相手を弱らせた（技能の悪い効果など） */
    public static void debuff(LivingEntity victim, ServerPlayer player, double weight) {
        add(victim, player.getUUID(), weight);
    }

    /** モブを操っている（狂騒など）。ticks のあいだ、そのモブのダメージはこの人の貢献 */
    public static void influence(Entity mob, ServerPlayer player, int ticks) {
        INFLUENCE.put(mob.getUUID(), new Link(player.getUUID(), mob.level().getGameTime() + ticks));
    }

    /** 仲間を支えた。ticks のあいだ、その仲間のダメージの3割がこの人の貢献にもなる */
    public static void support(LivingEntity ally, ServerPlayer supporter, int ticks) {
        if (ally == supporter || !(ally instanceof Player)) {
            return;
        }
        long until = ally.level().getGameTime() + ticks;
        Link old = SUPPORT.get(ally.getUUID());
        if (old == null || !old.player().equals(supporter.getUUID()) || old.until() < until) {
            SUPPORT.put(ally.getUUID(), new Link(supporter.getUUID(), until));
        }
    }

    /** 技能・舞いを使っているあいだ（付いた効果や癒しを、この人のしたことにする） */
    public static void runAs(ServerPlayer player, Runnable run) {
        ServerPlayer before = actor;
        actor = player;
        try {
            run.run();
        } finally {
            actor = before;
        }
    }

    public static <T> T callAs(ServerPlayer player, java.util.function.Supplier<T> call) {
        ServerPlayer before = actor;
        actor = player;
        try {
            // 技能の中で出た傷は、その人の能動の攻撃（使って伸びる攻撃点）
            return io.github.seel110.resistance.AttackGrowth.during(player, call);
        } finally {
            actor = before;
        }
    }

    // ===== 倒れたとき =====

    /** その相手の貢献をとり出して忘れる（重みの表。なければ空） */
    public static Map<UUID, Double> take(LivingEntity victim) {
        Entry e = ENTRIES.remove(victim.getUUID());
        INFLUENCE.remove(victim.getUUID());
        return e == null ? Map.of() : e.weights;
    }

    // ===== 拾う =====

    /** ダメージ：与えた人・動かしていた人・支えていた人 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamaged(LivingDamageEvent.Post event) {
        LivingEntity victim = event.getEntity();
        float amount = event.getNewDamage();
        if (amount <= 0 || victim instanceof Player || victim.level().isClientSide()) {
            return;
        }
        Entity src = event.getSource().getEntity();
        if (src == null || src == victim) {
            return;
        }
        long now = victim.level().getGameTime();
        double dealt = Math.min(amount, victim.getMaxHealth() + amount); // 削った量（とどめの余りは数えすぎない程度に）
        if (src instanceof ServerPlayer player) {
            add(victim, player.getUUID(), dealt);
            Link s = SUPPORT.get(player.getUUID());
            if (s != null && s.until() >= now && !s.player().equals(player.getUUID())) {
                add(victim, s.player(), dealt * SUPPORT_SHARE);
            }
            return;
        }
        UUID owner = controller(src, now);
        if (owner != null) {
            add(victim, owner, dealt);
        }
    }

    /** そのモブを動かしている人（持ち主・魅了・狂騒・手下の主） */
    static UUID controller(Entity src, long now) {
        if (src instanceof OwnableEntity own && own.getOwnerUUID() != null) {
            return own.getOwnerUUID();
        }
        if (io.github.seel110.race.Minions.isMinion(src)) {
            return io.github.seel110.race.Minions.ownerOf(src);
        }
        UUID charmer = io.github.seel110.dance.Dances.charmerOf(src);
        if (charmer != null) {
            return charmer;
        }
        Link inf = INFLUENCE.get(src.getUUID());
        if (inf != null && inf.until() >= now) {
            return inf.player();
        }
        return null;
    }

    /** 技能・舞いのあいだに付いた効果：悪い効果は相手を弱らせた貢献、よい効果は仲間を支えた */
    @SubscribeEvent
    public static void onEffect(MobEffectEvent.Added event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        ServerPlayer by = event.getEffectSource() instanceof ServerPlayer p ? p : actor;
        if (by == null || by == target) {
            return;
        }
        var inst = event.getEffectInstance();
        boolean harmful = inst.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL;
        if (harmful && !(target instanceof Player)) {
            debuff(target, by, Math.min(10, 2 + inst.getDuration() / 60.0));
        } else if (!harmful && target instanceof Player) {
            support(target, by, Math.max(100, Math.min(1200, inst.getDuration())));
        }
    }

    /** 技能・舞いのあいだの癒し：仲間を支えた（10秒） */
    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (actor != null && event.getEntity() instanceof Player ally && ally != actor && !ally.level().isClientSide()) {
            support(ally, actor, 200);
        }
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide() && !(event.getEntity() instanceof Player)) {
            // 読み込み外になった・消えた（倒れたときは先に take されている）
            ENTRIES.remove(event.getEntity().getUUID());
            INFLUENCE.remove(event.getEntity().getUUID());
        }
    }

    /** 30秒ごとに、古いものを忘れる */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 600 != 0) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        ENTRIES.values().removeIf(e -> now - e.last > EXPIRE);
        INFLUENCE.values().removeIf(l -> l.until() < now);
        SUPPORT.values().removeIf(l -> l.until() < now);
    }
}
