package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Growth;
import io.github.seel110.growth.Rank;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 九生の舞（くしょうのまい）：メルキア（MELKIA001）だけの魂の異能（2026-12-27）。
 * 本人の願い「とにかく生き物を殺すもの。殺戮者」と、長い道を歩き切る・舞・獣人（猫）へのこだわりから。
 *
 * 1. 魂の舞：どの舞でも、舞っているあいだ、殺してきた魂が周りを巡り、近くの敵へ飛んで魂の属性のダメージを与える。尽きない。
 *    数は殺戮の道の段で決まる。付け外しできる（町で今まで通り踊れるように）：/renatus_personal souls on|off
 * 2. 九つの命：倒した数が溜まると命のストックが1つ増える（9まで）。倒れるはずの一撃を受けたら、1つ燃やして踏みとどまる
 * 3. 殺戮の道：これまでに倒した生き物の重みつきの数。100 / 500 / 2000 / 5000 / 10000 で段が上がり、1と2が強くなる
 *
 * 常に強さ比べ：魂のダメージは相手の魂の耐性と比べる（damage_profile soul_blow）。魂の格が本人より3以上上の相手には魂が届かない。
 * 九つの命は、魂の格が本人より3以上上の相手の一撃と、防げないダメージ（/kill・奈落など）では燃えない
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class NineLivesDance {

    public static final String KEY = "kusho";

    static final String KILLS = "kusho.kills";
    static final String LIVES = "kusho.lives";
    static final String LIFE_PROGRESS = "kusho.life_progress";
    static final String STAGE = "kusho.stage";
    static final String SCATTER_OFF = "kusho.scatter_off";

    /** 段のしきい（重みつきの数） */
    static final int[] STAGE_AT = {100, 500, 2000, 5000, 10000};
    /** 段ごとの魂の数（0段〜5段） */
    static final int[] SOULS = {1, 3, 6, 10, 14, 20};
    /** 命のストック1つに要る重みつきの数（0段〜5段） */
    static final double[] PER_LIFE = {40, 30, 25, 20, 15, 10};
    static final int MAX_LIVES = 9;
    static final String[] STAGE_WORDS = {"", "百の命を舞の糧にした", "五百の命を踏みしめた", "二千の魂が足もとで鳴いている",
            "五千の屍の上で舞っている", "一万の命を喰らい、道の果てに立った"};

    /** 最近この人を傷つけたプレイヤー（敵として魂が向かう。10秒） */
    private static final Map<UUID, Map<UUID, Long>> FOES = new HashMap<>();

    private NineLivesDance() {
    }

    public static boolean has(ServerPlayer player) {
        ResourceLocation id = Skills.id(SoulGifts.SOUL_PREFIX + KEY);
        ResourceLocation root = Skills.id(SoulGifts.ROOT_PREFIX + KEY);
        var skills = Profiles.get(player).skills();
        return skills.contains(id) || skills.contains(root);
    }

    public static int stage(ServerPlayer player) {
        double k = Profiles.get(player).soul().counter(KILLS);
        int s = 0;
        while (s < STAGE_AT.length && k >= STAGE_AT[s]) {
            s++;
        }
        return s;
    }

    static boolean scatterOn(ServerPlayer player) {
        return Profiles.get(player).soul().counter(SCATTER_OFF) <= 0;
    }

    public static void setScatter(ServerPlayer player, boolean on) {
        if (!has(player)) {
            player.sendSystemMessage(Component.literal("九生の舞を持っていない").withStyle(ChatFormatting.GRAY));
            return;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(SCATTER_OFF, on ? 0 : 1)));
        player.sendSystemMessage(Component.literal(on ? "《舞に、殺してきた魂を連れていく》" : "《魂を眠らせた。今は、ただ舞う》")
                .withStyle(on ? ChatFormatting.DARK_PURPLE : ChatFormatting.GRAY));
    }

    /** ようす：段・道の進み・命のストック・魂のばらまき */
    public static void status(ServerPlayer player) {
        if (!has(player)) {
            return;
        }
        var soul = Profiles.get(player).soul();
        int s = stage(player);
        double k = soul.counter(KILLS);
        String next = s >= STAGE_AT.length ? "（道の果て）" : String.format("（次の段まで %.0f / %d）", k, STAGE_AT[s]);
        player.sendSystemMessage(Component.literal("九生の舞　殺戮の道 " + s + "段" + next).withStyle(ChatFormatting.DARK_PURPLE));
        player.sendSystemMessage(Component.literal(String.format("　魂 %d・命のストック %d / %d（次の命まで %.0f / %.0f）",
                SOULS[s], (int) soul.counter(LIVES), MAX_LIVES, soul.counter(LIFE_PROGRESS), PER_LIFE[s])).withStyle(ChatFormatting.GRAY));
        player.sendSystemMessage(Component.literal("　魂のばらまき：" + (scatterOn(player) ? "連れていく " : "眠らせている ")).withStyle(ChatFormatting.GRAY)
                .append(PersonalGifts.button("[連れていく]", "/renatus_personal souls on", ChatFormatting.DARK_PURPLE)).append(" ")
                .append(PersonalGifts.button("[眠らせる]", "/renatus_personal souls off", ChatFormatting.GRAY)));
    }

    // ===== 殺戮の道と九つの命の溜まり方 =====

    /** 倒した重み：ずっと弱い相手は少なく（相手の最大体力 ÷（10＋Lv×0.5）、0.1〜1）。プレイヤーは1 */
    static double weight(ServerPlayer player, LivingEntity victim) {
        if (victim instanceof Player) {
            return 1.0;
        }
        double ref = 10 + Growth.level(player) * 0.5;
        return Math.max(0.1, Math.min(1.0, victim.getMaxHealth() / ref));
    }

    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim instanceof ArmorStand || victim.level().isClientSide()) {
            return;
        }
        Entity src = event.getSource().getEntity();
        ServerPlayer player = src instanceof ServerPlayer sp ? sp : null;
        if (player == null && src != null && victim.level() instanceof ServerLevel level) {
            UUID master = io.github.seel110.artifice.Barriers.masterOf(src);
            if (master != null) {
                player = level.getServer().getPlayerList().getPlayer(master);
            }
        }
        if (player == null || player == victim || !has(player)) {
            return;
        }
        ServerPlayer p = player;
        double w = weight(p, victim);
        int before = stage(p);
        Profiles.update(p, pr -> {
            var soul = pr.soul().withCounterAdded(KILLS, w);
            int st = 0;
            while (st < STAGE_AT.length && soul.counter(KILLS) >= STAGE_AT[st]) {
                st++;
            }
            double prog = soul.counter(LIFE_PROGRESS) + w;
            int lives = (int) soul.counter(LIVES);
            if (lives < MAX_LIVES && prog >= PER_LIFE[st]) {
                prog -= PER_LIFE[st];
                lives++;
            } else if (lives >= MAX_LIVES) {
                prog = Math.min(prog, PER_LIFE[st]);
            }
            return pr.withSoul(soul.withCounter(LIFE_PROGRESS, prog).withCounter(LIVES, lives));
        });
        int after = stage(p);
        if (after > before) {
            Profiles.update(p, pr -> pr.withSoul(pr.soul().withCounter(STAGE, after)));
            p.sendSystemMessage(Component.literal("《" + STAGE_WORDS[after] + "》").withStyle(ChatFormatting.DARK_RED));
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.WARDEN_HEARTBEAT, SoundSource.PLAYERS, 1.0f, 0.8f);
            io.github.seel110.dance.DanceFx.particles(p.serverLevel(), ParticleTypes.SCULK_SOUL, p.getX(), p.getY() + 1, p.getZ(), 30, 0.6, 0.8, 0.6, 0.04);
        }
    }

    /** 九つの命：倒れるはずの一撃（瀕死になるより前） */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLethal(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !has(player)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return;
        }
        if (source.getEntity() instanceof LivingEntity attacker && Rank.of(attacker) >= Rank.of(player) + 3) {
            return;
        }
        int lives = (int) Profiles.get(player).soul().counter(LIVES);
        if (lives <= 0) {
            return;
        }
        event.setCanceled(true);
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(LIVES, lives - 1)));
        player.setHealth(Math.max(4f, player.getMaxHealth() * 0.25f));
        player.invulnerableTime = 30;
        ServerLevel level = player.serverLevel();
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 40, 0.8, 1.0, 0.8, 0.08);
        io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SOUL_FIRE_FLAME, player.getX(), player.getY() + 1, player.getZ(), 30, 0.6, 0.8, 0.6, 0.05);
        level.playSound(null, player.blockPosition(), SoundEvents.CAT_HISS, SoundSource.PLAYERS, 1.0f, 0.7f);
        player.sendSystemMessage(Component.literal("《九つの命のひとつを燃やした――残り " + (lives - 1) + "》").withStyle(ChatFormatting.DARK_PURPLE));
    }

    /** この人を傷つけたプレイヤーを、しばらく敵として覚える */
    @SubscribeEvent
    public static void onHurt(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getSource().getEntity() instanceof ServerPlayer foe && foe != player && has(player)) {
            FOES.computeIfAbsent(player.getUUID(), k -> new HashMap<>()).put(foe.getUUID(), player.serverLevel().getGameTime() + 200);
        }
    }

    // ===== 魂の舞 =====

    /** 魂が向かう相手か：仲間・仲間の使い魔・村人・プレイヤー（最近傷つけてきた者は除く）・飾りは向かわない */
    static boolean prey(ServerPlayer player, LivingEntity e) {
        if (e == player || !e.isAlive() || e instanceof ArmorStand || e instanceof AbstractVillager) {
            return false;
        }
        if (e instanceof Player other) {
            Long until = FOES.getOrDefault(player.getUUID(), Map.of()).get(other.getUUID());
            return until != null && until > player.serverLevel().getGameTime() && !Party.sameParty(player.getUUID(), other.getUUID());
        }
        UUID master = io.github.seel110.artifice.Barriers.masterOf(e);
        if (master != null && (master.equals(player.getUUID()) || Party.sameParty(player.getUUID(), master))) {
            return false;
        }
        // 魂の格が3以上上の相手には、魂が届かない
        return Rank.of(e) < Rank.of(player) + 3;
    }

    static DamageSource soulSource(ServerPlayer player) {
        var holder = player.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_blow")));
        return new DamageSource(holder, player, player);
    }

    /** 1つの魂の一撃：1＋段×0.5＋魂の攻撃点×0.5 */
    static float soulDamage(ServerPlayer player, int stage) {
        int point = io.github.seel110.damage.DamageCalculator.attackPoint(player, io.github.seel110.resistance.ResistanceType.SOUL);
        return (float) (1.0 + stage * 0.5 + point * 0.5);
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().getGameTime() % 2 != 0 || !has(player) || !scatterOn(player)
                || io.github.seel110.dance.Dances.current(player) == null) {
            return;
        }
        int s = stage(player);
        soulDance(player, SOULS[s], soulDamage(player, s));
    }

    /** 魂の舞の見た目と一撃（葬送の舞も使う）：n 個の魂が巡り、0.5秒ごとに近くの敵へ飛ぶ */
    static void soulDance(ServerPlayer player, int n, float dmg) {
        ServerLevel level = player.serverLevel();
        long t = level.getGameTime();
        // 周りを巡る魂（舞そのものが変わって見える）
        for (int i = 0; i < n; i++) {
            double a = t * 0.12 + i * Math.PI * 2 / n;
            double r = 1.4 + 0.25 * Math.sin(t * 0.07 + i);
            double y = player.getY() + 0.9 + 0.5 * Math.sin(t * 0.09 + i * 1.7);
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SOUL_FIRE_FLAME, player.getX() + Math.cos(a) * r, y, player.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0);
            if ((t + i) % 8 == 0) {
                io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SOUL, player.getX() + Math.cos(a) * r, y, player.getZ() + Math.sin(a) * r, 1, 0, 0.02, 0, 0.01);
            }
        }
        if (t % 6 == 0) {
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SCULK_SOUL, player.getX(), player.getY() + 0.1, player.getZ(), 1, 0.5, 0, 0.5, 0.01);
        }
        // 0.5秒ごとに、魂の数の4分の1（切り上げ）が近くの敵へ飛ぶ（1秒に魂の数の半分くらいの一撃）
        if (t % 10 != 0) {
            return;
        }
        List<LivingEntity> preys = level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(8), e -> prey(player, e));
        if (preys.isEmpty()) {
            return;
        }
        int shots = Math.max(1, (n + 3) / 4);
        for (int i = 0; i < shots; i++) {
            LivingEntity target = preys.get((int) ((t / 10 + i) % preys.size()));
            Vec3 from = player.position().add(0, 1.2, 0);
            Vec3 to = target.position().add(0, target.getBbHeight() * 0.6, 0);
            Vec3 d = to.subtract(from);
            for (int k = 1; k <= 8; k++) {
                Vec3 p = from.add(d.scale(k / 8.0));
                io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SOUL_FIRE_FLAME, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
            target.invulnerableTime = 0;
            io.github.seel110.magic.MageSkills.SELF_HARMING = true; // 魂の一撃ではノックバックしない（2026-12-30）
            try {
                target.hurt(soulSource(player), dmg);
            } finally {
                io.github.seel110.magic.MageSkills.SELF_HARMING = false;
            }
            io.github.seel110.dance.DanceFx.particles(level, ParticleTypes.SOUL, to.x, to.y, to.z, 3, 0.2, 0.2, 0.2, 0.02);
        }
    }
}
