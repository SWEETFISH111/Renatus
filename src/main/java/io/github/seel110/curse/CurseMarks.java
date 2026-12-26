package io.github.seel110.curse;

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
        // 騎士の揺るがぬ心：誓いを立てているあいだ、呪印を半分の確率で弾く
        if (caster != target && io.github.seel110.knight.KnightOaths.resistsCurse(target)) {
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
        List<Mark> list = new ArrayList<>(marks(target));
        Optional<UUID> who = Optional.ofNullable(caster).map(LivingEntity::getUUID);
        int stacks = 1;
        for (int i = 0; i < list.size(); i++) {
            Mark m = list.get(i);
            if (m.kind().equals(kind)) {
                stacks = Math.min(maxStacks, m.stacks() + 1);
                list.set(i, new Mark(kind, stacks, Math.max(power, m.power()), Math.max(m.expires(), now + durationTicks),
                        who.or(m::caster), tenacious || m.tenacious(), Math.max(casterRank, m.casterRank())));
                set(target, list);
                return stacks;
            }
        }
        list.add(new Mark(kind, 1, power, now + durationTicks, who, tenacious, casterRank));
        set(target, list);
        if (target.level() instanceof ServerLevel level) {
            level.sendParticles(ParticleTypes.SQUID_INK, target.getX(), target.getY() + target.getBbHeight() * 0.6, target.getZ(), 8, 0.3, 0.3, 0.3, 0.01);
        }
        return stacks;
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
     * 解呪：強さ power 以下の呪印を消す（執着の呪印は +2 の抵抗）。
     * @return 消せた種類の数（解けずに残ったものは残る）
     */
    public static int dispel(LivingEntity target, int power) {
        List<Mark> list = new ArrayList<>(marks(target));
        int before = list.size();
        list.removeIf(m -> power >= m.resistance());
        set(target, list);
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
                living.invulnerableTime = 0;
                if (caster != null) {
                    living.hurt(CurserSkills.dark(caster), dmg);
                } else {
                    living.hurt(living.damageSources().magic(), dmg);
                }
                if (!living.isAlive()) {
                    return;
                }
            }
        }
        // 呪われた側の魂の格が、術者を超えたら解ける（2026-12-27 ちびちゃん）
        int mine = io.github.seel110.gift.Seethrough.rankOf(living);
        boolean lifted = list.removeIf(m -> {
            if (m.casterRank() < 0) {
                return false;
            }
            int caster = m.casterRank();
            if (m.caster().isPresent() && living.level() instanceof ServerLevel lvl
                    && lvl.getEntity(m.caster().get()) instanceof LivingEntity c) {
                caster = Math.max(caster, io.github.seel110.gift.Seethrough.rankOf(c));
            }
            return mine > caster;
        });
        if (lifted) {
            set(living, list);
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
