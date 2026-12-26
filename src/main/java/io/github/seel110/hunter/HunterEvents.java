package io.github.seel110.hunter;

import io.github.seel110.Renatus;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.SkillStates;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 狩人のマス（パッシブ）の働き。数値はたたき台。
 * - 強い弦：矢のダメージ×1.2、速さ×1.15
 * - 急所の心得：矢が頭（相手の高さの上2割）に当たると2倍
 * - 静かな弓：矢の軌道の粒子が消える（会心の矢にしない。そのぶんダメージ×1.15）。12ブロックより遠くから射たモンスターは射手に気づかない
 * - 仕留めの一矢：矢がほとんど落ちない（重力が1割ほど）。ダメージ×(1.5＋距離/24)（3.5倍まで）。ボス以外は残りHPが3割を切るなら一撃で仕留める
 * - 刃の扱い：ナイフを持つと攻撃の速さ+0.6、ダメージ×1.2
 * - 急所突き：背後から3倍（背後でなければ1.2倍）
 * - 気配消し：しゃがんでいるあいだ、4ブロックより遠くのモンスターに気づかれない。しゃがんで1秒動かず、アイテムも使っていなければ透明（防具も見えない）
 * - 獲物の癖：一度狩った種類に、与えるダメージ×1.15、その相手の攻撃を12%でかわす
 * - 誘い餌：2秒ごと、自分の罠の12ブロック以内の、狙いのないモンスター・動物が罠へ寄ってくる
 * - 珍しい部位：だれが倒しても1%（部位の見極めで15%）。大物の証：変異体・ボスを倒すと0.5%（大物の解体で確実）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class HunterEvents {

    private static final ResourceLocation ROOT = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "snare_root");
    private static final ResourceLocation BLADE = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "blade_handling");
    private static final String ARROW_FINISH = "renatus_finishing";
    private static final String ARROW_SILENT = "renatus_silent";
    private static final String ARROW_FROM = "renatus_arrow_from";

    /** 気配消し：動かずにいるtick数 */
    private static final Map<UUID, Integer> STILL = new HashMap<>();
    private static final Map<UUID, Vec3> LAST_POS = new HashMap<>();
    private static final java.util.Set<UUID> CONCEALED = new java.util.HashSet<>();

    private HunterEvents() {
    }

    // ===== 共通の小物 =====

    /** くくり罠：動けない・跳べない */
    public static void root(LivingEntity victim, int ticks) {
        for (var attr : new net.minecraft.core.Holder[]{Attributes.MOVEMENT_SPEED, Attributes.JUMP_STRENGTH}) {
            @SuppressWarnings("unchecked")
            AttributeInstance inst = victim.getAttribute((net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>) attr);
            if (inst != null && !inst.hasModifier(ROOT)) {
                inst.addTransientModifier(new AttributeModifier(ROOT, -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        }
        Scheduler.later(ticks, () -> {
            for (var attr : new net.minecraft.core.Holder[]{Attributes.MOVEMENT_SPEED, Attributes.JUMP_STRENGTH}) {
                @SuppressWarnings("unchecked")
                AttributeInstance inst = victim.getAttribute((net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute>) attr);
                if (inst != null) {
                    inst.removeModifier(ROOT);
                }
            }
        });
    }

    /** 出血：1秒ごとに amount、seconds 秒 */
    public static void bleed(LivingEntity victim, LivingEntity from, int seconds, float amount) {
        for (int i = 1; i <= seconds; i++) {
            Scheduler.later(20 * i, () -> {
                if (victim.isAlive()) {
                    victim.invulnerableTime = 0;
                    victim.hurt(victim.damageSources().generic(), amount);
                    if (from instanceof net.minecraft.server.level.ServerPlayer sp) {
                        io.github.seel110.growth.Contribution.add(victim, sp.getUUID(), amount); // 出血のダメージも狩人の貢献
                    }
                    if (victim.level() instanceof ServerLevel level) {
                        level.sendParticles(new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.7f, 0f, 0f), 1f),
                                victim.getX(), victim.getY() + victim.getBbHeight() * 0.5, victim.getZ(), 5, 0.2, 0.3, 0.2, 0);
                    }
                }
            });
        }
    }

    static String speciesKey(LivingEntity e) {
        return "hunted." + BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
    }

    /** 獲物の癖：一度狩った種類か */
    static boolean hunted(LivingEntity hunter, LivingEntity prey) {
        return hunter instanceof Player && Perks.hunter(hunter, "prey_habits") && !(prey instanceof Player)
                && Profiles.get(hunter).soul().counter(speciesKey(prey)) > 0;
    }

    static float habitMultiplier(LivingEntity hunter, LivingEntity prey) {
        return hunted(hunter, prey) ? 1.15f : 1f;
    }

    // ===== tick =====

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        long t = event.getServer().overworld().getGameTime();
        if (t % 20 == 0) {
            Footprints.record(event.getServer());
        }
        if (t % 40 == 0) {
            lure(event.getServer());
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            HunterTraps.tickLines(level);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !Perks.has(player, Perks.HUNTER, "hunter_sense") && !CONCEALED.contains(player.getUUID())) {
            return;
        }
        if (player.tickCount % 5 == 0) {
            HunterSense.update(player);
        }
        if (player.tickCount % 20 == 0) {
            HuntingGround.second(player);
        }
        if (player.tickCount % 10 == 0) {
            preyMark(player);
            bladeHandling(player);
        }
        conceal(player);
    }

    private static void bladeHandling(ServerPlayer player) {
        AttributeInstance speed = player.getAttribute(Attributes.ATTACK_SPEED);
        if (speed == null) {
            return;
        }
        boolean want = Perks.hunter(player, "blade_handling") && HunterSkills.knife(player);
        if (want && !speed.hasModifier(BLADE)) {
            speed.addTransientModifier(new AttributeModifier(BLADE, 0.6, AttributeModifier.Operation.ADD_VALUE));
        } else if (!want && speed.hasModifier(BLADE)) {
            speed.removeModifier(BLADE);
        }
    }

    private static void conceal(ServerPlayer player) {
        boolean can = Perks.hunter(player, "conceal");
        Vec3 pos = player.position();
        Vec3 last = LAST_POS.put(player.getUUID(), pos);
        boolean still = last != null && last.distanceToSqr(pos) < 1.0E-4;
        int ticks = still && player.isCrouching() && !player.isUsingItem() ? STILL.merge(player.getUUID(), 1, Integer::sum) : 0;
        if (ticks == 0) {
            STILL.remove(player.getUUID());
        }
        if (can && ticks >= 20) {
            player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 30, 0, false, false, false));
            CONCEALED.add(player.getUUID());
        } else if (CONCEALED.remove(player.getUUID())) {
            MobEffectInstance inv = player.getEffect(MobEffects.INVISIBILITY);
            if (inv != null && inv.getDuration() <= 30) {
                player.removeEffect(MobEffects.INVISIBILITY);
            }
        }
    }

    private static void preyMark(ServerPlayer player) {
        UUID target = HunterSkills.MARKS.get(player.getUUID());
        if (target == null) {
            return;
        }
        if (player.level().getGameTime() > HunterSkills.MARK_UNTIL.getOrDefault(player.getUUID(), 0L)) {
            HunterSkills.MARKS.remove(player.getUUID());
            player.displayClientMessage(Component.literal("獲物の印が消えた").withStyle(ChatFormatting.GRAY), true);
            return;
        }
        for (ServerLevel level : player.server.getAllLevels()) {
            Entity e = level.getEntity(target);
            if (e instanceof LivingEntity living && living.isAlive()) {
                if (level == player.level()) {
                    player.displayClientMessage(Component.literal("獲物：" + living.getDisplayName().getString() + "　"
                            + HunterSkills.direction(player, living.position())).withStyle(ChatFormatting.GOLD), true);
                    PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(living.getId(), ChatFormatting.WHITE.getId(), 20));
                } else {
                    player.displayClientMessage(Component.literal("獲物：" + living.getDisplayName().getString() + "　（別の世界にいる："
                            + level.dimension().location().getPath() + "）").withStyle(ChatFormatting.GOLD), true);
                }
                return;
            }
        }
        player.displayClientMessage(Component.literal("獲物の気配が届かない（遠すぎるか、もういない）").withStyle(ChatFormatting.GRAY), true);
    }

    /** 誘い餌 */
    private static void lure(net.minecraft.server.MinecraftServer server) {
        for (Map.Entry<UUID, GlobalPos> entry : HunterTraps.lurePoints(server)) {
            ServerPlayer owner = server.getPlayerList().getPlayer(entry.getKey());
            if (owner == null || !Perks.hunter(owner, "lure")) {
                continue;
            }
            GlobalPos g = entry.getValue();
            ServerLevel level = server.getLevel(g.dimension());
            if (level == null || !level.isLoaded(g.pos())) {
                continue;
            }
            for (Mob mob : level.getEntitiesOfClass(Mob.class, new net.minecraft.world.phys.AABB(g.pos()).inflate(12),
                    m -> m.getTarget() == null && m.isAlive() && !m.isNoAi())) {
                mob.getNavigation().moveTo(g.pos().getX() + 0.5, g.pos().getY(), g.pos().getZ() + 0.5, 1.0);
            }
        }
    }

    // ===== 気配消し =====

    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        LivingEntity target = event.getNewAboutToBeSetTarget();
        if (target instanceof ServerPlayer player && !(event.getEntity() instanceof Player) && player.isCrouching()
                && Perks.hunter(player, "conceal") && event.getEntity().distanceTo(player) > 4) {
            event.setCanceled(true);
        }
    }

    // ===== 弓 =====

    @SubscribeEvent
    public static void onArrowJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof AbstractArrow arrow) || !(arrow.getOwner() instanceof ServerPlayer player)
                || arrow.getPersistentData().contains(ARROW_FROM) || arrow.tickCount > 0) {
            return;
        }
        arrow.getPersistentData().putString(ARROW_FROM, player.position().x + "," + player.position().y + "," + player.position().z);
        if (!Perks.has(player, Perks.HUNTER, "hunter_sense")) {
            return;
        }
        double speed = arrow.getDeltaMovement().length();
        if (Perks.hunter(player, "strong_string")) {
            arrow.setBaseDamage(arrow.getBaseDamage() * 1.2);
            arrow.setDeltaMovement(arrow.getDeltaMovement().scale(1.15));
            speed *= 1.15;
        }
        if (Perks.hunter(player, "silent_bow")) {
            arrow.setCritArrow(false);
            arrow.setBaseDamage(arrow.getBaseDamage() * 1.15);
            arrow.getPersistentData().putBoolean(ARROW_SILENT, true);
        }
        if (SkillStates.active(player, HunterSkills.STEADY_AIM)) {
            // 狙い澄まし：ぶれない。2秒は落ちない
            arrow.setDeltaMovement(player.getLookAngle().scale(speed));
            arrow.setNoGravity(true);
            Scheduler.later(40, () -> {
                if (!arrow.getPersistentData().getBoolean(ARROW_FINISH)) {
                    arrow.setNoGravity(false);
                }
            });
        }
        if (SkillStates.active(player, HunterSkills.FINISHING) && Perks.hunter(player, "finishing_arrow")) {
            SkillStates.end(player, HunterSkills.FINISHING);
            arrow.getPersistentData().putBoolean(ARROW_FINISH, true);
            arrow.setNoGravity(true);
            ((ServerLevel) arrow.level()).playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THROW.value(), SoundSource.PLAYERS, 1f, 0.6f);
            // 矢の落ち方がかなり緩やか（バニラの重力0.05の1割強）
            Scheduler.every(() -> {
                if (!arrow.isAlive() || arrow.onGround() || arrow.tickCount > 400 || arrow.getDeltaMovement().lengthSqr() < 0.01) {
                    return false;
                }
                arrow.setDeltaMovement(arrow.getDeltaMovement().add(0, -0.006, 0));
                return true;
            });
        }
    }

    static Vec3 shotFrom(AbstractArrow arrow) {
        String[] p = arrow.getPersistentData().getString(ARROW_FROM).split(",");
        if (p.length != 3) {
            return arrow.position();
        }
        try {
            return new Vec3(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
        } catch (NumberFormatException e) {
            return arrow.position();
        }
    }

    // ===== ダメージ =====

    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        var source = event.getSource();
        // 獲物の癖：狩ったことのある種類の攻撃をかわす
        if (target instanceof ServerPlayer hunter && source.getEntity() instanceof LivingEntity attacker && hunted(hunter, attacker)
                && hunter.getRandom().nextFloat() < 0.12f) {
            event.setCanceled(true);
            hunter.displayClientMessage(Component.literal("動きを読んでかわした").withStyle(ChatFormatting.AQUA), true);
            hunter.serverLevel().sendParticles(ParticleTypes.CLOUD, hunter.getX(), hunter.getY() + 1, hunter.getZ(), 4, 0.2, 0.3, 0.2, 0.02);
            return;
        }
        if (!(source.getEntity() instanceof ServerPlayer player) || !Perks.has(player, Perks.HUNTER, "hunter_sense")) {
            return;
        }
        float amount = event.getAmount() * habitMultiplier(player, target);
        if (source.getDirectEntity() instanceof AbstractArrow arrow) {
            // 急所の心得：頭
            if (Perks.hunter(player, "vital_shot") && arrow.getY() >= target.getY() + target.getBbHeight() * 0.8) {
                amount *= 2;
                player.displayClientMessage(Component.literal("急所！").withStyle(ChatFormatting.GOLD), true);
                player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARROW_HIT_PLAYER, SoundSource.PLAYERS, 0.5f, 1.4f);
            }
            if (arrow.getPersistentData().getBoolean(ARROW_FINISH)) {
                double dist = shotFrom(arrow).distanceTo(target.position());
                amount *= (float) Math.min(3.5, 1.5 + dist / 24);
                if (!target.getType().is(Tags.EntityTypes.BOSSES) && target.getHealth() - amount < target.getMaxHealth() * 0.3f) {
                    amount = Math.max(amount, target.getHealth() + target.getAbsorptionAmount() + 100);
                    player.displayClientMessage(Component.literal("仕留めた").withStyle(ChatFormatting.GOLD), true);
                }
            }
            // 静かな弓：遠くから射たモンスターは射手に気づかない
            if (arrow.getPersistentData().getBoolean(ARROW_SILENT) && target instanceof Mob mob && shotFrom(arrow).distanceTo(target.position()) > 12) {
                Scheduler.later(1, () -> {
                    if (mob.getTarget() == player) {
                        mob.setTarget(null);
                    }
                    mob.setLastHurtByMob(null);
                });
            }
        } else if (source.getDirectEntity() == player && !source.is(DamageTypeTags.IS_PROJECTILE)) {
            if (HunterSkills.knife(player) && Perks.hunter(player, "blade_handling")) {
                amount *= 1.2f;
            }
            if (SkillStates.active(player, HunterSkills.VITAL_STAB)) {
                SkillStates.end(player, HunterSkills.VITAL_STAB);
                if (HunterSkills.fromBehind(player, target)) {
                    amount *= 3;
                    player.displayClientMessage(Component.literal("背後から急所を突いた").withStyle(ChatFormatting.GOLD), true);
                    player.serverLevel().sendParticles(ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 20, 0.3, 0.3, 0.3, 0.3);
                } else {
                    amount *= 1.2f;
                }
            }
        }
        event.setAmount(amount);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && !(event.getEntity() instanceof Player)
                && Perks.has(player, Perks.HUNTER, "hunter_sense")) {
            String key = speciesKey(event.getEntity());
            Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(key, 1)));
        }
    }

    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead instanceof Player || !(event.getSource().getEntity() instanceof ServerPlayer player)) {
            return;
        }
        boolean big = MobVariants.of(dead).isPresent() || dead.getType().is(Tags.EntityTypes.BOSSES)
                || io.github.seel110.unique.Uniques.isUnique(dead);
        float partChance = Perks.hunter(player, "part_eye") ? 0.15f : 0.01f;
        if (!big && dead.getMaxHealth() < 4) {
            partChance = 0; // 小さすぎる生き物（コウモリ・魚など）からは採れない
        }
        if (player.getRandom().nextFloat() < partChance) {
            event.getDrops().add(new ItemEntity(dead.level(), dead.getX(), dead.getY(), dead.getZ(), HunterSkills.rarePart(dead, player.getRandom())));
        }
        if (big && (Perks.hunter(player, "big_game") || player.getRandom().nextFloat() < 0.005f)) {
            event.getDrops().add(new ItemEntity(dead.level(), dead.getX(), dead.getY(), dead.getZ(),
                    HunterItems.trophy(dead.getDisplayName().getString(), BuiltInRegistries.ENTITY_TYPE.getKey(dead.getType()).toString())));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            HunterSense.forget(player);
            STILL.remove(player.getUUID());
            LAST_POS.remove(player.getUUID());
            CONCEALED.remove(player.getUUID());
        }
    }

    /** 狩り場の範囲は、死んでも残す */
    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        var tag = event.getOriginal().getPersistentData().getCompound("renatus_hunting_ground");
        if (!tag.isEmpty()) {
            event.getEntity().getPersistentData().put("renatus_hunting_ground", tag.copy());
        }
    }
}
