package io.github.seel110.spirit;

import io.github.seel110.combat.Targets;
import io.github.seel110.network.HunterPayloads;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import io.github.seel110.tree.Perks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 精霊術師（戦闘職）の技能（design/renatus-spiritist.md）。数値はたたき台。
 * 根本は精霊の声。召喚（右上）・契約（右下）・交感（左上）・憑依（左下）の4列。
 * 場の力は Fields、精霊は Spirit、契約は SpiritPacts、毎秒の働きは SpiritEvents。
 */
public final class SpiritSkills {

    /** 憑依：人 → (種類, いつまで) */
    record Possession(FieldKind kind, long until) {
    }

    static final Map<UUID, Possession> POSSESSED = new HashMap<>();
    /** 場を呼ぶで選んでいる種類 */
    static final Map<UUID, FieldKind> CALL_CHOICE = new HashMap<>();
    /** 精霊化の確かめ（もう一度押すまで） */
    static final Map<UUID, Long> FUSE_CONFIRM = new HashMap<>();

    private SpiritSkills() {
    }

    public static void init() {
    }

    static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal(text), true);
    }

    public static FieldKind possessed(ServerPlayer player) {
        Possession p = POSSESSED.get(player.getUUID());
        if (p == null) {
            return null;
        }
        if (player.serverLevel().getGameTime() > p.until()) {
            return null;
        }
        return p.kind();
    }

    /** 交感の術の強さ：場の濃さ・深い交感・憑依中の深い同調 */
    static double communion(ServerPlayer player, double strength) {
        double p = 0.5 + strength;
        if (Perks.spirit(player, "deep_communion")) {
            p *= 1.3;
        }
        if (possessed(player) != null && Perks.spirit(player, "deep_sync")) {
            p *= 1.3;
        }
        // ハイエルフの道：精霊術師の場の力を、さらに多く借りられる
        p *= io.github.seel110.race.RaceMechanics.param(player, "spirit_mult", 1.0);
        return p * Skill.magicPower(player);
    }

    static void burst(ServerLevel level, FieldKind kind, Vec3 at, int count, double spread) {
        level.sendParticles(kind.particle(), at.x, at.y, at.z, count, spread, spread, spread, 0.05);
    }

    /** 見ている相手（あいだに壁があれば届かない） */
    static LivingEntity aimed(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        var hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(range)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double reach = hit.getType() == HitResult.Type.MISS ? range : hit.getLocation().distanceTo(eye);
        return looked(player, reach, e -> !(e instanceof Spirit));
    }

    /** 視線の先でいちばん近い、条件に合う生き物 */
    static LivingEntity looked(ServerPlayer player, double range, java.util.function.Predicate<LivingEntity> filter) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(range));
        net.minecraft.world.phys.AABB search = player.getBoundingBox().expandTowards(player.getLookAngle().scale(range)).inflate(1.0);
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity entity : player.serverLevel().getEntitiesOfClass(LivingEntity.class, search,
                e -> e != player && e.isAlive() && !(e instanceof Spirit sp && sp.isFaded()) && filter.test(e))) {
            var hit = entity.getBoundingBox().inflate(0.3).clip(eye, end);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < bestDistance) {
                best = entity;
                bestDistance = eye.distanceToSqr(hit.get());
            }
        }
        return best;
    }

    // =====================================================================
    // 根本
    // =====================================================================

    /** 精霊の声：場の力を少しだけ借りて、場に合った小さな術の弾を放つ（16ブロック、3＋4×濃さ） */
    public static final Skill SPIRIT_VOICE = Skills.registerSkill(new Skill(Skills.id("spirit_voice"), 2, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.05, 0.04)) {
                return false;
            }
            ServerLevel level = player.serverLevel();
            Vec3 eye = player.getEyePosition();
            Vec3 look = player.getLookAngle();
            LivingEntity target = aimed(player, 16);
            double len = target != null ? target.distanceTo(player) : 16;
            for (double d = 1; d < len; d += 0.7) {
                Vec3 p = eye.add(look.scale(d));
                level.sendParticles(r.main().particle(), p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0);
            }
            if (target != null) {
                target.invulnerableTime = 0;
                target.hurt(r.main().element.damage(player, null), (float) ((3 + 4 * r.strength()) * Skill.magicPower(player)));
                burst(level, r.main(), target.position().add(0, target.getBbHeight() / 2, 0), 8, 0.2);
            }
            level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.4f);
            return true;
        }
    }.magical());

    // =====================================================================
    // 召喚
    // =====================================================================

    static int maxSummons(ServerPlayer player) {
        return 1 + (Perks.spirit(player, "spirit_count") ? 1 : 0);
    }

    static List<Spirit> summoned(ServerPlayer player) {
        return player.serverLevel().getEntitiesOfClass(Spirit.class, player.getBoundingBox().inflate(64),
                s -> s.counted && player.getUUID().equals(s.getOwnerUUID()));
    }

    static List<Spirit> mine(ServerPlayer player) {
        return player.serverLevel().getEntitiesOfClass(Spirit.class, player.getBoundingBox().inflate(64),
                s -> player.getUUID().equals(s.getOwnerUUID()) && !s.isFaded());
    }

    /** 濃い場：場が濃いほど呼んだ精霊が強い */
    static float density(ServerPlayer player, double strength) {
        return Perks.spirit(player, "dense_field") ? (float) (0.6 + strength) : 1f;
    }

    static Spirit summon(ServerPlayer player, FieldKind kind, int ticks, float dmg, float hp, float size, boolean great) {
        Spirit s = new Spirit(SpiritItems.SPIRIT.get(), player.serverLevel());
        Vec3 at = player.position().add(player.getRandom().nextGaussian() * 0.8, 1.5, player.getRandom().nextGaussian() * 0.8);
        s.moveTo(at.x, at.y, at.z, player.getYRot(), 0);
        s.setupSummon(player, kind, ticks, dmg, hp, size, great);
        player.serverLevel().addFreshEntity(s);
        SpiritFx.flourish(player.serverLevel(), kind, at, 0.4 * size, 14);
        return s;
    }

    /** 精霊招き：その場の小精霊を1体（30秒、場の読みで45秒）。同時に1体（精霊の数で2体） */
    public static final Skill SUMMON = Skills.registerSkill(new Skill(Skills.id("summon_spirit"), 4, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (summoned(player).size() >= maxSummons(player)) {
                say(player, "これ以上は呼べない（" + maxSummons(player) + "体まで）");
                return false;
            }
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.2, 0.15)) {
                return false;
            }
            int ticks = Perks.spirit(player, "field_reading") ? 900 : 600;
            Spirit s = summon(player, r.main(), ticks, 3 * density(player, r.strength()), 10, 1f, false);
            s.counted = true;
            say(player, r.main().label + "の小精霊を呼んだ");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ALLAY_AMBIENT_WITHOUT_ITEM, SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    }.magical());

    /** 使役：見ている敵を攻めさせる／見ている場所を守らせる／しゃがんで使うとついてこさせる */
    public static final Skill COMMAND = Skills.registerSkill(new Skill(Skills.id("command_spirits"), 0, 10, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            List<Spirit> list = mine(player);
            if (list.isEmpty()) {
                say(player, "呼んでいる精霊がいない");
                return false;
            }
            if (player.isShiftKeyDown()) {
                list.forEach(s -> {
                    s.mode = Spirit.Mode.FOLLOW;
                    s.commandTarget = null;
                });
                say(player, "精霊たちに「ついてこい」");
                return true;
            }
            LivingEntity target = aimed(player, 24);
            if (target != null && Targets.isEnemy(player, target)) {
                list.forEach(s -> {
                    s.mode = Spirit.Mode.ATTACK;
                    s.commandTarget = target.getUUID();
                });
                say(player, "精霊たちに「あの敵を攻めろ」");
                PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(target.getId(), ChatFormatting.AQUA.getId(), 40));
                return true;
            }
            Vec3 eye = player.getEyePosition();
            var hit = player.level().clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(24)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.BLOCK) {
                BlockPos pos = hit.getBlockPos().above();
                list.forEach(s -> {
                    s.mode = Spirit.Mode.GUARD;
                    s.guardPos = pos;
                    s.commandTarget = null;
                });
                say(player, "精霊たちに「ここを守れ」");
                return true;
            }
            say(player, "敵か場所を見て使う（しゃがむと「ついてこい」）");
            return false;
        }
    });

    /** 群れ招き：場の力を一気に使って、小精霊を何体も（3＋濃さ×3体、15秒。数の上限に数えない） */
    public static final Skill SWARM = Skills.registerSkill(new Skill(Skills.id("swarm_summon"), 6, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.5, 1.0)) {
                return false;
            }
            int n = 3 + (int) Math.floor(r.strength() * 3);
            for (int i = 0; i < n; i++) {
                summon(player, r.main(), 300, 2.5f * density(player, r.strength()), 6, 0.8f, false);
            }
            SpiritFx.summonPillar(player.serverLevel(), r.main(), player.position(), 3, 3);
            say(player, r.main().label + "の小精霊が" + n + "体集まってきた");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ALLAY_AMBIENT_WITH_ITEM, SoundSource.PLAYERS, 1.2f, 0.9f);
            return true;
        }
    }.magical());

    /** 大精霊の降臨：周りの場の力をすべて使い、その場の主を呼ぶ（40秒、体力40、周り3ブロックに10） */
    public static final Skill GREAT_SPIRIT = Skills.registerSkill(new Skill(Skills.id("great_spirit"), 10, 12000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.6, 1.0)) {
                return false;
            }
            Spirit s = summon(player, r.main(), 800, 10 * density(player, r.strength()), 40, 2.5f, true);
            s.setCustomName(Component.literal(r.main().label + "の大精霊"));
            s.setCustomNameVisible(true);
            SpiritFx.summonPillar(player.serverLevel(), r.main(), s.position().add(0, -1.5, 0), 3, 9);
            SpiritFx.flourish(player.serverLevel(), r.main(), s.position(), 1.5, 60);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.5f, 0.6f);
            return true;
        }
    }.magical());

    // =====================================================================
    // 交感
    // =====================================================================

    /** 種類ごとの呼応の術 */
    static void resonate(ServerPlayer player, FieldKind kind, LivingEntity target, double power) {
        ServerLevel level = player.serverLevel();
        float dmg = (float) (4 * power);
        Vec3 at = target.position();
        switch (kind) {
            case WOOD -> { // 蔦が絡みつく
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 3));
                dmg *= 0.75f;
            }
            case WATER -> { // 水流が押し流す
                Vec3 d = at.subtract(player.position()).multiply(1, 0, 1).normalize();
                target.knockback(1.2 * power, -d.x, -d.z);
            }
            case WIND -> { // 突風
                target.push(0, 0.6 * power, 0);
                target.hurtMarked = true;
            }
            case EARTH -> { // 岩が突き上がる
                target.push(0, 0.4, 0);
                target.hurtMarked = true;
                dmg *= 1.25f;
                level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(net.minecraft.core.particles.ParticleTypes.BLOCK,
                        net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()), at.x, at.y, at.z, 30, 0.4, 0.2, 0.4, 0.1);
            }
            case FIRE -> target.igniteForSeconds(5);
        }
        target.invulnerableTime = 0;
        target.hurt(kind.element.damage(player, null), dmg);
        SpiritFx.stream(level, kind, player.getEyePosition().add(0, -0.3, 0), at.add(0, target.getBbHeight() / 2, 0));
        SpiritFx.flourish(level, kind, at.add(0, target.getBbHeight() / 2, 0), Math.max(0.5, target.getBbWidth()), 24);
        SpiritFx.ring(level, kind, at, Math.max(0.8, target.getBbWidth()), 0);
    }

    /** 呼応：その場の力で術を放つ（見ている相手・16ブロック、4×(0.5＋濃さ)） */
    public static final Skill RESONANCE = Skills.registerSkill(new Skill(Skills.id("resonance"), 3, 40, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            LivingEntity target = aimed(player, 16);
            if (target == null) {
                say(player, "相手を見て使う");
                return false;
            }
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.15, 0.1)) {
                return false;
            }
            resonate(player, r.main(), target, communion(player, r.strength()));
            if (Perks.spirit(player, "threshold") && r.secondStrength() >= 0.3) {
                resonate(player, r.second(), target, communion(player, r.secondStrength()) * 0.5);
            }
            player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.PLAYERS, 0.8f, 1.3f);
            return true;
        }
    }.magical());

    static void bless(ServerPlayer player, FieldKind kind, double power) {
        int ticks = (int) (160 * Math.min(1.6, power));
        for (LivingEntity ally : Targets.alliesAround(player, player.position(), 8)) {
            if (ally instanceof Spirit) {
                continue;
            }
            switch (kind) {
                case WOOD -> ally.addEffect(new MobEffectInstance(MobEffects.REGENERATION, ticks / 2, power >= 1.2 ? 1 : 0));
                case WATER -> {
                    for (var e : List.copyOf(ally.getActiveEffects())) {
                        if (e.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL) {
                            ally.removeEffect(e.getEffect());
                        }
                    }
                    ally.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 60, 0));
                }
                case WIND -> ally.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, ticks, 1));
                case EARTH -> ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, ticks, 0));
                case FIRE -> {
                    ally.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, ticks, 0));
                    ally.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, ticks, 0));
                }
            }
            SpiritFx.flourish(player.serverLevel(), kind, ally.position().add(0, 1, 0), 0.5, 10);
            SpiritFx.stream(player.serverLevel(), kind, player.position().add(0, 1, 0), ally.position().add(0, 1, 0));
        }
        // 恵みの届く範囲（8ブロック）を地面に
        ServerLevel level = player.serverLevel();
        Vec3 c = player.position();
        SpiritFx.ring(level, kind, c, 8, 0);
        SpiritFx.flourish(level, kind, c.add(0, 0.5, 0), 2.5, 30);
        Scheduler.later(6, () -> SpiritFx.ring(level, kind, c, 8, 0.3));
        Scheduler.later(12, () -> SpiritFx.ring(level, kind, c, 8, 0.6));
    }

    /** 恵み：その場の力で仲間（8ブロック）を癒し、守る */
    public static final Skill BLESSING = Skills.registerSkill(new Skill(Skills.id("field_blessing"), 4, 300, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.2, 0.15)) {
                return false;
            }
            bless(player, r.main(), communion(player, r.strength()));
            if (Perks.spirit(player, "threshold") && r.secondStrength() >= 0.3) {
                bless(player, r.second(), communion(player, r.secondStrength()) * 0.5);
            }
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1f, 1.2f);
            return true;
        }
    }.magical());

    /** 場を呼ぶ：しゃがんで使うと種類を選ぶ。普通に使うと60秒、自分の周りをその場にする（濃さ0.8） */
    public static final Skill CALL_FIELD = Skills.registerSkill(new Skill(Skills.id("call_field"), 5, 3600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            FieldKind choice = CALL_CHOICE.getOrDefault(player.getUUID(), FieldKind.WOOD);
            if (player.isShiftKeyDown()) {
                choice = choice.next();
                CALL_CHOICE.put(player.getUUID(), choice);
                say(player, "場を呼ぶ：" + choice.label + "の場を選んだ");
                return false;
            }
            Fields.call(player, choice, 1200);
            ServerLevel level = player.serverLevel();
            FieldKind kind = choice;
            SpiritFx.summonPillar(level, kind, player.position(), 4, 5);
            long until = level.getGameTime() + 1200;
            Scheduler.every(() -> {
                if (!player.isAlive() || player.isRemoved() || player.serverLevel() != level || level.getGameTime() > until
                        || Fields.called(player) != kind) {
                    return false;
                }
                long t = level.getGameTime();
                if (t % 10 == 0) {
                    // 呼んだ場は自分の周り（4ブロック）。ふちを地面に見せ、中に場の粒を漂わせる
                    SpiritFx.ring(level, kind, player.position(), 4, t * 0.02);
                    level.sendParticles(kind.particle(), player.getX(), player.getY() + 0.8, player.getZ(), 4, 2.5, 0.8, 2.5, 0.01);
                    level.sendParticles(SpiritFx.accent(kind), player.getX(), player.getY() + 1.5, player.getZ(), 2, 2.5, 0.8, 2.5, 0);
                }
                return true;
            });
            say(player, "周りが" + choice.label + "の場になった（60秒）");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1f, 1.4f);
            return true;
        }
    }.magical());

    /** 天変：周りの場の力をすべて解き放つ（半径8、1秒ごとに4回、5×(0.5＋濃さ)）。見た目は粒子だけ */
    public static final Skill CATACLYSM = Skills.registerSkill(new Skill(Skills.id("cataclysm"), 12, 12000, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Fields.Reading r = Fields.read(player);
            if (!Fields.draw(player, 0.5, 1.0)) {
                return false;
            }
            FieldKind kind = r.main();
            double power = communion(player, r.strength());
            Vec3 center = player.position();
            ServerLevel level = player.serverLevel();
            // 続くあいだ、範囲（半径8）のふちをずっと見せる
            long until = level.getGameTime() + 80;
            Scheduler.every(() -> {
                long t = level.getGameTime();
                if (t > until) {
                    return false;
                }
                if (t % 5 == 0) {
                    SpiritFx.ring(level, kind, center, 8, t * 0.05);
                }
                return true;
            });
            for (int i = 0; i < 4; i++) {
                int pulse = i;
                Scheduler.later(i * 20, () -> {
                    if (!player.isAlive()) {
                        return;
                    }
                    cataclysmPulse(player, level, kind, center, power, pulse);
                });
            }
            level.playSound(null, player.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, 1.5f, 0.5f);
            return true;
        }
    }.magical());

    static void cataclysmPulse(ServerPlayer player, ServerLevel level, FieldKind kind, Vec3 center, double power, int pulse) {
        SpiritFx.cataclysm(level, kind, center, 8, pulse);
        for (LivingEntity e : Targets.enemiesAround(player, center, 8)) {
            if (e instanceof Spirit) {
                continue;
            }
            e.invulnerableTime = 0;
            e.hurt(kind.element.damage(player, null), (float) (5 * power));
            Vec3 d = e.position().subtract(center).multiply(1, 0, 1);
            Vec3 n = d.lengthSqr() < 1.0E-4 ? Vec3.ZERO : d.normalize();
            switch (kind) {
                case WOOD -> e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 4));
                case WATER -> e.push(n.x * 1.2, 0.2, n.z * 1.2);
                case WIND -> e.push(-n.x * 0.4, 0.5, -n.z * 0.4);
                case EARTH -> e.push(0, 0.5, 0);
                case FIRE -> e.igniteForSeconds(4);
            }
            e.hurtMarked = true;
        }
    }

    // =====================================================================
    // 契約
    // =====================================================================

    static Spirit lookedSpirit(ServerPlayer player, boolean pact) {
        return (Spirit) looked(player, 16, e -> e instanceof Spirit s && player.getUUID().equals(s.getOwnerUUID()) && (s.slot >= 0) == pact);
    }

    /** 契約：呼んだ精霊一体と契約して、相棒にする（名札で呼び名を変えられる） */
    public static final Skill PACT = Skills.registerSkill(new Skill(Skills.id("pact"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Spirit s = lookedSpirit(player, false);
            if (s == null || s.great) {
                say(player, "契約する小精霊を見て使う");
                return false;
            }
            int slot = SpiritPacts.add(player, s.kind());
            if (slot < 0) {
                say(player, "これ以上は契約できない（" + SpiritPacts.maxPacts(player) + "体まで）");
                return false;
            }
            s.counted = false;
            s.setupPact(player, slot, SpiritPacts.pacts(player).get(slot));
            SpiritPacts.bind(player, slot, s);
            burst(player.serverLevel(), s.kind(), s.position(), 30, 0.5);
            say(player, s.kind().label + "の精と契約した。名札で呼び名をつけられる");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 1.5f);
            return true;
        }
    });

    /** 精霊の宿り：契約した精霊を身に刻んだ印の中へしまう／呼び出す */
    public static final Skill DWELLING = Skills.registerSkill(new Skill(Skills.id("dwelling"), 0, 20, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            var list = SpiritPacts.pacts(player);
            if (list.isEmpty()) {
                say(player, "契約した精霊がいない");
                return false;
            }
            boolean anyOut = list.stream().anyMatch(SpiritPacts.Pact::out);
            List<SpiritPacts.Pact> next = new ArrayList<>();
            for (var p : list) {
                next.add(p.withOut(!anyOut));
            }
            SpiritPacts.set(player, next);
            SpiritPacts.keep(player);
            say(player, anyOut ? "精霊を印の中へしまった" : "精霊を呼び出した");
            return true;
        }
    });

    /** 精霊の技：契約した精霊に、その精霊だけの大技を出させる（相手の周り3ブロックに、精霊の攻撃×3） */
    public static final Skill SPIRIT_ART = Skills.registerSkill(new Skill(Skills.id("spirit_art"), 5, 400, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            List<Spirit> pacts = SpiritPacts.activeAll(player);
            pacts.removeIf(Spirit::isFaded);
            if (pacts.isEmpty()) {
                say(player, "契約した精霊が出ていない");
                return false;
            }
            LivingEntity target = aimed(player, 24);
            if (target == null || !Targets.isEnemy(player, target)) {
                say(player, "相手を見て使う");
                return false;
            }
            ServerLevel level = player.serverLevel();
            for (Spirit s : pacts) {
                s.teleportTo(target.getX(), target.getY() + target.getBbHeight() + 0.5, target.getZ());
                for (LivingEntity e : Targets.enemiesAround(player, target.position(), 3)) {
                    if (e instanceof Spirit) {
                        continue;
                    }
                    s.strike(player, e, s.damage * 3);
                    resonateExtra(s.kind(), e);
                }
                burst(level, s.kind(), target.position().add(0, 1, 0), 60, 1.2);
            }
            level.playSound(null, target.blockPosition(), SoundEvents.ILLUSIONER_CAST_SPELL, SoundSource.PLAYERS, 1.2f, 0.8f);
            return true;
        }
    }.magical());

    static void resonateExtra(FieldKind kind, LivingEntity e) {
        switch (kind) {
            case WOOD -> e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 4));
            case WATER -> e.push(0, 0.3, 0);
            case WIND -> e.push(0, 0.9, 0);
            case EARTH -> e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 1));
            case FIRE -> e.igniteForSeconds(6);
        }
        e.hurtMarked = true;
    }

    /** 昇華：育ちきった（Lv10）契約精霊を、上位の精霊へ昇らせる */
    public static final Skill ASCENSION = Skills.registerSkill(new Skill(Skills.id("ascension"), 0, 100, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            Spirit s = lookedSpirit(player, true);
            if (s == null) {
                say(player, "昇らせる契約精霊を見て使う");
                return false;
            }
            var pact = SpiritPacts.pacts(player).get(s.slot);
            if (pact.ascended()) {
                say(player, "もう昇っている");
                return false;
            }
            if (pact.level() < SpiritPacts.MAX_LEVEL) {
                say(player, "まだ育ちきっていない（Lv" + pact.level() + " / " + SpiritPacts.MAX_LEVEL + "）");
                return false;
            }
            SpiritPacts.update(player, s.slot, SpiritPacts.Pact::ascend);
            s.refreshPact(player, SpiritPacts.pacts(player).get(s.slot));
            s.heal(s.getMaxHealth());
            burst(player.serverLevel(), s.kind(), s.position(), 120, 1.5);
            player.serverLevel().playSound(null, s.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 1f, 1.2f);
            player.sendSystemMessage(Component.literal(pact.name() + "が上位の精霊へ昇った").withStyle(ChatFormatting.GOLD));
            return true;
        }
    });

    // =====================================================================
    // 憑依
    // =====================================================================

    /** 憑依の種類：契約の宿りがあれば契約精霊（いちばん育った子）、なければその場 */
    static FieldKind possessionKind(ServerPlayer player) {
        if (Perks.spirit(player, "pact_possession")) {
            var list = SpiritPacts.pacts(player);
            int fused = SpiritPacts.fusedSlot(player);
            SpiritPacts.Pact best = null;
            for (int i = 0; i < list.size(); i++) {
                if (i != fused && (best == null || list.get(i).level() > best.level())) {
                    best = list.get(i);
                }
            }
            if (best != null) {
                return best.fieldKind();
            }
        }
        return null;
    }

    /** 憑依：その場の精霊を30秒（馴染む体で60秒）、自分に宿す */
    public static final Skill POSSESS = Skills.registerSkill(new Skill(Skills.id("possess"), 3, 1200, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            FieldKind kind = possessionKind(player);
            if (kind == null) {
                Fields.Reading r = Fields.read(player);
                if (!Fields.draw(player, 0.2, 0.15)) {
                    return false;
                }
                kind = r.main();
            }
            int ticks = Perks.spirit(player, "attuned_body") ? 1200 : 600;
            POSSESSED.put(player.getUUID(), new Possession(kind, player.serverLevel().getGameTime() + ticks));
            SpiritFx.summonPillar(player.serverLevel(), kind, player.position(), 1.2, 3);
            say(player, kind.label + "の精霊を宿した（" + ticks / 20 + "秒）");
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ALLAY_ITEM_TAKEN, SoundSource.PLAYERS, 1f, 0.8f);
            return true;
        }
    }.magical());

    /** 霊撃：憑依しているあいだだけ。宿した精霊の力で打つ（5ブロック、7、種類のおまけ） */
    public static final Skill SPIRIT_STRIKE = Skills.registerSkill(new Skill(Skills.id("spirit_strike"), 2, 60, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            FieldKind kind = possessed(player);
            if (kind == null) {
                say(player, "憑依しているときだけ使える");
                return false;
            }
            LivingEntity target = aimed(player, 5);
            if (target == null) {
                say(player, "相手を見て使う");
                return false;
            }
            target.invulnerableTime = 0;
            target.hurt(kind.element.damage(player, null), (float) (7 * Skill.magicPower(player) * (Perks.spirit(player, "deep_sync") ? 1.3 : 1)));
            resonateExtra(kind, target);
            burst(player.serverLevel(), kind, target.position().add(0, 1, 0), 25, 0.4);
            player.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true);
            return true;
        }
    }.magical());

    /** 精霊の目：憑依しているあいだ、周り（24ブロック）の生き物を10秒、壁越しに見る（自分の画面だけ） */
    public static final Skill SPIRIT_EYES = Skills.registerSkill(new Skill(Skills.id("spirit_eyes"), 4, 600, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (possessed(player) == null) {
                say(player, "憑依しているときだけ使える");
                return false;
            }
            int n = 0;
            for (LivingEntity e : player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(24),
                    e -> e != player && !(e instanceof Spirit) && e.isAlive())) {
                PacketDistributor.sendToPlayer(player, new HunterPayloads.Highlight(e.getId(), ChatFormatting.GREEN.getId(), 200));
                n++;
            }
            say(player, "精霊の感覚で、周りの" + n + "体を感じ取った");
            return true;
        }
    }.magical());

    /** 精霊化：契約した精霊一体と一つになり、この人生が終わるまでその姿で過ごす（一つの人生に一度。もう一度押して決める） */
    public static final Skill SPIRITIZATION = Skills.registerSkill(new Skill(Skills.id("spiritization"), 0, 0, false) {
        @Override
        public boolean activate(ServerPlayer player) {
            if (SpiritPacts.fusedThisLife(player)) {
                say(player, "この人生では、もう精霊と一つになっている");
                return false;
            }
            var list = SpiritPacts.pacts(player);
            if (list.isEmpty()) {
                say(player, "契約した精霊がいない");
                return false;
            }
            Spirit looked = lookedSpirit(player, true);
            int slot = looked != null ? looked.slot : 0;
            long now = player.serverLevel().getGameTime();
            Long confirm = FUSE_CONFIRM.get(player.getUUID());
            if (confirm == null || now - confirm > 100) {
                FUSE_CONFIRM.put(player.getUUID(), now);
                player.sendSystemMessage(Component.literal("「" + list.get(slot).name() + "」と一つになる？ この人生が終わるまで解けない。5秒以内にもう一度使うと決まる")
                        .withStyle(ChatFormatting.LIGHT_PURPLE));
                return false;
            }
            FUSE_CONFIRM.remove(player.getUUID());
            SpiritPacts.fuse(player, slot);
            FieldKind kind = list.get(slot).fieldKind();
            burst(player.serverLevel(), kind, player.position().add(0, 1, 0), 150, 1.2);
            player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.END_PORTAL_SPAWN, SoundSource.PLAYERS, 0.7f, 1.6f);
            player.sendSystemMessage(Component.literal(list.get(slot).name() + "と一つになった。転生すると、また分かれて相棒に戻る").withStyle(ChatFormatting.GOLD));
            return true;
        }
    });

    static void forget(UUID id) {
        POSSESSED.remove(id);
        CALL_CHOICE.remove(id);
        FUSE_CONFIRM.remove(id);
    }
}
