package io.github.seel110.curse;

import io.github.seel110.resistance.ResistanceType;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.seel110.Renatus;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 呪印（呪詛師の呪いの共通の仕組み。design/renatus-curser.md）。
 * - 呪いは相手に「呪印」として残る。種類（kind）ごとに、重ねた数・強さ・切れる時刻・かけた人を持つ
 * - 神官の解呪・聖なるオーラ・神の息吹・聖水で消せる（{@link #dispel}・{@link #weaken}）
 * - 執着（tenacious）のある呪印は解かれにくい（解く強さに +2 の抵抗）
 * - 時間では消えない（解呪するまで残る。2026-12-27）。死ぬと消える（持ち越さない）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class CurseMarks {

    /** 呪印1種類ぶん */
    public record Mark(String kind, int stacks, int power, long expires, Optional<UUID> caster, boolean tenacious, int casterRank) {
        public static final Codec<Mark> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("kind").forGetter(Mark::kind),
                Codec.INT.fieldOf("stacks").forGetter(Mark::stacks),
                Codec.INT.fieldOf("power").forGetter(Mark::power),
                Codec.LONG.fieldOf("expires").forGetter(Mark::expires),
                UUIDUtil.CODEC.optionalFieldOf("caster").forGetter(Mark::caster),
                Codec.BOOL.optionalFieldOf("tenacious", false).forGetter(Mark::tenacious),
                Codec.INT.optionalFieldOf("caster_rank", -1).forGetter(Mark::casterRank)
        ).apply(i, Mark::new));

        /** 術者の格を持たない呪印（呪物など） */
        public Mark(String kind, int stacks, int power, long expires, Optional<UUID> caster, boolean tenacious) {
            this(kind, stacks, power, expires, caster, tenacious, -1);
        }

        /** 解くのに要る強さ */
        public int resistance() {
            return power + (tenacious ? 2 : 0);
        }
    }

    public static final Codec<List<Mark>> LIST_CODEC = Mark.CODEC.listOf();

    /** 時間で解ける縛り（それ以外の呪いは、解呪するまで残る） */
    static final java.util.Set<String> TIMED = java.util.Set.of(CurserSkills.BIND, CurserSkills.SILENCE, CurserSkills.SEAL, CurserSkills.PARALYSIS);

    private CurseMarks() {
    }

    public static List<Mark> marks(LivingEntity entity) {
        return entity.hasData(RenatusAttachments.CURSES) ? entity.getData(RenatusAttachments.CURSES) : List.of();
    }

    public static Optional<Mark> mark(LivingEntity entity, String kind) {
        return marks(entity).stream().filter(m -> m.kind().equals(kind)).findFirst();
    }

    /** 重なっている呪印の数（全部の種類） */
    public static int stacks(LivingEntity entity) {
        return marks(entity).stream().mapToInt(Mark::stacks).sum();
    }

    public static int stacks(LivingEntity entity, String kind) {
        return mark(entity, kind).map(Mark::stacks).orElse(0);
    }

    public static boolean isCursed(LivingEntity entity) {
        return !marks(entity).isEmpty();
    }

    static void set(LivingEntity entity, List<Mark> marks) {
        if (marks.isEmpty()) {
            entity.removeData(RenatusAttachments.CURSES);
        } else {
            entity.setData(RenatusAttachments.CURSES, List.copyOf(marks));
        }
        // 腐蝕の呪印が解けたら、削られていた最大HPを戻す
        CurserEvents.updateRot(entity);
    }

    /**
     * 呪印を刻む（重ねる）。同じ種類があれば重ねた数が増え、強さは高いほう、時間は延びる。
     * @return 刻んだあとの、その種類の重ねた数
     */
    public static int apply(LivingEntity target, String kind, LivingEntity caster, int power, int durationTicks, int maxStacks, boolean tenacious) {
        // 結界の防壁：外から中の相手に刻もうとした呪いも止まる
        if (caster != null && caster != target && io.github.seel110.artifice.Barriers.wallBlocks(target, caster)) {
            return 0;
        }
        // 騎士の揺るがぬ心：誓いを立てているあいだ、呪印を半分の確率で弾く
        if (caster != target && io.github.seel110.knight.KnightOaths.resistsCurse(target)) {
            return 0;
        }
        // 呪源の冠：向けられた呪いを喰らい、自分の呪いの強さに変える（2026-12-28）
        if (caster != null && caster != target && io.github.seel110.crown.LastCrowns.absorbCurse(target, power)) {
            return 0;
        }
        if (caster != target) {
            io.github.seel110.gift.GiftCounters.add(target, "curses_taken", 1);
        }
        // 呪詛師のボーナス：かけた呪いは長く、受ける呪いは短く（就いている間だけ）
        if (caster != target) {
            durationTicks = (int) Math.max(1, Math.round(durationTicks
                    * io.github.seel110.job.JobBonus.boost(caster, io.github.seel110.job.JobBonus.Bonus.CURSE_DURATION)
                    * io.github.seel110.job.JobBonus.reduce(target, io.github.seel110.job.JobBonus.Bonus.CURSE_RESIST)
                    * (io.github.seel110.gift.Gifts.has(target, "curseproof") ? 0.7 : 1.0)));
        }
        long now = target.level().getGameTime();
        int casterRank = caster == null || caster == target ? -1 : io.github.seel110.gift.Seethrough.rankOf(caster);
        int targetRank = io.github.seel110.gift.Seethrough.rankOf(target);
        List<Mark> list = new ArrayList<>(marks(target));
        Optional<UUID> who = Optional.ofNullable(caster).map(LivingEntity::getUUID);
        // 死の呪い（2026-12-27）：同じ術者の蝕みが8つ以上重なり、相手の体力が2割を切っていれば、次に呪いをかけた瞬間に死ぬ
        if (caster != null && caster != target && target.getHealth() < target.getMaxHealth() * 0.2f) {
            Optional<Mark> erosion = list.stream().filter(m -> m.kind().equals(CurserSkills.ERODE)
                    && m.caster().map(caster.getUUID()::equals).orElse(false) && m.stacks() >= DEATH_STACKS).findFirst();
            if (erosion.isPresent()) {
                deathCurse(target, caster, casterRank, targetRank);
                return erosion.get().stacks();
            }
        }
        int stacks = 1;
        for (int i = 0; i < list.size(); i++) {
            Mark m = list.get(i);
            if (m.kind().equals(kind)) {
                stacks = Math.min(maxStacks, m.stacks() + 1);
                // 4つ目から先は、重ねるたびに失敗しやすい（格が上の相手にはさらに）
                if (caster != null && caster != target && stacks > m.stacks() && stacks > 3) {
                    int curseRes = Math.max(0, io.github.seel110.damage.DamageCalculator.effectiveResistance(target, io.github.seel110.resistance.ResistanceType.CURSE));
                    double fail = Math.min(0.9, 0.15 * (stacks - 3) + (targetRank > casterRank ? 0.15 : 0) + 0.08 * curseRes);
                    if (target.getRandom().nextDouble() < fail) {
                        if (caster instanceof net.minecraft.server.level.ServerPlayer cp) {
                            cp.displayClientMessage(net.minecraft.network.chat.Component.literal("呪いが滑った――重ならなかった")
                                    .withStyle(net.minecraft.ChatFormatting.GRAY), true);
                        }
                        return m.stacks();
                    }
                }
                list.set(i, new Mark(kind, stacks, Math.max(power, m.power()), Math.max(m.expires(), now + durationTicks),
                        who.or(m::caster), tenacious || m.tenacious(), Math.max(casterRank, m.casterRank())));
                set(target, list);
                if (caster != target && curseFactor(target, curseAttack(caster, power)) > 0) {
                    exposeCurse(target, 10 + 5 * power);
                }
                countEngraved(caster, target);
                if (caster instanceof net.minecraft.server.level.ServerPlayer sp && caster != target) {
                    io.github.seel110.resistance.AttackGrowth.use(sp, ResistanceType.CURSE, 5 + power);
                    if (target instanceof net.minecraft.server.level.ServerPlayer tp) {
                        CurseLedger.get(sp.server).noteCursed(sp.getUUID(), tp.getUUID());
                    }
                }
                return stacks;
            }
        }
        list.add(new Mark(kind, 1, power, now + durationTicks, who, tenacious, casterRank));
        // 呪いを刻むと、呪いの攻撃点が伸びに近づく（相手の呪い耐性で弾かれたものは数えない：ここまで来たら刻めている）
        if (caster instanceof net.minecraft.server.level.ServerPlayer sp && caster != target) {
            io.github.seel110.resistance.AttackGrowth.use(sp, ResistanceType.CURSE, 5 + power);
                    if (target instanceof net.minecraft.server.level.ServerPlayer tp) {
                        CurseLedger.get(sp.server).noteCursed(sp.getUUID(), tp.getUUID());
                    }
        }
        set(target, list);
        if (caster != target && curseFactor(target, curseAttack(caster, power)) > 0) {
            exposeCurse(target, 10 + 5 * power);
        }
        countEngraved(caster, target);
        if (target.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.SQUID_INK, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 8, 0.3, 0.3, 0.3, 0.01);
        }
        return stacks;
    }

    /** 刻めた呪いを数える（呪源の冠の条件。2026-12-28） */
    private static void countEngraved(LivingEntity caster, LivingEntity target) {
        if (caster instanceof net.minecraft.server.level.ServerPlayer sp && caster != target) {
            io.github.seel110.gift.GiftCounters.add(sp, "curses_engraved", 1);
        }
    }

    /**
     * 呪い耐性（2026-12-27）：呪いのダメージに掛ける倍率。ふつうの段階の表（耐性−攻撃点）を使い、攻撃点は呪いの強さ
     * （術者がいれば CurserSkills.cursePower、いなければ呪印の強さ）
     */
    public static float curseFactor(LivingEntity target, int curseAttack) {
        int res = io.github.seel110.damage.DamageCalculator.effectiveResistance(target, io.github.seel110.resistance.ResistanceType.CURSE);
        return io.github.seel110.damage.DamageCalculator.tierMultiplier(res, curseAttack)
                * io.github.seel110.damage.DamageCalculator.overpowerMultiplier(res, curseAttack);
    }

    public static int curseAttack(LivingEntity caster, int fallbackPower) {
        return caster != null ? CurserSkills.cursePower(caster) : Math.max(0, fallbackPower);
    }

    /** 呪いを受けた・呪いのダメージを受けた：効いた分だけ、呪い耐性が伸びに近づく */
    public static void exposeCurse(LivingEntity target, double amount) {
        if (target instanceof net.minecraft.server.level.ServerPlayer sp && amount > 0) {
            io.github.seel110.resistance.Exposure.expose(sp, io.github.seel110.resistance.ResistanceType.CURSE, amount);
        }
    }

    /** 呪いのダメージを、呪い耐性で減らしてから与える */
    static void curseHurt(LivingEntity target, LivingEntity caster, int fallbackPower, float amount) {
        float f = curseFactor(target, curseAttack(caster, fallbackPower));
        float dmg = amount * f;
        if (dmg <= 0) {
            return;
        }
        target.invulnerableTime = 0;
        io.github.seel110.gift.DerivedSoulGifts.CURSE_TICK.set(true);
        try {
            target.hurt(caster != null ? CurserSkills.dark(caster) : target.damageSources().magic(), dmg);
        } finally {
            io.github.seel110.gift.DerivedSoulGifts.CURSE_TICK.set(false);
        }
        exposeCurse(target, dmg);
    }

    /** 死の呪いに要る蝕みの重ね（濃い怨念で8つまで重ねられる） */
    static final int DEATH_STACKS = 8;

    /**
     * 死の呪い：モブは術者の格が同じか上なら死ぬ。プレイヤーは術者の格が上なら即死、そうでなければ最大体力の3割の闇のダメージ
     */
    private static void deathCurse(LivingEntity target, LivingEntity caster, int casterRank, int targetRank) {
        if (target.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.SCULK_SOUL, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 30, 0.4, 0.6, 0.4, 0.05);
            level.playSound(null, target.blockPosition(), net.minecraft.sounds.SoundEvents.WARDEN_HEARTBEAT, net.minecraft.sounds.SoundSource.HOSTILE, 1.5f, 0.5f);
        }
        boolean player = target instanceof net.minecraft.world.entity.player.Player;
        boolean lethal = player ? casterRank > targetRank : casterRank >= targetRank;
        target.invulnerableTime = 0;
        if (lethal) {
            target.hurt(CurserSkills.dark(caster), target.getHealth() + 1000f);
            if (target.isAlive() && player) {
                io.github.seel110.damage.TrueKill.kill(target);
            }
            if (caster instanceof net.minecraft.server.level.ServerPlayer cp) {
                cp.displayClientMessage(net.minecraft.network.chat.Component.literal("死の呪いが届いた").withStyle(net.minecraft.ChatFormatting.DARK_RED), true);
            }
        } else {
            curseHurt(target, caster, 0, target.getMaxHealth() * 0.3f);
        }
    }

    /**
     * 呪いの反動：重ねた呪いが解呪や格で解かれると、術者に返ってくる（4つ以上。重ね×1.5の魔法のダメージ、6つ以上で疲労の不調）
     */
    private static void backlash(LivingEntity target, Mark m) {
        if (m.stacks() < 4 || m.caster().isEmpty() || !(target.level() instanceof ServerLevel level)
                || !(level.getEntity(m.caster().get()) instanceof LivingEntity caster) || caster == target) {
            return;
        }
        caster.invulnerableTime = 0;
        caster.hurt(caster.damageSources().magic(), m.stacks() * 1.5f);
        if (m.stacks() >= 6) {
            io.github.seel110.ailment.Ailments.inflict(caster, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("renatus", "exhaustion"));
        }
        if (caster instanceof net.minecraft.server.level.ServerPlayer cp) {
            cp.displayClientMessage(net.minecraft.network.chat.Component.literal("解かれた呪いが、こちらへ返ってきた").withStyle(net.minecraft.ChatFormatting.DARK_RED), true);
        }
    }

    /** 呪印を1種類、まるごと消す */
    public static boolean remove(LivingEntity target, String kind) {
        List<Mark> list = new ArrayList<>(marks(target));
        boolean removed = list.removeIf(m -> m.kind().equals(kind));
        if (removed) {
            set(target, list);
        }
        return removed;
    }

    /**
     * 解呪：強さ power（神官は 1＋聖の攻撃点）が呪印の強さ（1＋呪いの攻撃点＋業、執着は+2）以上なら消す。
     * @return 消せた種類の数（解けずに残ったものは残る）
     */
    public static int dispel(LivingEntity target, int power) {
        List<Mark> list = new ArrayList<>(marks(target));
        int before = list.size();
        List<Mark> gone = new ArrayList<>();
        list.removeIf(m -> {
            if (power >= m.resistance()) {
                gone.add(m);
                return true;
            }
            return false;
        });
        set(target, list);
        gone.forEach(m -> backlash(target, m));
        return before - list.size();
    }

    /**
     * 術者が自分の呪いを解く（呪術師の「恩赦」。反動はない。2026-12-27）
     * @return 消した種類の数
     */
    public static int releaseFrom(LivingEntity target, UUID caster) {
        List<Mark> list = new ArrayList<>(marks(target));
        int before = list.size();
        list.removeIf(m -> m.caster().filter(caster::equals).isPresent());
        if (list.size() != before) {
            set(target, list);
        }
        return before - list.size();
    }

    /**
     * 呪いを少し弱める（聖水・神の息吹・聖なるオーラ）：いちばん弱い呪印の重ねた数を1減らす。
     * 執着の呪印は、強さ power が抵抗に届かないと減らない。
     */
    public static boolean weaken(LivingEntity target, int power) {
        List<Mark> list = new ArrayList<>(marks(target));
        Optional<Mark> weakest = list.stream().filter(m -> !m.tenacious() || power >= m.resistance())
                .min(Comparator.comparingInt(Mark::resistance));
        if (weakest.isEmpty()) {
            return false;
        }
        Mark m = weakest.get();
        list.remove(m);
        if (m.stacks() > 1) {
            list.add(new Mark(m.kind(), m.stacks() - 1, m.power(), m.expires(), m.caster(), m.tenacious()));
        }
        set(target, list);
        return true;
    }

    /** 呪印のある生き物に、呪いの煙を出す（1秒ごと）。呪印は時間では消えない */
    @SubscribeEvent
    public static void onTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity living) || living.level().isClientSide()
                || !living.hasData(RenatusAttachments.CURSES) || living.tickCount % 20 != 0) {
            return;
        }
        // 呪いは時間では解けない。解呪するか、死ぬまで残る（2026-12-27 ちびちゃん）。
        // ただし、動きや魔法を止める縛り（足枷・沈黙・封印・麻痺）は、ずっと続くと遊べないので時間で解ける
        long now = living.level().getGameTime();
        List<Mark> list = new ArrayList<>(marks(living));
        if (list.removeIf(m -> TIMED.contains(m.kind()) && m.expires() <= now)) {
            set(living, list);
        }
        // 蝕みのじわじわ（2026-12-27）：蝕みの呪印は、2秒ごとに 0.5×重ね×(1＋0.25×強さ) の闇のダメージ（1回6まで）。
        // 術者が近くにいれば術者のダメージとして（とどめ・糧・貢献も術者に）、いなければただの魔法のダメージ
        if (living.tickCount % 40 == 0) {
            for (Mark m : list) {
                if (!m.kind().equals(CurserSkills.ERODE) || m.caster().map(living.getUUID()::equals).orElse(false)) {
                    continue;
                }
                float dmg = (float) Math.min(6.0, 0.5 * m.stacks() * (1 + 0.25 * m.power()));
                LivingEntity caster = m.caster().isPresent() && living.level() instanceof ServerLevel lv
                        && lv.getEntity(m.caster().get()) instanceof LivingEntity c && c.isAlive() ? c : null;
                curseHurt(living, caster, m.power(), dmg);
                if (!living.isAlive()) {
                    return;
                }
            }
        }
        // 蝕みが8つ以上：体が戻らず（回復は CurserEvents で止める）、毎秒最大体力の2%を失う
        for (Mark m : list) {
            if (m.kind().equals(CurserSkills.ERODE) && m.stacks() >= DEATH_STACKS && !m.caster().map(living.getUUID()::equals).orElse(false)) {
                LivingEntity caster = m.caster().isPresent() && living.level() instanceof ServerLevel lv
                        && lv.getEntity(m.caster().get()) instanceof LivingEntity c && c.isAlive() ? c : null;
                curseHurt(living, caster, m.power(), living.getMaxHealth() * 0.02f);
                if (!living.isAlive()) {
                    return;
                }
            }
        }
        // 6つ以上の重ねは、術者が見ていないと保てない（5秒ごとに、24ブロック以内で見通せなければ1つ滑る）
        if (living.tickCount % 100 == 0 && living.level() instanceof ServerLevel lvSlip) {
            boolean slipped = false;
            for (int i = 0; i < list.size(); i++) {
                Mark m = list.get(i);
                if (m.stacks() <= 5 || m.caster().isEmpty()) {
                    continue;
                }
                boolean held = lvSlip.getEntity(m.caster().get()) instanceof LivingEntity c && c.isAlive()
                        && c.distanceTo(living) <= 24 && c.hasLineOfSight(living);
                if (!held) {
                    list.set(i, new Mark(m.kind(), m.stacks() - 1, m.power(), m.expires(), m.caster(), m.tenacious(), m.casterRank()));
                    slipped = true;
                }
            }
            if (slipped) {
                set(living, list);
            }
        }
        // 呪われた側の魂の格が、術者を超えたら解ける（2026-12-27 ちびちゃん）
        int mine = io.github.seel110.gift.Seethrough.rankOf(living);
        List<Mark> liftedMarks = new ArrayList<>();
        boolean lifted = list.removeIf(m -> {
            if (m.casterRank() < 0) {
                return false;
            }
            int caster = m.casterRank();
            if (m.caster().isPresent() && living.level() instanceof ServerLevel lvl
                    && lvl.getEntity(m.caster().get()) instanceof LivingEntity c) {
                caster = Math.max(caster, io.github.seel110.gift.Seethrough.rankOf(c));
            }
            if (mine > caster) {
                liftedMarks.add(m);
                return true;
            }
            return false;
        });
        if (lifted) {
            set(living, list);
            liftedMarks.forEach(m -> backlash(living, m));
            if (living instanceof net.minecraft.server.level.ServerPlayer p) {
                p.sendSystemMessage(net.minecraft.network.chat.Component.literal("魂の格が術者を上回り、呪いが解けた")
                        .withStyle(net.minecraft.ChatFormatting.GRAY));
            }
        }
        if (!list.isEmpty() && living.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.SMOKE, living.getX(), living.getY() + living.getBbHeight() * 0.8, living.getZ(), 2, 0.2, 0.2, 0.2, 0.005);
        }
    }
}
