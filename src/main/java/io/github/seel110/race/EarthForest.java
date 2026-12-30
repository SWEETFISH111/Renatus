package io.github.seel110.race;

import io.github.seel110.Renatus;
import io.github.seel110.combat.Targets;
import io.github.seel110.magic.MagicEffects;
import io.github.seel110.magic.MagicElement;
import io.github.seel110.skill.Scheduler;
import io.github.seel110.skill.Skill;
import io.github.seel110.smith.ForgeData;
import io.github.seel110.smith.ForgeMaterial;
import io.github.seel110.smith.Forging;
import io.github.seel110.smith.SmithText;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * ドワーフとエルフの進化の道の体の仕組み（2026-12-25。design/renatus-evolution-dwarf.md・renatus-evolution-elf.md）。
 * 数値は仮。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class EarthForest {

    private static final Map<UUID, Vec3> LAST_POS = new HashMap<>();
    private static final Map<UUID, Integer> STILL = new HashMap<>();
    private static final Map<UUID, long[]> LAVA = new HashMap<>();
    /** 炉やかまどを速める人と、その速さ（毎秒付け直す） */
    private static final Map<UUID, Double> FURNACE = new HashMap<>();
    private static final Map<UUID, Double> FURNACE_CARRY = new HashMap<>();
    /** 流しのエルフ：相手の中に残った魔素（相手 → [量, 消える時刻]） */
    private static final Map<UUID, double[]> RESIDUE = new HashMap<>();
    /** 山を担う者の岩：しばらくで元に戻る */
    private record TempBlock(ResourceKey<Level> dim, BlockPos pos, BlockState old, long until) {
    }

    private static final List<TempBlock> TEMP = new ArrayList<>();
    private static boolean flowing;

    public static final String ARROW_ELEMENT = "renatus_arrow_element";
    public static final String ARROW_DONE = "renatus_arrow_done";

    private EarthForest() {
    }

    // =====================================================================
    // 条件
    // =====================================================================

    /** 立ち止まっているか（前の1秒からほとんど動いていない） */
    public static boolean isStill(ServerPlayer player) {
        return STILL.getOrDefault(player.getUUID(), 0) >= 1;
    }

    /** 溶岩のそば（4ブロック以内）。1秒ごとに見直す */
    public static boolean lavaNear(ServerPlayer player) {
        long now = player.serverLevel().getGameTime();
        long[] c = LAVA.get(player.getUUID());
        if (c != null && now - c[0] < 20) {
            return c[1] == 1;
        }
        boolean found = player.isInLava();
        BlockPos center = player.blockPosition();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -4; dx <= 4 && !found; dx++) {
            for (int dy = -3; dy <= 3 && !found; dy++) {
                for (int dz = -4; dz <= 4 && !found; dz++) {
                    m.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    found = player.serverLevel().getFluidState(m).is(FluidTags.LAVA);
                }
            }
        }
        LAVA.put(player.getUUID(), new long[]{now, found ? 1 : 0});
        return found;
    }

    /** 森として数えるか：森を呼んだ場所の中。宵のエルフは夜・暗がり・地下・黒き森の中も */
    public static boolean countsAsForest(ServerPlayer player) {
        if (RaceZones.inAnyZone(player, "forest")) {
            return true;
        }
        if (RaceMechanics.has(player, "dusk_forest")) {
            return RaceConditions.nightLike(player) || RaceConditions.test(player, "dark") || RaceConditions.test(player, "underground")
                    || RaceZones.inAnyZone(player, "dark_forest");
        }
        return false;
    }

    // =====================================================================
    // 毎秒
    // =====================================================================

    static void everySecond(ServerPlayer player, Race race, Map<Holder<Attribute>, Double> mods, double[] dmg) {
        UUID id = player.getUUID();
        Vec3 last = LAST_POS.put(id, player.position());
        STILL.put(id, last != null && last.distanceToSqr(player.position()) < 0.02 ? STILL.getOrDefault(id, 0) + 1 : 0);
        long now = player.serverLevel().getGameTime();

        double furnace = race.param("furnace_speed", 0);
        if (furnace > 0) {
            FURNACE.put(id, furnace);
        } else {
            FURNACE.remove(id);
        }
        // 火を知る手：素材を持つと、その性質と質がなんとなく分かる
        if (race.has("furnace_hand") && now % 40 == 0) {
            ItemStack held = player.getMainHandItem();
            ForgeMaterial.ofMaterial(player.registryAccess(), held).ifPresent(m -> player.displayClientMessage(Component.literal(
                    "手触り：" + (m.properties().isEmpty() ? "くせのない素材" : SmithText.properties(m.properties()))
                            + (Forging.good(held) ? "・質のいい素材" : "")).withStyle(ChatFormatting.GOLD), true));
        }
        // 刻む手：自分の印の入った武具を使うと少し強い。大匠：全身そろえると、はっきり強い
        if (race.has("maker_mark") || race.has("own_set")) {
            double bonus = race.param("mark_bonus", 1.0);
            int own = 0;
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                if (ownWork(player, player.getItemBySlot(slot))) {
                    own++;
                }
            }
            if (race.has("maker_mark")) {
                if (ownWork(player, player.getMainHandItem())) {
                    RaceMechanics.addStat(mods, "attack", bonus);
                }
                RaceMechanics.addStat(mods, "armor", own * 0.5 * bonus);
            }
            if (race.has("own_set") && own == 4) {
                RaceMechanics.addStat(mods, "armor", 4);
                RaceMechanics.addStat(mods, "attack", 2);
                dmg[1] *= 1.1;
                dmg[0] *= 0.9;
            }
        }
        // 山を担う者：高い所にいるほど守りが上がる
        if (race.has("height_guard") && player.getY() > 64) {
            RaceMechanics.addStat(mods, "armor", Math.min(6, (player.getY() - 64) / 16.0 * race.param("height_guard", 1.0)));
        }
        // 深きドワーフ：地の声（鉱石と、地下に潜む生き物）
        if (race.has("earth_sense") && now % 100 == 0 && !io.github.seel110.stats.Passives.off(player, "earth_sense")) {
            earthSense(player, race);
        }
        // 巡りのエルフ：魔素を体に巡らせる。最大魔素が多いほど大きい
        if (race.has("mana_circulation")) {
            double k = Math.min(4, Mana.max(player) / 100.0 * race.param("circ", 1.0));
            RaceMechanics.addStat(mods, "attack", k);
            RaceMechanics.addStat(mods, "armor", k * 1.5);
            RaceMechanics.addStat(mods, "speed", k * 0.004);
        }
        // 古き森のエルフ：植物の育ちを速める
        if (race.has("plant_growth") && now % 100 == 0) {
            growPlants(player);
        }
    }

    private static boolean ownWork(ServerPlayer player, ItemStack stack) {
        return Forging.data(stack).flatMap(ForgeData::makerId).map(player.getUUID()::equals).orElse(false);
    }

    private static void earthSense(ServerPlayer player, Race race) {
        ServerLevel level = player.serverLevel();
        boolean under = !level.canSeeSky(player.blockPosition().above());
        int r = (int) race.param("sense_radius", 8);
        if (under || race.has("tremor_sense")) {
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(r),
                    e -> e instanceof Enemy && e.isAlive() && !level.canSeeSky(e.blockPosition().above()))) {
                e.addEffect(new MobEffectInstance(MobEffects.GLOWING, 60, 0, false, false));
            }
        }
        if (!under) {
            return;
        }
        Map<String, Integer> ores = new TreeMap<>();
        int ore = Math.min(8, r);
        BlockPos c = player.blockPosition();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -ore; dx <= ore; dx++) {
            for (int dy = -ore; dy <= ore; dy++) {
                for (int dz = -ore; dz <= ore; dz++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    BlockState s = level.getBlockState(m);
                    if (s.is(Tags.Blocks.ORES)) {
                        ores.merge(s.getBlock().getName().getString(), 1, Integer::sum);
                    }
                }
            }
        }
        // 知らせるのは、まわりの鉱石の顔ぶれが変わったときだけ（同じ内容を5秒ごとに出し続けない）
        String summary = ores.toString();
        String before = player.getPersistentData().getString("renatus_earthsense");
        player.getPersistentData().putString("renatus_earthsense", summary);
        if (!ores.isEmpty() && !summary.equals(before)) {
            StringBuilder sb = new StringBuilder("地の声：");
            ores.forEach((k, v) -> sb.append(k).append("×").append(v).append(" "));
            player.displayClientMessage(Component.literal(sb.toString().trim()).withStyle(ChatFormatting.GRAY), true);
        }
    }

    private static void growPlants(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        var random = player.getRandom();
        for (int i = 0; i < 6; i++) {
            BlockPos pos = player.blockPosition().offset(random.nextInt(9) - 4, random.nextInt(3) - 1, random.nextInt(9) - 4);
            BlockState s = level.getBlockState(pos);
            if (s.getBlock() instanceof BonemealableBlock b && !s.is(Blocks.GRASS_BLOCK) && b.isValidBonemealTarget(level, pos, s)
                    && random.nextFloat() < 0.35f) {
                b.performBonemeal(level, random, pos, s);
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 4, 0.3, 0.3, 0.3, 0);
            }
        }
    }

    // =====================================================================
    // 毎tick
    // =====================================================================

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 熔けた血：溶岩の中を少し泳げる
        if (player.isInLava() && RaceMechanics.has(player, "lava_swim")) {
            player.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 40, 0, true, false));
            if (player.zza > 0 || player.isSprinting() || player.tickCount % 5 == 0) {
                Vec3 look = player.getLookAngle();
                Vec3 v = player.getDeltaMovement();
                player.setDeltaMovement(v.x * 0.6 + look.x * 0.25, Math.max(v.y, look.y * 0.25), v.z * 0.6 + look.z * 0.25);
                player.hurtMarked = true;
            }
        }
        Double speed = FURNACE.get(player.getUUID());
        if (speed != null) {
            double carry = FURNACE_CARRY.getOrDefault(player.getUUID(), 0.0) + speed;
            int extra = (int) Math.floor(carry);
            FURNACE_CARRY.put(player.getUUID(), carry - extra);
            if (extra > 0) {
                speedFurnaces(player, Math.min(3, extra));
            }
        }
    }

    /** 名匠の道：まわり（5ブロック）の炉やかまどを、余分に回す */
    private static void speedFurnaces(ServerPlayer player, int extra) {
        ServerLevel level = player.serverLevel();
        BlockPos c = player.blockPosition();
        int cx = c.getX() >> 4;
        int cz = c.getZ() >> 4;
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int z = cz - 1; z <= cz + 1; z++) {
                if (!level.hasChunk(x, z)) {
                    continue;
                }
                for (BlockEntity be : level.getChunk(x, z).getBlockEntities().values()) {
                    if (be instanceof AbstractFurnaceBlockEntity furnace && be.getBlockPos().distSqr(c) <= 25) {
                        for (int i = 0; i < extra; i++) {
                            AbstractFurnaceBlockEntity.serverTick(level, be.getBlockPos(), be.getBlockState(), furnace);
                        }
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (TEMP.isEmpty() || event.getServer().getTickCount() % 10 != 0) {
            return;
        }
        Iterator<TempBlock> it = TEMP.iterator();
        while (it.hasNext()) {
            TempBlock t = it.next();
            ServerLevel level = event.getServer().getLevel(t.dim());
            if (level == null) {
                it.remove();
                continue;
            }
            if (level.getGameTime() >= t.until()) {
                restore(level, t);
                it.remove();
            }
        }
    }

    private static void restore(ServerLevel level, TempBlock t) {
        if (level.getBlockState(t.pos()).is(Blocks.TUFF)) {
            level.setBlockAndUpdate(t.pos(), t.old());
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.TUFF.defaultBlockState()),
                    t.pos().getX() + 0.5, t.pos().getY() + 0.5, t.pos().getZ() + 0.5, 4, 0.3, 0.3, 0.3, 0);
        }
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        for (TempBlock t : TEMP) {
            ServerLevel level = event.getServer().getLevel(t.dim());
            if (level != null) {
                restore(level, t);
            }
        }
        TEMP.clear();
    }

    /** 盛り上げた岩は、壊しても何も落とさない */
    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            for (Iterator<TempBlock> it = TEMP.iterator(); it.hasNext(); ) {
                TempBlock t = it.next();
                if (t.dim() == level.dimension() && t.pos().equals(event.getPos())) {
                    event.setCanceled(true);
                    level.setBlockAndUpdate(t.pos(), t.old());
                    it.remove();
                    return;
                }
            }
        }
    }

    /** 足元の岩を盛り上げる（空いている場所だけ。しばらくで元に戻る） */
    static int raise(ServerLevel level, BlockPos pos, int ticks) {
        BlockState old = level.getBlockState(pos);
        if (!old.canBeReplaced() || !old.getFluidState().isEmpty() && !old.getFluidState().is(FluidTags.WATER)) {
            return 0;
        }
        level.setBlockAndUpdate(pos, Blocks.TUFF.defaultBlockState());
        TEMP.add(new TempBlock(level.dimension(), pos.immutable(), old, level.getGameTime() + ticks));
        return 1;
    }

    // =====================================================================
    // 矢
    // =====================================================================

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getEntity() instanceof AbstractArrow arrow) || !(arrow.getOwner() instanceof ServerPlayer owner)
                || arrow.getPersistentData().getBoolean(ARROW_DONE)) {
            return;
        }
        arrow.getPersistentData().putBoolean(ARROW_DONE, true);
        if (RaceMechanics.has(owner, "wind_arrow")) {
            arrow.setDeltaMovement(arrow.getDeltaMovement().scale(RaceMechanics.param(owner, "arrow_speed", 1.5)));
            owner.serverLevel().sendParticles(ParticleTypes.CLOUD, arrow.getX(), arrow.getY(), arrow.getZ(), 3, 0.1, 0.1, 0.1, 0.02);
        }
        if (RaceMechanics.has(owner, "element_arrow")) {
            MagicElement element = arrowElement(owner);
            if (element != null) {
                if (Mana.consume(owner, RaceMechanics.param(owner, "arrow_mana", 3))) {
                    arrow.getPersistentData().putString(ARROW_ELEMENT, element.name());
                } else {
                    owner.displayClientMessage(Component.literal("魔素が足りず、矢に属性を乗せられなかった").withStyle(ChatFormatting.GRAY), true);
                }
            }
        }
    }

    /** 乗せる属性：選んだもの。「魔法に合わせる」なら今の魔法の属性 */
    static MagicElement arrowElement(ServerPlayer player) {
        String v = Evo.body(player).meta("arrow_element");
        if (v.isEmpty() || v.equals("none")) {
            return null;
        }
        if (v.equals("ring")) {
            MagicElement now = io.github.seel110.magic.Elements.current(player);
            for (MagicElement b : MagicElement.BASIC) {
                if (b == now) {
                    return now;
                }
            }
            return null;
        }
        try {
            return MagicElement.valueOf(v.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static void askArrowElement(ServerPlayer player) {
        RaceMechanics.choices(player, "矢に乗せる属性（いつでも選び直せる）", "arrow_element",
                new String[][]{{"fire", "火"}, {"water", "水"}, {"wind", "風"}, {"earth", "土"}, {"space", "空間"},
                        {"ring", "魔法の属性に合わせる"}, {"none", "乗せない"}});
    }

    static boolean chooseArrowElement(ServerPlayer player, String value) {
        if (!RaceMechanics.has(player, "element_arrow")) {
            return false;
        }
        if (!List.of("fire", "water", "wind", "earth", "space", "ring", "none").contains(value)) {
            return false;
        }
        Evo.update(player, b -> b.withMeta("arrow_element", value));
        player.displayClientMessage(Component.literal("矢に乗せる属性を選んだ"), true);
        return true;
    }

    // =====================================================================
    // ダメージ
    // =====================================================================

    @SubscribeEvent
    public static void onIncoming(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        DamageSource source = event.getSource();
        if (flowing) {
            return;
        }
        // 受ける側
        if (target instanceof ServerPlayer player) {
            // 鉄壁のドワーフ：盾を構えなくても、正面からの矢を弾く
            if (RaceMechanics.has(player, "iron_wall") && source.getDirectEntity() instanceof AbstractArrow arrow && !player.isBlocking()) {
                Vec3 to = arrow.position().subtract(player.position()).normalize();
                Vec3 look = player.getLookAngle();
                if (to.x * look.x + to.z * look.z > 0.4) {
                    event.setCanceled(true);
                    arrow.discard();
                    player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1f, 0.8f);
                    player.serverLevel().sendParticles(ParticleTypes.CRIT, arrow.getX(), arrow.getY(), arrow.getZ(), 6, 0.1, 0.1, 0.1, 0.1);
                    return;
                }
            }
            // 射手：近づかれると脆い
            double frail = RaceMechanics.param(player, "close_frail", 0);
            if (frail > 0 && source.getEntity() instanceof LivingEntity a && source.getDirectEntity() == a && a.distanceTo(player) < 4) {
                event.setAmount(event.getAmount() * (float) (1 + frail));
            }
        }
        // 黒き森の中：敵の守りが下がる
        UUID darkOwner = RaceZones.owner(target, "dark_forest");
        if (darkOwner != null && !darkOwner.equals(target.getUUID()) && target.level() instanceof ServerLevel level) {
            ServerPlayer owner = level.getServer().getPlayerList().getPlayer(darkOwner);
            if (owner != null && Targets.isEnemy(owner, target)) {
                event.setAmount(event.getAmount() * 1.2f);
            }
        }
        // 攻める側
        if (!(source.getEntity() instanceof ServerPlayer attacker)) {
            return;
        }
        // 森の射手：森の中ではよく当たる（矢が強い）
        if (source.getDirectEntity() instanceof AbstractArrow arrow) {
            if (RaceMechanics.has(attacker, "wind_arrow") && RaceConditions.test(attacker, "forest")) {
                event.setAmount(event.getAmount() * (float) (1 + RaceMechanics.param(attacker, "arrow_forest", 0.25)));
            }
            String el = arrow.getPersistentData().getString(ARROW_ELEMENT);
            if (!el.isEmpty()) {
                MagicElement element = MagicElement.valueOf(el);
                float power = (float) (2.5 * Skill.magicPower(attacker));
                arrow.getPersistentData().remove(ARROW_ELEMENT);
                Scheduler.later(1, () -> {
                    if (target.isAlive()) {
                        flowing = true;
                        try {
                            MagicEffects.with(MagicEffects.Delivery.IMBUE, () -> MagicEffects.strike(attacker, target, element, power, MagicEffects.Form.BOLT));
                        } finally {
                            flowing = false;
                        }
                    }
                });
            }
            return;
        }
        // 錬りのエルフ：魔素流し。素手だけ（武器では決してできない）。防具を無視して内側から壊す
        if (source.getDirectEntity() == attacker && RaceMechanics.has(attacker, "mana_flow") && attacker.getMainHandItem().isEmpty()
                && Mana.current(attacker) >= 2) {
            Mana.consume(attacker, 2);
            double power = RaceMechanics.param(attacker, "flow", 1.0) * (1.5 + Math.min(10, Mana.current(attacker) / 20.0));
            double burst = 0;
            if (RaceMechanics.has(attacker, "mana_residue")) {
                double[] r = RESIDUE.get(target.getUUID());
                long now = attacker.serverLevel().getGameTime();
                if (r != null && r[1] >= now) {
                    burst = r[0] * 2;
                    RESIDUE.remove(target.getUUID());
                } else {
                    RESIDUE.put(target.getUUID(), new double[]{power * 0.6, now + 120});
                }
            }
            float total = (float) (power + burst);
            boolean big = burst > 0;
            Scheduler.later(1, () -> {
                if (!target.isAlive()) {
                    return;
                }
                flowing = true;
                try {
                    target.invulnerableTime = 0;
                    target.hurt(RaceMechanics.source(attacker, "mana_flow"), total);
                } finally {
                    flowing = false;
                }
                ServerLevel level = attacker.serverLevel();
                level.sendParticles(big ? ParticleTypes.SONIC_BOOM : ParticleTypes.ENCHANTED_HIT, target.getX(), target.getY() + target.getBbHeight() / 2,
                        target.getZ(), big ? 1 : 10, 0.2, 0.3, 0.2, 0.1);
                if (big) {
                    level.playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 1f, 0.6f);
                }
            });
        }
    }

    // =====================================================================
    // 狙われにくさ
    // =====================================================================

    @SubscribeEvent
    public static void onTargeted(LivingChangeTargetEvent event) {
        if (!(event.getNewAboutToBeSetTarget() instanceof ServerPlayer player) || !(event.getEntity() instanceof Mob mob)) {
            return;
        }
        boolean hidden = (RaceMechanics.has(player, "dark_stealth") && RaceConditions.test(player, "underground") && RaceConditions.test(player, "dark"))
                || player.getUUID().equals(RaceZones.owner(player, "dark_forest"));
        if (hidden && mob.distanceTo(player) > 5 && mob.getTarget() != player) {
            event.setCanceled(true);
        }
    }

    static void forget(UUID id) {
        LAST_POS.remove(id);
        STILL.remove(id);
        LAVA.remove(id);
        FURNACE.remove(id);
        FURNACE_CARRY.remove(id);
    }
}
