package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.curse.CurseMarks;
import io.github.seel110.growth.Growth;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.Race;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 戯れの蝕み（ちびちゃん）から分けて作った、一般の魂の異能（2026-12-27）。取るのは「偶然が重ならないと起きない」条件。
 * 魂の異能らしく戦い方が変わる強さだが、戯れの蝕みより一段弱い。強すぎる相手には薄れる（SoulMarks.fade）。数は design/renatus-soul-gifts-v2.md
 *
 * 毒の囁き・笑う蝕み・一途な技・静かな崩し・一つの姿・弾ける魂
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DerivedSoulGifts {

    public static final String WHISPER = "whisper";
    public static final String LAUGH = "laugh";
    public static final String DEVOTION = "devotion";
    public static final String SILENT = "silent";
    public static final String ONE_FORM = "oneform";
    public static final String BURSTSOUL = "burstsoul";

    private static final ResourceLocation MOD_ONE_HP = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_oneform_hp");
    private static final ResourceLocation MOD_ONE_ATK = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_oneform_atk");
    private static final ResourceLocation MOD_ONE_ARMOR = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_oneform_armor");
    private static final ResourceLocation MOD_ONE_MAGIC = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "soul_oneform_magic");

    /** 呪印の蝕みの刻み（CurseMarks の毎秒のダメージ）が入っているあいだ true。直接の一撃と見分ける */
    public static final ThreadLocal<Boolean> CURSE_TICK = ThreadLocal.withInitial(() -> false);

    private DerivedSoulGifts() {
    }

    static boolean on(ServerPlayer p, String key) {
        return SoulGifts.activeKey(p, key);
    }

    static int stage(ServerPlayer p, String key) {
        return SoulGifts.roadStage(p, key);
    }

    static double c(ServerPlayer p, String k) {
        return GeneralSoulGifts.c(p, k);
    }

    static void set(ServerPlayer p, String k, double v) {
        GeneralSoulGifts.set(p, k, v);
    }

    static void add(ServerPlayer p, String k, double v) {
        GeneralSoulGifts.add(p, k, v);
    }

    /** 毒・呪いの刻み・燃える・枯れる＝直接の一撃でないダメージ */
    static boolean indirect(DamageSource src) {
        if (CURSE_TICK.get()) {
            return true;
        }
        String id = src.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse("");
        return id.equals("renatus:poison") || id.equals("neoforge:poison") || id.equals("minecraft:on_fire") || id.equals("minecraft:in_fire")
                || id.equals("minecraft:wither") || id.equals("minecraft:magic") || id.equals("renatus:mana_leak");
    }

    static boolean valid(ServerPlayer player, LivingEntity target) {
        if (target == player || target instanceof ArmorStand || !target.isAlive()) {
            return false;
        }
        if (target instanceof Player other && io.github.seel110.party.Party.sameParty(player.getUUID(), other.getUUID())) {
            return false;
        }
        UUID master = io.github.seel110.artifice.Barriers.masterOf(target);
        return master == null || !(master.equals(player.getUUID()) || io.github.seel110.party.Party.sameParty(player.getUUID(), master));
    }

    // =====================================================================
    // 毒の囁き：毒や呪いの刻み・燃えるなど、直接でないダメージが相手に蝕みの印を残す（戯れの印の半分の溜まり。弾けない）
    // 条件：一度も直接叩かずに、満ちていた相手を毒や呪いの刻みだけで倒す
    // 弾ける魂の条件（直接でない刻みでユニークを倒す）と、記録を共有
    // =====================================================================

    private static final String DG = "renatus_dg";

    static CompoundTag mine(LivingEntity target, UUID who) {
        return target.getPersistentData().getCompound(DG).getCompound(who.toString());
    }

    static void putMine(LivingEntity target, UUID who, CompoundTag tag) {
        CompoundTag all = target.getPersistentData().getCompound(DG);
        all.put(who.toString(), tag);
        target.getPersistentData().put(DG, all);
    }

    @SubscribeEvent
    public static void onDamage(LivingDamageEvent.Post event) {
        LivingEntity target = event.getEntity();
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || event.getNewDamage() <= 0 || !valid(player, target)) {
            return;
        }
        boolean ind = indirect(event.getSource());
        CompoundTag t = mine(target, player.getUUID());
        if (!t.contains("first")) {
            t.putBoolean("first", true);
            t.putBoolean("full", target.getHealth() + event.getNewDamage() >= target.getMaxHealth() - 0.01f);
        }
        if (!ind) {
            t.putBoolean("direct", true);
        }
        putMine(target, player.getUUID(), t);
        double fade = SoulMarks.fade(player, target);
        if (ind && on(player, WHISPER) && fade > 0) {
            int st = stage(player, WHISPER);
            addErosionMarks(player, target, (0.5 + 0.15 * st) * fade);
            add(player, "sg.whisper.road", 1);
        }
        // 笑う蝕み：自分の呪い・蝕みを3つ以上背負った相手への一撃に、魂の属性の上乗せ
        if (!ind && on(player, LAUGH) && fade > 0) {
            int n = afflictions(player, target);
            if (n >= 3) {
                int st = stage(player, LAUGH);
                float extra = (float) ((1 + st * 0.5 + (n - 3) * 0.5) * fade);
                LivingEntity tg = target;
                io.github.seel110.skill.Scheduler.later(1, () -> {
                    if (tg.isAlive()) {
                        tg.invulnerableTime = 0;
                        tg.hurt(NineLivesDance.soulSource(player), extra);
                    }
                });
                player.serverLevel().sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 4, 0.3, 0.3, 0.3, 0);
                add(player, "sg.laugh.road", 1);
            }
        }
        // 笑う蝕みの条件：自分の呪いを5種類、ひとつの相手に同時に
        if (!SoulGifts.ownsKey(player, LAUGH)) {
            int kinds = curseKinds(player, target);
            GeneralSoulGifts.hint(player, LAUGH, kinds, 5, "ひとつの命に、いくつもの戯れが重なっていく");
            if (kinds >= 5) {
                GeneralSoulGifts.awaken(player, LAUGH, "ひとつの命に五つの呪いを重ねて");
            }
        }
    }

    /** 戯れの印と同じ印を溜める（弾けない。削るだけ） */
    static void addErosionMarks(ServerPlayer player, LivingEntity target, double n) {
        CompoundTag all = target.getPersistentData().getCompound("renatus_tw");
        String owner = player.getUUID() + "#w";
        CompoundTag mine = all.getCompound(owner);
        mine.putDouble("m", Math.min(TawamureErosion.MARKS_PER_ERODE * 2, mine.getDouble("m") + n));
        mine.putLong("t", player.serverLevel().getGameTime());
        all.put(owner, mine);
        target.getPersistentData().put("renatus_tw", all);
        TawamureErosion.applyErosion(target);
    }

    /** その相手が背負っている自分の呪印の種類 */
    static int curseKinds(ServerPlayer player, LivingEntity target) {
        Set<String> kinds = new HashSet<>();
        for (CurseMarks.Mark m : CurseMarks.marks(target)) {
            if (m.caster().filter(player.getUUID()::equals).isPresent()) {
                kinds.add(m.kind());
            }
        }
        return kinds.size();
    }

    /** 自分の呪い・蝕み（呪印の種類＋戯れの印・毒の囁きの印＋毒・衰弱・鈍化の効果） */
    static int afflictions(ServerPlayer player, LivingEntity target) {
        int n = curseKinds(player, target);
        CompoundTag tw = target.getPersistentData().getCompound("renatus_tw");
        if (tw.contains(player.getUUID().toString()) || tw.contains(player.getUUID() + "#w")) {
            n++;
        }
        if (target.hasEffect(net.minecraft.world.effect.MobEffects.POISON)) {
            n++;
        }
        if (target.hasEffect(net.minecraft.world.effect.MobEffects.WEAKNESS)) {
            n++;
        }
        if (target.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)) {
            n++;
        }
        return n;
    }

    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !(victim.level() instanceof ServerLevel level) || !valid(player, victim)) {
            return;
        }
        boolean ind = indirect(event.getSource());
        CompoundTag t = mine(victim, player.getUUID());
        // 毒の囁きの条件
        if (ind && !t.getBoolean("direct") && t.getBoolean("full") && !SoulGifts.ownsKey(player, WHISPER)) {
            GeneralSoulGifts.awaken(player, WHISPER, "一度も触れずに、毒と呪いだけで命を奪って");
        }
        // 弾ける魂の条件：直接でない刻みでユニークを倒す
        if (ind && io.github.seel110.unique.Uniques.isUnique(victim) && !SoulGifts.ownsKey(player, BURSTSOUL)) {
            GeneralSoulGifts.awaken(player, BURSTSOUL, "ユニークを、刻みのひと打ちで果てさせて");
        }
        // 弾ける魂：自分の呪い・蝕みを背負った相手が死ぬと、魂が弾けて周りの敵を打つ
        if (on(player, BURSTSOUL) && afflictions(player, victim) > 0) {
            int st = stage(player, BURSTSOUL);
            float dmg = (float) (2 + st + victim.getMaxHealth() * 0.05);
            double r = 4 + st * 0.5;
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, victim.getBoundingBox().inflate(r),
                    e -> e != victim && valid(player, e) && !(e instanceof AbstractVillager) && !(e instanceof Player) && SoulMarks.fade(player, e) > 0)) {
                e.invulnerableTime = 0;
                e.hurt(NineLivesDance.soulSource(player), (float) (dmg * SoulMarks.fade(player, e)));
            }
            level.sendParticles(ParticleTypes.SCULK_SOUL, victim.getX(), victim.getY() + victim.getBbHeight() * 0.5, victim.getZ(), 16, r / 3, 0.4, r / 3, 0.05);
            level.playSound(null, victim.blockPosition(), SoundEvents.SCULK_CATALYST_BLOOM, SoundSource.PLAYERS, 0.7f, 1.3f);
            add(player, "sg.burstsoul.road", 1);
        }
        // 静かな崩し：狙われなかった相手を倒した続き（狙ってきた相手を倒すと途切れる）
        if (!t.getBoolean("targeted")) {
            add(player, "sg.silent.streak", 1);
            double streak = c(player, "sg.silent.streak");
            GeneralSoulGifts.hint(player, SILENT, streak, 30, "誰にも気づかれずに、命が減っていく");
            if (streak >= 30 && !SoulGifts.ownsKey(player, SILENT)) {
                GeneralSoulGifts.awaken(player, SILENT, "三十の命に、一度も見られずに");
            }
        } else {
            set(player, "sg.silent.streak", 0);
        }
    }

    // =====================================================================
    // 静かな崩し：自分を狙っていない相手への最初の一撃が大きく強く（×1.5＋段×0.25）、蝕みの印を3つ残す
    // 条件：自分を一度も狙わなかった相手を、30体続けて倒す
    // =====================================================================

    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent event) {
        if (event.getNewAboutToBeSetTarget() instanceof ServerPlayer player) {
            CompoundTag t = mine(event.getEntity(), player.getUUID());
            t.putBoolean("targeted", true);
            putMine(event.getEntity(), player.getUUID(), t);
        }
    }

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || !valid(player, target) || indirect(event.getSource())) {
            return;
        }
        double fade = SoulMarks.fade(player, target);
        if (fade <= 0) {
            return;
        }
        if (on(player, SILENT)) {
            CompoundTag t = mine(target, player.getUUID());
            boolean aware = target instanceof Mob mob && mob.getTarget() == player;
            if (!aware && !t.getBoolean("opened") && !(target instanceof Player)) {
                int st = stage(player, SILENT);
                event.setAmount((float) (event.getAmount() * (1 + (0.5 + 0.25 * st) * fade)));
                t.putBoolean("opened", true);
                putMine(target, player.getUUID(), t);
                addErosionMarks(player, target, 3 * fade);
                player.serverLevel().sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, target.getX(), target.getY() + 1, target.getZ(), 8, 0.3, 0.4, 0.3, 0);
                add(player, "sg.silent.road", 1);
            }
        }
        // 一途な技：続けて同じ技を使っているあいだ、与えるダメージ +4%×重ね（10まで。段で上限+2）
        if (on(player, DEVOTION)) {
            long now = player.serverLevel().getGameTime();
            int stacks = (int) c(player, "sg.devotion.stacks");
            if (stacks > 0 && now - (long) c(player, "sg.devotion.last") < 200) {
                event.setAmount((float) (event.getAmount() * (1 + 0.04 * stacks * fade)));
            }
        }
    }

    // =====================================================================
    // 一途な技（SkillActions から）。条件：ひとつの技を、ほかの技をはさまずに300回続けて使う
    // =====================================================================

    public static void onSkill(ServerPlayer player, ResourceLocation skill) {
        String last = player.getPersistentData().getString("renatus_dg_last_skill");
        String now = skill.toString();
        double chain = now.equals(last) ? c(player, "sg.devotion.chain") + 1 : 1;
        player.getPersistentData().putString("renatus_dg_last_skill", now);
        set(player, "sg.devotion.chain", chain);
        if (!SoulGifts.ownsKey(player, DEVOTION)) {
            GeneralSoulGifts.hint(player, DEVOTION, chain, 300, "ひとつの技だけが、指に残っている");
            if (chain >= 300) {
                GeneralSoulGifts.awaken(player, DEVOTION, "ひとつの技を三百回、ただそれだけを繰り返して");
            }
        }
        if (on(player, DEVOTION)) {
            int cap = 10 + 2 * stage(player, DEVOTION);
            int stacks = now.equals(last) ? (int) Math.min(cap, c(player, "sg.devotion.stacks") + 1) : 0;
            set(player, "sg.devotion.stacks", stacks);
            set(player, "sg.devotion.last", player.serverLevel().getGameTime());
            if (stacks >= cap) {
                add(player, "sg.devotion.road", 1);
            }
        }
        TawamureErosion.Focus.onSkill(player, skill);
    }

    // =====================================================================
    // 一つの姿：このいのちで今の姿に長くいるほど、最大体力・攻撃・守り・魔力が少しずつ上がる（2時間ごとに+1%、段で上限が伸びる）
    // 条件：姿の上限のレベルに届いてから、進化せずにその姿で10時間遊ぶ
    // =====================================================================

    static final double[] ONE_CAP = {0.10, 0.12, 0.15, 0.18, 0.20};

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 200 != 37) {
            return;
        }
        Optional<ResourceLocation> raceId = Profiles.get(player).body().race();
        if (raceId.isEmpty()) {
            return;
        }
        // 条件の数え：上限に届いている姿で過ごした秒（姿が変わると数え直す）
        if (!SoulGifts.ownsKey(player, ONE_FORM)) {
            Optional<Race> race = io.github.seel110.race.Evo.race(player, raceId.get());
            String key = "sg.oneform.capped." + raceId.get();
            if (race.isPresent() && Growth.level(player) >= race.get().cap()) {
                add(player, key, 10);
                double h = c(player, key) / 3600.0;
                GeneralSoulGifts.hint(player, ONE_FORM, h, 10, "この姿のまま、ずいぶん長く歩いた");
                if (h >= 10) {
                    GeneralSoulGifts.awaken(player, ONE_FORM, "ひとつの姿の果てで、なお十時間を歩いて");
                }
            }
        }
        if (on(player, ONE_FORM)) {
            double hours = TawamureErosion.Focus.formSeconds(player) / 3600.0;
            int st = stage(player, ONE_FORM);
            double bonus = Math.min(ONE_CAP[Math.min(st, 4)], 0.01 * Math.floor(hours / 2));
            set(player, "sg.oneform.road", Math.max(c(player, "sg.oneform.road"), Math.floor(hours)));
            TawamureErosion.put(player.getAttribute(Attributes.MAX_HEALTH), MOD_ONE_HP, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            TawamureErosion.put(player.getAttribute(Attributes.ATTACK_DAMAGE), MOD_ONE_ATK, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            TawamureErosion.put(player.getAttribute(Attributes.ARMOR), MOD_ONE_ARMOR, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            TawamureErosion.put(player.getAttribute(io.github.seel110.RenatusAttributes.MAGIC_POWER), MOD_ONE_MAGIC, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        } else if (player.getAttribute(Attributes.MAX_HEALTH) != null && player.getAttribute(Attributes.MAX_HEALTH).getModifier(MOD_ONE_HP) != null) {
            TawamureErosion.put(player.getAttribute(Attributes.MAX_HEALTH), MOD_ONE_HP, 0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            TawamureErosion.put(player.getAttribute(Attributes.ATTACK_DAMAGE), MOD_ONE_ATK, 0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            TawamureErosion.put(player.getAttribute(Attributes.ARMOR), MOD_ONE_ARMOR, 0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            TawamureErosion.put(player.getAttribute(io.github.seel110.RenatusAttributes.MAGIC_POWER), MOD_ONE_MAGIC, 0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        }
    }

    static Component msg(String s) {
        return Component.literal(s).withStyle(ChatFormatting.DARK_GREEN);
    }
}
