package io.github.seel110.race;

import io.github.seel110.party.Party;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;

/**
 * 種族の体が反応する「場の条件」（森・地下・夜・満月・仲間の数など。2026-12-25）。
 * 種族JSONの params に「条件.ステータス」と書くと、その条件のあいだだけ効く（RaceMechanics）。
 */
public final class RaceConditions {

    private RaceConditions() {
    }

    public static boolean test(ServerPlayer player, String cond) {
        ServerLevel level = player.serverLevel();
        BlockPos pos = player.blockPosition();
        return switch (cond) {
            case "forest" -> level.getBiome(pos).is(BiomeTags.IS_FOREST) || level.getBiome(pos).is(BiomeTags.IS_TAIGA)
                    || level.getBiome(pos).is(BiomeTags.IS_JUNGLE) || EarthForest.countsAsForest(player);
            case "not_forest" -> !test(player, "forest");
            case "underground" -> !level.canSeeSky(pos.above()) && pos.getY() < 50;
            case "open_sky" -> level.canSeeSky(pos.above());
            case "water" -> player.isInWater();
            case "dry" -> !player.isInWater() && (level.getBiome(pos).value().getBaseTemperature() >= 1.5f || level.dimension() == Level.NETHER);
            case "hot" -> level.dimension() == Level.NETHER || level.getBiome(pos).value().getBaseTemperature() >= 1.5f;
            case "cold" -> level.getBiome(pos).value().coldEnoughToSnow(pos) || level.getBiome(pos).value().getBaseTemperature() < 0.15f;
            case "warm" -> !test(player, "cold");
            case "night" -> nightLike(player);
            case "day" -> dayLike(player);
            case "full_moon" -> nightLike(player) && (level.getMoonPhase() == 0 || RaceZones.inZone(player, "moon_full"));
            case "new_moon" -> nightLike(player) && level.getMoonPhase() == 4 && !RaceZones.inZone(player, "moon");
            case "noon" -> dayLike(player) && Math.abs((level.getDayTime() % 24000) - 6000) < 2500;
            case "rain" -> level.isRainingAt(pos.above());
            case "dark" -> level.getBrightness(LightLayer.BLOCK, pos) <= 6 && (!level.canSeeSky(pos.above()) || !level.isDay());
            case "alone" -> allies(player) == 0;
            case "not_alone" -> allies(player) > 0;
            case "low_hp" -> player.getHealth() < player.getMaxHealth() * 0.4f;
            case "very_low_hp" -> player.getHealth() < player.getMaxHealth() * 0.25f;
            case "on_ground" -> player.onGround();
            case "nether" -> level.dimension() == Level.NETHER;
            case "end" -> level.dimension() == Level.END;
            case "always" -> true;
            case "high" -> level.canSeeSky(pos.above()) && pos.getY() >= 100;
            case "still" -> EarthForest.isStill(player);
            case "lava_near" -> EarthForest.lavaNear(player);
            case "deep" -> !level.canSeeSky(pos.above()) && pos.getY() < 0;
            case "wet" -> player.isInWaterOrRain();
            case "sunlit" -> dayLike(player) && level.canSeeSky(pos.above()) && !RaceZones.inAnyZone(player, "dark_forest");
            case "dark_forest" -> RaceZones.inAnyZone(player, "dark_forest");
            case "guise" -> Dragonkin.inGuise(player);
            case "human_form" -> !Dragonkin.inGuise(player);
            default -> false;
        };
    }

    /** 夜か（月を呼んだ場所の中・月の衣をまとっているあいだも夜として扱う） */
    public static boolean nightLike(ServerPlayer player) {
        if (RaceZones.inZone(player, "moon") || Evo.body(player).meta("moon_robe").equals("on")) {
            return true;
        }
        if (RaceZones.inZone(player, "sun")) {
            return false;
        }
        ServerLevel level = player.serverLevel();
        return level.dimensionType().hasSkyLight() && !level.isDay();
    }

    public static boolean dayLike(ServerPlayer player) {
        if (RaceZones.inZone(player, "sun") || Evo.body(player).meta("sun_robe").equals("on")) {
            return true;
        }
        if (RaceZones.inZone(player, "moon")) {
            return false;
        }
        ServerLevel level = player.serverLevel();
        return level.dimensionType().hasSkyLight() && level.isDay();
    }

    /** 近くの仲間の数（パーティの仲間、同じ種族の系統のプレイヤー、自分の分身や手下）。群れの力に使う */
    public static int allies(ServerPlayer player) {
        int count = 0;
        for (LivingEntity e : player.serverLevel().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(12),
                e -> e != player && e.isAlive())) {
            if (e instanceof ServerPlayer other) {
                if (Party.sameParty(player.getUUID(), other.getUUID()) || sameFamily(player, other)) {
                    count++;
                }
            } else if (Minions.isMinionOf(e, player) || Party.isAlly(player, e)) {
                count++;
            }
        }
        return count;
    }

    /** 同じ種族の系統か（ゴブリンどうし、など。種族IDの最初の語で見る） */
    public static boolean sameFamily(ServerPlayer a, ServerPlayer b) {
        String fa = Evo.body(a).meta("family");
        String fb = Evo.body(b).meta("family");
        return !fa.isEmpty() && fa.equals(fb);
    }
}
