package io.github.seel110.magic;

import io.github.seel110.Renatus;
import io.github.seel110.damage.DamageCalculator;
import io.github.seel110.resistance.ResistanceType;
import io.github.seel110.skill.Skill;
import io.github.seel110.stats.Mana;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 魔法の鋭さ（2026-12-27 ちびちゃん）：攻撃点の比べの前に、魔法のダメージに A ÷（A ＋ 0.05 × D）を掛ける。
 * - A（鋭さ）＝ 魔法に込めた魔素（コスト＋過剰充填で注いだ分）× 撃った人の魔力
 * - D（守り）＝ 受ける側の今の魔素 × 受ける側の魔力
 * - 下限はない。魔素を持たない相手（D＝0）には全部通る。物理・絶対のダメージ・魂の絶対のダメージには効かない
 * 込めた魔素は、技能を放ったときに覚える。飛び道具は撃った瞬間に印をつけ、あとから当たる魔法（雨・渦・澱など）は
 * 最後に放った魔法の込めた魔素を使う（30秒まで）。どれもなければ：プレイヤーは10、モブは 10＋5×その属性の攻撃点
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Sharpness {

    public static final double DEFENSE_FACTOR = 0.05;
    private static final String KEY = "renatus_infused_mana";
    private static final long LAST_VALID_TICKS = 600;

    private record Last(double mana, long at) {
    }

    /** 放っている最中の魔法の込めた魔素（activate のあいだだけ） */
    private static final Map<UUID, Double> CURRENT = new HashMap<>();
    /** 最後に放った魔法の込めた魔素 */
    private static final Map<UUID, Last> LAST = new HashMap<>();

    private Sharpness() {
    }

    /** 込めた魔素＝コスト×（1＋2×（威力の上乗せ−1））。過剰充填はコスト1回分ごとに+50%なので、上乗せから注いだ量が戻せる */
    public static double infusedFrom(double cost, double multiplier) {
        return Math.max(0, cost) * (1 + 2 * Math.max(0, multiplier - 1));
    }

    public static void begin(Player caster, double infused, long gameTime) {
        CURRENT.put(caster.getUUID(), infused);
        LAST.put(caster.getUUID(), new Last(infused, gameTime));
    }

    public static void end(Player caster) {
        CURRENT.remove(caster.getUUID());
    }

    /** 放っている最中に生まれた飛び道具に、込めた魔素を覚えさせる */
    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile projectile)) {
            return;
        }
        if (projectile.getOwner() instanceof Player owner) {
            Double infused = CURRENT.get(owner.getUUID());
            if (infused != null && !projectile.getPersistentData().contains(KEY)) {
                projectile.getPersistentData().putDouble(KEY, infused);
            }
        }
    }

    /** その魔法に込められた魔素 */
    public static double infused(DamageSource source) {
        Entity direct = source.getDirectEntity();
        if (direct != null && direct.getPersistentData().contains(KEY)) {
            return direct.getPersistentData().getDouble(KEY);
        }
        Entity cause = source.getEntity();
        if (cause instanceof Player player) {
            Double now = CURRENT.get(player.getUUID());
            if (now != null) {
                return now;
            }
            Last last = LAST.get(player.getUUID());
            if (last != null && player.level().getGameTime() - last.at() <= LAST_VALID_TICKS) {
                return last.mana();
            }
            return 10;
        }
        if (cause instanceof LivingEntity mob) {
            ResistanceType type = elementType(source);
            int point = type == null ? 0 : DamageCalculator.attackPoint(mob, type);
            return 10 + 5 * point;
        }
        return 10;
    }

    /** ダメージの種類（〇〇_magic）の属性 */
    private static ResistanceType elementType(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> {
            String p = k.location().getPath();
            if (!p.endsWith("_magic")) {
                return null;
            }
            String id = p.substring(0, p.length() - 6);
            for (ResistanceType t : ResistanceType.values()) {
                if (t.id().equals(id)) {
                    return t;
                }
            }
            return null;
        }).orElse(null);
    }

    /** 魔法のダメージに掛ける倍率（魔法でなければ1） */
    public static double multiplier(LivingEntity target, DamageSource source) {
        if (!Aim.isMagic(source)) {
            return 1.0;
        }
        double d = Math.max(0, Mana.current(target)) * Skill.magicPower(target);
        if (d <= 0) {
            return 1.0;
        }
        double power = source.getEntity() instanceof LivingEntity attacker ? Skill.magicPower(attacker) : 1.0;
        double mana = infused(source);
        // 魔素のかからない魔法（コスト0）は、ふつうの魔法（10）として数える
        double a = (mana > 0 ? mana : 10) * power;
        return a / (a + DEFENSE_FACTOR * d);
    }
}
