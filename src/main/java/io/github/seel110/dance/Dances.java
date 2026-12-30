package io.github.seel110.dance;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.network.CorePayloads;
import io.github.seel110.skill.SkillActions;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.stats.Mana;
import io.github.seel110.tree.Perks;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 踊り子の芯の仕組み（design/renatus-dancer.md）。
 *
 * - 熱気（0〜100）：舞っているあいだ、動き回るほど（1tickに0.3。弾む足取りで1.5倍）、攻撃をかわすほど（+8）溜まる。
 *   舞っていて止まっていると1tickに0.5、舞っていなければ1冷める
 * - 舞いは一度に一つだけ。舞いの効き目＝(0.6＋0.4×熱気/100)×観客の倍率。舞っているあいだ毎秒、魔素を 2＋4×熱気/100 使う（魔素の自然回復は止まらない）。始める・切り替えるときに魔素5
 * - 大舞台の上だけ、熱気が冷めず、前の舞いが残って二つ重なる
 * - 観客：16ブロック以内で、こちらを向いている生き物（敵も数える。10人まで）。観客のマスで1人ごとに+8%。独り舞台なら最低3人
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Dances {

    public enum Dance {
        LIGHT("light_dance", "軽やかな舞", ParticleTypes.NOTE),
        HASTEN("hasten_dance", "急き立ての舞", ParticleTypes.CRIT),
        CYCLE("cycle_dance", "巡りの舞", ParticleTypes.END_ROD),
        BEWILDER("bewilder_dance", "惑わしの舞", ParticleTypes.WITCH),
        ENTRANCE("entrance_dance", "見とれの舞", ParticleTypes.HEART),
        FRENZY("frenzy_dance", "狂騒の舞", ParticleTypes.ANGRY_VILLAGER),
        CELEBRATION("celebration_dance", "祝いの舞", ParticleTypes.HAPPY_VILLAGER),
        // 剣舞姫だけの舞（1.0.39。BladeDance）
        DUEL("duel_dance", "果し合いの舞", ParticleTypes.CRIT),
        BLOODMIST("blood_mist_dance", "血煙の舞", ParticleTypes.DAMAGE_INDICATOR),
        BLOOM("mad_bloom_dance", "狂い咲きの舞", ParticleTypes.CHERRY_LEAVES),
        CHALLENGE("challenge_dance", "挑みの舞", ParticleTypes.ANGRY_VILLAGER),
        // 影舞だけの舞（1.0.41。ShadowDance）
        SCATTER("scatter_dance", "散華の舞", ParticleTypes.CHERRY_LEAVES),
        DEEPSHADE("deep_shade_dance", "深影の舞", ParticleTypes.SMOKE),
        FEAST("shade_feast_dance", "影喰いの舞", ParticleTypes.SOUL);

        public final String id;
        public final String label;
        public final ParticleOptions particle;

        Dance(String id, String label, ParticleOptions particle) {
            this.id = id;
            this.label = label;
            this.particle = particle;
        }
    }

    static final class State {
        double heat;
        /** 最後に跳んだ・殴った時刻（冷めない猶予） */
        long lastBeat;
        Dance dance;
        Dance second;
        int danceTicks;
        Vec3 stage;
        long stageUntil;
        long dodgedAt = -1000;
        int lastHeatShown = -1;
    }

    /** 群舞に誘われた仲間 */
    record Invite(UUID dancer, long until) {
    }

    static final double DRAIN_BASE = 2.0;
    static final double DRAIN_HEAT = 4.0;
    static final double SWITCH_COST = 5.0;
    static final double JUMP_HEAT = 3.0;
    /** 舞っているあいだ、1tickごとにひとりでに溜まる熱気（仮） */
    static final double PASSIVE_HEAT = 0.1;
    static final double HIT_HEAT = 2.0;
    static final Map<UUID, State> STATES = new HashMap<>();
    static final Map<UUID, Invite> INVITED = new HashMap<>();
    private static final Map<UUID, long[]> BEATS = new HashMap<>();
    private static final Set<UUID> WAS_GROUND = new HashSet<>();
    private static final Set<UUID> WAS_SNEAK = new HashSet<>();
    /** 大団円を受けた人 → いつまで */
    static final Map<UUID, Long> FINALE = new HashMap<>();
    /** おひねり：村（64ブロック四方）と日 */
    private static final Set<String> TIPPED = new HashSet<>();

    static final String BEWILDERED = "dance_bewildered";
    static final String ENTRANCED = "dance_entranced";
    static final String FRENZIED = "dance_frenzied";
    static final String CHARMED = "dance_charmed";
    static final String STEP = "dance_step";
    static final String THOUSAND = "dance_thousand";
    static final String CLAP = "dance_clap";
    static final String AFTERGLOW = "dance_afterglow";

    /** 魅了された相手 → 踊り子 */
    static final Map<UUID, UUID> CHARMER = new HashMap<>();

    private Dances() {
    }

    static State state(Player player) {
        return STATES.computeIfAbsent(player.getUUID(), k -> new State());
    }

    /** 魅了しているあいだ、そのモブを操っている踊り子（貢献度。いなければ null） */
    public static UUID charmerOf(net.minecraft.world.entity.Entity mob) {
        UUID charmer = CHARMER.get(mob.getUUID());
        return charmer != null && mob instanceof LivingEntity l && SkillStates.active(l, CHARMED) ? charmer : null;
    }

    /** 舞っているか（魔素の自然回復を止める） */
    public static boolean isDancing(Player player) {
        State s = STATES.get(player.getUUID());
        return s != null && s.dance != null;
    }

    public static double heat(Player player) {
        State s = STATES.get(player.getUUID());
        return s == null ? 0 : s.heat;
    }

    public static Dance current(Player player) {
        State s = STATES.get(player.getUUID());
        return s == null ? null : s.dance;
    }

    public static boolean dancing(Player player, Dance dance) {
        State s = STATES.get(player.getUUID());
        return s != null && (s.dance == dance || (s.second == dance && onStage(player, s)));
    }

    public static void addHeat(Player player, double amount) {
        State s = state(player);
        s.heat = Math.max(0, Math.min(100, s.heat + amount));
    }

    static boolean onStage(Player player, State s) {
        return s.stage != null && player.level().getGameTime() <= s.stageUntil && player.position().distanceTo(s.stage) <= 8;
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    /** 舞いを始める・切り替える・やめる。舞いは一つだけ（大舞台の上では前の舞いが残る） */
    static boolean toggle(ServerPlayer player, Dance dance) {
        State s = state(player);
        if (s.dance == dance) {
            s.dance = null;
            s.second = null;
            say(player, dance.label + "をやめた");
            return true;
        }
        // 始める・切り替えるときにも魔素を払う
        if (!Mana.consume(player, SWITCH_COST)) {
            say(player, "魔素が足りない");
            return false;
        }
        if (s.dance != null) {
            if (onStage(player, s)) {
                s.second = s.dance;
            } else {
                s.second = null;
                if (!Perks.dancer(player, "dance_seam")) {
                    s.heat *= 0.5;
                }
            }
        }
        s.dance = dance;
        s.danceTicks = 0;
        say(player, dance.label + (s.second != null ? "（" + s.second.label + "と重ねて）" : ""));
        return true;
    }

    /** 観客の数（こちらを向いている生き物。敵も数える） */
    public static int audience(ServerPlayer player) {
        int n = 0;
        for (LivingEntity e : player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(16),
                e -> e != player && e.isAlive() && !(e instanceof ArmorStand) && !(e instanceof io.github.seel110.spirit.Spirit))) {
            boolean watching;
            if (e instanceof Mob mob && mob.getTarget() == player) {
                watching = true;
            } else {
                Vec3 to = player.position().add(0, 1, 0).subtract(e.getEyePosition()).normalize();
                watching = e.getViewVector(1f).normalize().dot(to) > 0.8;
            }
            Invite inv = INVITED.get(e.getUUID());
            if ((watching && e.hasLineOfSight(player)) || (inv != null && inv.dancer().equals(player.getUUID()))) {
                n++;
            }
            if (n >= 10) {
                break;
            }
        }
        if (Perks.dancer(player, "solo_stage")) {
            n = Math.max(n, 3);
        }
        return n;
    }

    public static double power(ServerPlayer player) {
        double p = 0.6 + 0.4 * heat(player) / 100;
        if (Perks.dancer(player, "audience")) {
            p *= 1 + 0.08 * audience(player);
        }
        return p;
    }

    static double range(ServerPlayer player) {
        return Perks.dancer(player, "allure") ? 12 : 8;
    }

    static List<LivingEntity> enemies(ServerPlayer player) {
        List<LivingEntity> list = new ArrayList<>(Targets.enemiesNear(player, range(player)));
        list.removeIf(e -> e instanceof io.github.seel110.spirit.Spirit);
        return list;
    }

    static boolean isBoss(LivingEntity e) {
        // バニラのボス印に加えて、Renatus のボス（ウォーデン・ウィザー・ドラゴン・エルダーガーディアン）と育ちきったユニーク（2026-12-30）
        return e.getType().is(Tags.EntityTypes.BOSSES) || io.github.seel110.monster.MobElements.specialWall(e) >= 10;
    }

    /** ボス級に対して、完全にかわす状態（ステップ・千の舞）が当たりを消せる確率 */

    // =====================================================================
    // 毎tick
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        beats(player);
        finale(player);
        State s = STATES.get(player.getUUID());
        if (s == null) {
            return;
        }
        boolean stage = onStage(player, s);
        if (s.stage != null && player.level().getGameTime() > s.stageUntil) {
            s.stage = null;
            s.second = null;
        }
        if (s.dance != null) {
            s.danceTicks++;
            DanceFx.trail(player, s.dance, s.heat, s.danceTicks);
            double moved = player.position().subtract(player.xo, player.yo, player.zo).horizontalDistance();
            // 舞っているあいだは、熱気がひとりでに溜まり続ける（毎秒2。2026-12-26 ちびちゃん）。動く・跳ぶ・殴るとさらに溜まる
            double bouncy = Perks.dancer(player, "bouncy_step") ? 1.5 : 1;
            addHeat(player, PASSIVE_HEAT * bouncy);
            if (moved > 0.08) {
                addHeat(player, 0.3 * bouncy);
            }
            if (player.tickCount % 20 == 0) {
                // 舞いの魔素：熱気が高いほど多く使う（熱気0で毎秒2、100で毎秒6。仮。2026-12-26 ちびちゃん）
                if (!Mana.consume(player, DRAIN_BASE + DRAIN_HEAT * s.heat / 100.0)) {
                    s.dance = null;
                    s.second = null;
                    say(player, "魔素が尽きて、舞いが止まった");
                } else {
                    // 舞いで付けた効果・癒しは、踊り子の貢献（相手を弱らせた・仲間を支えた）
                    io.github.seel110.growth.Contribution.runAs(player, () -> pulse(player, s));
                }
            }
        } else if (!stage) {
            addHeat(player, -1 * io.github.seel110.job.JobBonus.reduce(player, io.github.seel110.job.JobBonus.Bonus.HEAT_COOLING)
                    * BladeDance.coolingFactor(player) * ShadowDance.coolingFactor(player));
        }
        int shown = (int) Math.round(s.heat / 10);
        if (shown != s.lastHeatShown) {
            s.lastHeatShown = shown;
            CorePayloads.send(player, "heat", shown, 10);
        }
    }

    /** 1秒ごとの舞いの効き目 */
    static void pulse(ServerPlayer player, State s) {
        double power = power(player);
        ServerLevel level = player.serverLevel();
        List<Dance> active = new ArrayList<>();
        active.add(s.dance);
        if (s.second != null && s.second != s.dance && onStage(player, s)) {
            active.add(s.second);
        }
        List<LivingEntity> allies = Targets.alliesAround(player, player.position(), 8);
        if (!allies.contains(player)) {
            allies.add(player);
        }
        for (Dance d : active) {
            if (!ShadowDance.inShade(player)) {
                level.sendParticles(d.particle, player.getX(), player.getY() + 1.8, player.getZ(), 3, 0.8, 0.3, 0.8, 0.02);
            }
            switch (d) {
                case LIGHT -> allies.forEach(a -> a.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 40, power >= 1.1 ? 1 : 0, true, true)));
                case HASTEN -> allies.forEach(a -> a.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, 40, power >= 1.1 ? 2 : 1, true, true)));
                case CYCLE -> allies.forEach(a -> {
                    if (a instanceof ServerPlayer sp) {
                        SkillActions.reduceCooldowns(sp, (int) Math.round(10 * power));
                    }
                });
                case BEWILDER -> enemies(player).forEach(e -> {
                    SkillStates.start(e, BEWILDERED, 30);
                    io.github.seel110.growth.Contribution.debuff(e, player, 1.5);
                });
                case ENTRANCE -> enemies(player).forEach(e -> {
                    double chance = 0.2 * power * (Perks.dancer(player, "allure") ? 1.3 : 1);
                    // 強さ比べ：はるかに強い相手ほど見とれない（ボスだけの例外ではなく、だれにでも同じ）
                    double r = io.github.seel110.dance.BladeDance.power(e) / Math.max(1, io.github.seel110.dance.BladeDance.power(player));
                    if (r > 3) {
                        chance *= 3 / r;
                    }
                    if (player.getRandom().nextDouble() < chance) {
                        int ticks = e instanceof Player ? 10 : 20;
                        SkillStates.start(e, ENTRANCED, ticks);
                        e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ticks, 9, false, false));
                        if (e instanceof Mob mob) {
                            mob.getNavigation().stop();
                        }
                        level.sendParticles(ParticleTypes.HEART, e.getX(), e.getY() + e.getBbHeight() + 0.3, e.getZ(), 2, 0.2, 0.1, 0.2, 0);
                    }
                });
                case FRENZY -> {
                    List<LivingEntity> foes = enemies(player);
                    for (LivingEntity e : foes) {
                        if (e instanceof Mob mob && !(e instanceof Player)) {
                            List<LivingEntity> others = new ArrayList<>(foes);
                            others.remove(e);
                            others.removeIf(o -> o instanceof Player);
                            if (!others.isEmpty()) {
                                mob.setTarget(others.get(player.getRandom().nextInt(others.size())));
                                // 狂騒で同士討ちさせたダメージは、踊り子の貢献
                                io.github.seel110.growth.Contribution.influence(mob, player, 60);
                            }
                        } else {
                            SkillStates.start(e, FRENZIED, 30);
                        }
                    }
                }
                case CHALLENGE -> BladeDance.challenge(player);
                case DUEL, BLOODMIST, BLOOM, SCATTER, DEEPSHADE, FEAST -> {
                    // 効き目は BladeDance（打ち合い・ダメージ）で
                }
                case CELEBRATION -> {
                    for (LivingEntity a : allies) {
                        a.heal((float) (0.5 * power));
                        if (a instanceof ServerPlayer sp && s.danceTicks % 80 < 20) {
                            sp.getFoodData().eat(1, 0.2f);
                        }
                    }
                }
            }
        }
        // 高揚：熱気がいっぱいなら、仲間の魔素も戻る
        if (s.heat >= 90 && Perks.dancer(player, "elation")) {
            for (LivingEntity a : allies) {
                Mana.set(a, Math.min(Mana.max(a), Mana.current(a) + 2));
            }
        }
        tip(player, s);
        // 舞い続けると踊り子の熟練度も貯まる（5秒ごとに、魔法を1回使ったのと同じだけ）
        if (s.danceTicks % 100 < 20) {
            io.github.seel110.job.ProficiencyEvents.onDance(player);
        }
    }

    /** おひねり：村で舞うと村人が喜ぶ（10秒舞うと。一つの村で1日に一度） */
    static void tip(ServerPlayer player, State s) {
        if (!Perks.dancer(player, "tip") || s.danceTicks < 200) {
            return;
        }
        var villagers = player.serverLevel().getEntitiesOfClass(AbstractVillager.class, player.getBoundingBox().inflate(16));
        if (villagers.isEmpty()) {
            return;
        }
        var v = villagers.get(0).blockPosition();
        String key = player.getUUID() + "/" + player.serverLevel().dimension().location() + "/" + (v.getX() >> 6) + "," + (v.getZ() >> 6)
                + "/" + player.serverLevel().getDayTime() / 24000;
        if (!TIPPED.add(key)) {
            return;
        }
        player.addEffect(new MobEffectInstance(MobEffects.HERO_OF_THE_VILLAGE, 2400, 0));
        int emeralds = 1 + player.getRandom().nextInt(Math.min(3, villagers.size()));
        player.spawnAtLocation(new ItemStack(Items.EMERALD, emeralds));
        if (player.getRandom().nextBoolean()) {
            player.spawnAtLocation(new ItemStack(Items.BREAD, 2));
        }
        player.serverLevel().sendParticles(ParticleTypes.HAPPY_VILLAGER, player.getX(), player.getY() + 1, player.getZ(), 20, 1.5, 0.8, 1.5, 0);
        say(player, "村人たちが喜んで、おひねりをくれた");
    }

    /** 群舞：誘われた仲間がジャンプやしゃがみで拍子を合わせると、踊り子の熱気が増える（0.5秒に一度、+2） */
    static void beats(ServerPlayer player) {
        Invite inv = INVITED.get(player.getUUID());
        boolean ground = player.onGround();
        boolean sneak = player.isShiftKeyDown();
        boolean jumped = WAS_GROUND.contains(player.getUUID()) && !ground && player.getDeltaMovement().y > 0;
        boolean crouched = sneak && !WAS_SNEAK.contains(player.getUUID());
        if (ground) {
            WAS_GROUND.add(player.getUUID());
        } else {
            WAS_GROUND.remove(player.getUUID());
        }
        // 舞っているあいだ、跳ぶと熱気が溜まる（拍子をとる）
        State self = STATES.get(player.getUUID());
        if (jumped && self != null && self.dance != null) {
            addHeat(player, JUMP_HEAT);
            self.lastBeat = player.serverLevel().getGameTime();
        }
        if (sneak) {
            WAS_SNEAK.add(player.getUUID());
        } else {
            WAS_SNEAK.remove(player.getUUID());
        }
        if (inv == null) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        if (now > inv.until()) {
            INVITED.remove(player.getUUID());
            return;
        }
        ServerPlayer host = player.getServer().getPlayerList().getPlayer(inv.dancer());
        Dance hostDance = host == null ? null : current(host);
        if (hostDance != null && host.level() == player.level() && host.distanceTo(player) <= 16) {
            DanceFx.partner(player, hostDance, (int) now);
        }
        if (jumped || crouched) {
            long[] last = BEATS.computeIfAbsent(player.getUUID(), k -> new long[]{-100});
            if (now - last[0] >= 10) {
                last[0] = now;
                ServerPlayer dancer = player.getServer().getPlayerList().getPlayer(inv.dancer());
                if (dancer != null) {
                    addHeat(dancer, 2);
                    player.serverLevel().sendParticles(ParticleTypes.NOTE, player.getX(), player.getY() + 2.1, player.getZ(), 1, 0, 0, 0, 0);
                    DanceFx.beat(player, current(dancer));
                }
            }
        }
    }

    /** 大団円を受けているあいだ、再使用の時間も速く進む（1秒に1秒ぶん余計に） */
    static void finale(ServerPlayer player) {
        Long until = FINALE.get(player.getUUID());
        if (until == null) {
            return;
        }
        if (player.serverLevel().getGameTime() > until) {
            FINALE.remove(player.getUUID());
            return;
        }
        if (player.tickCount % 20 == 0) {
            SkillActions.reduceCooldowns(player, 20);
        }
    }

    // =====================================================================
    // ダメージ
    // =====================================================================

    @SubscribeEvent
    public static void onDamage(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        var source = event.getSource();
        LivingEntity attacker = source.getEntity() instanceof LivingEntity l ? l : null;
        // 惑わし・見とれ：攻撃が外れる
        if (attacker != null && attacker != target) {
            if (SkillStates.active(attacker, ENTRANCED)) {
                event.setCanceled(true);
                return;
            }
            if (SkillStates.active(attacker, BEWILDERED) && attacker.getRandom().nextDouble() < 0.25) {
                event.setCanceled(true);
                if (target.level() instanceof ServerLevel level) {
                    level.sendParticles(ParticleTypes.WITCH, target.getX(), target.getY() + 1, target.getZ(), 4, 0.3, 0.3, 0.3, 0);
                }
                return;
            }
            // 魅了：魅了したモンスターは踊り子たちを攻めない。プレイヤーは踊り子たちへの攻撃が6割に
            UUID charmer = CHARMER.get(attacker.getUUID());
            if (charmer != null && SkillStates.active(attacker, CHARMED) && io.github.seel110.party.Party.isAlly(target, attacker) == false
                    && (target.getUUID().equals(charmer) || (target instanceof Player tp && io.github.seel110.party.Party.sameParty(charmer, tp.getUUID())))) {
                if (attacker instanceof Player) {
                    event.setAmount(event.getAmount() * 0.6f);
                } else {
                    event.setCanceled(true);
                    return;
                }
            }
        }
        // 狂騒（プレイヤー）：近くにいる誰かに当たることがある（味方にも）
        if (attacker instanceof Player && source.getDirectEntity() == attacker && SkillStates.active(attacker, FRENZIED)
                && attacker.getRandom().nextDouble() < 0.3) {
            List<LivingEntity> near = target.level().getEntitiesOfClass(LivingEntity.class, target.getBoundingBox().inflate(3),
                    e -> e != attacker && e != target && e.isAlive() && !(e instanceof ArmorStand));
            if (!near.isEmpty()) {
                LivingEntity other = near.get(attacker.getRandom().nextInt(near.size()));
                float amount = event.getAmount();
                event.setCanceled(true);
                SkillStates.end(attacker, FRENZIED);
                other.hurt(source, amount);
                SkillStates.start(attacker, FRENZIED, 20);
                return;
            }
        }
        // 踊り子が受ける：ステップのあいだは当たらない（千の舞は確率）。しなやかな体（1割）と揺らめく影（舞っているとき、熱気ぶん最大25%）でかわす
        if (target instanceof ServerPlayer dancer && attacker != null && attacker != dancer
                && !source.is(net.minecraft.world.damagesource.DamageTypes.SONIC_BOOM)) {
            // ボスだけの例外はなし（2026-12-30 ちびちゃん）。かわす力も「強さ比べ」：相手が自分の3倍より強いほど、かわしにくい
            // （かわす確率 ×3/強さの比）。ウォーデンの音波はもともと音なので、かわせない
            double ratio = io.github.seel110.dance.BladeDance.power(attacker) / Math.max(1, io.github.seel110.dance.BladeDance.power(dancer));
            double reach = ratio > 3 ? 3 / ratio : 1;
            // 千の舞は確実にはかわさない（B案）。確実にかわすのはステップ（短いあいだだけ）
            boolean full = SkillStates.active(dancer, STEP);
            boolean dodge = full && dancer.getRandom().nextDouble() < reach;
            if (!dodge && !full) {
                double chance = 0;
                if (Perks.dancer(dancer, "supple")) {
                    chance += 0.1;
                }
                if (Perks.dancer(dancer, "shimmer") && current(dancer) != null) {
                    chance += 0.25 * heat(dancer) / 100;
                }
                // 踊り子のボーナス（就いている間だけ）
                chance += io.github.seel110.job.JobBonus.value(dancer, io.github.seel110.job.JobBonus.Bonus.DODGE);
                if (SkillStates.active(dancer, THOUSAND)) {
                    chance += 0.30 + 0.15 * heat(dancer) / 100;
                }
                chance = Math.min(chance, 0.75); // どれだけ重ねても4回に1回は当たる
                chance *= reach;
                dodge = chance > 0 && dancer.getRandom().nextDouble() < chance;
            }
            if (dodge) {
                event.setCanceled(true);
                addHeat(dancer, 8);
                state(dancer).dodgedAt = dancer.level().getGameTime();
                if (Perks.dancer(dancer, "afterglow")) {
                    SkillStates.start(dancer, AFTERGLOW, 60);
                }
                DanceFx.dodge(dancer);
                return;
            }
        }
        // 踊り子・仲間が殴る：手拍子（次の一撃+20%）、余韻（かわした直後の一撃×1.5）、熱の刃（熱気ぶん最大×1.4）
        if (attacker instanceof ServerPlayer player && source.getDirectEntity() == player) {
            // 舞いながら殴ると熱気が溜まる
            State st = STATES.get(player.getUUID());
            if (st != null && st.dance != null) {
                addHeat(player, HIT_HEAT);
                st.lastBeat = player.serverLevel().getGameTime();
            }
            float mul = 1;
            if (SkillStates.active(player, CLAP)) {
                mul *= 1.2f;
                SkillStates.end(player, CLAP);
            }
            if (SkillStates.active(player, AFTERGLOW)) {
                mul *= 1.5f;
                SkillStates.end(player, AFTERGLOW);
            }
            if (Perks.dancer(player, "heat_blade")) {
                mul *= (float) (1 + 0.4 * heat(player) / 100);
            }
            if (mul != 1) {
                event.setAmount(event.getAmount() * mul);
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        STATES.remove(id);
        INVITED.remove(id);
        BEATS.remove(id);
        WAS_GROUND.remove(id);
        WAS_SNEAK.remove(id);
        FINALE.remove(id);
        DanceFx.forget(id);
    }
}
