package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.death.Downed;
import io.github.seel110.death.Remains;
import io.github.seel110.monster.MobVariant;
import io.github.seel110.monster.MobVariants;
import io.github.seel110.network.PossessionPayloads;
import io.github.seel110.profile.Profiles;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.RenatusAttributes;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 亡霊の取り憑き → 乗っ取り（design/renatus-evolution-undead.md「乗っ取りの決まり」。2026-12-25 作り直し）。
 *
 * 体を乗っ取ると、プレイヤーはその体の姿になる（周りの人にも、その姿で見える）。もとのモブは世界から外し、
 * 中身（NBT）と体の力を亡霊の肉体側のデータ（EvoBody）に持っておく。
 * - 体の力：攻撃・守り・速さ・大きさ・耐性（精神と魂を除く）が、体のものになる
 * - ダメージは体の耐久が受ける。精神・魂のダメージと、聖の半分は、亡霊の本体（少ない体力）に届く
 * - 体の耐久が0になると体が壊れて（モブはふつうに死んで落とし物を落とす）、魂が外に出てくる
 * - 自分から手放すと、モブはその場に、残りの耐久のまま戻る（強いた進化の体は燃え尽きる）
 * 乗っ取れるもの：
 * - モブ：精神の耐性が自分の届く範囲まで。取り憑いて10秒（渡り霊から5秒、簒奪者3秒）
 * - プレイヤー：同じく10秒の取り憑き。相手の画面に警告。相手の（精神の耐性＋魂の格）が自分の届く範囲を越えていれば、はね返される。
 *   神官の解呪で祓える。乗っ取られた人は死んだ扱い（持ち物はその場に落ち、リスポーン）。亡骸は残らない
 * - 亡骸：待たずに宿れる。宿っているあいだ、亡骸の時間は止まり、見えなくなり、蘇生できない。手放すと元の場所に戻る
 * - とどめの亡骸（奪う道）：自分がとどめを刺した生き物が10秒だけ残す体。自分だけが宿れる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Possession {

    /** 体を乗っ取られて死んだプレイヤー（亡骸を残さない） */
    public static final String BODY_TAKEN = "renatus_body_taken";

    private static final String CORPSE_TAG = "renatus_corpse_of";
    private static final String CORPSE_UNTIL = "renatus_corpse_until";
    /** 前の作り（体が後ろをついて回る）で付けていた印。残っていたら外す */
    private static final String LEGACY_HOST_TAG = "renatus_host_of";
    private static final ResourceLocation MODIFIER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "possessed_body");

    /** 乗っ取りのあいだも亡霊自身のものを使う耐性 */
    private static boolean ownResistance(ResistanceType type) {
        return type == ResistanceType.SPIRIT || type == ResistanceType.SOUL;
    }

    private Possession() {
    }

    // =====================================================================
    // 調べもの
    // =====================================================================

    public static boolean possessing(ServerPlayer player) {
        return !Evo.body(player).meta("pk").isEmpty();
    }

    /** 見ている生き物 */
    static LivingEntity looked(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        EntityHitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end,
                new AABB(eye, end).inflate(1), e -> e instanceof LivingEntity && e != player, range * range);
        return hit != null && hit.getEntity() instanceof LivingEntity living ? living : null;
    }

    private static Remains lookedRemains(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        AABB search = player.getBoundingBox().expandTowards(player.getLookAngle().scale(range)).inflate(1.0);
        Remains best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Remains remains : player.serverLevel().getEntitiesOfClass(Remains.class, search, r -> !r.possessed())) {
            Optional<Vec3> hit = remains.getBoundingBox().inflate(0.4).clip(eye, end);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < bestDistance) {
                best = remains;
                bestDistance = eye.distanceToSqr(hit.get());
            }
        }
        return best;
    }

    /** 乗っ取れる強さ（精神の耐性がこれまでの相手なら乗っ取れる） */
    private static int reach(ServerPlayer player) {
        return (int) RaceMechanics.param(player, "possess_reach", 1) + io.github.seel110.growth.Rank.of(player);
    }

    // =====================================================================
    // 技能「取り憑く」
    // =====================================================================

    /** 乗っ取っていれば体を手放す。そうでなければ、見ている亡骸か生き物に取り憑く */
    static boolean use(ServerPlayer player) {
        if (possessing(player)) {
            release(player, "体を手放した", false);
            return true;
        }
        if (!Evo.body(player).meta("possess_target").isEmpty()) {
            cancelContest(player, "取り憑くのをやめた");
            return true;
        }
        LivingEntity target = looked(player, 6);
        Remains remains = lookedRemains(player, 6);
        if (remains != null && (target == null || player.distanceToSqr(remains) < player.distanceToSqr(target))) {
            return takeRemains(player, remains);
        }
        if (target instanceof ServerPlayer victim) {
            return startContest(player, victim);
        }
        if (!(target instanceof Mob mob)) {
            player.displayClientMessage(Component.literal("取り憑ける体が見当たらない"), true);
            return false;
        }
        if (mob.getType().is(Tags.EntityTypes.BOSSES) || Minions.isMinion(mob) && !Minions.isMinionOf(mob, player)) {
            player.displayClientMessage(Component.literal("この体は、魂が強すぎて取り憑けない"), true);
            return false;
        }
        int spirit = DamageCalculator.effectiveResistance(mob, ResistanceType.SPIRIT);
        boolean corpse = isCorpseOf(mob, player);
        if (!corpse && spirit > reach(player)) {
            player.displayClientMessage(Component.literal("心が強く、はね返された（精神の耐性 " + spirit + "）"), true);
            return false;
        }
        if (corpse || Minions.isMinionOf(mob, player)) {
            takeMob(player, mob, "mob");
            return true;
        }
        int delay = (int) RaceMechanics.param(player, "possess_delay", 200);
        long now = player.serverLevel().getGameTime();
        Evo.update(player, b -> b.withMeta("possess_target", mob.getUUID().toString()).withMeta("possess_kind", "mob")
                .withNum("possess_at", now + delay).withNum("possess_from", now));
        mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, delay, 1));
        player.displayClientMessage(Component.literal("取り憑いた。そばを離れずにいれば、" + delay / 20 + "秒で乗っ取れる"), true);
        return true;
    }

    // ===== プレイヤーへの取り憑き =====

    private static boolean startContest(ServerPlayer ghost, ServerPlayer victim) {
        if (victim.isCreative() || victim.isSpectator() || Downed.isDowned(victim) || !victim.isAlive()) {
            ghost.displayClientMessage(Component.literal("この人には取り憑けない"), true);
            return false;
        }
        if (victimDefense(victim) > reach(ghost)) {
            ghost.displayClientMessage(Component.literal("心と魂が強く、はね返された"), true);
            victim.displayClientMessage(Component.literal("何かが入り込もうとして、はね返された").withStyle(ChatFormatting.DARK_PURPLE), true);
            return false;
        }
        int delay = (int) RaceMechanics.param(ghost, "possess_delay", 200);
        long now = ghost.serverLevel().getGameTime();
        Evo.update(ghost, b -> b.withMeta("possess_target", victim.getUUID().toString()).withMeta("possess_kind", "player")
                .withNum("possess_at", now + delay).withNum("possess_from", now));
        ghost.displayClientMessage(Component.literal("取り憑いた。そばを離れずにいれば、" + delay / 20 + "秒で体を奪える"), true);
        victim.sendSystemMessage(Component.literal("《何かに取り憑かれている……》").withStyle(ChatFormatting.DARK_PURPLE));
        victim.serverLevel().playSound(null, victim.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 1f, 0.6f);
        return true;
    }

    /** 取り憑かれた人の抗う力：精神の耐性と魂の格 */
    private static int victimDefense(ServerPlayer victim) {
        return DamageCalculator.effectiveResistance(victim, ResistanceType.SPIRIT) + io.github.seel110.growth.Rank.of(victim);
    }

    private static void cancelContest(ServerPlayer ghost, String message) {
        String id = Evo.body(ghost).meta("possess_target");
        String kind = Evo.body(ghost).meta("possess_kind");
        Evo.update(ghost, b -> b.withMeta("possess_target", "").withMeta("possess_kind", ""));
        PacketDistributor.sendToPlayer(ghost, new PossessionPayloads.Body(0, 0, "", 0, false));
        if (kind.equals("player") && !id.isEmpty()) {
            ServerPlayer victim = ghost.server.getPlayerList().getPlayer(UUID.fromString(id));
            if (victim != null) {
                PacketDistributor.sendToPlayer(victim, new PossessionPayloads.Body(0, 0, "", 0, true));
            }
        }
        if (!message.isEmpty()) {
            ghost.displayClientMessage(Component.literal(message), true);
        }
    }

    /**
     * 神官の解呪：取り憑かれている人を祓う。乗っ取っている亡霊に当たれば、解く強さが（届く範囲＋2）以上で体から追い出す
     */
    public static void exorcise(LivingEntity target, int power) {
        if (!(target instanceof ServerPlayer player)) {
            return;
        }
        for (ServerPlayer ghost : player.server.getPlayerList().getPlayers()) {
            if (Evo.body(ghost).meta("possess_kind").equals("player") && Evo.body(ghost).meta("possess_target").equals(player.getUUID().toString())) {
                cancelContest(ghost, "祓われて、取り憑きがほどけた");
                player.sendSystemMessage(Component.literal("《取り憑いていたものが、祓われた》").withStyle(ChatFormatting.YELLOW));
            }
        }
        if (possessing(player) && power >= reach(player) + 2) {
            release(player, "祓われて、体から追い出された", false);
        }
    }

    private static void winContest(ServerPlayer ghost, ServerPlayer victim) {
        Evo.update(ghost, b -> b.withMeta("possess_target", "").withMeta("possess_kind", ""));
        PacketDistributor.sendToPlayer(victim, new PossessionPayloads.Body(0, 0, "", 0, true));
        // 体の力を写す（その人の種族・姿・育ったステータス。耐性は精神と魂を除く）
        CompoundTag record = bodyRecord(victim);
        Map<String, Double> nums = numsFrom(record);
        String label = victim.getGameProfile().getName() + "の体";
        boolean forced = false;
        String borrowed = record.getString("race");
        if (RaceMechanics.has(ghost, "usurp")) {
            // 強いた進化：その人の生き方に一番合う、次の姿へ無理やり進める
            Optional<String> next = forceEvolveBody(ghost.serverLevel(), record, nums);
            if (next.isPresent()) {
                borrowed = next.get();
            }
            forced = true;
            label = victim.getGameProfile().getName() + "の体（無理やり進めた" + next.map(n -> "：" + formName(n)).orElse("") + "）";
            ghost.displayClientMessage(Component.literal("《体を、無理やり先へ進めた》").withStyle(ChatFormatting.DARK_RED), false);
        }
        double mastery = RaceMechanics.param(ghost, "host_mastery", 1.0);
        mastery(nums, mastery);
        Map<String, String> meta = new HashMap<>();
        meta.put("pk", "player");
        meta.put("ptype", "minecraft:player");
        meta.put("pprof", victim.getUUID().toString());
        meta.put("pname", victim.getGameProfile().getName());
        meta.put("plabel", label);
        meta.put("prace", borrowed);
        boolean f = forced;
        begin(ghost, meta, nums, f);
        // 乗っ取られた人は死んだ扱い（持ち物はふつうに落ち、亡骸は残らない）
        victim.getPersistentData().putBoolean(BODY_TAKEN, true);
        victim.sendSystemMessage(Component.literal("《体を奪われた》").withStyle(ChatFormatting.DARK_RED));
        victim.hurt(victim.damageSources().genericKill(), Float.MAX_VALUE);
        ghost.serverLevel().sendParticles(ParticleTypes.SOUL, victim.getX(), victim.getY() + 1, victim.getZ(), 30, 0.4, 0.7, 0.4, 0.02);
        ghost.teleportTo(victim.getX(), victim.getY(), victim.getZ());
    }

    // ===== モブを乗っ取る =====

    private static void takeMob(ServerPlayer player, Mob mob, String kind) {
        // 簒奪者：強いた進化（一つの体につき一度だけ）
        boolean forced = false;
        if (RaceMechanics.has(player, "usurp") && !mob.getPersistentData().getBoolean("renatus_forced")) {
            forced = forceEvolve(player, mob);
        }
        Map<String, Double> nums = snapshot(mob);
        mastery(nums, RaceMechanics.param(player, "host_mastery", 1.0));
        CompoundTag tag = save(mob);
        Map<String, String> meta = new HashMap<>();
        meta.put("pk", kind);
        meta.put("ptype", BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString());
        meta.put("pnbt", tag.toString());
        meta.put("plabel", mob.getType().getDescription().getString() + "の体");
        // 渡り霊：体の力の一部が魂に刻まれる（違う種類の体ほど）
        if (RaceMechanics.has(player, "imprint")) {
            String type = meta.get("ptype");
            String seen = Evo.body(player).meta("imprinted");
            if (!seen.contains(type)) {
                Evo.update(player, b -> b.withMeta("imprinted", seen.isEmpty() ? type : seen + "," + type));
                RaceMechanics.life(player, "possessed", 1);
            }
        }
        mob.ejectPassengers();
        mob.stopRiding();
        ServerLevel level = (ServerLevel) mob.level();
        level.sendParticles(ParticleTypes.SOUL, mob.getX(), mob.getY() + 1, mob.getZ(), 20, 0.4, 0.6, 0.4, 0.02);
        player.teleportTo(mob.getX(), mob.getY(), mob.getZ());
        player.setYRot(mob.getYRot());
        mob.discard();
        begin(player, meta, nums, forced);
    }

    /** 強いた進化：モブを一段上の姿（上位種）へ。なければ、大きく強くする */
    private static boolean forceEvolve(ServerPlayer player, Mob mob) {
        mob.getPersistentData().putBoolean("renatus_forced", true);
        ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        var registry = mob.registryAccess().registry(RenatusRegistries.MOB_VARIANT);
        if (MobVariants.idOf(mob).isEmpty() && registry.isPresent()) {
            for (var entry : registry.get().entrySet()) {
                MobVariant variant = entry.getValue();
                if (variant.base().equals(typeId)) {
                    MobVariants.become(mob, entry.getKey().location(), variant);
                    mob.setHealth(mob.getMaxHealth());
                    player.displayClientMessage(Component.literal("《体を、無理やり先へ進めた》").withStyle(ChatFormatting.DARK_RED), false);
                    return true;
                }
            }
        }
        AttributeInstance scale = mob.getAttribute(Attributes.SCALE);
        if (scale != null) {
            scale.setBaseValue(scale.getBaseValue() * 1.25);
        }
        AttributeInstance hp = mob.getAttribute(Attributes.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(hp.getBaseValue() * 1.6);
            mob.setHealth(mob.getMaxHealth());
        }
        AttributeInstance atk = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (atk != null) {
            atk.setBaseValue(atk.getBaseValue() * 1.4);
        }
        player.displayClientMessage(Component.literal("《体を、無理やり先へ進めた》").withStyle(ChatFormatting.DARK_RED), false);
        return true;
    }

    // ===== 亡骸に宿る =====

    private static boolean takeRemains(ServerPlayer player, Remains remains) {
        if (remains.awaiting) {
            player.displayClientMessage(Component.literal("この亡骸は、今まさに呼び戻されようとしている"), true);
            return false;
        }
        Map<String, Double> nums;
        Map<String, String> meta = new HashMap<>();
        ServerLevel level = player.serverLevel();
        boolean forced = false;
        if (remains.isPlayer()) {
            // 亡骸に入っている、死ぬ直前のその人の体（種族・姿・育ったステータス）
            CompoundTag record = remains.snapshot().getCompound("body");
            nums = numsFrom(record);
            String borrowed = record.getString("race");
            meta.put("ptype", "minecraft:player");
            meta.put("pprof", remains.owner().map(UUID::toString).orElse(""));
            meta.put("pname", remains.ownerName());
            meta.put("plabel", remains.ownerName() + "の亡骸");
            if (RaceMechanics.has(player, "usurp")) {
                Optional<String> next = forceEvolveBody(level, record, nums);
                if (next.isPresent()) {
                    borrowed = next.get();
                }
                forced = true;
                meta.put("plabel", remains.ownerName() + "の亡骸（無理やり進めた" + next.map(n -> "：" + formName(n)).orElse("") + "）");
                player.displayClientMessage(Component.literal("《亡骸を、無理やり先へ進めた。抜ければ燃え尽きる》").withStyle(ChatFormatting.DARK_RED), false);
            }
            meta.put("prace", borrowed);
        } else {
            Entity loaded = EntityType.loadEntityRecursive(remains.mobData(), level, e -> e);
            if (!(loaded instanceof Mob mob)) {
                player.displayClientMessage(Component.literal("この亡骸には宿れない"), true);
                return false;
            }
            mob.setHealth(mob.getMaxHealth());
            if (RaceMechanics.has(player, "usurp")) {
                forced = forceEvolve(player, mob);
            }
            nums = snapshot(mob);
            meta.put("ptype", BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString());
            meta.put("pnbt", save(mob).toString());
            meta.put("plabel", remains.getDisplayName().getString());
        }
        mastery(nums, RaceMechanics.param(player, "host_mastery", 1.0));
        meta.put("pk", "remains");
        meta.put("premains", remains.getUUID().toString());
        meta.put("pdim", level.dimension().location().toString());
        remains.setPossessed(true);
        level.sendParticles(ParticleTypes.SOUL, remains.getX(), remains.getY() + 0.5, remains.getZ(), 20, 0.4, 0.3, 0.4, 0.02);
        player.teleportTo(remains.getX(), remains.getY(), remains.getZ());
        begin(player, meta, nums, forced);
        return true;
    }

    // ===== 乗っ取りの始まりと終わり =====

    private static void begin(ServerPlayer player, Map<String, String> meta, Map<String, Double> nums, boolean forced) {
        Evo.update(player, b -> {
            EvoBody out = b;
            for (var e : meta.entrySet()) {
                out = out.withMeta(e.getKey(), e.getValue());
            }
            for (var e : nums.entrySet()) {
                out = out.withNum(e.getKey(), e.getValue());
            }
            return out.withNum("pforced", forced ? 1 : 0).withMeta("possess_target", "").withMeta("possess_kind", "");
        });
        Ailments.cure(player, Ailments.MANA_LEAK);
        RaceMechanics.life(player, "possessions", 1);
        applyBody(player);
        syncMorph(player, null);
        sendBody(player);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 1f, 0.8f);
        player.displayClientMessage(Component.literal("体を乗っ取った"), true);
    }

    /**
     * 体を手放す。broke が true なら、体が壊れた（モブはふつうに死ぬ）
     */
    static void release(ServerPlayer player, String message, boolean broke) {
        EvoBody body = Evo.body(player);
        String kind = body.meta("pk");
        if (kind.isEmpty()) {
            return;
        }
        boolean forced = body.num("pforced") > 0;
        ServerLevel level = player.serverLevel();
        switch (kind) {
            case "mob" -> {
                if (forced && !broke) {
                    burnOut(level, player.position());
                } else {
                    Mob mob = restore(level, body.meta("pnbt"), player);
                    if (mob != null) {
                        if (broke) {
                            mob.setHealth(1);
                            mob.invulnerableTime = 0;
                            mob.hurt(mob.damageSources().genericKill(), Float.MAX_VALUE);
                        } else {
                            mob.setHealth((float) Math.max(1, Math.min(mob.getMaxHealth(), body.num("php"))));
                        }
                    }
                }
            }
            case "player" -> burnOut(level, player.position());
            case "remains" -> {
                ServerLevel home = level.getServer().getLevel(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                        ResourceLocation.parse(body.meta("pdim").isEmpty() ? "minecraft:overworld" : body.meta("pdim"))));
                if (home != null && home.getEntity(UUID.fromString(body.meta("premains"))) instanceof Remains remains) {
                    if (forced) {
                        // 無理やり進めた亡骸は燃え尽きる（もう蘇生できない）
                        burnOut(home, remains.position());
                        remains.discard();
                    } else {
                        remains.setPossessed(false);
                        home.sendParticles(ParticleTypes.SOUL, remains.getX(), remains.getY() + 0.4, remains.getZ(), 12, 0.4, 0.2, 0.4, 0.02);
                    }
                }
            }
            default -> {
            }
        }
        Evo.update(player, b -> {
            EvoBody out = b;
            for (String key : new String[]{"pk", "ptype", "pnbt", "pprof", "pname", "plabel", "premains", "pdim", "prace"}) {
                out = out.withMeta(key, "");
            }
            return out.withNum("php", 0).withNum("pmax", 0).withNum("pforced", 0);
        });
        clearBody(player);
        syncMorph(player, null);
        PacketDistributor.sendToPlayer(player, new PossessionPayloads.Body(0, 0, "", 0, false));
        level.sendParticles(ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 16, 0.3, 0.6, 0.3, 0.02);
        if (!message.isEmpty()) {
            player.displayClientMessage(Component.literal(message), true);
        }
        if (broke) {
            hop(player);
        }
    }

    private static void burnOut(ServerLevel level, Vec3 pos) {
        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, pos.x, pos.y + 1, pos.z, 30, 0.4, 0.6, 0.4, 0.02);
        level.playSound(null, net.minecraft.core.BlockPos.containing(pos), SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.8f, 0.6f);
    }

    /** 持っておいた中身から、モブをその場に戻す */
    private static Mob restore(ServerLevel level, String snbt, ServerPlayer at) {
        try {
            CompoundTag tag = TagParser.parseTag(snbt);
            Entity loaded = EntityType.loadEntityRecursive(tag, level, e -> {
                e.moveTo(at.getX(), at.getY(), at.getZ(), at.getYRot(), 0);
                return e;
            });
            if (loaded instanceof Mob mob) {
                mob.setNoAi(false);
                level.addFreshEntity(mob);
                return mob;
            }
        } catch (Exception e) {
            Renatus.LOGGER.warn("乗っ取っていた体を戻せなかった", e);
        }
        return null;
    }

    /** 簒奪者：体が壊れても、近くの体へすぐ移れる（2分に一度） */
    private static void hop(ServerPlayer player) {
        if (!RaceMechanics.has(player, "body_hop")) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        if (now - (long) Evo.body(player).num("hop_at") < 2400) {
            return;
        }
        int reach = reach(player);
        player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(8),
                m -> m.isAlive() && !m.getType().is(Tags.EntityTypes.BOSSES) && !Minions.isMinion(m)
                        && DamageCalculator.effectiveResistance(m, ResistanceType.SPIRIT) <= reach).stream().findFirst().ifPresent(m -> {
            Evo.update(player, b -> b.withNum("hop_at", now));
            player.displayClientMessage(Component.literal("《近くの体へ、すぐに移った》").withStyle(ChatFormatting.DARK_RED), false);
            takeMob(player, m, "mob");
        });
    }

    // ===== 体の力 =====

    private static double attr(LivingEntity entity, Holder<Attribute> holder, double fallback) {
        AttributeInstance inst = entity.getAttribute(holder);
        return inst == null ? fallback : inst.getValue();
    }

    private static Map<String, Double> snapshot(Mob mob) {
        Map<String, Double> nums = new HashMap<>();
        nums.put("php", (double) mob.getHealth());
        nums.put("pmax", (double) mob.getMaxHealth());
        nums.put("patk", attr(mob, Attributes.ATTACK_DAMAGE, 1));
        nums.put("parmor", (double) mob.getArmorValue());
        nums.put("ptough", attr(mob, Attributes.ARMOR_TOUGHNESS, 0));
        // モブの速さはプレイヤーと単位が違う（ゾンビ0.23、プレイヤー0.1）。ゾンビくらいの体でプレイヤーと同じ速さになるよう縮める
        double speed = attr(mob, Attributes.MOVEMENT_SPEED, 0.23) * 0.1 / 0.23;
        if (mob.getType() == EntityType.SPIDER || mob.getType() == EntityType.CAVE_SPIDER) {
            speed = 0.11;
        }
        nums.put("pspeed", Math.max(0.04, Math.min(0.16, speed)));
        nums.put("pscale", Math.max(0.3, Math.min(3.0, mob.getBbHeight() / 1.8)));
        for (ResistanceType type : ResistanceType.values()) {
            if (!ownResistance(type)) {
                nums.put("pres_" + type.name().toLowerCase(), (double) DamageCalculator.effectiveResistance(mob, type));
            }
        }
        return nums;
    }

    /** 宿主喰い・簒奪者：体を元の持ち主より強く使いこなす */
    private static void mastery(Map<String, Double> nums, double mastery) {
        if (mastery == 1.0) {
            return;
        }
        for (String key : new String[]{"php", "pmax", "patk", "parmor"}) {
            nums.computeIfPresent(key, (k, v) -> v * mastery);
        }
    }

    private static CompoundTag save(Mob mob) {
        CompoundTag tag = new CompoundTag();
        mob.saveWithoutId(tag);
        tag.putString("id", BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString());
        for (String key : new String[]{"Passengers", "Leash", "NoAI", "Fire", "HurtTime", "DeathTime", "Glowing"}) {
            tag.remove(key);
        }
        CompoundTag data = tag.getCompound("NeoForgeData");
        data.remove(CORPSE_TAG);
        data.remove(CORPSE_UNTIL);
        data.remove(LEGACY_HOST_TAG);
        data.remove("renatus_no_loot");
        if (tag.contains("CustomName") && tag.getString("CustomName").contains("亡骸")) {
            tag.remove("CustomName");
        }
        tag.remove("active_effects");
        return tag;
    }


    // ===== 借りた体（プレイヤーの体・亡骸）=====

    /**
     * その人の今の体の記録：種族と姿、姿のレベル、育ったステータス（耐性は精神と魂を除く）、
     * 次の姿への進化先ごとの「条件をどれだけ満たしているか」。亡骸にも入れておく（死ぬ直前の体）
     */
    public static CompoundTag bodyRecord(ServerPlayer p) {
        CompoundTag tag = new CompoundTag();
        RaceMechanics.raceId(p).ifPresent(id -> tag.putString("race", id.toString()));
        tag.putInt("level", io.github.seel110.growth.Growth.level(p));
        CompoundTag nums = new CompoundTag();
        nums.putDouble("pmax", p.getMaxHealth());
        nums.putDouble("php", p.getMaxHealth());
        nums.putDouble("patk", attr(p, Attributes.ATTACK_DAMAGE, 1));
        nums.putDouble("parmor", attr(p, Attributes.ARMOR, 0));
        nums.putDouble("ptough", attr(p, Attributes.ARMOR_TOUGHNESS, 0));
        nums.putDouble("pspeed", attr(p, Attributes.MOVEMENT_SPEED, 0.1));
        nums.putDouble("pscale", attr(p, Attributes.SCALE, 1));
        nums.putDouble("pmana", attr(p, RenatusAttributes.MAX_MANA, 20));
        for (ResistanceType type : ResistanceType.values()) {
            if (!ownResistance(type)) {
                nums.putDouble("pres_" + type.name().toLowerCase(), DamageCalculator.effectiveResistance(p, type));
            }
        }
        tag.put("nums", nums);
        CompoundTag evo = new CompoundTag();
        RaceMechanics.race(p).ifPresent(race -> {
            for (Evolution e : race.evolutions()) {
                var reqs = e.requirements();
                double score = reqs.isEmpty() ? 1.0 : reqs.stream().filter(r -> r.test(p)).count() / (double) reqs.size();
                evo.putDouble(e.target().toString(), score);
            }
        });
        tag.put("evo", evo);
        return tag;
    }

    /** 記録から体の値を取り出す（古い亡骸で記録がなければ、ふつうの人間の体） */
    private static Map<String, Double> numsFrom(CompoundTag record) {
        Map<String, Double> nums = new HashMap<>();
        CompoundTag t = record.getCompound("nums");
        nums.put("pmax", t.contains("pmax") ? t.getDouble("pmax") : 20.0);
        nums.put("php", t.contains("php") ? t.getDouble("php") : 20.0);
        nums.put("patk", t.contains("patk") ? t.getDouble("patk") : 1.0);
        nums.put("parmor", t.getDouble("parmor"));
        nums.put("ptough", t.getDouble("ptough"));
        nums.put("pspeed", t.contains("pspeed") ? t.getDouble("pspeed") : 0.1);
        nums.put("pscale", t.contains("pscale") ? t.getDouble("pscale") : 1.0);
        if (t.contains("pmana")) {
            nums.put("pmana", t.getDouble("pmana"));
        }
        for (ResistanceType type : ResistanceType.values()) {
            if (!ownResistance(type)) {
                nums.put("pres_" + type.name().toLowerCase(), t.getDouble("pres_" + type.name().toLowerCase()));
            }
        }
        return nums;
    }

    /**
     * 強いた進化（プレイヤーの体）：その種族の次の姿のうち、その人の生き方（条件）に一番合うものへ進め、
     * 姿の違いぶん（体の値・大きさ・耐性）を体に足す。進めた先の姿のIDを返す
     */
    static Optional<String> forceEvolveBody(ServerLevel level, CompoundTag record, Map<String, Double> nums) {
        String raceId = record.getString("race");
        if (raceId.isEmpty()) {
            return Optional.empty();
        }
        var registry = level.registryAccess().registry(RenatusRegistries.RACE);
        if (registry.isEmpty()) {
            return Optional.empty();
        }
        Race current = registry.get().get(ResourceLocation.parse(raceId));
        if (current == null || current.evolutions().isEmpty()) {
            return Optional.empty();
        }
        CompoundTag evo = record.getCompound("evo");
        Evolution best = null;
        double bestScore = -1;
        for (Evolution e : current.evolutions()) {
            if (registry.get().get(e.target()) == null) {
                continue;
            }
            double score = evo.contains(e.target().toString()) ? evo.getDouble(e.target().toString()) : 0;
            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        Race target = registry.get().get(best.target());
        applyFormDelta(nums, current, target);
        return Optional.of(best.target().toString());
    }

    /** 姿の違いぶんを体に足す（種族の値は足し算の修正なので、その差を足す。大きさも差。次の段の体なので、少しだけ力も上乗せ） */
    private static void applyFormDelta(Map<String, Double> nums, Race from, Race to) {
        bump(nums, "pmax", from, to, Attributes.MAX_HEALTH);
        bump(nums, "patk", from, to, Attributes.ATTACK_DAMAGE);
        bump(nums, "parmor", from, to, Attributes.ARMOR);
        bump(nums, "ptough", from, to, Attributes.ARMOR_TOUGHNESS);
        bump(nums, "pspeed", from, to, Attributes.MOVEMENT_SPEED);
        bump(nums, "pmana", from, to, RenatusAttributes.MAX_MANA);
        bump(nums, "pscale", from, to, Attributes.SCALE);
        for (ResistanceType type : ResistanceType.values()) {
            if (!ownResistance(type)) {
                int d = to.resistances().getOrDefault(type, 0) - from.resistances().getOrDefault(type, 0);
                if (d != 0) {
                    nums.computeIfPresent("pres_" + type.name().toLowerCase(), (k, v) -> v + d);
                }
            }
        }
        // 段が一つ上がったぶんの伸び（姿のレベル上限の差の分だけ、育ち方で伸びる。仮に1割）
        for (String key : new String[]{"pmax", "patk", "parmor"}) {
            nums.computeIfPresent(key, (k, v) -> v * 1.1);
        }
        nums.put("php", nums.getOrDefault("pmax", 20.0));
    }

    private static void bump(Map<String, Double> nums, String key, Race from, Race to, Holder<Attribute> holder) {
        double d = to.attributes().getOrDefault(holder, 0.0) - from.attributes().getOrDefault(holder, 0.0);
        if (Math.abs(d) > 1e-6 && nums.containsKey(key)) {
            nums.put(key, Math.max(key.equals("pspeed") ? 0.01 : key.equals("pscale") ? 0.2 : 0, nums.get(key) + d));
        }
    }

    private static String formName(String id) {
        ResourceLocation rl = ResourceLocation.parse(id);
        return Component.translatableWithFallback("race." + rl.getNamespace() + "." + rl.getPath(), rl.getPath()).getString();
    }

    /** 乗っ取っているプレイヤーの体（亡骸を含む）の、種族と姿。亡霊自身の種族とは別に持つ */
    public static Optional<Race> borrowedRace(LivingEntity entity) {
        EvoBody body = Evo.body(entity);
        String id = body.meta("prace");
        if (id.isEmpty() || body.meta("pk").isEmpty()) {
            return Optional.empty();
        }
        return entity.registryAccess().registry(RenatusRegistries.RACE).flatMap(r -> r.getOptional(ResourceLocation.parse(id)));
    }

    private static Holder<Attribute> resistanceHolder(ResistanceType type) {
        return BuiltInRegistries.ATTRIBUTE.wrapAsHolder(RenatusAttributes.RESISTANCES.get(type).get());
    }

    /** 体の力を、プレイヤーの値として当てる（もとの値との差を足す）。毎秒、種族の動く値のあとに呼ぶ */
    public static void applyBody(ServerPlayer player) {
        EvoBody body = Evo.body(player);
        if (body.meta("pk").isEmpty()) {
            return;
        }
        set(player, Attributes.ATTACK_DAMAGE, body.num("patk"));
        set(player, Attributes.ARMOR, body.num("parmor"));
        set(player, Attributes.ARMOR_TOUGHNESS, body.num("ptough"));
        set(player, Attributes.MOVEMENT_SPEED, body.num("pspeed"));
        set(player, Attributes.SCALE, body.num("pscale"));
        if (body.nums().containsKey("pmana")) {
            set(player, RenatusAttributes.MAX_MANA, body.num("pmana"));
        }
        for (ResistanceType type : ResistanceType.values()) {
            if (!ownResistance(type)) {
                set(player, resistanceHolder(type), body.num("pres_" + type.name().toLowerCase()));
            }
        }
        sendBodyStats(player, body);
    }

    /** 本人のステータス画面に、乗っ取っている体の中身を送る（毎秒。小さいので軽い） */
    private static void sendBodyStats(ServerPlayer player, EvoBody body) {
        CompoundTag tag = new CompoundTag();
        tag.putString("label", body.meta("plabel"));
        tag.putString("kind", body.meta("pk"));
        tag.putString("prace", body.meta("prace"));
        tag.putBoolean("forced", body.num("pforced") > 0);
        CompoundTag nums = new CompoundTag();
        body.nums().forEach((k, v) -> {
            if (k.startsWith("p")) {
                nums.putDouble(k, v);
            }
        });
        tag.put("nums", nums);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new io.github.seel110.network.PossessionPayloads.BodyStats(tag));
    }

    private static void set(ServerPlayer player, Holder<Attribute> holder, double target) {
        AttributeInstance inst = player.getAttribute(holder);
        if (inst == null) {
            return;
        }
        inst.removeModifier(MODIFIER);
        double diff = target - inst.getValue();
        if (Math.abs(diff) > 1e-6) {
            inst.addTransientModifier(new AttributeModifier(MODIFIER, diff, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    private static void clearBody(ServerPlayer player) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new io.github.seel110.network.PossessionPayloads.BodyStats(new CompoundTag()));
        for (Holder<Attribute> h : new Holder[]{Attributes.ATTACK_DAMAGE, Attributes.ARMOR, Attributes.ARMOR_TOUGHNESS,
                Attributes.MOVEMENT_SPEED, Attributes.SCALE, RenatusAttributes.MAX_MANA}) {
            AttributeInstance inst = player.getAttribute(h);
            if (inst != null) {
                inst.removeModifier(MODIFIER);
            }
        }
        for (ResistanceType type : ResistanceType.values()) {
            AttributeInstance inst = player.getAttribute(resistanceHolder(type));
            if (inst != null) {
                inst.removeModifier(MODIFIER);
            }
        }
    }

    // ===== ダメージ =====

    /** 乗っ取っているあいだ：亡霊の「物理が効かない」は使わない（体が受ける） */
    static boolean redirect(ServerPlayer player, DamageSource source, float amount) {
        return false;
    }

    /** 防具などを通ったあとのダメージを、体の耐久と本体に振り分ける */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !possessing(player)) {
            return;
        }
        DamageSource source = event.getSource();
        if (source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY) && source.getEntity() == null) {
            return; // /kill や奈落は本体へ
        }
        float amount = event.getNewDamage();
        var parts = DamageCalculator.profileOf(player, source).components().keySet();
        float toSoul;
        if (parts.contains(ResistanceType.SPIRIT) || parts.contains(ResistanceType.SOUL)) {
            toSoul = amount;
        } else if (parts.contains(ResistanceType.HOLY)) {
            toSoul = amount * 0.5f;
        } else {
            toSoul = 0;
        }
        float toBody = amount - toSoul;
        event.setNewDamage(toSoul);
        if (toBody <= 0) {
            return;
        }
        double hp = Evo.body(player).num("php") - toBody;
        Evo.update(player, b -> b.withNum("php", Math.max(0, hp)));
        if (hp <= 0) {
            release(player, "体が壊れて、魂が外に出た", true);
        } else {
            sendBody(player);
        }
    }

    // =====================================================================
    // 毎秒・毎tick
    // =====================================================================

    static void everyTick(ServerPlayer player) {
        // 前の作りの名残（体が後ろをついて回る）を片づける
        String legacy = Evo.body(player).meta("host");
        if (!legacy.isEmpty()) {
            Entity e = player.serverLevel().getEntity(UUID.fromString(legacy));
            if (e instanceof Mob mob) {
                mob.getPersistentData().remove(LEGACY_HOST_TAG);
                mob.setNoAi(false);
            }
            Evo.update(player, b -> b.withMeta("host", ""));
        }
    }

    /** 毎秒：取り憑きの猶予、体の耐久の表示、瀕死になったら体を手放す */
    static void everySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods) {
        EvoBody body = Evo.body(player);
        long now = player.serverLevel().getGameTime();
        String pending = body.meta("possess_target");
        if (!pending.isEmpty()) {
            tickContest(player, body, now);
        }
        if (!body.meta("pk").isEmpty()) {
            if (Downed.isDowned(player) || !player.isAlive()) {
                release(player, "魂が弱り、体を手放した", false);
                return;
            }
            sendBody(player);
        }
    }

    private static void tickContest(ServerPlayer player, EvoBody body, long now) {
        String kind = body.meta("possess_kind");
        UUID id = UUID.fromString(body.meta("possess_target"));
        double from = body.num("possess_from");
        double at = body.num("possess_at");
        float progress = (float) Math.min(1, (now - from) / Math.max(1, at - from));
        if (kind.equals("player")) {
            ServerPlayer victim = player.server.getPlayerList().getPlayer(id);
            if (victim == null || !victim.isAlive() || victim.level() != player.level() || victim.distanceToSqr(player) > 64
                    || Downed.isDowned(victim) || victimDefense(victim) > reach(player)) {
                cancelContest(player, "取り憑きがほどけた");
                return;
            }
            PacketDistributor.sendToPlayer(victim, new PossessionPayloads.Body(0, 0, "", progress, true));
            PacketDistributor.sendToPlayer(player, new PossessionPayloads.Body(0, 0, "", progress, false));
            player.serverLevel().sendParticles(ParticleTypes.SOUL, victim.getX(), victim.getY() + 1, victim.getZ(), 3, 0.3, 0.5, 0.3, 0.01);
            if (now >= at) {
                winContest(player, victim);
            }
            return;
        }
        Entity e = player.serverLevel().getEntity(id);
        if (!(e instanceof Mob mob) || !mob.isAlive() || mob.distanceToSqr(player) > 64) {
            cancelContest(player, "取り憑きがほどけた");
            return;
        }
        PacketDistributor.sendToPlayer(player, new PossessionPayloads.Body(0, 0, "", progress, false));
        if (now >= at) {
            takeMob(player, mob, "mob");
        } else {
            player.serverLevel().sendParticles(ParticleTypes.SOUL, mob.getX(), mob.getY() + 1, mob.getZ(), 3, 0.3, 0.5, 0.3, 0.01);
        }
    }

    private static void sendBody(ServerPlayer player) {
        EvoBody body = Evo.body(player);
        PacketDistributor.sendToPlayer(player, new PossessionPayloads.Body((float) body.num("php"), (float) body.num("pmax"),
                body.meta("plabel"), 0, false));
    }

    // ===== 見た目の同期 =====

    /** target が null なら、見ている人みんなと本人へ。そうでなければ target だけへ */
    private static void syncMorph(ServerPlayer player, ServerPlayer target) {
        EvoBody body = Evo.body(player);
        CompoundTag nbt = new CompoundTag();
        if (!body.meta("pnbt").isEmpty()) {
            try {
                nbt = TagParser.parseTag(body.meta("pnbt"));
            } catch (Exception ignored) {
                // 見た目だけなので、読めなければ空のまま
            }
        }
        var payload = new PossessionPayloads.Morph(player.getId(), body.meta("pk").isEmpty() ? "" : body.meta("ptype"), nbt,
                body.meta("pprof"), body.meta("pname"));
        if (target == null) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, payload);
        } else {
            PacketDistributor.sendToPlayer(target, payload);
        }
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer target && event.getEntity() instanceof ServerPlayer watcher && possessing(target)) {
            syncMorph(target, watcher);
        }
    }

    /** ログアウト・ワールドの移動：体を手放して、元に戻しておく（なくならないように） */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (possessing(player)) {
                release(player, "", false);
            }
            if (!Evo.body(player).meta("possess_target").isEmpty()) {
                cancelContest(player, "");
            }
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            // サーバーが止まって手放せなかったときのために
            if (possessing(player)) {
                release(player, "体を手放した", false);
            }
            if (!Evo.body(player).meta("possess_target").isEmpty()) {
                Evo.update(player, b -> b.withMeta("possess_target", "").withMeta("possess_kind", ""));
            }
        }
    }

    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (possessing(player)) {
                release(player, "世界を渡り、体を手放した", false);
            }
            if (!Evo.body(player).meta("possess_target").isEmpty()) {
                cancelContest(player, "");
            }
        }
    }

    // =====================================================================
    // とどめの亡骸（奪う道）
    // =====================================================================

    static void onKill(ServerPlayer killer, Race race, LivingEntity victim) {
        if (!race.has("kill_corpse") || !(victim instanceof Mob dead) || dead.getType().is(Tags.EntityTypes.BOSSES)
                || dead.getPersistentData().contains(CORPSE_TAG)) {
            return;
        }
        ServerLevel level = killer.serverLevel();
        Entity copy = dead.getType().create(level);
        if (!(copy instanceof Mob corpse)) {
            return;
        }
        corpse.moveTo(dead.getX(), dead.getY(), dead.getZ(), dead.getYRot(), 0);
        corpse.setNoAi(true);
        corpse.setSilent(true);
        corpse.getPersistentData().putUUID(CORPSE_TAG, killer.getUUID());
        corpse.getPersistentData().putLong(CORPSE_UNTIL, level.getGameTime() + 200);
        corpse.setCustomName(Component.literal("亡骸").withStyle(ChatFormatting.DARK_GRAY));
        corpse.addEffect(new MobEffectInstance(MobEffects.GLOWING, 200, 0, true, false));
        // とどめの亡骸は落とし物を持たない（増えないように）
        corpse.getPersistentData().putBoolean("renatus_no_loot", true);
        level.addFreshEntity(corpse);
    }

    static boolean isCorpseOf(Entity e, ServerPlayer player) {
        return e.getPersistentData().hasUUID(CORPSE_TAG) && e.getPersistentData().getUUID(CORPSE_TAG).equals(player.getUUID());
    }

    /** 亡骸は10秒で消える（RaceMechanics の毎tickのモブ処理から呼ぶ） */
    static void tickCorpse(Mob mob) {
        if (mob.getPersistentData().hasUUID(CORPSE_TAG) && mob.level().getGameTime() > mob.getPersistentData().getLong(CORPSE_UNTIL)) {
            mob.discard();
        }
    }

    /** 前の作りで乗っ取られていた体：印が残っていたら外して元に戻す */
    static void tickHost(Mob mob) {
        if (mob.getPersistentData().hasUUID(LEGACY_HOST_TAG)) {
            mob.getPersistentData().remove(LEGACY_HOST_TAG);
            mob.setNoAi(false);
        }
    }

    /** とどめの亡骸の落とし物：なし（乗っ取って壊れた体は、宿ったあとの体として落とす） */
    @SubscribeEvent
    public static void onDrops(net.neoforged.neoforge.event.entity.living.LivingDropsEvent event) {
        if (event.getEntity().getPersistentData().getBoolean("renatus_no_loot")
                && event.getEntity().getPersistentData().contains(CORPSE_TAG)) {
            event.setCanceled(true);
        }
    }

    /** この亡骸に、今だれかが宿っているか */
    public static boolean heldBy(ServerLevel level, UUID remains) {
        String id = remains.toString();
        return level.getServer().getPlayerList().getPlayers().stream()
                .anyMatch(p -> Evo.body(p).meta("pk").equals("remains") && Evo.body(p).meta("premains").equals(id));
    }
}
