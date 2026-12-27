package io.github.seel110.race;

import io.github.seel110.condition.Requirement;
import io.github.seel110.growth.Growth;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.RenatusAttachments;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * 進化の決まり（2026-12-25、ちびちゃんと決めた。design/renatus-evolution.md）。
 *
 * - 姿ごとにレベルの上限があり（深い段ほど高い）、進化するとLv1に戻る。伸びたステータスは持ち越す
 * - 進化先は、レベルが上がるにつれて順に現れる：早熟は上限の3分の1、均衡・特化は3分の2、晩成は上限の近く
 * - 現れた進化先は、条件をすべて満たすと名前が出て選べる。まだなら「？？？」（満たした条件だけ見える）
 * - 傾向は枠の色だけで示す（早熟＝水色、晩成＝紫、特化＝金、均衡＝白）
 * - 道の終点にたどり着くと、魂に「到達の印」（同じ道は一度だけ、晩成は大きい）。魂の経験の記録 "mark.<道>" に残す
 */
public final class Evo {

    public static final int COLOR_EARLY = 0xFF7FE0FF;
    public static final int COLOR_BALANCED = 0xFFF0F0F0;
    public static final int COLOR_SPECIAL = 0xFFFFC840;
    public static final int COLOR_LATE = 0xFFB070FF;
    /** 竜人だけの色（四つの傾向のどれにも当てはまらない。ちびちゃんの決定） */
    public static final int COLOR_DRAGON = 0xFFE0383A;

    private Evo() {
    }

    public static EvoBody body(LivingEntity entity) {
        return entity.hasData(RenatusAttachments.EVO_BODY) ? entity.getData(RenatusAttachments.EVO_BODY) : EvoBody.EMPTY;
    }

    public static void update(LivingEntity entity, UnaryOperator<EvoBody> fn) {
        entity.setData(RenatusAttachments.EVO_BODY, fn.apply(body(entity)));
    }

    public static int color(String tendency) {
        return switch (tendency) {
            case "early" -> COLOR_EARLY;
            case "special" -> COLOR_SPECIAL;
            case "late" -> COLOR_LATE;
            case "dragon" -> COLOR_DRAGON;
            default -> COLOR_BALANCED;
        };
    }

    public static Optional<Race> race(LivingEntity entity, ResourceLocation id) {
        return entity.registryAccess().registry(RenatusRegistries.RACE).flatMap(r -> r.getOptional(id));
    }

    /** 進化先が現れるレベル（今の姿の上限と、進化先の傾向から） */
    public static int appearLevel(Race current, Race target) {
        int cap = current.cap();
        double fraction = switch (target.tendency()) {
            case "early" -> 1.0 / 3.0;
            case "late" -> 0.93;
            default -> 2.0 / 3.0;
        };
        return Math.max(1, (int) Math.floor(cap * fraction));
    }

    /** 見え方：HIDDEN（まだ見えない）／MYSTERY（？？？）／READY（名前が出て選べる） */
    public enum View { HIDDEN, MYSTERY, READY }

    public static View view(LivingEntity entity, Race current, Evolution evolution) {
        Optional<Race> target = race(entity, evolution.target());
        if (target.isEmpty() || Growth.level(entity) < appearLevel(current, target.get())) {
            return View.HIDDEN;
        }
        // 1.0.51：器が砕けて失った姿には、失ったときの進化元からはもう進化できない
        if (io.github.seel110.death.FormLoss.blockedFrom(Profiles.get(entity).soul(), evolution.target(),
                Profiles.get(entity).body().race().orElse(null))) {
            return View.HIDDEN;
        }
        List<Requirement> reqs = evolution.requirements();
        // 血など、体の選びで分かれる進化先は、合わなければ見せない
        if (reqs.stream().anyMatch(r -> (r.type() == Requirement.Type.BODY_META
                || r.type() == Requirement.Type.COUNTER && r.key().orElse("").startsWith("life.blood.")) && !r.test(entity))) {
            return View.HIDDEN;
        }
        long met = reqs.stream().filter(r -> r.test(entity)).count();
        if (met == reqs.size()) {
            return View.READY;
        }
        // 条件に近づいてきたら（半分以上）「？？？」として示す。条件が一つだけなら、現れた時点で示す
        return (reqs.size() <= 1 || met * 2 >= reqs.size()) ? View.MYSTERY : View.HIDDEN;
    }

    /** 到達の印の数（晩成の印は2つぶんとして数える） */
    public static double marks(LivingEntity entity) {
        return Profiles.get(entity).soul().counters().entrySet().stream()
                .filter(e -> e.getKey().startsWith("mark."))
                .mapToDouble(java.util.Map.Entry::getValue).sum();
    }

    public static boolean hasMark(LivingEntity entity, String path) {
        return Profiles.get(entity).soul().counter("mark." + path) > 0;
    }

    /** 道の終点に着いたとき：印を刻む（同じ道は一度だけ。晩成は2、ほかは1） */
    public static boolean grantMark(LivingEntity entity, Race reached) {
        if (!reached.pathEnd() || reached.path().isEmpty() || hasMark(entity, reached.path())) {
            return false;
        }
        double weight = reached.tendency().equals("late") ? 2.0 : 1.0;
        Profiles.update(entity, p -> p.withSoul(p.soul().withCounter("mark." + reached.path(), weight)));
        return true;
    }
}
