package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.growth.Growth;
import io.github.seel110.network.PossessionPayloads;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 獣人の進化の道の体の仕組み（2026-12-25。design/renatus-race-beastfolk.md）。数値は仮。
 * - 血ごとの強み（blood_power 倍）と、レベルごとの血の伸び（blood_growth 倍）
 * - 獣の姿（獣化の道・祖獣）：見た目はバニラの動物を大きくして描く（乗っ取りの見た目のしくみを使う）
 * - 混ざる血（交わる血〜獣王）：目覚めた血は、ほかの血の3分の1ほど効く。獣王は主の血を切り替えられる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Beastfolk {

    public static final String[] BLOODS = {"wolf", "cat", "rabbit", "bear", "fox"};

    private Beastfolk() {
    }

    public static String bloodName(String blood) {
        return switch (blood) {
            case "wolf" -> "狼";
            case "cat" -> "猫";
            case "rabbit" -> "兎";
            case "bear" -> "熊";
            case "fox" -> "狐";
            default -> "?";
        };
    }

    /** 祖獣の名前 */
    public static String originName(String blood) {
        return switch (blood) {
            case "wolf" -> "天狼";
            case "cat" -> "霊猫";
            case "rabbit" -> "玉兎";
            case "bear" -> "熊神";
            case "fox" -> "天狐";
            default -> "祖獣";
        };
    }

    // =====================================================================
    // 獣の姿
    // =====================================================================

    public static boolean inBeastForm(LivingEntity entity) {
        return Evo.body(entity).meta("beast").equals("on");
    }

    static boolean trueForm(LivingEntity entity) {
        return RaceMechanics.has(entity, "true_form");
    }

    /** 獣の姿では職業の技能が使えない（体の技能は使える）。祖獣は人以上の知性を保つので、職業の技能も魔法も使える */
    public static boolean blocksSkill(ServerPlayer player, Skill skill) {
        return inBeastForm(player) && !trueForm(player) && skill.binding() != Skill.Binding.BODY;
    }

    /** 獣の姿のあいだは、魔素が戻らない（獣身・祖獣は戻る） */
    public static double regenFactor(LivingEntity entity) {
        return inBeastForm(entity) && !RaceMechanics.has(entity, "beast_mana") ? 0 : 1;
    }

    static boolean toggleBeast(ServerPlayer player) {
        if (inBeastForm(player)) {
            leave(player, "人の姿に戻った");
            return true;
        }
        String blood = Evo.body(player).meta("blood");
        if (blood.isEmpty()) {
            return false;
        }
        long now = player.serverLevel().getGameTime();
        if (!trueForm(player) && Evo.body(player).num("beast_rest") > now) {
            player.displayClientMessage(Component.literal("まだ体が休まっていない（あと" + (int) ((Evo.body(player).num("beast_rest") - now) / 20) + "秒）"), true);
            return false;
        }
        int ticks = (int) RaceMechanics.param(player, "beast_time", 60) * 20;
        Evo.update(player, b -> b.withMeta("beast", "on").withNum("beast_until", trueForm(player) ? Long.MAX_VALUE / 4 : now + ticks));
        sync(player, null);
        player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 1, player.getZ(), 20, 0.5, 0.6, 0.5, 0.02);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WOLF_GROWL, SoundSource.PLAYERS, 0.8f, 0.8f);
        String name = trueForm(player) ? originName(blood) + "の姿" : "大きな" + switch (blood) {
            case "cat" -> "山猫";
            case "rabbit" -> "野兎";
            default -> bloodName(blood);
        } + "の姿";
        player.displayClientMessage(Component.literal(name + "になった" + (trueForm(player) ? "" : "（" + ticks / 20 + "秒）"))
                .withStyle(ChatFormatting.GOLD), true);
        return true;
    }

    static void leave(ServerPlayer player, String message) {
        long rest = trueForm(player) ? 0 : player.serverLevel().getGameTime() + 600;
        Evo.update(player, b -> b.withMeta("beast", "").withNum("beast_until", 0).withNum("beast_rest", rest));
        sync(player, null);
        player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 1, player.getZ(), 12, 0.4, 0.6, 0.4, 0.02);
        if (!message.isEmpty()) {
            player.displayClientMessage(Component.literal(message), true);
        }
    }

    private static String animal(String blood) {
        return switch (blood) {
            case "wolf" -> "minecraft:wolf";
            case "cat" -> "minecraft:ocelot";
            case "rabbit" -> "minecraft:rabbit";
            case "bear" -> "minecraft:polar_bear";
            case "fox" -> "minecraft:fox";
            default -> "";
        };
    }

    /** 見た目を送る（乗っ取りの見た目のしくみ：その動物の姿で描く） */
    static void sync(ServerPlayer player, ServerPlayer target) {
        String kind = inBeastForm(player) ? animal(Evo.body(player).meta("blood")) : "";
        CompoundTag nbt = new CompoundTag();
        if (!kind.isEmpty()) {
            double scale = RaceMechanics.param(player, "beast_scale", 1.4) * (kind.equals("minecraft:rabbit") ? 2.2 : 1.0);
            ListTag attrs = new ListTag();
            CompoundTag a = new CompoundTag();
            a.putString("id", "minecraft:generic.scale");
            a.putDouble("base", scale);
            attrs.add(a);
            nbt.put("attributes", attrs);
            if (kind.equals("minecraft:fox") && trueForm(player)) {
                nbt.putString("Type", "snow");
            }
        }
        var payload = new PossessionPayloads.Morph(player.getId(), kind, nbt, "", "");
        if (target == null) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, payload);
        } else {
            PacketDistributor.sendToPlayer(target, payload);
        }
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target && event.getEntity() instanceof ServerPlayer watcher && inBeastForm(target)) {
            sync(target, watcher);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && inBeastForm(player)) {
            if (trueForm(player)) {
                sync(player, null);
            } else {
                leave(player, "");
            }
        }
    }

    // =====================================================================
    // 生まれ・進化
    // =====================================================================

    static void onBecome(ServerPlayer player, Race race) {
        EvoBody body = Evo.body(player);
        String blood = body.meta("blood");
        if (race.has("second_blood") && body.meta("bloods").isEmpty() && !blood.isEmpty()) {
            List<String[]> options = new ArrayList<>();
            for (String b : BLOODS) {
                if (!b.equals(blood)) {
                    options.add(new String[]{b, bloodName(b)});
                }
            }
            RaceMechanics.choices(player, "二つ目に目覚める血を選ぶ", "blood2", options.toArray(new String[0][]));
        }
        int want = race.has("all_bloods") ? 4 : race.has("more_bloods") ? 3 : 0;
        if (want > 0 && !blood.isEmpty()) {
            List<String> have = RaceMechanics.list(body.meta("bloods"));
            for (String b : BLOODS) {
                if (have.size() >= want) {
                    break;
                }
                if (!b.equals(blood) && !have.contains(b)) {
                    have.add(b);
                }
            }
            Evo.update(player, x -> x.withMeta("bloods", String.join(",", have)));
            player.sendSystemMessage(Component.literal("《血が目覚めた》" + have.stream().map(Beastfolk::bloodName).reduce((x, y) -> x + "・" + y).orElse(""))
                    .withStyle(ChatFormatting.GOLD));
        }
        if (race.has("true_form") && !blood.isEmpty()) {
            player.sendSystemMessage(Component.literal("《" + originName(blood) + "》獣の姿が、本当の姿になった").withStyle(ChatFormatting.GOLD));
        }
        if (inBeastForm(player) && !race.has("beast_form")) {
            leave(player, "");
        }
    }

    static boolean chooseSecondBlood(ServerPlayer player, String value) {
        if (!RaceMechanics.has(player, "second_blood") || !Evo.body(player).meta("bloods").isEmpty()
                || value.equals(Evo.body(player).meta("blood")) || !List.of(BLOODS).contains(value)) {
            return false;
        }
        Evo.update(player, b -> b.withMeta("bloods", value));
        player.displayClientMessage(Component.literal(bloodName(value) + "の血が目覚めた"), true);
        return true;
    }

    /** 獣王：主の血を、目覚めた血のあいだで切り替える */
    static boolean switchBlood(ServerPlayer player) {
        EvoBody body = Evo.body(player);
        String now = body.meta("blood");
        int i = List.of(BLOODS).indexOf(now);
        String next = BLOODS[(i + 1) % BLOODS.length];
        List<String> rest = new ArrayList<>();
        for (String b : BLOODS) {
            if (!b.equals(next)) {
                rest.add(b);
            }
        }
        Evo.update(player, b -> b.withMeta("blood", next).withMeta("bloods", String.join(",", rest)));
        player.displayClientMessage(Component.literal("主の血を" + bloodName(next) + "に切り替えた").withStyle(ChatFormatting.GOLD), true);
        return true;
    }

    // =====================================================================
    // 毎秒
    // =====================================================================

    static void everySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods, double[] dmg) {
        EvoBody body = Evo.body(player);
        String blood = body.meta("blood");
        if (blood.isEmpty()) {
            return;
        }
        if (RaceMechanics.lifeCount(player, "blood." + blood) < 1 && !race.has("blood_switch")) {
            RaceMechanics.life(player, "blood." + blood, 1);
        }
        long now = player.serverLevel().getGameTime();
        boolean beast = inBeastForm(player);
        if (beast && (!race.has("beast_form") || now > body.num("beast_until"))) {
            leave(player, "人の姿に戻った（しばらく休まないと、また変われない）");
            beast = false;
        }
        double bp = race.param("blood_power", 1.0);
        bloodStrength(player, blood, bp, mods);
        for (String other : RaceMechanics.list(body.meta("bloods"))) {
            bloodStrength(player, other, bp * 0.35, mods);
        }
        // 血の伸び：レベルが上がるほど、血ごとの得意が伸びる
        double g = race.param("blood_growth", 1.0) * Growth.level(player);
        switch (blood) {
            case "wolf" -> {
                RaceMechanics.addStat(mods, "attack", g * 0.05);
                RaceMechanics.addStat(mods, "speed", Math.min(0.03, g * 0.0002));
            }
            case "cat" -> RaceMechanics.addStat(mods, "speed", Math.min(0.03, g * 0.0003));
            case "rabbit" -> {
                RaceMechanics.addStat(mods, "speed", Math.min(0.04, g * 0.0003));
                RaceMechanics.addStat(mods, "jump", Math.min(0.3, g * 0.003));
            }
            case "bear" -> {
                RaceMechanics.addStat(mods, "max_health", g * 0.25);
                RaceMechanics.addStat(mods, "attack", g * 0.04);
            }
            case "fox" -> {
                RaceMechanics.addStat(mods, "speed", Math.min(0.025, g * 0.0002));
                RaceMechanics.addStat(mods, "max_mana", g * 0.6);
            }
            default -> {
            }
        }
        // 半獣：体の一部だけ獣に（爪・目・脚）
        if (body.meta("partial").equals("on")) {
            RaceMechanics.addStat(mods, "attack", 1.5 * bp);
            RaceMechanics.addStat(mods, "speed", 0.01);
            player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 20 * 15, 0, true, false));
        }
        // 獣の姿
        if (beast) {
            double p = race.param("beast_power", 1.0);
            switch (blood) {
                case "wolf" -> {
                    RaceMechanics.addStat(mods, "speed", 0.04 * p);
                    RaceMechanics.addStat(mods, "attack", 3 * p);
                }
                case "cat" -> {
                    RaceMechanics.addStat(mods, "speed", 0.03 * p);
                    RaceMechanics.addStat(mods, "attack", 1.5 * p);
                    RaceMechanics.addStat(mods, "fall", 30);
                }
                case "rabbit" -> {
                    RaceMechanics.addStat(mods, "speed", 0.045 * p);
                    RaceMechanics.addStat(mods, "jump", 0.3 * p);
                    RaceMechanics.addStat(mods, "fall", 12);
                }
                case "bear" -> {
                    RaceMechanics.addStat(mods, "max_health", 16 * p);
                    RaceMechanics.addStat(mods, "attack", 5 * p);
                    RaceMechanics.addStat(mods, "kb", 0.6);
                }
                case "fox" -> {
                    RaceMechanics.addStat(mods, "speed", 0.035 * p);
                    RaceMechanics.addStat(mods, "attack", 1 * p);
                }
                default -> {
                }
            }
        } else if (race.has("true_form")) {
            // 祖獣：人の姿は仮の姿。力がかなり抑えられる
            dmg[1] *= 0.65;
            dmg[0] *= 1.1;
        }
        // 獣の心を知る者：獣の群れが、ときどき加勢してくれる
        if (race.has("beast_heart") && player.getLastHurtByMob() != null && now - body.num("pack_called") > 900
                && player.tickCount - player.getLastHurtByMobTimestamp() < 100) {
            callPack(player, player.getLastHurtByMob());
            Evo.update(player, b -> b.withNum("pack_called", now));
        }
        // 猫又：一日ごとに九つの命が戻る
        if (race.has("nine_lives")) {
            long day = player.serverLevel().getDayTime() / 24000;
            if (body.num("lives_day") != day) {
                Evo.update(player, b -> b.withNum("lives_day", day).withNum("lives_used", 0));
            }
            RaceMechanics.addStat(mods, "max_health", -2 * Evo.body(player).num("lives_used"));
        }
    }

    /** 血そのものの強み（1段目からある） */
    private static void bloodStrength(ServerPlayer player, String blood, double bp, Map<Holder<Attribute>, Double> mods) {
        ServerLevel level = player.serverLevel();
        switch (blood) {
            case "wolf" -> {
                RaceMechanics.addStat(mods, "attack", Math.min(4, RaceConditions.allies(player)) * 0.6 * bp
                        * RaceMechanics.param(player, "pack_bite", 1.0));
                if (player.tickCount % 100 == 0 && bp >= 0.9) {
                    double r = RaceMechanics.param(player, "scent_radius", 16);
                    for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(r),
                            e -> e != player && e.getHealth() < e.getMaxHealth() * 0.5f)) {
                        PacketDistributor.sendToPlayer(player, new io.github.seel110.network.HunterPayloads.Highlight(e.getId(), ChatFormatting.RED.getId(), 100));
                    }
                }
            }
            case "cat" -> {
                RaceMechanics.addStat(mods, "speed", 0.01 * bp);
                RaceMechanics.addStat(mods, "fall", 6 * bp);
                if (bp >= 0.9) {
                    player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 20 * 30, 0, true, false));
                }
            }
            case "rabbit" -> {
                RaceMechanics.addStat(mods, "speed", 0.03 * bp);
                RaceMechanics.addStat(mods, "max_health", -4);
                RaceMechanics.addStat(mods, "jump", 0.15 * bp);
                RaceMechanics.addStat(mods, "fall", 4 * bp);
            }
            case "bear" -> {
                RaceMechanics.addStat(mods, "scale", Math.min(0.4, 0.15 * bp));
                RaceMechanics.addStat(mods, "attack", 2 * bp);
                RaceMechanics.addStat(mods, "max_health", 6 * bp);
                RaceMechanics.addStat(mods, "speed", -0.015);
            }
            case "fox" -> {
                RaceMechanics.addStat(mods, "max_mana", 25 * bp);
                RaceMechanics.addStat(mods, "magic", 0.15 * bp);
                boolean still = player.getDeltaMovement().horizontalDistanceSqr() < 1.0E-4;
                if (bp >= 0.9 && player.isCrouching() && (still || foxTails(player) >= 5)) {
                    player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 30, 0, true, false));
                }
            }
            default -> {
            }
        }
    }

    /** 妖狐の尾：長く生きるほど増える（1時間ごとに1本、最大9本） */
    public static int foxTails(ServerPlayer player) {
        if (!RaceMechanics.has(player, "fox_tails")) {
            return 0;
        }
        return (int) Math.min(9, 1 + RaceMechanics.lifeCount(player, "minutes") / 60);
    }

    private static void callPack(ServerPlayer player, LivingEntity foe) {
        ServerLevel level = player.serverLevel();
        for (int i = 0; i < 2; i++) {
            Wolf wolf = EntityType.WOLF.create(level);
            if (wolf == null) {
                continue;
            }
            wolf.moveTo(player.getX() + (i == 0 ? 1.5 : -1.5), player.getY(), player.getZ(), player.getYRot(), 0);
            wolf.tame(player);
            wolf.setTarget(foe);
            wolf.setPersistenceRequired();
            level.addFreshEntity(wolf);
            level.sendParticles(ParticleTypes.CLOUD, wolf.getX(), wolf.getY() + 0.5, wolf.getZ(), 6, 0.3, 0.3, 0.3, 0.02);
            Scheduler.later(600, () -> {
                if (wolf.isAlive()) {
                    level.sendParticles(ParticleTypes.CLOUD, wolf.getX(), wolf.getY() + 0.5, wolf.getZ(), 6, 0.3, 0.3, 0.3, 0.02);
                    wolf.discard();
                }
            });
        }
        player.displayClientMessage(Component.literal("獣の群れが加勢に来た").withStyle(ChatFormatting.GREEN), true);
    }

    // =====================================================================
    // できごと
    // =====================================================================

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        var source = event.getSource();
        if (target instanceof ServerPlayer player && source.getEntity() != null && source.getEntity() != player) {
            // かわす：猫の身のこなし・鋭き獣人の勘
            double evade = RaceMechanics.param(player, "dodge", 0);
            if (Evo.body(player).meta("blood").equals("cat")) {
                evade += Math.min(0.2, RaceMechanics.param(player, "blood_growth", 1.0) * Growth.level(player) * 0.002);
            }
            if (evade > 0 && player.getRandom().nextDouble() < evade) {
                event.setCanceled(true);
                player.serverLevel().sendParticles(ParticleTypes.SWEEP_ATTACK, player.getX(), player.getY() + 1, player.getZ(), 1, 0, 0, 0, 0);
                player.displayClientMessage(Component.literal("かわした").withStyle(ChatFormatting.GRAY), true);
                return;
            }
        }
        if (source.getEntity() instanceof ServerPlayer attacker && source.getDirectEntity() == attacker && inBeastForm(attacker)) {
            // 獣の姿では武器が持てない（爪と牙で戦う）
            if (!attacker.getMainHandItem().isEmpty() && !trueForm(attacker)) {
                event.setCanceled(true);
                attacker.displayClientMessage(Component.literal("獣の姿では武器が持てない"), true);
                return;
            }
            // 熊の姿：殴ると相手が吹き飛ぶ
            if (Evo.body(attacker).meta("blood").equals("bear")) {
                var away = target.position().subtract(attacker.position()).normalize();
                target.knockback(1.2, -away.x, -away.z);
            }
        }
    }

    /** 獣の姿では、手を使う道具が使えない（食べ物・飲み物はいい） */
    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer player && inBeastForm(player) && !trueForm(player)
                && !event.getItemStack().has(net.minecraft.core.component.DataComponents.FOOD)
                && event.getItemStack().getUseAnimation() != net.minecraft.world.item.UseAnim.DRINK) {
            event.setCanceled(true);
            player.displayClientMessage(Component.literal("獣の姿では道具が使えない"), true);
        }
    }

    /** 猫又：九つの命。一日に何度か、倒れても起き上がれる（起き上がるたびに少し弱る） */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !RaceMechanics.has(player, "nine_lives")
                || event.getSource().is(DamageTypes.FELL_OUT_OF_WORLD) || event.getSource().is(DamageTypes.GENERIC_KILL)) {
            return;
        }
        double used = Evo.body(player).num("lives_used");
        if (used >= RaceMechanics.param(player, "lives", 3)) {
            return;
        }
        event.setCanceled(true);
        Evo.update(player, b -> b.withNum("lives_used", used + 1));
        player.setHealth(Math.max(1, player.getMaxHealth() * 0.4f));
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 40, 4));
        player.serverLevel().sendParticles(ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.CAT_HISS, SoundSource.PLAYERS, 1f, 0.8f);
        player.sendSystemMessage(Component.literal("《九つの命》起き上がった（今日はあと"
                + (int) (RaceMechanics.param(player, "lives", 3) - used - 1) + "回）").withStyle(ChatFormatting.LIGHT_PURPLE));
    }

    /** 跳兎：着地すると周りに衝撃が走る（落下の痛みはない） */
    @SubscribeEvent
    public static void onFall(LivingFallEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && RaceMechanics.has(player, "landing_shock") && event.getDistance() > 4) {
            // 自分の攻撃力で伸びる（2026-12-27）：攻撃力×0.5＋落ちた高さ×0.4（高さの分は6まで）
            float power = (float) player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE) * 0.5f
                    + Math.min(6, event.getDistance() * 0.4f);
            for (LivingEntity e : io.github.seel110.combat.Targets.enemiesNear(player, 4)) {
                e.hurt(player.damageSources().playerAttack(player), power);
                e.setDeltaMovement(e.getDeltaMovement().add(0, 0.5, 0));
                e.hurtMarked = true;
            }
            player.serverLevel().sendParticles(ParticleTypes.EXPLOSION, player.getX(), player.getY(), player.getZ(), 3, 1, 0.1, 1, 0);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.MACE_SMASH_GROUND, SoundSource.PLAYERS, 1f, 1.2f);
            event.setDamageMultiplier(0);
        }
    }

    /** 獣の心を知る者：野の獣が襲ってこない。獣の姿の狐は、追ってくる敵をまける */
    @SubscribeEvent
    public static void onTargeted(LivingChangeTargetEvent event) {
        if (!(event.getNewAboutToBeSetTarget() instanceof ServerPlayer player)) {
            return;
        }
        LivingEntity mob = event.getEntity();
        if (RaceMechanics.has(player, "beast_heart") && (mob instanceof Animal || mob instanceof NeutralMob) && !(mob instanceof Player)) {
            event.setCanceled(true);
            return;
        }
        if (inBeastForm(player) && Evo.body(player).meta("blood").equals("fox") && mob instanceof Mob m
                && m.getTarget() != player && mob.distanceTo(player) > 4) {
            event.setCanceled(true);
        }
    }
}
