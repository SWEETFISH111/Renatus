package io.github.seel110.damage;

import io.github.seel110.Renatus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * 倍率の上限（2026-12-31 ちびちゃん）：職業・舞・冠などがあとから掛ける倍率は、足し算の重なりに直して（1＋log）、「元の一撃」の×3まで。
 * 元の一撃＝技そのものの威力（技の係数・魔力を含む）に、攻撃点と耐性の比べ（壁越しの差を含む）を済ませたもの。
 * 強い技は元の数字が大きいので、この上限には関係しない。重ね掛けだけを止める。誰の攻撃にも同じに効く（PvPもボスも）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class MultiplierCap {

    public static final float CAP = 3.0f;

    /** その一撃の「元の一撃」（攻撃点と耐性の比べのあと） */
    private static final Map<LivingIncomingDamageEvent, Float> BASE = new WeakHashMap<>();

    private MultiplierCap() {
    }

    static void mark(LivingIncomingDamageEvent event, float amount) {
        BASE.put(event, amount);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLast(LivingIncomingDamageEvent event) {
        Float base = BASE.remove(event);
        if (base == null || base <= 0 || event.isCanceled()) {
            return;
        }
        // 倍率の重ね掛けは、足し算の重なりに直す（2026-12-31 ちびちゃん）：全体の倍率 r を 1＋log(r) に。その上で×3まで。
        // 倍率が1つ2つならほとんど変わらず、たくさん重ねたほど伸びが緩やかになる
        // 花（影舞）は、花の計算の中で掛けた倍率も上限の中に入れる（2026-12-31）
        double inner = io.github.seel110.dance.ShadowDance.blooming ? Math.max(1, io.github.seel110.dance.ShadowDance.bloomInner) : 1;
        double base0 = base / inner;
        double r = event.getAmount() / base0;
        if (r > 1) {
            double eased = Math.min(CAP, 1 + Math.log(r));
            event.setAmount((float) (base0 * eased));
        }
    }
}
