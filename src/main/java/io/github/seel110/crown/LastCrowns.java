package io.github.seel110.crown;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.curse.CurseMarks;
import io.github.seel110.curse.CurserSkills;
import io.github.seel110.dance.BladeDance;
import io.github.seel110.gift.GiftCounters;
import io.github.seel110.growth.Growth;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.Minions;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.BabyEntitySpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 冠の作り直し・二回目（2026-12-28 ちびちゃん）：群主・呪源・豊穣（これまで中身のなかった冠）と、記録で移る冠（殺戮・踏破・匠）。
 * design/renatus-crowns-rework-2.md。
 *
 * 強さは {@link WorldCrowns#strength}（真・王冠1、写しは倍率、なし0）。壁・保証・ステータスの上乗せと代償は world_crowns.json。
 * 記録の冠は写しを持たない（遊ぶ人にはただの「冠」として見える）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class LastCrowns {

    public static final String HORDE = "horde";
    public static final String CURSE = "curse_source";
    public static final String HARVEST = "harvest";
    public static final String SLAUGHTER = "slaughter";
    public static final String TRAVERSE = "traverse";
    public static final String TAKUMI = "takumi";

    private LastCrowns() {
    }

    public static void init() {
        // static の初期化で技能を登録する
    }

    static double strength(LivingEntity e, String id) {
        return WorldCrowns.strength(e, id);
    }

    static boolean high(LivingEntity e, String id) {
        return WorldCrowns.variant(e, id).filter(v -> v == WorldCrownDefs.Variant.HIGH).isPresent();
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC), true);
    }

    static double counter(LivingEntity e, String key) {
        return Profiles.get(e).soul().counter(key);
    }

    static void setCounter(LivingEntity e, String key, double v) {
        Profiles.update(e, p -> p.withSoul(p.soul().withCounter(key, v)));
    }

    // =====================================================================
    // 群主の冠
    // =====================================================================

    public static final String KILLS_BY = "kills_by.";
    /** 一つの種類でいちばん多く倒した数（群主の冠の条件） */
    public static final String HORDE_BEST = "horde.best";
    public static final String HORDE_KIND = "horde";
    /** 号令のあいだ従う時間（持ち主のそばでは延び続ける） */
    static final int FOLLOW_TICKS = 20 * 60 * 10;
    static final int BIND_COOLDOWN = 20 * 30;
    static final double BIND_MANA = 15;
    static final ResourceLocation LEAD_HP = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horde_lead_hp");
    static final ResourceLocation LEAD_ATK = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "horde_lead_atk");
    static final Map<UUID, Long> BIND_READY = new HashMap<>();
    static final Map<UUID, Long> LAST_EMPTY_ORDER = new HashMap<>();

    /** 群れ：いちばん多く倒した種類（王冠は二つ） */
    public static List<ResourceLocation> hordeTypes(LivingEntity player) {
        List<Map.Entry<String, Double>> list = new ArrayList<>();
        Profiles.get(player).soul().counters().forEach((k, v) -> {
            if (k.startsWith(KILLS_BY) && v > 0) {
                list.add(Map.entry(k.substring(KILLS_BY.length()), v));
            }
        });
        list.sort(Comparator.comparingDouble((Map.Entry<String, Double> e) -> e.getValue()).reversed());
        int n = high(player, HORDE) ? 2 : 1;
        List<ResourceLocation> out = new ArrayList<>();
        for (int i = 0; i < Math.min(n, list.size()); i++) {
            ResourceLocation rl = ResourceLocation.tryParse(list.get(i).getKey());
            if (rl != null) {
                out.add(rl);
            }
        }
        return out;
    }

    static boolean ofHorde(LivingEntity player, Entity e) {
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        return hordeTypes(player).contains(id);
    }

    static int hordeCap(ServerPlayer player) {
        double st = strength(player, HORDE);
        int base = st >= 1 ? 8 : 4;
        return high(player, HORDE) ? (int) Math.round(base * 1.5) : base;
    }

    public static final Skill HORDE_CALL = Skills.registerSkill(new Skill(Skills.id("crown_horde_call"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (strength(player, HORDE) <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            if (player.isShiftKeyDown()) {
                return order(player);
            }
            return bind(player);
        }
    });

    /** 号令：まわりの群れの種類のモンスターを配下にする */
    static boolean bind(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        if (BIND_READY.getOrDefault(player.getUUID(), 0L) > now) {
            say(player, "号令の声がまだ戻らない（あと " + (BIND_READY.get(player.getUUID()) - now) / 20 + " 秒）");
            return false;
        }
        List<ResourceLocation> types = hordeTypes(player);
        if (types.isEmpty()) {
            say(player, "まだ、私の群れと呼べるものがいない");
            return false;
        }
        int have = Minions.of(player, HORDE_KIND).size();
        int cap = hordeCap(player);
        if (have >= cap) {
            say(player, "群れはもう満ちている（" + have + "／" + cap + "）");
            return false;
        }
        if (!Mana.consume(player, BIND_MANA)) {
            say(player, "魔素が足りない");
            return false;
        }
        double myPower = BladeDance.power(player) * (strength(player, HORDE) >= 1 ? 1.0 : 0.6);
        int bound = 0;
        int refused = 0;
        List<Mob> mobs = level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(12),
                m -> m.isAlive() && !Minions.isMinion(m) && !(m instanceof OwnableEntity o && o.getOwnerUUID() != null)
                        && types.contains(BuiltInRegistries.ENTITY_TYPE.getKey(m.getType())));
        mobs.sort(Comparator.comparingDouble(m -> m.distanceToSqr(player)));
        for (Mob m : mobs) {
            if (have + bound >= cap) {
                break;
            }
            if (m.getType().is(Tags.EntityTypes.BOSSES) || BladeDance.power(m) > myPower) {
                refused++;
                level.sendParticles(ParticleTypes.ANGRY_VILLAGER, m.getX(), m.getY() + m.getBbHeight(), m.getZ(), 3, 0.3, 0.2, 0.3, 0);
                continue;
            }
            Minions.bind(m, player, HORDE_KIND, FOLLOW_TICKS);
            lead(player, m);
            m.setHealth(m.getMaxHealth());
            level.sendParticles(ParticleTypes.SOUL, m.getX(), m.getY() + m.getBbHeight() * 0.6, m.getZ(), 10, 0.3, 0.4, 0.3, 0.02);
            bound++;
        }
        BIND_READY.put(player.getUUID(), now + BIND_COOLDOWN);
        level.playSound(null, player.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 0.5f, 1.2f);
        if (bound == 0) {
            say(player, refused > 0 ? "…従わない。私より強い者がいる" : "呼びかけに応える群れが、近くにいない");
        } else {
            say(player, "…来い、我が群れよ（" + (have + bound) + "／" + cap + "）" + (refused > 0 ? "。従わない者もいた" : ""));
            GiftCounters.add(player, "crown_use.horde", bound);
        }
        return true;
    }

    /** 群れの長：持ち主のレベルに合わせて強くなる */
    static void lead(ServerPlayer player, Mob m) {
        double bonus = 0.02 * Growth.level(player) * strength(player, HORDE);
        var hp = m.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) {
            hp.removeModifier(LEAD_HP);
            hp.addPermanentModifier(new AttributeModifier(LEAD_HP, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        }
        var atk = m.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.removeModifier(LEAD_ATK);
            atk.addPermanentModifier(new AttributeModifier(LEAD_ATK, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
        }
    }

    /** 群れの声（しゃがんで使う）：見ている相手を襲え／何も見ていなければ集まれ／二秒以内にもう一度で散れ */
    static boolean order(ServerPlayer player) {
        List<Mob> mine = Minions.of(player, HORDE_KIND);
        if (mine.isEmpty()) {
            say(player, "従う群れがいない");
            return false;
        }
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        LivingEntity target = looked(player, 32);
        if (target != null && !Minions.isMinionOf(target, player)) {
            for (Mob m : mine) {
                m.getPersistentData().putUUID(Minions.FOCUS, target.getUUID());
                m.getPersistentData().remove(Minions.HOLD);
                m.setTarget(target);
            }
            say(player, "…あれを襲え");
            return true;
        }
        Long last = LAST_EMPTY_ORDER.get(player.getUUID());
        if (last != null && now - last <= 40) {
            for (Mob m : mine) {
                level.sendParticles(ParticleTypes.POOF, m.getX(), m.getY() + 0.5, m.getZ(), 8, 0.3, 0.3, 0.3, 0.02);
                m.discard();
            }
            LAST_EMPTY_ORDER.remove(player.getUUID());
            say(player, "…散れ。また呼ぶ");
            return true;
        }
        LAST_EMPTY_ORDER.put(player.getUUID(), now);
        for (Mob m : mine) {
            m.getPersistentData().remove(Minions.FOCUS);
            m.getPersistentData().putLong(Minions.HOLD, now + 100);
            m.setTarget(null);
        }
        say(player, "…集まれ（すぐもう一度で、散れ）");
        return true;
    }

    static LivingEntity looked(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        AABB box = player.getBoundingBox().expandTowards(player.getLookAngle().scale(range)).inflate(1);
        EntityHitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end, box,
                e -> e instanceof LivingEntity && e != player && e.isAlive(), range * range);
        return hit != null && hit.getType() == HitResult.Type.ENTITY && hit.getEntity() instanceof LivingEntity l ? l : null;
    }

    static void hordeTick(ServerPlayer player) {
        double st = strength(player, HORDE);
        if (st <= 0) {
            return;
        }
        List<Mob> mine = Minions.of(player, HORDE_KIND);
        List<MobEffectInstance> share = new ArrayList<>();
        for (MobEffectInstance e : player.getActiveEffects()) {
            if (e.getEffect().value().getCategory() == MobEffectCategory.BENEFICIAL) {
                share.add(e);
            }
        }
        for (Mob m : mine) {
            Minions.extend(m, FOLLOW_TICKS);
            // 強化の一部を分け合う（一段弱く、短く）
            for (MobEffectInstance e : share) {
                m.addEffect(new MobEffectInstance(e.getEffect(), 60, Math.max(0, e.getAmplifier() - 1), false, false));
            }
        }
        // 代償：ほかの種類のモンスターから、遠くからでも狙われる
        if (!player.isCreative() && !player.isSpectator()) {
            for (Monster m : player.serverLevel().getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(24),
                    m -> m.isAlive() && m.getTarget() == null && !Minions.isMinion(m) && !ofHorde(player, m) && m.hasLineOfSight(player))) {
                m.setTarget(player);
            }
        }
    }

    // =====================================================================
    // 呪源の冠
    // =====================================================================

    static final Set<UUID> SPRING = new HashSet<>();
    /** 喰らった呪い：持ち主 → [重なり, 終わる時刻] */
    static final Map<UUID, long[]> DEVOURED = new HashMap<>();
    static final int DEVOUR_TICKS = 20 * 60;

    public static final Skill CURSE_SPRING = Skills.registerSkill(new Skill(Skills.id("crown_curse_spring"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (strength(player, CURSE) <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            if (SPRING.remove(player.getUUID())) {
                say(player, "呪いの泉を、閉じた");
            } else {
                SPRING.add(player.getUUID());
                say(player, "…湧け。私の中から、いくらでも");
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WITHER_AMBIENT, SoundSource.PLAYERS, 0.4f, 0.6f);
            }
            return true;
        }
    });

    /** 呪いを喰らう器：自分に向いた呪いを吸い込み、呪いの強さに変える。強すぎる呪いは喰らいきれない */
    public static boolean absorbCurse(LivingEntity target, int power) {
        double st = strength(target, CURSE);
        if (st <= 0) {
            return false;
        }
        int mine = 1 + Math.max(io.github.seel110.damage.DamageCalculator.attackPoint(target, io.github.seel110.resistance.ResistanceType.CURSE),
                io.github.seel110.damage.DamageCalculator.attackPoint(target, io.github.seel110.resistance.ResistanceType.DEMONIC));
        if (power > mine + (st >= 1 ? 2 : 0)) {
            return false;
        }
        int cap = st >= 1 ? 3 : 2;
        long now = target.level().getGameTime();
        long[] d = DEVOURED.computeIfAbsent(target.getUUID(), k -> new long[]{0, 0});
        if (d[1] < now) {
            d[0] = 0;
        }
        d[0] = Math.min(cap, d[0] + 1);
        d[1] = now + DEVOUR_TICKS;
        if (target.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.SQUID_INK, target.getX(), target.getY() + 1, target.getZ(), 12, 0.3, 0.4, 0.3, 0.05);
        }
        if (target instanceof ServerPlayer sp) {
            say(sp, "…その呪い、喰らった（呪いの強さ+" + d[0] + "）");
            GiftCounters.add(sp, "crown_use.curse_source", 1);
        }
        return true;
    }

    /** 喰らった呪いの分だけ、呪いが強い */
    public static int curseBonus(LivingEntity caster) {
        long[] d = DEVOURED.get(caster.getUUID());
        if (d == null || d[1] < caster.level().getGameTime()) {
            return 0;
        }
        return (int) d[0];
    }

    static void curseTick(ServerPlayer player) {
        double st = strength(player, CURSE);
        if (st <= 0) {
            SPRING.remove(player.getUUID());
            return;
        }
        if (!SPRING.contains(player.getUUID())) {
            return;
        }
        if (!Mana.consume(player, 1)) {
            SPRING.remove(player.getUUID());
            say(player, "魔素が尽きて、泉が涸れた");
            return;
        }
        boolean hi = high(player, CURSE);
        int interval = st >= 1 ? (hi ? 2 : 3) : 4;
        double radius = st >= 1 ? (hi ? 9 : 6) : 5;
        ServerLevel level = player.serverLevel();
        for (int i = 0; i < 16; i++) {
            double a = i * Math.PI / 8;
            level.sendParticles(ParticleTypes.SQUID_INK, player.getX() + Math.cos(a) * radius, player.getY() + 0.2, player.getZ() + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
        if ((player.tickCount / 20) % interval != 0) {
            return;
        }
        int power = CurserSkills.cursePower(player);
        for (LivingEntity e : Targets.enemiesNear(player, radius)) {
            CurseMarks.apply(e, CurserSkills.ERODE, player, power, 400, 5, false);
        }
    }

    /** 代償：ほかの人の技能・舞いで受ける癒しが半分（写しは7割） */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onHeal(LivingHealEvent event) {
        LivingEntity e = event.getEntity();
        if (e.level().isClientSide()) {
            return;
        }
        double st = strength(e, CURSE);
        if (st <= 0) {
            return;
        }
        ServerPlayer actor = io.github.seel110.growth.Contribution.actor();
        if (actor != null && actor != e) {
            event.setAmount(event.getAmount() * (st >= 1 ? 0.5f : 0.7f));
        }
    }

    // =====================================================================
    // 豊穣の冠
    // =====================================================================

    public static final Skill HARVEST_PRAYER = Skills.registerSkill(new Skill(Skills.id("crown_harvest_prayer"), 20, 20 * 120, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            double st = strength(player, HARVEST);
            if (st <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            boolean hi = high(player, HARVEST);
            int r = st >= 1 ? (hi ? 14 : 8) : 6;
            int stages = st >= 1 ? 3 : 2;
            ServerLevel level = player.serverLevel();
            BlockPos c = player.blockPosition();
            int grown = 0;
            for (BlockPos p : BlockPos.betweenClosed(c.offset(-r, -3, -r), c.offset(r, 3, r))) {
                BlockState s = level.getBlockState(p);
                if (s.getBlock() instanceof CropBlock crop) {
                    if (!crop.isMaxAge(s)) {
                        level.setBlock(p, crop.getStateForAge(Math.min(crop.getMaxAge(), crop.getAge(s) + stages)), 2);
                        grown++;
                    }
                } else if (s.getBlock() instanceof BonemealableBlock b && !(s.getBlock() instanceof net.minecraft.world.level.block.GrassBlock)
                        && b.isValidBonemealTarget(level, p, s)) {
                    b.performBonemeal(level, level.getRandom(), p.immutable(), s);
                    grown++;
                }
                if (grown > 0 && grown % 8 == 0) {
                    level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 2, 0.3, 0.3, 0.3, 0);
                }
            }
            int animals = 0;
            for (Animal a : level.getEntitiesOfClass(Animal.class, player.getBoundingBox().inflate(r))) {
                if (a.getAge() > 0) {
                    a.setAge(0);
                    animals++;
                } else if (a.getAge() < 0) {
                    a.setAge(Math.min(0, a.getAge() + 6000));
                    animals++;
                }
                level.sendParticles(ParticleTypes.HEART, a.getX(), a.getY() + a.getBbHeight(), a.getZ(), 1, 0.2, 0.2, 0.2, 0);
            }
            level.playSound(null, c, SoundEvents.BONE_MEAL_USE, SoundSource.PLAYERS, 1.0f, 0.8f);
            say(player, "…実れ。大地よ、応えて（作物 " + grown + "・生き物 " + animals + "）");
            GiftCounters.add(player, "crown_use.harvest", grown + animals);
            return true;
        }
    });

    static void harvestTick(ServerPlayer player) {
        double st = strength(player, HARVEST);
        if (st <= 0) {
            return;
        }
        ServerLevel level = player.serverLevel();
        boolean hi = high(player, HARVEST);
        int r = hi ? 10 : 6;
        int picks = st >= 1 ? 12 : 7;
        BlockPos c = player.blockPosition();
        var rand = level.getRandom();
        for (int i = 0; i < picks; i++) {
            BlockPos p = c.offset(rand.nextInt(r * 2 + 1) - r, rand.nextInt(5) - 2, rand.nextInt(r * 2 + 1) - r);
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof CropBlock crop && !crop.isMaxAge(s)) {
                if (hi) {
                    // 王冠：明るさを問わず育つ
                    level.setBlock(p, crop.getStateForAge(crop.getAge(s) + 1), 2);
                } else if (level.getRawBrightness(p, 0) >= 9) {
                    s.randomTick(level, p, rand);
                }
            }
        }
        // 育む手：作物のそばにいると、ゆっくり癒える
        int near = 0;
        for (BlockPos p : BlockPos.betweenClosed(c.offset(-4, -1, -4), c.offset(4, 1, 4))) {
            if (level.getBlockState(p).getBlock() instanceof CropBlock) {
                near++;
                if (near >= 4) {
                    break;
                }
            }
        }
        if (near >= 4 && player.getHealth() < player.getMaxHealth()) {
            player.heal((float) (1.0 * st));
        }
    }

    /** 大地の恵み：骨粉の効き目が倍（写しは六割の見込みで倍） */
    @SubscribeEvent
    public static void onBoneMeal(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !event.getItemStack().is(Items.BONE_MEAL)) {
            return;
        }
        double st = strength(player, HARVEST);
        if (st <= 0 || (st < 1 && player.getRandom().nextDouble() > 0.6)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos pos = event.getPos().immutable();
        player.server.execute(() -> {
            BlockState s = level.getBlockState(pos);
            if (s.getBlock() instanceof BonemealableBlock b && b.isValidBonemealTarget(level, pos, s)) {
                b.performBonemeal(level, level.getRandom(), pos, s);
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 6, 0.3, 0.3, 0.3, 0);
            }
        });
    }

    /** 大地の恵み：実った作物から、もう一つ実りが落ちる（真5割・写し3割） */
    @SubscribeEvent
    public static void onDrops(BlockDropsEvent event) {
        if (!(event.getBreaker() instanceof ServerPlayer player) || !(event.getState().getBlock() instanceof CropBlock crop)
                || !crop.isMaxAge(event.getState()) || event.getDrops().isEmpty()) {
            return;
        }
        double st = strength(player, HARVEST);
        if (st <= 0 || player.getRandom().nextDouble() > (st >= 1 ? 0.5 : 0.3)) {
            return;
        }
        var first = event.getDrops().get(0);
        ItemStack extra = first.getItem().copyWithCount(1);
        event.getDrops().add(new net.minecraft.world.entity.item.ItemEntity(event.getLevel(), first.getX(), first.getY(), first.getZ(), extra));
    }

    @SubscribeEvent
    public static void onBreed(BabyEntitySpawnEvent event) {
        if (event.getCausedByPlayer() instanceof ServerPlayer player) {
            GiftCounters.add(player, "animals_bred", 1);
        }
    }

    /** 料理に、作り手の冠の印をつける（育む手） */
    public static int bountyFlag(ServerPlayer cook) {
        double st = strength(cook, HARVEST);
        if (st <= 0) {
            return 0;
        }
        return st >= 1 ? io.github.seel110.cook.MealData.BOUNTY : io.github.seel110.cook.MealData.BOUNTY_COPY;
    }

    // =====================================================================
    // 殺戮の冠（記録：現実の7日で倒した数がいちばん多い者。500体から）
    // =====================================================================

    /** 血の匂い：持ち主 → [重なり, 終わる時刻] */
    static final Map<UUID, long[]> BLOOD = new HashMap<>();
    static final int BLOOD_TICKS = 200;
    static final int BLOOD_MAX = 20;

    static void onSlaughterKill(ServerPlayer player) {
        if (strength(player, SLAUGHTER) <= 0) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        long[] b = BLOOD.computeIfAbsent(player.getUUID(), k -> new long[]{0, 0});
        if (b[1] < now) {
            b[0] = 0;
        }
        b[0] = Math.min(BLOOD_MAX, b[0] + 1);
        b[1] = now + BLOOD_TICKS;
        player.heal(player.getMaxHealth() * 0.05f);
        if (b[0] % 5 == 0) {
            say(player, "…血の匂いが、濃くなる（+" + (b[0] * 2) + "%）");
        }
    }

    static float bloodMultiplier(LivingEntity attacker) {
        long[] b = BLOOD.get(attacker.getUUID());
        if (b == null || b[1] < attacker.level().getGameTime()) {
            return 1f;
        }
        return 1f + 0.02f * b[0];
    }

    static void slaughterTick(ServerPlayer player) {
        if (strength(player, SLAUGHTER) <= 0) {
            return;
        }
        double mine = BladeDance.power(player);
        for (PathfinderMob m : player.serverLevel().getEntitiesOfClass(PathfinderMob.class, player.getBoundingBox().inflate(10),
                m -> m.isAlive() && m instanceof net.minecraft.world.entity.monster.Enemy && !Minions.isMinion(m)
                        && !(m instanceof OwnableEntity o && o.getOwnerUUID() != null))) {
            if (BladeDance.power(m) < mine * 0.25) {
                if (m.getTarget() == player) {
                    m.setTarget(null);
                }
                Vec3 away = DefaultRandomPos.getPosAway(m, 14, 6, player.position());
                if (away != null) {
                    m.getNavigation().moveTo(away.x, away.y, away.z, 1.3);
                }
            }
        }
    }

    /** 代償：村人が怯え、取引の値が上がる */
    @SubscribeEvent
    public static void onVillager(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getTarget() instanceof Villager v)
                || strength(player, SLAUGHTER) <= 0 || v.isBaby()) {
            return;
        }
        for (MerchantOffer offer : v.getOffers()) {
            offer.addToSpecialPriceDiff(Math.max(1, (int) Math.ceil(offer.getBaseCostA().getCount() * 0.3)));
        }
        player.serverLevel().sendParticles(ParticleTypes.SMOKE, v.getX(), v.getY() + 1.6, v.getZ(), 4, 0.2, 0.2, 0.2, 0);
    }

    // =====================================================================
    // 踏破の冠（記録：初めの地からいちばん遠くへ行った者。1万mから。ずっと残る）
    // =====================================================================

    public static final String FARTHEST = "farthest_distance";
    static final Map<UUID, Vec3> LAST_POS = new HashMap<>();

    public static final Skill WAY_HOME = Skills.registerSkill(new Skill(Skills.id("crown_way_home"), 10, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (strength(player, TRAVERSE) <= 0) {
                say(player, "冠が、この身にない");
                return false;
            }
            if (io.github.seel110.space.SpaceMage.inCombat(player)) {
                say(player, "戦いのさなかに、帰り道は開かない");
                return false;
            }
            long day = player.serverLevel().getDayTime() / 24000;
            if ((long) counter(player, "wcrown.traverse.home_day") - 1 == day) {
                say(player, "帰り道は、今日はもう使った");
                return false;
            }
            var server = player.server;
            ServerLevel to = server.getLevel(player.getRespawnDimension());
            BlockPos at = player.getRespawnPosition();
            if (to == null || at == null) {
                to = server.overworld();
                at = to.getSharedSpawnPos();
            }
            Vec3 dest = Vec3.atBottomCenterOf(at).add(0, 1, 0);
            if (io.github.seel110.artifice.Barriers.blocksTeleport(player, player.serverLevel(), player.position(), to, dest)) {
                say(player, "結界が、帰り道を拒んだ");
                return false;
            }
            setCounter(player, "wcrown.traverse.home_day", day + 1);
            player.serverLevel().sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 1, player.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
            player.teleportTo(to, dest.x, dest.y, dest.z, player.getYRot(), player.getXRot());
            say(player, "…帰ろう。ずいぶん遠くまで来た");
            return true;
        }
    });

    static void traverseTick(ServerPlayer player) {
        // 記録：いちばん遠くへ行った距離（上界の初めの地から、横の距離）
        if (player.level().dimension() == Level.OVERWORLD && player.tickCount % 40 == 0) {
            BlockPos spawn = player.serverLevel().getSharedSpawnPos();
            double d = Math.sqrt(Math.pow(player.getX() - spawn.getX(), 2) + Math.pow(player.getZ() - spawn.getZ(), 2));
            if (d > counter(player, FARTHEST) + 1) {
                setCounter(player, FARTHEST, Math.floor(d));
            }
        }
        if (strength(player, TRAVERSE) <= 0) {
            LAST_POS.remove(player.getUUID());
            return;
        }
        // 果てを知る：走っても腹が減りにくい（走る分の疲れを半分戻す）
        Vec3 now = player.position();
        Vec3 last = LAST_POS.put(player.getUUID(), now);
        if (last != null && player.isSprinting() && !player.isPassenger()) {
            double dist = Math.sqrt(Math.pow(now.x - last.x, 2) + Math.pow(now.z - last.z, 2));
            if (dist > 0 && dist < 2) {
                var food = player.getFoodData();
                float give = (float) Math.min(food.getExhaustionLevel(), dist * 0.05);
                food.setExhaustion(food.getExhaustionLevel() - give);
            }
        }
    }

    // =====================================================================
    // 匠の冠（記録：現実の30日で極の品をいちばん多く作った者。30個から）
    // =====================================================================

    /** 極みの手：質が一段上がりやすい（2割） */
    public static int takumiQuality(ServerPlayer player, int quality, int cap) {
        if (strength(player, TAKUMI) > 0 && quality < cap && player.getRandom().nextDouble() < 0.2) {
            say(player, "…手が、勝手に正しく動いた");
            return quality + 1;
        }
        return quality;
    }

    /** 鍛えた品：極なら記録に足す。持ち主なら名を刻み、耐久が5%増える（一度だけ） */
    public static void onForged(ServerPlayer player, ItemStack item, boolean kiwami) {
        if (kiwami) {
            WorldCrowns.addRolling(player.server, TAKUMI, player.getUUID(), 1);
        }
        if (strength(player, TAKUMI) <= 0) {
            return;
        }
        CompoundTag tag = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (tag.getBoolean("renatus_takumi")) {
            return;
        }
        tag.putBoolean("renatus_takumi", true);
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        if (item.isDamageableItem()) {
            item.set(DataComponents.MAX_DAMAGE, (int) Math.round(item.getMaxDamage() * 1.05));
        }
        List<Component> lore = new ArrayList<>(item.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines());
        lore.add(Component.literal("銘：" + player.getGameProfile().getName() + "（匠の冠を戴く者の作）").withStyle(ChatFormatting.GOLD));
        item.set(DataComponents.LORE, new ItemLore(lore));
    }

    /** 料理：極なら記録に足す */
    public static void onCooked(ServerPlayer player, boolean kiwami) {
        if (kiwami) {
            WorldCrowns.addRolling(player.server, TAKUMI, player.getUUID(), 1);
        }
    }

    /** 匠の眼：修理に使う素材が少なくて済む（一つで直る量が4割増し） */
    public static double repairFactor(Player player) {
        return player != null && strength(player, TAKUMI) > 0 ? 1.4 : 1.0;
    }

    // =====================================================================
    // 共通：数える・技能の出し入れ・毎秒の働き
    // =====================================================================

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getSource().getEntity() instanceof ServerPlayer killer) || killer == event.getEntity()) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (victim instanceof Mob && !(victim instanceof Player)) {
            String key = KILLS_BY + BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType());
            GiftCounters.add(killer, key, 1);
            double v = counter(killer, key);
            if (v > counter(killer, HORDE_BEST)) {
                setCounter(killer, HORDE_BEST, v);
            }
        }
        onSlaughterKill(killer);
    }

    /** 殺戮の冠：血の匂いの分だけ与える傷が増える／踏破の冠：遠い地の強いモンスターからの傷が1割軽い */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onDamage(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        if (event.getSource().getEntity() instanceof ServerPlayer attacker && attacker != target) {
            float m = bloodMultiplier(attacker);
            if (m > 1f) {
                event.setNewDamage(event.getNewDamage() * m);
            }
        }
        if (target instanceof ServerPlayer p && event.getSource().getEntity() instanceof Mob mob && strength(p, TRAVERSE) > 0
                && io.github.seel110.monster.Danger.distance((ServerLevel) mob.level(), mob.blockPosition()) > 1000) {
            event.setNewDamage(event.getNewDamage() * 0.9f);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isSpectator()) {
            return;
        }
        traverseTick(player);
        if (player.tickCount % 20 != 0) {
            return;
        }
        curseTick(player);
        if (player.tickCount % 40 == 0) {
            sync(player, HORDE, HORDE_CALL);
            sync(player, CURSE, CURSE_SPRING);
            sync(player, HARVEST, HARVEST_PRAYER);
            sync(player, TRAVERSE, WAY_HOME);
            hordeTick(player);
            harvestTick(player);
            slaughterTick(player);
        }
    }

    /** 冠がある間だけ、その技能を持つ */
    static void sync(ServerPlayer player, String crown, Skill skill) {
        boolean has = strength(player, crown) > 0;
        boolean holds = Profiles.get(player).skills().contains(skill.id());
        if (has && !holds) {
            Profiles.update(player, p -> p.withSkill(skill.id()));
        } else if (!has && holds) {
            Profiles.update(player, p -> p.withoutSkill(skill.id()));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        SPRING.remove(id);
        DEVOURED.remove(id);
        BLOOD.remove(id);
        LAST_POS.remove(id);
        LAST_EMPTY_ORDER.remove(id);
    }
}
