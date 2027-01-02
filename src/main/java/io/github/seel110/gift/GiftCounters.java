package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.party.Party;
import io.github.seel110.profile.Profiles;
import io.github.seel110.stats.Mana;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 異能のきっかけになる「経験の記録」（魂に刻まれる counters）を数える。
 * 時間の記録（time_〇〇）は秒。2秒ごとにまとめて足す。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GiftCounters {

    private static final Map<UUID, Long> LAST_NEAR_DEATH = new HashMap<>();
    private static final Map<UUID, Boolean> WAS_EMPTY = new HashMap<>();

    private GiftCounters() {
    }

    public static void add(LivingEntity entity, String key, double amount) {
        if (entity instanceof ServerPlayer player && amount > 0) {
            Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(key, amount)));
        }
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getNewDamage() <= 0) {
            return;
        }
        var source = event.getSource();
        float amount = (float) io.github.seel110.damage.DamageSanity.record(player, event.getNewDamage());
        if (source.is(DamageTypeTags.IS_FALL)) {
            add(player, "fall_damage", amount);
        }
        if (source.is(DamageTypeTags.IS_DROWNING)) {
            add(player, "drown_damage", amount);
        }
        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            add(player, "explosion_damage", amount);
        }
        if (source.is(DamageTypeTags.IS_FREEZING)) {
            add(player, "freeze_damage", amount);
        }
        if (source.is(DamageTypeTags.IS_LIGHTNING)) {
            add(player, "lightning_struck", 1);
        }
        if (source.is(DamageTypeTags.IS_PROJECTILE)) {
            add(player, "projectile_hits", 1);
        }
        Entity attacker = source.getEntity();
        if (attacker != null && attacker != player) {
            add(player, "times_hit", 1);
            if (behind(player, attacker)) {
                add(player, "backstabbed", 1);
            }
        }
        // 死線：体力が2割を切っても生きている（10秒に一度まで数える）
        if (player.isAlive() && player.getHealth() > 0 && player.getHealth() < player.getMaxHealth() * 0.2f) {
            long now = player.serverLevel().getGameTime();
            Long last = LAST_NEAR_DEATH.get(player.getUUID());
            if (last == null || now - last > 200) {
                LAST_NEAR_DEATH.put(player.getUUID(), now);
                add(player, "near_death", 1);
            }
        }
    }

    /** 攻撃してきた相手が背後（自分の向きから見て後ろ半分より深い）にいるか */
    public static boolean behind(LivingEntity self, Entity attacker) {
        Vec3 look = self.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 to = attacker.position().subtract(self.position()).multiply(1, 0, 1);
        return to.lengthSqr() > 0.01 && look.dot(to.normalize()) < -0.5;
    }

    @SubscribeEvent
    public static void onKill(LivingDeathEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || event.getEntity() == player) {
            return;
        }
        LivingEntity victim = event.getEntity();
        var held = player.getMainHandItem();
        if (event.getSource().getDirectEntity() == player) {
            if (io.github.seel110.combat.BareHand.counts(held)) {
                add(player, "unarmed_kills", 1);
            } else if (held.getItem() instanceof AxeItem) {
                add(player, "axe_kills", 1);
            }
        }
        if (held.getItem() instanceof TridentItem) {
            add(player, "trident_kills", 1);
        }
        boolean boss = victim.getType().is(Tags.EntityTypes.BOSSES);
        boolean unique = io.github.seel110.unique.Uniques.isUnique(victim);
        if (boss || unique) {
            add(player, "strong_kills", 1);
        }
        if (unique) {
            add(player, "unique_kills", 1);
        }
        if (boss || victim.getType() == net.minecraft.world.entity.EntityType.WARDEN) {
            add(player, "kills." + net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType()), 1);
        }
        if (unique && io.github.seel110.unique.Uniques.record(victim).map(r -> r.stage >= 4).orElse(false)) {
            add(player, "calamity_kills", 1);
        }
        if (victim instanceof Enemy && Targets.enemiesNear(player, 12).stream().noneMatch(e -> e != victim && e.isAlive())) {
            add(player, "duel_kills", 1);
        }
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        var state = event.getState();
        if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) {
            add(player, "crops_harvested", 1);
        } else if (state.is(Tags.Blocks.ORES)) {
            add(player, "ores_mined", 1);
        }
    }

    @SubscribeEvent
    public static void onCraft(PlayerEvent.ItemCraftedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            add(player, "crafted", event.getCrafting().getCount());
        }
    }

    @SubscribeEvent
    public static void onSmelt(PlayerEvent.ItemSmeltedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            add(player, "smelted", event.getSmelting().getCount());
        }
    }

    /** 2秒ごとに、過ごした場所・状態の時間を足す */
    @SubscribeEvent
    public static void onTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isSpectator()) {
            return;
        }
        // 魔素を使い切った瞬間（毎tick見る）
        boolean empty = Mana.current(player) < 1 && Mana.max(player) > 1;
        Boolean was = WAS_EMPTY.put(player.getUUID(), empty);
        if (empty && was != null && !was) {
            add(player, "mana_emptied", 1);
        }
        if (player.tickCount % 40 != 0) {
            return;
        }
        ServerLevel level = player.serverLevel();
        var pos = player.blockPosition();
        double t = 2;
        var biome = level.getBiome(pos);
        boolean sky = level.canSeeSky(pos.above());
        int light = level.getMaxLocalRawBrightness(pos.above());
        if (light <= 4) {
            add(player, "time_dark", t);
        }
        if (!sky && pos.getY() < 50) {
            add(player, "time_underground", t);
        }
        if (level.dimension() == Level.NETHER) {
            add(player, "time_nether", t);
        } else if (level.dimension() == Level.END) {
            add(player, "time_end", t);
        }
        if (sky && level.isRainingAt(pos.above())) {
            add(player, "time_rain", t);
        }
        if (sky && level.dimension() == Level.OVERWORLD && level.isNight()) {
            add(player, "time_night_sky", t);
        }
        if (biome.is(Biomes.DESERT) || biome.is(Tags.Biomes.IS_DESERT)) {
            add(player, "time_desert", t);
        }
        if (biome.is(Tags.Biomes.IS_SNOWY) || level.getBlockState(pos.below()).is(BlockTags.SNOW)) {
            add(player, "time_snow", t);
        }
        if (biome.is(BiomeTags.IS_FOREST)) {
            add(player, "time_forest", t);
        }
        if (player.getFoodData().getFoodLevel() <= 6) {
            add(player, "time_hungry", t);
        }
        boolean partyNear = Party.onlineMembers(player).stream().anyMatch(m -> m != player && m.level() == level && m.distanceTo(player) < 32);
        add(player, partyNear ? "time_party" : "time_solo", t);
        if (!io.github.seel110.spirit.SpiritPacts.pacts(player).isEmpty()) {
            add(player, "time_pact", t);
        }
        if (Targets.enemiesNear(player, 8).size() >= 5) {
            add(player, "time_surrounded", t);
        }
        // 眠らずに越えた夜：朝を迎えたとき、3日以上眠っていなければ一つ数える
        long day = level.getDayTime() % 24000;
        if (day < 40 && player.getStats().getValue(Stats.CUSTOM.get(Stats.TIME_SINCE_REST)) > 72000) {
            add(player, "sleepless_nights", 1);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_NEAR_DEATH.remove(event.getEntity().getUUID());
        WAS_EMPTY.remove(event.getEntity().getUUID());
    }

}
