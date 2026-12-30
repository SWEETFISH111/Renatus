package io.github.seel110.growth;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * Lv50より上を重くした（1.0.26）ときの移し替え：今のレベルが下がらないように、一度だけEPを新しい式に合わせる
 * （前の式でのレベルとその中の進み具合を、新しい式で同じ位置に置き直す）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class EpCurveMigration {

    private static final String FLAG = "migrated.ep_curve_1026";
    /** 1.0.27：重さをゆるめた（1.12 → 1.0534） */
    private static final String FLAG2 = "migrated.ep_curve_1027";

    private EpCurveMigration() {
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        var profile = Profiles.get(player);
        if (profile.soul().counter(FLAG2) > 0) {
            migrate1091(player);
            return;
        }
        long ep = profile.body().ep();
        // 1.0.26 の重い式で移し替え済みの人は、その式から。まだの人は1.0.25までの式から
        long fixed = profile.soul().counter(FLAG) > 0 ? migrateFrom1026(ep) : migrate(ep);
        Profiles.update(player, p -> p.withBody(p.body().withEp(fixed)).withSoul(p.soul().withCounter(FLAG, 1).withCounter(FLAG2, 1).withCounter(FLAG3, 1)));
        if (fixed != ep) {
            Renatus.LOGGER.info("[Renatus] EP curve migration for {}: {} -> {} (Lv{})", player.getName().getString(), ep, fixed, EpLevels.levelOf(fixed));
        }
    }

    /** 1.0.91：要る量を2倍・Lv30から急に。今のレベルと進み具合は保つ（一度だけ） */
    private static final String FLAG3 = "migrated.ep_curve_1091";

    private static void migrate1091(ServerPlayer player) {
        var profile = Profiles.get(player);
        if (profile.soul().counter(FLAG3) > 0) {
            return;
        }
        long ep = profile.body().ep();
        long fixed = EpLevels.migrateFrom1090(ep);
        Profiles.update(player, p -> p.withBody(p.body().withEp(fixed)).withSoul(p.soul().withCounter(FLAG3, 1)));
        Renatus.LOGGER.info("[Renatus] EP curve 1.0.91 for {}: {} -> {} (Lv{})", player.getName().getString(), ep, fixed, EpLevels.levelOf(fixed));
    }

    /** 1.0.26 の式でのEPを、今の式で同じレベル・同じ進み具合になるEPにする */
    public static long migrateFrom1026(long ep) {
        int lv = EpLevels.levelOf1026(ep);
        if (lv < EpLevels.HEAVY_FROM) {
            return ep;
        }
        long a = EpLevels.required1026(lv), b = EpLevels.required1026(lv + 1);
        double frac = b > a ? (ep - a) / (double) (b - a) : 0;
        long na = EpLevels.required(lv), nb = EpLevels.required(lv + 1);
        return na + (long) Math.floor(frac * (nb - na));
    }

    /** 前の式でのEPを、新しい式で同じレベル・同じ進み具合になるEPにする */
    public static long migrate(long ep) {
        int lv = EpLevels.oldLevelOf(ep);
        if (lv < EpLevels.HEAVY_FROM) {
            return ep;
        }
        long a = EpLevels.oldRequired(lv), b = EpLevels.oldRequired(lv + 1);
        double frac = b > a ? (ep - a) / (double) (b - a) : 0;
        long na = EpLevels.required(lv), nb = EpLevels.required(lv + 1);
        return na + (long) Math.floor(frac * (nb - na));
    }
}
