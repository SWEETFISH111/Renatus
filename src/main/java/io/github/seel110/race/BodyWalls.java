package io.github.seel110.race;

import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.Optional;

/**
 * 格に釣り合う肉体（2026-12-27 ちびちゃん）。
 * 姿ごとに、決まった攻撃点・耐性の壁が開く（"4の壁を越える"＝7まで、"8の壁を越える"＝10まで）。体のものなので、その姿のあいだだけ。
 * 開いた属性には、その姿になった瞬間から体の分として +1（光・闇・空間は下限の4から）が入る。負の数は弱点（耐性に足す）。
 * 鍛えて開く壁（境越えの異能など、技能の壁が7以上）と体の壁7が重なると、一つ上の10まで開く
 * 1.0.40：魂の壁は体では開かない（根源の機能だけ）。竜は "chosen" で選んだ息吹の属性。状態異常の壁は安い（配分で半分）
 */
public final class BodyWalls {

    private BodyWalls() {
    }

    /** 竜の息吹で選んだ属性に置き換わる書き方（"atk.chosen" / "res.chosen"、反対の属性は "res.chosen_opp"） */
    public static final String CHOSEN = "chosen";
    public static final String CHOSEN_OPP = "chosen_opp";

    /** 今の姿が開く壁（選んだ属性を当てはめ、魂は除いたもの） */
    public static Map<String, Integer> of(LivingEntity entity) {
        return form(entity).map(race -> resolve(entity, race)).orElse(Map.of());
    }

    /**
     * 体の壁を、その人に当てはめる。
     * - 魂は根源の機能だけ（2026-12-27 ちびちゃん）：体は魂の壁を開かない。書いてあっても無視する
     * - 竜は生まれたときに息吹の属性を選ぶので、"chosen" はその属性、"chosen_opp" はその反対の属性になる
     */
    public static Map<String, Integer> resolve(LivingEntity entity, Race race) {
        Map<String, Integer> raw = race.bodyWalls();
        if (raw.isEmpty()) {
            return raw;
        }
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (key.length() < 5) {
                return;
            }
            String prefix = key.substring(0, 4);
            String id = key.substring(4);
            if (id.equals(CHOSEN) || id.equals(CHOSEN_OPP)) {
                if (entity == null) {
                    return;
                }
                ResistanceType chosen = Dragonkin.breathElement(entity).resistance;
                ResistanceType type = id.equals(CHOSEN) ? chosen : opposite(chosen);
                if (type == null) {
                    return;
                }
                id = type.getSerializedName();
            }
            if (id.equals(ResistanceType.SOUL.getSerializedName())) {
                return;
            }
            out.merge(prefix + id, value, (a, b) -> Math.abs(a) >= Math.abs(b) ? a : b);
        });
        return out;
    }

    /** 反対の属性（息吹の4つと、そのほか。なければ null） */
    public static ResistanceType opposite(ResistanceType type) {
        return switch (type) {
            case FIRE -> ResistanceType.WATER;
            case WATER -> ResistanceType.FIRE;
            case WIND -> ResistanceType.EARTH;
            case EARTH -> ResistanceType.WIND;
            case LIGHTNING -> ResistanceType.EARTH;
            case HOLY -> ResistanceType.DEMONIC;
            case DEMONIC -> ResistanceType.HOLY;
            case LIGHT -> ResistanceType.DARK;
            case DARK -> ResistanceType.LIGHT;
            default -> null;
        };
    }

    /**
     * この姿の得意属性（系統の終わりの「得意属性の宿し」で使う）。
     * params の "innate.<属性>" で指定できる。なければ体の壁から：攻撃点の壁（物理以外 → 物理）→ 耐性の壁（物理以外 → 物理）で、いちばん高いもの。
     * 状態異常は得意属性にならない。entity が null なら、竜の選んだ属性は決まらない（空）
     */
    public static Optional<ResistanceType> innate(LivingEntity entity, Race race) {
        for (var e : race.params().entrySet()) {
            if (e.getKey().startsWith("innate.") && e.getValue() > 0) {
                String id = e.getKey().substring(7);
                for (ResistanceType type : ResistanceType.values()) {
                    if (type.getSerializedName().equals(id)) {
                        return Optional.of(type);
                    }
                }
            }
        }
        Map<String, Integer> walls = entity == null ? race.bodyWalls() : resolve(entity, race);
        // 攻撃点の壁（物理以外 → 物理）、なければ耐性の壁（物理以外 → 物理）の順に、いちばん高いもの
        for (String prefix : new String[]{"atk.", "res."}) {
            for (boolean physical : new boolean[]{false, true}) {
                ResistanceType best = null;
                int bestValue = 0;
                for (var e : walls.entrySet()) {
                    if (!e.getKey().startsWith(prefix) || e.getValue() <= 0) {
                        continue;
                    }
                    for (ResistanceType type : ResistanceType.values()) {
                        if (type.getSerializedName().equals(e.getKey().substring(4)) && type.isDamageType()
                                && type != ResistanceType.SOUL && (type == ResistanceType.PHYSICAL) == physical
                                && e.getValue() > bestValue) {
                            best = type;
                            bestValue = e.getValue();
                        }
                    }
                }
                if (best != null) {
                    return Optional.of(best);
                }
            }
        }
        return Optional.empty();
    }

    /** 状態異常の壁か（状態異常は基本属性より安い：体の配分では半分として数える） */
    public static boolean isAilment(ResistanceType type) {
        return !type.isDamageType();
    }

    static Optional<Race> form(LivingEntity entity) {
        return RaceStats.getRace(entity);
    }

    /** この姿が開く壁（なければ0） */
    public static int wall(LivingEntity entity, boolean attack, ResistanceType type) {
        Integer v = of(entity).get((attack ? "atk." : "res.") + type.getSerializedName());
        return v == null || v <= 0 ? 0 : Math.min(DamageCalculator.WALL_TOP, v);
    }

    /** 体の分として入る点：開いた属性は+1（下限のある属性は下限から）、弱点は負の数そのまま */
    public static int bonus(ResistanceType type, int value) {
        if (value < 0) {
            return value;
        }
        if (value == 0) {
            return 0;
        }
        return Math.max(1, type.minTier());
    }

    /** 技能の壁と体の壁をまとめる：体の壁が開いていれば、そこまで。鍛えた壁（7以上）と体の7が重なれば10 */
    public static int combine(int skillWall, int body) {
        if (body <= 0) {
            return skillWall;
        }
        if (body >= DamageCalculator.WALL_KEY && skillWall >= DamageCalculator.WALL_KEY) {
            return DamageCalculator.WALL_TOP;
        }
        return Math.max(skillWall, body);
    }

    /** 表示用：「火の攻撃点 壁7」「光の耐性 −2（弱点）」 */
    public static java.util.List<net.minecraft.network.chat.Component> describe(Race race) {
        java.util.List<net.minecraft.network.chat.Component> out = new java.util.ArrayList<>();
        race.bodyWalls().forEach((key, value) -> {
            boolean atk = key.startsWith("atk.");
            String id = key.substring(4);
            if (id.equals(CHOSEN) || id.equals(CHOSEN_OPP)) {
                String what = id.equals(CHOSEN) ? "選んだ息吹の属性" : "選んだ息吹の反対の属性";
                String kind = atk ? "の攻撃点" : "の耐性";
                out.add(net.minecraft.network.chat.Component.literal(what + kind
                        + (value < 0 ? " " + value + "（弱点）" : " 壁" + value + "（体の分 +1）")));
                return;
            }
            if (id.equals(ResistanceType.SOUL.getSerializedName())) {
                return;
            }
            for (ResistanceType type : ResistanceType.values()) {
                if (!type.getSerializedName().equals(id)) {
                    continue;
                }
                String attr = "attribute.renatus." + (atk ? type.attackAttributeName() : type.attributeName());
                net.minecraft.network.chat.Component name = net.minecraft.network.chat.Component.translatable(attr);
                if (value < 0) {
                    out.add(net.minecraft.network.chat.Component.empty().append(name).append(" " + value + "（弱点）"));
                } else {
                    out.add(net.minecraft.network.chat.Component.empty().append(name)
                            .append(" 壁" + value + "（体の分 +" + bonus(type, value) + "）"));
                }
            }
        });
        return out;
    }
}
