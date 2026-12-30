package io.github.seel110.crown;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.combat.Targets;
import io.github.seel110.gift.Crowns;
import io.github.seel110.gift.GiftCounters;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 作り直した冠（2026-12-28 ちびちゃん：今ある冠を作り直して、世界の冠の仕組みに入れる。一回目：不壊・烈火・掌握・真眼）。
 * design/renatus-crowns-rework-1.md。
 *
 * 真の冠・王冠は強さ1、写しは倍率（0.6）。{@link Crowns#holds} と {@link Crowns#isHigh} は、移した冠では新しい仕組みに問い合わせる。
 * 壁と耐性の保証は world_crowns.json（写しは壁を開けず、保証は倍率で縮む）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ReworkedCrowns {

    private ReworkedCrowns() {
    }

    public static void init() {
        // static の初期化で技能を登録する
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC), true);
    }

    static boolean isPhysical(DamageSource source) {
        return !source.is(DamageTypeTags.IS_FIRE) && !source.is(DamageTypeTags.IS_FALL) && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                && !io.github.seel110.magic.Aim.isMagic(source) && !source.is(DamageTypeTags.IS_DROWNING)
                && !source.is(DamageTypeTags.IS_FREEZING) && !source.is(DamageTypeTags.IS_EXPLOSION);
    }

    private static DamageSource source(LivingEntity caster, String type) {
        var holder = caster.level().registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE)
                .getHolderOrThrow(ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                        ResourceLocation.fromNamespaceAndPath(Renatus.MODID, type)));
        return new DamageSource(holder, caster);
    }

    // =====================================================================
    // 不壊の冠
    // =====================================================================

    /** 受け止め：ため込んでいるあいだの量（持ち主 → [終わる時刻, ため込んだ量]） */
    static final Map<UUID, double[]> CATCHING = new HashMap<>();
    /** 立ち止まっているかを見るための、前の位置 */
    static final Map<UUID, Vec3> LAST_POS = new HashMap<>();
    static final Map<UUID, Integer> STILL_TICKS = new HashMap<>();

    public static final int CATCH_TICKS = 100;
    public static final double STILL_REDUCTION = 0.15;

    public static final Skill CATCH = Skills.registerSkill(new Skill(Skills.id("crown_catch"), 15, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (Crowns.strength(player, "bulwark") <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            CATCHING.put(player.getUUID(), new double[]{player.serverLevel().getGameTime() + CATCH_TICKS, 0});
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS, 0.8f, 0.6f);
            say(player, "…来い。全部、受け止めてやる");
            return true;
        }
    });

    /** 受け止めた量を衝撃波で返す */
    static void release(ServerPlayer player, double stored) {
        double st = Crowns.strength(player, "bulwark");
        ServerLevel level = player.serverLevel();
        float damage = (float) (stored * st);
        level.sendParticles(ParticleTypes.EXPLOSION, player.getX(), player.getY() + 0.5, player.getZ(), 6, 1.5, 0.3, 1.5, 0);
        level.playSound(null, player.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.8f, 0.8f);
        if (damage > 0) {
            for (LivingEntity e : Targets.enemiesNear(player, 5)) {
                e.hurt(player.damageSources().playerAttack(player), damage);
                Vec3 push = e.position().subtract(player.position()).normalize().scale(0.8);
                e.push(push.x, 0.3, push.z);
            }
        }
        say(player, "受け止めた " + Math.round(stored) + " を、返した");
        GiftCounters.add(player, "crown_use.bulwark", stored);
    }

    /** 不壊の誓い：一日（王冠は二度・写しは二日に一度）、物理の致命傷を体力1で耐える */
    static boolean useVow(ServerPlayer player) {
        double st = Crowns.strength(player, "bulwark");
        if (st <= 0) {
            return false;
        }
        long day = player.serverLevel().getDayTime() / 24000;
        boolean copy = st < 1;
        long period = copy ? 2 : 1;
        int uses = Crowns.isHigh(player, "bulwark") ? 2 : 1;
        var soul = Profiles.get(player).soul();
        long lastPeriod = (long) soul.counter("wcrown.bulwark.vow_period") - 1;
        int used = (int) soul.counter("wcrown.bulwark.vow_used");
        long periodNow = day / period;
        if (lastPeriod != periodNow) {
            used = 0;
        }
        if (used >= uses) {
            return false;
        }
        int next = used + 1;
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter("wcrown.bulwark.vow_period", periodNow + 1)
                .withCounter("wcrown.bulwark.vow_used", next)));
        return true;
    }

    // =====================================================================
    // 烈火の冠
    // =====================================================================

    private static final ResourceLocation HEART_ATTACK = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "crown/flame_heart");

    public static final Skill INFERNO = Skills.registerSkill(new Skill(Skills.id("crown_inferno"), 30, 900, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (Crowns.strength(player, "flame_lord") <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            ServerLevel level = player.serverLevel();
            Vec3 center = player.position();
            long until = level.getGameTime() + 160;
            level.playSound(null, player.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 1.0f, 0.5f);
            say(player, "燃えろ。ここはもう、炎の海だ");
            io.github.seel110.skill.Scheduler.every(() -> {
                if (!player.isAlive() || level.getGameTime() > until || player.level() != level) {
                    return false;
                }
                long t = level.getGameTime();
                if (t % 4 == 0) {
                    for (int i = 0; i < 30; i++) {
                        double a = level.random.nextDouble() * Math.PI * 2;
                        double r = Math.sqrt(level.random.nextDouble()) * 6;
                        level.sendParticles(i % 3 == 0 ? ParticleTypes.LAVA : ParticleTypes.FLAME,
                                center.x + Math.cos(a) * r, center.y + 0.1, center.z + Math.sin(a) * r, 1, 0, 0.05, 0, 0.01);
                    }
                }
                if (t % 20 == 0) {
                    double st = Crowns.strength(player, "flame_lord");
                    for (LivingEntity e : Targets.enemiesAround(player, center, 6)) {
                        e.hurt(source(player, "fire_magic"), (float) ((3 + 1.5 * player.getAttributeValue(RenatusAttributes.MAGIC_POWER)) * st));
                        e.igniteForSeconds(3);
                    }
                    GiftCounters.add(player, "crown_use.flame_lord", 1);
                }
                return true;
            });
            return true;
        }
    });

    // =====================================================================
    // 掌握の冠
    // =====================================================================

    public static final Skill DRAIN = Skills.registerSkill(new Skill(Skills.id("crown_drain"), 0, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            double st = Crowns.strength(player, "mana_mastery");
            if (st <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            ServerLevel level = player.serverLevel();
            double myPower = Math.max(0.1, player.getAttributeValue(RenatusAttributes.MAGIC_POWER));
            double myMax = Math.max(1, Mana.max(player));
            double total = 0;
            for (LivingEntity e : Targets.enemiesNear(player, 10)) {
                double theirMax = Mana.max(e);
                double theirNow = Mana.current(e);
                if (theirMax <= 0 || theirNow <= 0) {
                    continue;
                }
                AttributeInstance pow = e.getAttribute(RenatusAttributes.MAGIC_POWER);
                double theirPower = Math.max(0.1, pow == null ? 1 : pow.getValue());
                // 強さ比べ：魔力と魔素の大きさ（√で和らげる）。はるかに上（3分の1未満）からは奪えない
                double ratio = Math.sqrt((myPower / theirPower) * (myMax / Math.max(1, theirMax)));
                if (ratio < 1.0 / 3) {
                    continue;
                }
                double take = Math.min(theirNow, theirMax * 0.25 * Math.min(2.0, ratio) * st);
                Mana.set(e, theirNow - take);
                total += take;
                level.sendParticles(ParticleTypes.WITCH, e.getX(), e.getY() + 1, e.getZ(), 10, 0.3, 0.5, 0.3, 0.02);
            }
            if (total <= 0) {
                say(player, "奪える魔素が、近くにない");
                return false;
            }
            Mana.set(player, Math.min(Mana.max(player), Mana.current(player) + total));
            level.playSound(null, player.blockPosition(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.PLAYERS, 0.8f, 1.4f);
            say(player, "魔素を " + Math.round(total) + " 奪った");
            GiftCounters.add(player, "crown_use.mana_mastery", 1);
            return true;
        }
    });

    // =====================================================================
    // 真眼の冠
    // =====================================================================

    /** 暴いた相手：見た者 → (相手 → 時刻) */
    static final Map<UUID, Map<UUID, Long>> REVEALED = new HashMap<>();
    public static final long REVEAL_TICKS = 200;

    /** 暴いたことを覚える（CrownSkills の暴き・しゃがんで見たとき） */
    public static void markRevealed(LivingEntity seer, LivingEntity target) {
        REVEALED.computeIfAbsent(seer.getUUID(), k -> new HashMap<>()).put(target.getUUID(), seer.level().getGameTime());
    }

    /** 弱点を穿つ：暴いた相手（10秒以内）の耐性を1点すり抜ける。写しは半分の見込み。マイナス（弱点）はそのまま */
    public static int pierce(LivingEntity attacker, LivingEntity target, int resist) {
        if (attacker == null || resist <= 0 || attacker == target) {
            return resist;
        }
        Map<UUID, Long> seen = REVEALED.get(attacker.getUUID());
        if (seen == null) {
            return resist;
        }
        Long at = seen.get(target.getUUID());
        if (at == null || attacker.level().getGameTime() - at > REVEAL_TICKS) {
            return resist;
        }
        double st = Crowns.strength(attacker, "true_eye");
        if (st <= 0 || (st < 1 && attacker.getRandom().nextDouble() >= 0.5)) {
            return resist;
        }
        return resist - 1;
    }

    /** 見切り：次に使える時刻 */
    static final Map<UUID, Long> FORESIGHT = new HashMap<>();

    static boolean looksAt(ServerPlayer player, LivingEntity attacker) {
        Vec3 to = attacker.getEyePosition().subtract(player.getEyePosition());
        if (to.lengthSqr() > 16 * 16) {
            return false;
        }
        return player.getLookAngle().dot(to.normalize()) > 0.9;
    }


    // =====================================================================
    // 空渡の冠
    // =====================================================================

    /** 天翔けを灯している者 */
    static final java.util.Set<UUID> SKYROAM = new java.util.HashSet<>();
    public static final double SKYROAM_COST = 3.0;

    public static final Skill SKYROAM_SKILL = Skills.registerSkill(new Skill(Skills.id("crown_skyroam"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (Crowns.strength(player, "skywalk") <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            if (SKYROAM.contains(player.getUUID())) {
                stopSkyroam(player, "空を歩くのを、やめた");
            } else {
                if (Mana.current(player) < skyroamCost(player)) {
                    say(player, "魔素が足りない");
                    return false;
                }
                SKYROAM.add(player.getUUID());
                say(player, "足もとに、見えない道が伸びた");
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.6f, 1.4f);
            }
            return true;
        }
    });

    static double skyroamCost(ServerPlayer player) {
        double st = Crowns.strength(player, "skywalk");
        return SKYROAM_COST * (st < 1 ? 1.4 : 1.0) * (Crowns.isHigh(player, "skywalk") ? 0.7 : 1.0);
    }

    static void stopSkyroam(ServerPlayer player, String why) {
        if (SKYROAM.remove(player.getUUID()) && !player.isCreative() && !player.isSpectator()) {
            player.getAbilities().mayfly = false;
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
        if (why != null) {
            say(player, why);
        }
    }

    /** 道しるべ：しゃがんで使うと今の場所を覚える（3つまで）。使うと、覚えた場所へ一日に一度だけ還る */
    public static final Skill WAYMARK = Skills.registerSkill(new Skill(Skills.id("crown_waymark"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (Crowns.strength(player, "skywalk") <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            if (player.isShiftKeyDown()) {
                int dim = dimIndex(player.serverLevel());
                if (dim < 0) {
                    say(player, "この世界には、道しるべを置けない");
                    return false;
                }
                var soul = Profiles.get(player).soul();
                int next = (int) soul.counter("wcrown.skywalk.mark_next") % 3;
                double x = player.getX(), y = player.getY(), z = player.getZ();
                Profiles.update(player, p -> p.withSoul(p.soul()
                        .withCounter("wcrown.skywalk.mark" + next + ".set", 1)
                        .withCounter("wcrown.skywalk.mark" + next + ".d", dim)
                        .withCounter("wcrown.skywalk.mark" + next + ".x", x)
                        .withCounter("wcrown.skywalk.mark" + next + ".y", y)
                        .withCounter("wcrown.skywalk.mark" + next + ".z", z)
                        .withCounter("wcrown.skywalk.mark_next", next + 1)));
                say(player, "道しるべ" + (next + 1) + "を、ここに置いた");
                return true;
            }
            var list = Component.literal("《道しるべ》還る場所を選ぶ（ゲーム内一日に一度）：").withStyle(ChatFormatting.AQUA);
            boolean any = false;
            var soul = Profiles.get(player).soul();
            for (int i = 0; i < 3; i++) {
                if (soul.counter("wcrown.skywalk.mark" + i + ".set") <= 0) {
                    continue;
                }
                any = true;
                String label = " [" + (i + 1) + "：" + dimName((int) soul.counter("wcrown.skywalk.mark" + i + ".d")) + " "
                        + Math.round(soul.counter("wcrown.skywalk.mark" + i + ".x")) + ","
                        + Math.round(soul.counter("wcrown.skywalk.mark" + i + ".y")) + ","
                        + Math.round(soul.counter("wcrown.skywalk.mark" + i + ".z")) + "]";
                String cmd = "/renatus_waymark " + (i + 1);
                list.append(Component.literal(label).withStyle(st -> st.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, cmd))));
            }
            if (!any) {
                say(player, "道しるべが、まだ一つもない（しゃがんで使うと置ける）");
                return false;
            }
            player.sendSystemMessage(list);
            return true;
        }
    });

    static int dimIndex(ServerLevel level) {
        var key = level.dimension();
        if (key == net.minecraft.world.level.Level.OVERWORLD) return 0;
        if (key == net.minecraft.world.level.Level.NETHER) return 1;
        if (key == net.minecraft.world.level.Level.END) return 2;
        return -1;
    }

    static String dimName(int d) {
        return switch (d) {
            case 1 -> "ネザー";
            case 2 -> "ジ・エンド";
            default -> "地上";
        };
    }

    /** 道しるべへ還る（チャットのボタンから） */
    public static boolean returnTo(ServerPlayer player, int index) {
        if (Crowns.strength(player, "skywalk") <= 0 || index < 0 || index > 2) {
            return false;
        }
        var soul = Profiles.get(player).soul();
        if (soul.counter("wcrown.skywalk.mark" + index + ".set") <= 0) {
            say(player, "その道しるべは、まだ置いていない");
            return false;
        }
        long now = player.serverLevel().getGameTime();
        if (now - LAST_HURT.getOrDefault(player.getUUID(), -1000L) < 100) {
            say(player, "戦いのさなかでは、道をたどれない");
            return false;
        }
        long day = player.serverLevel().getDayTime() / 24000;
        if ((long) soul.counter("wcrown.skywalk.return_day") == day + 1) {
            say(player, "今日はもう、道をたどった");
            return false;
        }
        int d = (int) soul.counter("wcrown.skywalk.mark" + index + ".d");
        var key = d == 1 ? net.minecraft.world.level.Level.NETHER : d == 2 ? net.minecraft.world.level.Level.END : net.minecraft.world.level.Level.OVERWORLD;
        ServerLevel to = player.server.getLevel(key);
        Vec3 dest = new Vec3(soul.counter("wcrown.skywalk.mark" + index + ".x"), soul.counter("wcrown.skywalk.mark" + index + ".y"),
                soul.counter("wcrown.skywalk.mark" + index + ".z"));
        if (to == null || io.github.seel110.artifice.Barriers.blocksTeleport(player, player.serverLevel(), player.position(), to, dest)) {
            say(player, "結界に、道を閉ざされている");
            return false;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter("wcrown.skywalk.return_day", day + 1)));
        player.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL, player.getX(), player.getY() + 1, player.getZ(), 40, 0.4, 0.8, 0.4, 0.05);
        player.teleportTo(to, dest.x, dest.y, dest.z, player.getYRot(), player.getXRot());
        player.fallDistance = 0;
        to.sendParticles(ParticleTypes.PORTAL, dest.x, dest.y + 1, dest.z, 40, 0.4, 0.8, 0.4, 0.3);
        say(player, "道しるべ" + (index + 1) + "へ、還ってきた");
        GiftCounters.add(player, "crown_use.skywalk", 1);
        return true;
    }

    @SubscribeEvent
    public static void onCommands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("renatus_waymark")
                .then(net.minecraft.commands.Commands.argument("n", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            return returnTo(player, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "n") - 1) ? 1 : 0;
                        })));
    }

    // =====================================================================
    // 刹那の冠
    // =====================================================================

    /** 刹那の鈍り（効果ではなく能力の修正。鈍足の効果は視野が縮むので使わない。視野は client/CrownFov で打ち消す） */
    public static final ResourceLocation INSTANT_SLOW = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "crown/instant_slow");
    /** 移動の速さに掛ける量（−75%。鈍足Vに近い） */
    public static final double INSTANT_MOVE = -0.75;
    /** 一瞬の太刀：刹那のあいだの最初の一撃（持ち主 → 終わる時刻） */
    static final Map<UUID, Long> FIRST_STRIKE = new HashMap<>();
    /** 走馬灯：次に起きられる時刻 */
    static final Map<UUID, Long> LANTERN = new HashMap<>();
    /** 刹那で鈍っている者 → 解ける時刻 */
    static final Map<LivingEntity, Long> SLOWED = new java.util.WeakHashMap<>();

    static void setSlow(LivingEntity e, boolean on) {
        for (var entry : new Object[][]{{Attributes.MOVEMENT_SPEED, INSTANT_MOVE}, {Attributes.ATTACK_SPEED, -0.5},
                {Attributes.BLOCK_BREAK_SPEED, -0.75}}) {
            @SuppressWarnings("unchecked")
            AttributeInstance inst = e.getAttribute((net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>) entry[0]);
            if (inst == null) {
                continue;
            }
            if (on && inst.getModifier(INSTANT_SLOW) == null) {
                inst.addTransientModifier(new AttributeModifier(INSTANT_SLOW, (double) entry[1], AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            } else if (!on) {
                inst.removeModifier(INSTANT_SLOW);
            }
        }
    }

    /** 周りの時を遅らせる（世界ではなく、その場だけ）。敵は鈍り（移動・攻撃の速さ・掘る速さ）、飛び道具は止まりかける */
    public static void timeSlow(ServerPlayer player, int ticks, double radius) {
        ServerLevel level = player.serverLevel();
        long until = level.getGameTime() + ticks;
        FIRST_STRIKE.put(player.getUUID(), until);
        level.playSound(null, player.blockPosition(), SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 1.0f, 0.5f);
        io.github.seel110.skill.Scheduler.every(() -> {
            if (!player.isAlive() || level.getGameTime() > until || player.level() != level) {
                return false;
            }
            Vec3 c = player.position();
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(c, c).inflate(radius);
            for (net.minecraft.world.entity.projectile.Projectile p : level.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class, box,
                    p -> p.getOwner() != player)) {
                p.setDeltaMovement(p.getDeltaMovement().scale(0.5));
            }
            if (level.getGameTime() % 5 == 0) {
                for (LivingEntity e : Targets.enemiesNear(player, radius)) {
                    setSlow(e, true);
                    SLOWED.put(e, level.getGameTime() + 15);
                }
            }
            if (level.getGameTime() % 10 == 0) {
                for (int i = 0; i < 24; i++) {
                    double a = i * Math.PI / 12;
                    level.sendParticles(ParticleTypes.END_ROD, c.x + Math.cos(a) * radius, c.y + 0.2, c.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
                }
            }
            return true;
        });
    }

    /** 鈍りが解ける（刹那の輪から出た・時間が来た） */
    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (SLOWED.isEmpty()) {
            return;
        }
        long now = event.getServer().overworld().getGameTime();
        SLOWED.entrySet().removeIf(en -> {
            if (now > en.getValue() || !en.getKey().isAlive()) {
                setSlow(en.getKey(), false);
                return true;
            }
            return false;
        });
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        double st = Crowns.strength(player, "instant");
        if (st <= 0 || !player.isAlive() || player.getHealth() >= player.getMaxHealth() * 0.2f) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        if (now < LANTERN.getOrDefault(player.getUUID(), 0L)) {
            return;
        }
        LANTERN.put(player.getUUID(), now + (st < 1 ? 12000 : 6000));
        timeSlow(player, 40, 6);
        say(player, "…すべてが、遅く見える");
    }

    // =====================================================================
    // 蘇生の冠
    // =====================================================================

    /** 命の継ぎ手：呼び戻しを受け入れたときに守りを与える（魂 → 強さ） */
    static final Map<UUID, Double> PROTECT = new HashMap<>();

    public static void onRecall(ServerPlayer caster) {
        double st = Crowns.strength(caster, "resurrection");
        if (st > 0) {
            caster.heal((float) (caster.getMaxHealth() * 0.2 * st));
        }
    }

    public static void markProtect(ServerPlayer caster, UUID owner) {
        double st = Crowns.strength(caster, "resurrection");
        if (st > 0) {
            PROTECT.put(owner, st);
        }
    }

    public static void onAccepted(ServerPlayer player) {
        Double st = PROTECT.remove(player.getUUID());
        if (st != null) {
            protect(player, st);
        }
    }

    public static void protectRevived(ServerPlayer caster, LivingEntity revived) {
        double st = Crowns.strength(caster, "resurrection");
        if (st > 0) {
            protect(revived, st);
        }
    }

    static void protect(LivingEntity e, double st) {
        int ticks = (int) Math.round(600 * st);
        e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, ticks, 1));
        e.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.ABSORPTION, ticks, 1));
    }

    /** 魂の灯：24ブロック以内に冠の持ち主（味方）がいれば、瀕死の時間がゆっくり進む（真は半分の速さ、写しは3分の2）。このtickを止めるなら true */
    public static boolean holdsDowned(ServerPlayer downed) {
        double best = 0;
        for (ServerPlayer p : downed.serverLevel().players()) {
            if (p == downed || p.distanceToSqr(downed) > 24 * 24 || Targets.isEnemy(p, downed)) {
                continue;
            }
            best = Math.max(best, Crowns.strength(p, "resurrection"));
        }
        if (best <= 0) {
            return false;
        }
        long t = downed.serverLevel().getGameTime();
        return best >= 1 ? t % 2 == 0 : t % 3 == 0;
    }

    // =====================================================================
    // 出来事
    // =====================================================================

    /** 最後に傷を受けた時刻（戦いのさなかかを見る） */
    static final Map<UUID, Long> LAST_HURT = new HashMap<>();

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        DamageSource source = event.getSource();
        // 刹那の冠：一瞬の太刀（刹那のあいだの最初の一撃）
        if (source.getEntity() instanceof ServerPlayer attacker && attacker != event.getEntity()) {
            Long until = FIRST_STRIKE.get(attacker.getUUID());
            if (until != null && attacker.serverLevel().getGameTime() <= until) {
                double st = Crowns.strength(attacker, "instant");
                if (st > 0) {
                    FIRST_STRIKE.remove(attacker.getUUID());
                    event.setAmount((float) (event.getAmount() * (st < 1 ? 1.3 : 1.5)));
                }
            }
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LAST_HURT.put(player.getUUID(), player.serverLevel().getGameTime());
        // 空渡の冠：渡り鳥（落ちても傷を負わない）
        if (source.is(DamageTypeTags.IS_FALL) && Crowns.strength(player, "skywalk") > 0) {
            event.setCanceled(true);
            return;
        }
        // 真眼の冠：見切り
        if (Crowns.strength(player, "true_eye") > 0 && source.getEntity() instanceof LivingEntity attacker && attacker != player
                && looksAt(player, attacker) && io.github.seel110.combat.Strength.dodgeable(player, source)) { // 魂の攻撃は見切れない
            long now = player.serverLevel().getGameTime();
            long ready = FORESIGHT.getOrDefault(player.getUUID(), 0L);
            if (now >= ready) {
                long cd = Crowns.strength(player, "true_eye") < 1 ? 1200 : 600;
                FORESIGHT.put(player.getUUID(), now + cd);
                event.setCanceled(true);
                player.serverLevel().sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1, player.getZ(), 12, 0.4, 0.6, 0.4, 0.05);
                say(player, "見切った");
                return;
            }
        }
        // 烈火の冠：焔の心臓（燃えているあいだ、火の傷で癒える）
        double flame = Crowns.strength(player, "flame_lord");
        if (flame > 0 && player.isOnFire() && source.is(DamageTypeTags.IS_FIRE)) {
            player.heal((float) (event.getAmount() * flame));
            event.setCanceled(true);
            return;
        }
        double bulwark = Crowns.strength(player, "bulwark");
        if (bulwark > 0 && isPhysical(source)) {
            // 不動：立ち止まっているあいだ、受ける傷が軽い
            if (STILL_TICKS.getOrDefault(player.getUUID(), 0) >= 10) {
                event.setAmount((float) (event.getAmount() * (1 - STILL_REDUCTION * bulwark)));
            }
        }
    }

    /** 受け止め（ため込む）と、不壊の誓い（致命傷を耐える）。ダメージが決まった後に見る */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || Crowns.strength(player, "bulwark") <= 0) {
            return;
        }
        DamageSource source = event.getSource();
        if (!isPhysical(source)) {
            return;
        }
        double[] c = CATCHING.get(player.getUUID());
        if (c != null && player.serverLevel().getGameTime() <= c[0]) {
            c[1] += event.getNewDamage();
        }
        if (event.getNewDamage() >= player.getHealth() && useVow(player)) {
            event.setNewDamage(Math.max(0, player.getHealth() - 1));
            player.serverLevel().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, player.getX(), player.getY() + 1, player.getZ(), 30, 0.4, 0.8, 0.4, 0.2);
            say(player, "…まだ、砕けない");
        }
    }

    @SubscribeEvent
    public static void onKnockback(LivingKnockBackEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && Crowns.strength(player, "bulwark") > 0) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        UUID id = player.getUUID();
        // 天翔け：空中でも地面のように立てる（飛ぶ力を貸す。跳ぶと上がり、しゃがむと下りる）
        if (SKYROAM.contains(id) && !player.isCreative() && !player.isSpectator()) {
            if (!player.getAbilities().mayfly || !player.getAbilities().flying) {
                player.getAbilities().mayfly = true;
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
            }
        } else if (Crowns.strength(player, "skywalk") > 0 && !player.onGround() && !player.getAbilities().flying && !player.isFallFlying()
                && !player.isInWater() && !player.isShiftKeyDown() && player.getDeltaMovement().y < -0.4 && player.fallDistance > 3) {
            // 渡り鳥：高いところから落ちると、翼なしで滑空する
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SLOW_FALLING, 15, 0, false, false));
            if (player.tickCount % 2 == 0) {
                Vec3 look = player.getLookAngle();
                player.setDeltaMovement(player.getDeltaMovement().add(look.x * 0.06, 0, look.z * 0.06));
                player.hurtMarked = true;
            }
        }
        // 不動：立ち止まっている時間
        Vec3 pos = player.position();
        Vec3 last = LAST_POS.put(id, pos);
        if (last != null && last.distanceToSqr(pos) < 0.0004) {
            STILL_TICKS.merge(id, 1, Integer::sum);
        } else {
            STILL_TICKS.put(id, 0);
        }
        // 受け止め：時間が来たら返す
        double[] c = CATCHING.get(id);
        if (c != null && player.serverLevel().getGameTime() > c[0]) {
            CATCHING.remove(id);
            release(player, c[1]);
        }
        if (player.tickCount % 20 != 0) {
            return;
        }
        // 烈火の冠：焔の心臓（燃えているあいだ攻撃力+15%）
        AttributeInstance attack = player.getAttribute(Attributes.ATTACK_DAMAGE);
        if (attack != null) {
            double flame = Crowns.strength(player, "flame_lord");
            boolean on = flame > 0 && player.isOnFire();
            double amount = 0.15 * flame;
            AttributeModifier cur = attack.getModifier(HEART_ATTACK);
            if (on && (cur == null || cur.amount() != amount)) {
                attack.removeModifier(HEART_ATTACK);
                attack.addTransientModifier(new AttributeModifier(HEART_ATTACK, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            } else if (!on && cur != null) {
                attack.removeModifier(HEART_ATTACK);
            }
        }
        // 冠がある間だけ、目玉の技能を持つ
        sync(player, "bulwark", CATCH);
        sync(player, "flame_lord", INFERNO);
        sync(player, "mana_mastery", DRAIN);
        sync(player, "skywalk", io.github.seel110.gift.CrownSkills.SKYWALK);
        sync(player, "skywalk", SKYROAM_SKILL);
        sync(player, "skywalk", WAYMARK);
        sync(player, "instant", io.github.seel110.gift.CrownSkills.INSTANT);
        sync(player, "resurrection", Skills.RESURRECTION);
        // 天翔け：魔素を払い続ける
        if (SKYROAM.contains(id)) {
            if (Crowns.strength(player, "skywalk") <= 0) {
                stopSkyroam(player, null);
            } else if (!Mana.consume(player, skyroamCost(player))) {
                stopSkyroam(player, "魔素が尽きて、見えない道が消えた");
            } else {
                GiftCounters.add(player, "crown_use.skywalk", 0.05);
            }
        }
    }

    static void sync(ServerPlayer player, String crown, Skill skill) {
        boolean has = Crowns.strength(player, crown) > 0;
        boolean holds = Profiles.get(player).skills().contains(skill.id());
        if (has && !holds) {
            Profiles.update(player, p -> p.withSkill(skill.id()));
        } else if (!has && holds) {
            Profiles.update(player, p -> p.withoutSkill(skill.id()));
        }
    }

    // =====================================================================
    // 古い冠からの引っ越し（一度だけ）
    // =====================================================================

    @SubscribeEvent
    public static void onStarted(ServerStartedEvent event) {
        migrate(event.getServer());
    }

    /** 古い台帳の持ち主を、新しい台帳の真の冠（王冠ならそのまま王冠）へ移す */
    public static int migrate(MinecraftServer server) {
        int moved = 0;
        for (var e : Crowns.takeMigrated(server).entrySet()) {
            var entry = e.getValue();
            if (WorldCrowns.migrateHolder(server, e.getKey(), entry.holder(), entry.name(), entry.since(), entry.high())) {
                moved++;
            }
        }
        if (moved > 0) {
            Renatus.LOGGER.info("古い冠 {} つを、世界の冠の仕組みへ移した", moved);
        }
        return moved;
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            stopSkyroam(player, null);
            UUID id = player.getUUID();
            CATCHING.remove(id);
            FIRST_STRIKE.remove(id);
        }
    }

    /** 入ったとき：古い冠の技能（renatus:bulwark など）を外す。新しい冠の形は WorldCrowns が直す */
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            stripOld(player);
        }
    }

    /** 冠の技能そのものだった古い冠（受け身の技能）。空渡・刹那・蘇生は、冠があるあいだの技として残す */
    static final java.util.Set<String> OLD_PASSIVE = java.util.Set.of("bulwark", "flame_lord", "mana_mastery", "true_eye");

    public static void stripOld(ServerPlayer player) {
        for (String key : OLD_PASSIVE) {
            ResourceLocation old = Skills.id(key);
            if (Profiles.get(player).skills().contains(old)) {
                Profiles.update(player, p -> p.withoutSkill(old).withSoul(p.soul().withCounter("crown_high." + key, 0)));
            }
        }
    }
}
