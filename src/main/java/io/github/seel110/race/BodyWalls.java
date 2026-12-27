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
 */
public final class BodyWalls {

    private BodyWalls() {
    }

    public static Map<String, Integer> of(LivingEntity entity) {
        return form(entity).map(Race::bodyWalls).orElse(Map.of());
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
