package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Rank;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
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
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 戯れの蝕み（たわむれのむしばみ）：ちびちゃん（tibiunagi）だけの魂の異能（2026-12-27）。
 * 本人の願い「陰湿に毒で魂を弱らせる。無邪気に笑いながらいたずらしていたら、いつの間にか相手が限界に来ている」と、
 * 「旨味の強い技を効率よく取って、一つの姿・一つの職業・一つのスタイルを最強に持っていく」遊び方から。
 *
 * 1. 戯れの印：本人のどの一撃（魔法・呪い・毒などの刻みも）でも、相手の魂に見えない印が溜まる。
 *    印が溜まるほど、相手の耐性・最大体力・魔素の戻りが気づかないほど少しずつ削れる。相手には数が見えない（見透かしても ？？？）
 * 2. 限界：印が相手の限界（相手の最大体力で決まる）に届くと、いっせいに弾ける。魂の属性のダメージと、しばらく耐性が大きく下がる。
 *    弾けたときだけ、相手に《魂が、蝕まれていた》
 * 3. 志の道：今の姿・今の職業・よく使う技にどれだけ打ち込んでいるか（志の深さ）で育つ。深いほど印が溜まりやすく、限界が近く、弾けたときも強い
 *
 * 常に強さ比べ：魂の格が本人より2上の相手には印が半分、3以上上の相手には溜まらない（SoulMarks.fade）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class TawamureErosion {

    public static final String KEY = "tawamure";

    /** 志の深さ（百分率）。soul_gifts.json の道の数（mastery.counter）でもある */
    static final String DEPTH = "tw.depth_pct";
    /** 志の道の段のしきい（志の深さ％） */
    static final int[] STAGE_AT = {10, 20, 35, 50, 70};
    static final String[] STAGE_WORDS = {"", "遊びが、癖になってきた", "ひとつの形に、指がなじむ", "笑いながら、迷わなくなった",
            "この姿、この技。ほかはいらない", "ひとつを極めた。いたずらは、もう誰にも止められない"};

    private static final String TAG = "renatus_tw";
    private static final ResourceLocation ERODE = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "tw_erode");
    private static final ResourceLocation BURST = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "tw_burst");

    private TawamureErosion() {
    }

    public static boolean has(LivingEntity player) {
        return SoulGifts.ownsKey(player, KEY);
    }

    public static int stage(LivingEntity player) {
        double d = Profiles.get(player).soul().counter(DEPTH);
        int s = 0;
        while (s < STAGE_AT.length && d >= STAGE_AT[s]) {
            s++;
        }
        return s;
    }

    // =====================================================================
    // 志の深さ（Focus を使う）。1分ごとに数え直して、道の数に書く
    // =====================================================================

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 1200 != 300 || !has(player)) {
            return;
        }
        int before = stage(player);
        double depth = Focus.depth(player);
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(DEPTH, Math.round(depth * 1000) / 10.0)));
        int after = stage(player);
        if (after > before) {
            player.sendSystemMessage(Component.literal("《" + STAGE_WORDS[after] + "》").withStyle(ChatFormatting.DARK_GREEN, ChatFormatting.ITALIC));
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WITCH_CELEBRATE, SoundSource.PLAYERS, 0.6f, 1.4f);
        }
    }

    /** ようす：志の深さ・段・内わけ */
    public static void status(ServerPlayer player) {
        if (!has(player)) {
            return;
        }
        Focus.Parts f = Focus.parts(player);
        int s = stage(player);
        double d = Profiles.get(player).soul().counter(DEPTH);
        String next = s >= STAGE_AT.length ? "（道の果て）" : String.format("（次の段まで %.1f%% / %d%%）", d, STAGE_AT[s]);
        player.sendSystemMessage(Component.literal("戯れの蝕み　志の道 " + s + "段" + next).withStyle(ChatFormatting.DARK_GREEN));
        player.sendSystemMessage(Component.literal(String.format("　今の姿で過ごした割合 %.0f%%・今の職業のマスの割合 %.0f%%・よく使う技3つの割合 %.0f%%・打ち込んだ長さ %.0f%%",
                f.form() * 100, f.job() * 100, f.top3() * 100, f.time() * 100)).withStyle(ChatFormatting.GRAY));
        player.sendSystemMessage(Component.literal(String.format("　印の溜まり ×%.2f・限界 ×%.2f・弾ける強さ ×%.2f", gainMult(s), limitMult(s), burstMult(s)))
                .withStyle(ChatFormatting.GRAY));
    }

    static double gainMult(int s) {
        return 1 + 0.25 * s;
    }

    static double limitMult(int s) {
        return 1 - 0.08 * s;
    }

    static double burstMult(int s) {
        return 1 + 0.2 * s;
    }

    // =====================================================================
    // 戯れの印
    // =====================================================================

    /**
     * 相手の限界：印10（段で近くなる）。印は、相手の最大体力の5%を削るごとに1つ溜まる（段0なら体力の半分を削ると弾ける）（2026-12-31 ちびちゃん）。
     * 相手の体力が多くても、溜まる速さは「削った割合」で同じ。強い一撃ほど早い
     */
    static double limit(LivingEntity target, int s) {
        return LIMIT * limitMult(s);
    }

    static final double LIMIT = 10;
    /** 最大体力のこの割合（5%）を削るごとに印1つ */
    static final double SHARE_PER_MARK = 0.05;

    /** 印をいくつ溜めると、蝕みが1段深くなるか（耐性−1・最大体力−3%・魔素の戻り−0.1。3段まで） */
    static final double MARKS_PER_ERODE = 3;
    static final int ERODE_MAX = 3;

    @SubscribeEvent
    public static void onHit(LivingDamageEvent.Post event) {
        LivingEntity target = event.getEntity();
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || target == player || event.getNewDamage() <= 0
                || target instanceof ArmorStand || !target.isAlive() || !has(player) || !(target.level() instanceof ServerLevel level)) {
            return;
        }
        if (target instanceof Player other && io.github.seel110.party.Party.sameParty(player.getUUID(), other.getUUID())) {
            return;
        }
        double fade = SoulMarks.fade(player, target);
        if (fade <= 0) {
            return;
        }
        int s = stage(player);
        CompoundTag all = target.getPersistentData().getCompound(TAG);
        String owner = player.getUUID().toString();
        CompoundTag mine = all.getCompound(owner);
        double share = event.getNewDamage() / Math.max(1.0, target.getMaxHealth());
        double marks = mine.getDouble("m") + share / SHARE_PER_MARK * gainMult(s) * fade;
        mine.putDouble("m", marks);
        mine.putLong("t", level.getGameTime());
        all.put(owner, mine);
        target.getPersistentData().put(TAG, all);
        applyErosion(target);
        double lim = limit(target, s);
        if (marks >= lim) {
            burst(player, target, marks, s);
        } else if (level.random.nextInt(6) == 0) {
            // ごくかすかに：本人の目には、淡い緑の粒が相手にまとわりつく
            level.sendParticles(player, ParticleTypes.SPORE_BLOSSOM_AIR, true, target.getX(), target.getY() + target.getBbHeight() * 0.7, target.getZ(), 2, 0.3, 0.3, 0.3, 0);
        }
    }

    /** 相手についている印の合計（全員の分） */
    static double totalMarks(LivingEntity target) {
        CompoundTag all = target.getPersistentData().getCompound(TAG);
        double sum = 0;
        for (String k : all.getAllKeys()) {
            sum += all.getCompound(k).getDouble("m");
        }
        return sum;
    }

    /** 印の重さで、相手の耐性・最大体力・魔素の戻りを少しずつ削る */
    static void applyErosion(LivingEntity target) {
        int level = (int) Math.min(ERODE_MAX, Math.floor(totalMarks(target) / MARKS_PER_ERODE));
        for (var holder : io.github.seel110.RenatusAttributes.RESISTANCES.values()) {
            put(target.getAttribute(holder), ERODE, -level, AttributeModifier.Operation.ADD_VALUE);
        }
        put(target.getAttribute(Attributes.MAX_HEALTH), ERODE, -0.03 * level, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        put(target.getAttribute(io.github.seel110.RenatusAttributes.MANA_REGEN), ERODE, -0.1 * level, AttributeModifier.Operation.ADD_VALUE);
        if (target.getHealth() > target.getMaxHealth()) {
            target.setHealth(target.getMaxHealth());
        }
    }

    static void put(AttributeInstance inst, ResourceLocation id, double value, AttributeModifier.Operation op) {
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

    /** 限界：印がいっせいに弾ける。魂の属性のダメージ＝印×0.6×段＋魂の攻撃点、10秒のあいだ耐性−3 */
    static void burst(ServerPlayer player, LivingEntity target, double marks, int s) {
        ServerLevel level = player.serverLevel();
        CompoundTag all = target.getPersistentData().getCompound(TAG);
        all.remove(player.getUUID().toString());
        target.getPersistentData().put(TAG, all);
        applyErosion(target);
        int point = io.github.seel110.damage.DamageCalculator.attackPoint(player, ResistanceType.SOUL);
        float dmg = (float) (marks * 0.6 * burstMult(s) + point);
        for (var holder : io.github.seel110.RenatusAttributes.RESISTANCES.values()) {
            put(target.getAttribute(holder), BURST, -3, AttributeModifier.Operation.ADD_VALUE);
        }
        UUID id = target.getUUID();
        Scheduler.later(200, () -> {
            if (target.isAlive()) {
                for (var holder : io.github.seel110.RenatusAttributes.RESISTANCES.values()) {
                    put(target.getAttribute(holder), BURST, 0, AttributeModifier.Operation.ADD_VALUE);
                }
            }
        });
        Scheduler.later(1, () -> {
            if (target.isAlive()) {
                target.invulnerableTime = 0;
                target.hurt(NineLivesDance.soulSource(player), dmg);
            }
        });
        level.sendParticles(ParticleTypes.SCULK_SOUL, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 20, 0.4, 0.5, 0.4, 0.05);
        level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 30, 0.6, 0.6, 0.6, 0);
        level.playSound(null, target.blockPosition(), SoundEvents.SCULK_SHRIEKER_SHRIEK, SoundSource.PLAYERS, 0.5f, 1.8f);
        if (target instanceof ServerPlayer victim) {
            victim.sendSystemMessage(Component.literal("《魂が、蝕まれていた》").withStyle(ChatFormatting.DARK_GREEN));
        }
        player.displayClientMessage(Component.literal("《くすくす――限界だね》").withStyle(ChatFormatting.DARK_GREEN), true);
        Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded("tw.bursts", 1)));
    }

    /** 30秒触れていない印は、10秒ごとに1つずつ薄れる（サーバーの生き物を全部は見ない：触れたときと、本人の近くだけ） */
    @SubscribeEvent
    public static void onDecay(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 200 != 0) {
            return;
        }
        boolean tw = has(player);
        boolean whisper = SoulGifts.ownsKey(player, DerivedSoulGifts.WHISPER);
        if (!tw && !whisper) {
            return;
        }
        ServerLevel level = player.serverLevel();
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(48), x -> x.getPersistentData().contains(TAG))) {
            if (tw) {
                decay(e, player.getUUID().toString(), level.getGameTime());
            }
            if (whisper) {
                decay(e, player.getUUID() + "#w", level.getGameTime());
            }
        }
    }

    static void decay(LivingEntity e, String owner, long now) {
        {
            CompoundTag all = e.getPersistentData().getCompound(TAG);
            if (!all.contains(owner)) {
                return;
            }
            CompoundTag mine = all.getCompound(owner);
            if (now - mine.getLong("t") < 600) {
                return;
            }
            double m = mine.getDouble("m") - 1;
            if (m <= 0) {
                all.remove(owner);
            } else {
                mine.putDouble("m", m);
                all.put(owner, mine);
            }
            e.getPersistentData().put(TAG, all);
            applyErosion(e);
        }
    }

    // =====================================================================
    // 志（一つの姿・一つの職業・一つのスタイルにどれだけ打ち込んでいるか）。一つの姿（一般の魂の異能）も使う
    // =====================================================================

    /**
     * このいのちの、姿ごとの時間と技ごとの使った数を数える（魂の記録。転生すると数え直す）。
     * 志の深さ＝今の姿で過ごした割合 × 今の職業のマスの割合 × よく使う技3つの割合 × 打ち込んだ長さ（今の姿で20時間でいっぱい）
     */
    @EventBusSubscriber(modid = Renatus.MODID)
    public static final class Focus {

        static final String LIFE = "focus.life_s";
        static final String FORM = "focus.form.";
        static final String SKILL = "focus.skill.";
        static final String REBIRTHS = "focus.rebirths";
        static final double FULL_HOURS = 20;

        private Focus() {
        }

        record Parts(double form, double job, double top3, double time) {
            double depth() {
                return form * job * top3 * time;
            }
        }

        public static double depth(ServerPlayer player) {
            return parts(player).depth();
        }

        /** 今の姿で、このいのちに過ごした秒 */
        public static double formSeconds(LivingEntity player) {
            var race = Profiles.get(player).body().race();
            return race.isEmpty() ? 0 : Profiles.get(player).soul().counter(FORM + race.get());
        }

        static Parts parts(ServerPlayer player) {
            SoulData soul = Profiles.get(player).soul();
            double life = Math.max(1, soul.counter(LIFE));
            double formS = formSeconds(player);
            double form = Math.min(1, formS / life);
            int total = 0;
            for (Map.Entry<ResourceLocation, java.util.Set<String>> e : soul.learned().entrySet()) {
                total += e.getValue().size();
            }
            int cur = soul.job().map(j -> soul.learned().getOrDefault(j, java.util.Set.of()).size()).orElse(0);
            double job = total <= 0 ? 0 : (double) cur / total;
            List<Double> uses = new ArrayList<>();
            double sum = 0;
            for (var e : soul.counters().entrySet()) {
                if (e.getKey().startsWith(SKILL)) {
                    uses.add(e.getValue());
                    sum += e.getValue();
                }
            }
            uses.sort(java.util.Comparator.reverseOrder());
            double top = 0;
            for (int i = 0; i < Math.min(3, uses.size()); i++) {
                top += uses.get(i);
            }
            double top3 = sum <= 0 ? 0 : top / sum;
            double time = Math.min(1, formS / 3600.0 / FULL_HOURS);
            return new Parts(form, job, top3, time);
        }

        /** 転生したら、このいのちの数え（姿の時間・技の数）を空にする */
        static void resetIfReborn(ServerPlayer player) {
            SoulData soul = Profiles.get(player).soul();
            if (soul.counter(REBIRTHS) == soul.reincarnations()) {
                return;
            }
            Profiles.update(player, p -> {
                var s = p.soul();
                for (String k : new ArrayList<>(s.counters().keySet())) {
                    if (k.startsWith(FORM) || k.startsWith(SKILL) || k.equals(LIFE)) {
                        s = s.withCounter(k, 0);
                    }
                }
                return p.withSoul(s.withCounter(REBIRTHS, s.reincarnations()));
            });
        }

        @SubscribeEvent
        public static void onTick(PlayerTickEvent.Post event) {
            if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
                return;
            }
            if (!(has(player) || SoulGifts.ownsKey(player, DerivedSoulGifts.ONE_FORM))) {
                return;
            }
            resetIfReborn(player);
            var race = Profiles.get(player).body().race();
            if (race.isEmpty()) {
                return;
            }
            String key = FORM + race.get();
            Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(LIFE, 1).withCounterAdded(key, 1)));
        }

        /** 技を使った（SkillActions から） */
        public static void onSkill(ServerPlayer player, ResourceLocation skill) {
            if (!has(player)) {
                return;
            }
            Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(SKILL + skill, 1)));
        }
    }
}
