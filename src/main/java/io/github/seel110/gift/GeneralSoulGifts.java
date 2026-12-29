package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityStruckByLightningEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 九生の舞から分けて作った、一般の魂の異能（2026-12-27 ちびちゃん）。取るのは「難しさ」ではなく「偶然が重ならないと起きない」条件。
 * どれも魂の異能らしく戦い方が変わる強さだが、九生の舞よりは一段弱い。どれも強すぎる相手には薄れる（SoulMarks.fade）。
 * 道（その人の歩みで育つ）と目覚めの銘・世界が気づくは SoulMarks。数は design/renatus-soul-gifts-v2.md
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GeneralSoulGifts {

    public static final String KYUSHI = "kyushi";
    public static final String FUNERAL = "funeral";
    public static final String SIGNPOST = "signpost";
    public static final String CALLED = "called";
    public static final String STRAY = "stray";
    public static final String RAINNIGHT = "rainnight";
    public static final String COUNTER = "counter";

    private static final ResourceLocation MOD_SIGN_ARMOR = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_signpost_armor");
    private static final ResourceLocation MOD_STRAY_SPEED = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_stray_speed");
    private static final ResourceLocation MOD_STRAY_RES = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_stray_res");

    private GeneralSoulGifts() {
    }

    static double c(ServerPlayer p, String k) {
        return Profiles.get(p).soul().counter(k);
    }

    static void set(ServerPlayer p, String k, double v) {
        Profiles.update(p, pr -> pr.withSoul(pr.soul().withCounter(k, v)));
    }

    static void add(ServerPlayer p, String k, double v) {
        Profiles.update(p, pr -> pr.withSoul(pr.soul().withCounterAdded(k, v)));
    }

    static boolean on(ServerPlayer p, String key) {
        return SoulGifts.activeKey(p, key);
    }

    static int stage(ServerPlayer p, String key) {
        return SoulGifts.roadStage(p, key);
    }

    /** 目覚める（まだ持っていなければ） */
    static void awaken(ServerPlayer p, String key, String how) {
        if (SoulGifts.ownsKey(p, key) || SoulGifts.def(key).isEmpty()) {
            return;
        }
        p.sendSystemMessage(Component.literal("魂の奥で、何かが形を結ぶ――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY));
        if (SoulGifts.grant(p, key, how)) {
            ResourceLocation id = SoulMarks.soulId(key);
            p.sendSystemMessage(Component.literal("魂の異能に目覚めた：").withStyle(ChatFormatting.LIGHT_PURPLE)
                    .append(SoulGifts.name(id).copy().withStyle(ChatFormatting.LIGHT_PURPLE))
                    .append(Component.literal(SoulGifts.isLit(p, id) ? "（灯した）" : "（魂の器がいっぱい。寝床の近くで灯し替えられる）").withStyle(ChatFormatting.GRAY)));
        }
    }

    /** 半分まで来たら一度だけ、何が近いかをぼかして知らせる（？？？のヒント） */
    static void hint(ServerPlayer p, String key, double progress, double goal, String text) {
        if (SoulGifts.ownsKey(p, key) || progress < goal / 2) {
            return;
        }
        String flag = "sg.hint." + key;
        if (c(p, flag) > 0) {
            return;
        }
        set(p, flag, 1);
        p.sendSystemMessage(Component.literal("《" + text + "》").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.ITALIC));
    }

    static boolean night(ServerLevel level) {
        return !level.dimensionType().hasFixedTime() && !level.isDay();
    }

    /** 夜の通し番号（日をまたいでも同じ夜） */
    static long nightId(ServerLevel level) {
        long t = level.getDayTime();
        long day = t / 24000;
        return (t % 24000) < 12000 ? day - 1 : day;
    }

    static ServerPlayer killer(LivingDeathEvent event) {
        Entity src = event.getSource().getEntity();
        if (src instanceof ServerPlayer sp) {
            return sp;
        }
        if (src != null && event.getEntity().level() instanceof ServerLevel level) {
            UUID master = io.github.seel110.artifice.Barriers.masterOf(src);
            if (master != null) {
                return level.getServer().getPlayerList().getPlayer(master);
            }
        }
        return null;
    }

    // =====================================================================
    // 九死の猫：倒れる一撃を踏みとどまる（5分に1回。道で短く）。そのあと10秒、攻撃と速さが大きく上がる
    // 条件：体力1以下から生き延びることを、ちがう日に9回
    // =====================================================================

    static final double[] KYUSHI_COOLDOWN_MIN = {5, 4, 3.5, 3, 2.5};

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onLethal(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !on(player, KYUSHI)) {
            return;
        }
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || (event.getSource().getEntity() instanceof LivingEntity a && SoulMarks.fade(player, a) <= 0)) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        int st = stage(player, KYUSHI);
        long cd = (long) (KYUSHI_COOLDOWN_MIN[Math.min(st, 4)] * 60 * 20);
        if (now < c(player, "sg.kyushi.ready")) {
            return;
        }
        event.setCanceled(true);
        set(player, "sg.kyushi.ready", now + cd);
        add(player, "sg.kyushi.road", 1);
        player.setHealth(Math.max(4f, player.getMaxHealth() * 0.2f));
        player.invulnerableTime = 30;
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 200, 1 + st / 2, false, true));
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 1 + st / 3, false, true));
        ServerLevel level = player.serverLevel();
        level.sendParticles(ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 25, 0.6, 0.8, 0.6, 0.06);
        level.playSound(null, player.blockPosition(), SoundEvents.CAT_HISS, SoundSource.PLAYERS, 1.0f, 1.0f);
        player.sendSystemMessage(Component.literal("《九死に一生――猫は、まだ倒れない》").withStyle(ChatFormatting.DARK_PURPLE));
    }

    /** 体力1以下から生き延びた日を数える */
    @SubscribeEvent
    public static void onSurvive(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive() || event.getNewDamage() <= 0 || player.getHealth() > 1.0f) {
            return;
        }
        long day = player.serverLevel().getDayTime() / 24000 + 1;
        if (c(player, "sg.kyushi.lastday") == day) {
            return;
        }
        set(player, "sg.kyushi.lastday", day);
        add(player, "sg.kyushi.days", 1);
        double n = c(player, "sg.kyushi.days");
        hint(player, KYUSHI, n, 9, "幾度も死の縁から戻ってきた――そのたびに、何かが残っていく");
        if (n >= 9) {
            awaken(player, KYUSHI, "九度目の死の縁から戻って");
        }
    }

    // =====================================================================
    // 葬送の舞：舞っているあいだ、魂が5つ（道で9まで）巡り、敵へ飛ぶ（魂の属性）
    // 条件：新月の夜に、舞いながら20体を倒す（ひと晩で）
    // =====================================================================

    @SubscribeEvent
    public static void onDanceTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().getGameTime() % 2 != 0 || !on(player, FUNERAL)
                || io.github.seel110.dance.Dances.current(player) == null || NineLivesDance.has(player)) {
            return;
        }
        int st = stage(player, FUNERAL);
        float dmg = (float) (0.8 + st * 0.4 + io.github.seel110.damage.DamageCalculator.attackPoint(player, ResistanceType.SOUL) * 0.4);
        NineLivesDance.soulDance(player, Math.min(9, 5 + st), dmg);
    }

    // =====================================================================
    // 屍の道標：倒した場所に印が残る。印の上では攻撃・守り・回復がまとめて上がる。印は倒すほど広がる
    // 条件：同じ場所（半径8）で、100体を倒す
    // =====================================================================

    record Mark(String dim, double x, double y, double z, int kills) {
        double radius() {
            return 4 + Math.min(8, kills / 25.0);
        }
    }

    static List<Mark> marks(ServerPlayer player) {
        CompoundTag tag = SoulMarks.Store.get(player.server).of(player.getUUID());
        List<Mark> out = new ArrayList<>();
        for (Tag t : tag.getList("signpost", Tag.TAG_COMPOUND)) {
            CompoundTag m = (CompoundTag) t;
            out.add(new Mark(m.getString("dim"), m.getDouble("x"), m.getDouble("y"), m.getDouble("z"), m.getInt("k")));
        }
        return out;
    }

    static void saveMarks(ServerPlayer player, List<Mark> marks) {
        SoulMarks.Store store = SoulMarks.Store.get(player.server);
        ListTag list = new ListTag();
        for (Mark m : marks) {
            CompoundTag t = new CompoundTag();
            t.putString("dim", m.dim());
            t.putDouble("x", m.x());
            t.putDouble("y", m.y());
            t.putDouble("z", m.z());
            t.putInt("k", m.kills());
            list.add(t);
        }
        store.of(player.getUUID()).put("signpost", list);
        store.setDirty();
    }

    static Mark onMark(ServerPlayer player) {
        String dim = player.level().dimension().location().toString();
        for (Mark m : marks(player)) {
            if (m.dim().equals(dim) && player.position().distanceToSqr(m.x(), m.y(), m.z()) <= m.radius() * m.radius()) {
                return m;
            }
        }
        return null;
    }

    // =====================================================================
    // 呼ばれた魂：倒した敵の魂が30秒（道で長く）味方として戦う（3体まで）
    // 条件：ユニークが進化した瞬間（5秒以内）に、そのユニークを倒す
    // =====================================================================

    private static final Map<UUID, List<long[]>> CALLED_SOULS = new HashMap<>();

    // =====================================================================
    // 迷い猫：拠点（寝床・なければ世界の始まり）から遠いほど、速さ・攻撃・耐性が上がる（1万mで大きく）
    // 条件：一つのいのちで、拠点に戻らず（128m以内に入らず）1万m歩く
    // =====================================================================

    private static final Map<UUID, Vec3> LAST_POS = new HashMap<>();

    static double distFromBase(ServerPlayer player) {
        BlockPos base = player.getRespawnPosition() != null && player.getRespawnDimension() == player.level().dimension()
                ? player.getRespawnPosition() : player.serverLevel().getSharedSpawnPos();
        double dx = player.getX() - base.getX(), dz = player.getZ() - base.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.isEndConquered()) {
            set(player, "sg.stray.walk", 0);
            LAST_POS.remove(player.getUUID());
        }
    }

    // =====================================================================
    // 雨夜の殺め手：雨や雷の夜、攻撃が大きく上がり、倒すたびに体力が戻る
    // 条件：雷雨の夜に、雷に打たれた生き物を倒す
    // =====================================================================

    @SubscribeEvent
    public static void onLightning(EntityStruckByLightningEvent event) {
        if (!event.getEntity().level().isClientSide()) {
            event.getEntity().getPersistentData().putLong("renatus_struck", event.getEntity().level().getGameTime());
        }
    }

    static boolean rainyNight(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        return night(level) && level.isRainingAt(player.blockPosition().above());
    }

    // =====================================================================
    // 魂を数える者：100体ごとに、次の1分、攻撃が上がる（倒した数が多いほど伸びる）。倒した数が見える
    // 条件：1000体目と10000体目を、どちらも素手で倒す
    // =====================================================================

    static double counterPct(ServerPlayer player) {
        return Math.min(0.25, 0.04 + c(player, "sg.counter.kills") / 40000.0) + 0.01 * stage(player, COUNTER);
    }

    // =====================================================================
    // 倒したとき（条件と道と効き目をまとめて）
    // =====================================================================

    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level) || victim instanceof net.minecraft.world.entity.decoration.ArmorStand) {
            return;
        }
        ServerPlayer player = killer(event);
        if (player == null || player == victim) {
            return;
        }
        boolean direct = event.getSource().getEntity() == player;
        long now = level.getGameTime();

        // 葬送の舞：新月の夜に舞いながら
        if (io.github.seel110.dance.Dances.current(player) != null) {
            if (on(player, FUNERAL)) {
                add(player, "sg.funeral.road", 1);
            }
            if (night(level) && level.dimensionType().moonPhase(level.getDayTime()) == 4) {
                long id = nightId(level);
                if (c(player, "sg.funeral.night") != id + 1) {
                    set(player, "sg.funeral.night", id + 1);
                    set(player, "sg.funeral.count", 0);
                }
                add(player, "sg.funeral.count", 1);
                double n = c(player, "sg.funeral.count");
                hint(player, FUNERAL, n, 20, "月のない夜の舞に、魂が寄ってくる");
                if (n >= 20) {
                    awaken(player, FUNERAL, "月のない夜に、二十の命を舞で送って");
                }
            }
        }

        // 屍の道標：同じ場所で100体（持ち主は、倒した場所に印が残る）
        String dim = level.dimension().location().toString();
        double dimHash = dim.hashCode();
        if (c(player, "sg.sign.dim") == dimHash && victim.position().distanceToSqr(c(player, "sg.sign.x"), victim.getY(), c(player, "sg.sign.z")) <= 64) {
            add(player, "sg.sign.n", 1);
        } else {
            set(player, "sg.sign.dim", dimHash);
            set(player, "sg.sign.x", victim.getX());
            set(player, "sg.sign.z", victim.getZ());
            set(player, "sg.sign.n", 1);
        }
        hint(player, SIGNPOST, c(player, "sg.sign.n"), 100, "この地に、屍が積もっていく");
        if (c(player, "sg.sign.n") >= 100) {
            awaken(player, SIGNPOST, "同じ地に百の屍を積んで");
        }
        if (on(player, SIGNPOST)) {
            List<Mark> marks = marks(player);
            boolean merged = false;
            for (int i = 0; i < marks.size(); i++) {
                Mark m = marks.get(i);
                if (m.dim().equals(dim) && victim.position().distanceToSqr(m.x(), m.y(), m.z()) <= m.radius() * m.radius()) {
                    marks.set(i, new Mark(m.dim(), m.x(), m.y(), m.z(), m.kills() + 1));
                    merged = true;
                    add(player, "sg.signpost.road", 1);
                    break;
                }
            }
            if (!merged) {
                marks.add(new Mark(dim, victim.getX(), victim.getY(), victim.getZ(), 1));
                if (marks.size() > 8) {
                    marks.sort((a, b) -> Integer.compare(a.kills(), b.kills()));
                    marks.remove(0);
                }
            }
            saveMarks(player, marks);
        }

        // 呼ばれた魂：進化した瞬間のユニークを倒す。持ち主は、倒した敵の魂を呼ぶ
        if (io.github.seel110.unique.Uniques.isUnique(victim) && now - io.github.seel110.unique.Uniques.lastEvolved(victim.getUUID()) <= 100) {
            awaken(player, CALLED, "進化したばかりのユニークを討ち取って");
        }
        if (on(player, CALLED) && victim instanceof Enemy) {
            int st = stage(player, CALLED);
            List<long[]> souls = CALLED_SOULS.computeIfAbsent(player.getUUID(), k -> new ArrayList<>());
            souls.removeIf(s -> s[0] < now);
            if (souls.size() >= 3) {
                souls.remove(0);
            }
            souls.add(new long[]{now + (30 + 5L * st) * 20});
            add(player, "sg.called.road", 1);
            level.sendParticles(ParticleTypes.SOUL, victim.getX(), victim.getY() + 1, victim.getZ(), 12, 0.3, 0.5, 0.3, 0.05);
        }

        // 雨夜の殺め手：雷雨の夜に、雷に打たれた生き物を
        long struck = victim.getPersistentData().getLong("renatus_struck");
        if (level.isThundering() && night(level) && struck > 0 && now - struck <= 600) {
            awaken(player, RAINNIGHT, "雷雨の夜、雷に打たれた命を仕留めて");
        }
        if (on(player, RAINNIGHT) && rainyNight(player)) {
            add(player, "sg.rain.road", 1);
            double f = SoulMarks.fade(player, victim);
            if (f > 0) {
                player.heal((float) ((2 + stage(player, RAINNIGHT)) * f));
            }
        }

        // 魂を数える者：数は誰でも数えておく（1000体目・10000体目を素手で）
        add(player, "sg.counter.kills", 1);
        long kills = (long) c(player, "sg.counter.kills");
        boolean bare = direct && player.getMainHandItem().isEmpty();
        if (kills == 1000 && bare) {
            set(player, "sg.counter.first", 1);
            player.sendSystemMessage(Component.literal("《千の命目を、この手で――》").withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.ITALIC));
        }
        if (kills == 10000 && bare && c(player, "sg.counter.first") > 0) {
            awaken(player, COUNTER, "千と一万の命を、素手で数えて");
        }
        if (on(player, COUNTER)) {
            player.displayClientMessage(Component.literal("倒した命 " + kills).withStyle(ChatFormatting.DARK_PURPLE), true);
            if (kills % 100 == 0) {
                set(player, "sg.counter.until", now + 1200);
                player.sendSystemMessage(Component.literal(String.format("《%d の命を数えた――攻撃+%.0f%%（1分）》", kills, counterPct(player) * 100)).withStyle(ChatFormatting.DARK_PURPLE));
            }
        }
    }

    // =====================================================================
    // 攻めの上乗せ（相手ごとに、強すぎる相手には薄れる）
    // =====================================================================

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || event.getEntity() == player) {
            return;
        }
        double f = SoulMarks.fade(player, event.getEntity());
        if (f <= 0) {
            return;
        }
        double mult = 1;
        long now = player.serverLevel().getGameTime();
        if (on(player, SIGNPOST) && onMark(player) != null) {
            mult += (0.12 + 0.04 * stage(player, SIGNPOST)) * f;
        }
        if (on(player, STRAY)) {
            double d = Math.min(1, distFromBase(player) / 10000);
            mult += d * 0.30 * (1 + 0.1 * stage(player, STRAY)) * f;
        }
        if (on(player, RAINNIGHT) && rainyNight(player)) {
            mult += (0.25 + 0.05 * stage(player, RAINNIGHT)) * f;
        }
        if (on(player, COUNTER) && now < c(player, "sg.counter.until")) {
            mult += counterPct(player) * f;
        }
        if (mult > 1) {
            event.setAmount((float) (event.getAmount() * mult));
        }
    }

    // =====================================================================
    // 毎秒：迷い猫の数え・守り、屍の道標の守りと回復、呼ばれた魂の一撃
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        // 呼ばれた魂（0.5秒ごと）
        if (player.tickCount % 10 == 0) {
            List<long[]> souls = CALLED_SOULS.get(player.getUUID());
            if (souls != null) {
                souls.removeIf(s -> s[0] < now);
                int st = stage(player, CALLED);
                float dmg = (float) (1.5 + st * 0.5 + io.github.seel110.damage.DamageCalculator.attackPoint(player, ResistanceType.SOUL) * 0.5);
                List<LivingEntity> preys = souls.isEmpty() ? List.of()
                        : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(10), e -> NineLivesDance.prey(player, e));
                for (int i = 0; i < souls.size(); i++) {
                    double a = now * 0.1 + i * Math.PI * 2 / souls.size();
                    Vec3 at = player.position().add(Math.cos(a) * 1.8, 1.8, Math.sin(a) * 1.8);
                    level.sendParticles(ParticleTypes.SOUL, at.x, at.y, at.z, 2, 0.1, 0.1, 0.1, 0.01);
                    if (!preys.isEmpty() && (now / 10 + i) % 2 == 0) {
                        LivingEntity target = preys.get((int) ((now / 10 + i) % preys.size()));
                        Vec3 to = target.position().add(0, target.getBbHeight() * 0.6, 0);
                        Vec3 d = to.subtract(at);
                        for (int k = 1; k <= 6; k++) {
                            Vec3 p = at.add(d.scale(k / 6.0));
                            level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                        }
                        target.invulnerableTime = 0;
                        target.hurt(NineLivesDance.soulSource(player), dmg);
                    }
                }
            }
        }
        if (player.tickCount % 20 != 0) {
            return;
        }
        // 迷い猫：遠くを歩いた分を数える（拠点の近くに戻ると、このいのちの分は0から）
        double d = distFromBase(player);
        Vec3 last = LAST_POS.put(player.getUUID(), player.position());
        if (d < 128) {
            if (c(player, "sg.stray.walk") > 0) {
                set(player, "sg.stray.walk", 0);
            }
        } else if (last != null) {
            double step = Math.hypot(player.getX() - last.x, player.getZ() - last.z);
            if (step < 60) {
                add(player, "sg.stray.walk", step);
                if (on(player, STRAY) && d >= 3000) {
                    add(player, "sg.stray.road", step);
                }
                double w = c(player, "sg.stray.walk");
                hint(player, STRAY, w, 10000, "帰る場所が、ずいぶん遠くなった");
                if (w >= 10000) {
                    awaken(player, STRAY, "帰らずに一万の道を歩いて");
                }
            }
        }
        double f = on(player, STRAY) ? Math.min(1, d / 10000) * (1 + 0.1 * stage(player, STRAY)) : 0;
        mod(player.getAttribute(Attributes.MOVEMENT_SPEED), MOD_STRAY_SPEED, f * 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        var resHolder = io.github.seel110.RenatusAttributes.RESISTANCES.get(ResistanceType.PHYSICAL);
        mod(resHolder == null ? null : player.getAttribute(resHolder), MOD_STRAY_RES, Math.floor(f * 2), AttributeModifier.Operation.ADD_VALUE);
        // 屍の道標：印の上の守りと回復
        Mark m = on(player, SIGNPOST) ? onMark(player) : null;
        int st = m == null ? 0 : stage(player, SIGNPOST);
        mod(player.getAttribute(Attributes.ARMOR), MOD_SIGN_ARMOR, m == null ? 0 : 2 + st, AttributeModifier.Operation.ADD_VALUE);
        if (m != null) {
            if (player.tickCount % 40 == 0 && player.getHealth() < player.getMaxHealth()) {
                player.heal((float) (0.5 * (1 + 0.25 * st)));
            }
            if (player.tickCount % 60 == 0) {
                // 自分にだけ、印の地面がかすかに見える
                for (int i = 0; i < 12; i++) {
                    double a = Math.PI * 2 * i / 12;
                    level.sendParticles(player, ParticleTypes.SCULK_SOUL, true, m.x() + Math.cos(a) * m.radius(), m.y() + 0.1,
                            m.z() + Math.sin(a) * m.radius(), 1, 0, 0, 0, 0);
                }
            }
        }
    }

    static void mod(AttributeInstance inst, ResourceLocation id, double value, AttributeModifier.Operation op) {
        if (inst == null) {
            return;
        }
        AttributeModifier now = inst.getModifier(id);
        if (value == 0) {
            if (now != null) {
                inst.removeModifier(id);
            }
            return;
        }
        if (now == null || now.amount() != value) {
            inst.removeModifier(id);
            inst.addTransientModifier(new AttributeModifier(id, value, op));
        }
    }
}
