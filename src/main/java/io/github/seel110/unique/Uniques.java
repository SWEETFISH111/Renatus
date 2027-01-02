package io.github.seel110.unique;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.artifice.Stones;
import io.github.seel110.growth.Growth;
import io.github.seel110.growth.Rank;
import io.github.seel110.job.Job;
import io.github.seel110.job.JobNode;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.resistance.ResistanceType;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * ユニーク個体（設計メモ9章の第一歩）。
 * - 区画（512×512）ごとに、新しいチャンクが生まれたとき種を置くか判定して台帳に載せる。実体は、近くにプレイヤーが来たら出す
 * - 初期リスから遠いほど強い（成長の速さと、生まれたときの段階）
 * - 縄張り（中心と半径。段階で広がる）の中を守り、入ってきた相手を襲う
 * - 狩った相手のEPの一部を蓄えて育ち、段階が上がる。読み込まれていない間も、台帳の上で1日ごとに育つ
 * - 職業を一つ持ち、育つとそのツリーのマスを取っていく（模倣はしっかり、異形は浅く体の力で補う）
 * - 倒されると蓄えたEPと魂の格（個体ごとに一度）が入り、しばらくして同じ区画に次の個体が生まれる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Uniques {

    public static final String TAG = "renatus_unique";
    private static final int REGION_SHIFT = 8; // 256ブロック（2026-12-29 ちびちゃん：少なすぎる。512→256）
    private static final double SEED_CHANCE = 0.6;
    private static final int DIMENSION_CAP = 400;
    /** 段階が上がるのに必要な、蓄えたEP（第2・3・4段階） */
    static final double[] STAGE_EP = {0, 0, 800, 6000, 40000};
    private static final double EP_CAP = 60000;
    /** 倒されてから次の個体が生まれるまで（ゲーム内3日） */
    private static final long RESPAWN_TICKS = 1L * 24000; // 3日→1日（2026-12-29）
    /** 段階ごとの体力の倍率（index＝段階） */
    private static final double[] HP_MULT = {1, 2.5, 5, 10, 20};

    private static final ResourceLocation MOD_HP = id("unique_hp");
    private static final ResourceLocation MOD_ATK = id("unique_attack");
    private static final ResourceLocation MOD_ARMOR = id("unique_armor");
    private static final ResourceLocation MOD_KB = id("unique_knockback");
    private static final ResourceLocation MOD_SCALE = id("unique_scale");
    private static final ResourceLocation MOD_RES = id("unique_resist");
    private static final String MOD_NODE = "unique_node_";

    /** ユニークが初めて姿を現す日（0始まり。2＝三日目） */
    private static final long FIRST_APPEAR_DAY = 2;
    /** スポーン地点からこの距離（ブロック）の内側には、ユニークが湧かない（仮） */
    private static final double SPAWN_SAFE_RADIUS = 256;
    /** ユニークを討ち取ったときの糧の倍率（仮） */
    private static final double UNIQUE_EP_BONUS = 2.0;
    private static final Map<UUID, ServerBossEvent> BARS = new HashMap<>();
    private static final Map<UUID, Set<UUID>> CONTRIBUTORS = new HashMap<>();
    /** 討ち取ったユニーク → 分け前を受け取った人（パーティの糧の分け合いで二重にしないため。次のtickで消える） */
    private static final Map<UUID, Set<UUID>> SHARED = new HashMap<>();

    /** このユニークの分け前を受け取った人（パーティの分け合いから一度だけ読み出す） */
    public static Set<UUID> takeShared(UUID dead) {
        Set<UUID> set = SHARED.remove(dead);
        return set == null ? Set.of() : set;
    }
    /** 読み込まれているはずなのに実体が見つからない時間（台帳のID → tick） */
    private static final Map<UUID, Integer> MISSING = new HashMap<>();

    private Uniques() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    // ===================================================================
    // 見分ける
    // ===================================================================

    public static boolean isUnique(Entity entity) {
        return entity.getPersistentData().hasUUID(TAG);
    }

    public static Optional<UniqueRecord> record(Entity entity) {
        if (!isUnique(entity) || !(entity.level() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        return Optional.ofNullable(UniqueLedger.get(level).records.get(entity.getPersistentData().getUUID(TAG)));
    }

    public static long regionOf(BlockPos pos) {
        return (((long) (pos.getX() >> REGION_SHIFT)) << 32) ^ ((pos.getZ() >> REGION_SHIFT) & 0xFFFFFFFFL);
    }

    // ===================================================================
    // 遠さと成長
    // ===================================================================

    static double distance(ServerLevel level, BlockPos pos) {
        BlockPos spawn = level.getServer().overworld().getSharedSpawnPos();
        double scale = level.dimension() == Level.NETHER ? 8 : 1;
        double dx = pos.getX() * scale - spawn.getX();
        double dz = pos.getZ() * scale - spawn.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** 遠いほど育ちやすい（ゆるやかに。1000ブロックで×1.35、1万で×2.2） */
    static double growthMult(ServerLevel level, BlockPos pos) {
        return 1 + 0.5 * Math.log(1 + distance(level, pos) / 1000.0);
    }

    static double dailyGrowth(ServerLevel level, UniqueRecord r) {
        return (20 + 30 * r.stage) * growthMult(level, r.center);
    }

    static int initialStage(ServerLevel level, BlockPos pos, RandomSource random) {
        double d = distance(level, pos);
        if (d > 10000 && random.nextFloat() < 0.3f) {
            return 3;
        }
        if (d > 6000 || (d > 2000 && random.nextFloat() < 0.3f)) {
            return 2;
        }
        return 1;
    }

    /** 段階を上げ、マスを取る。段階が上がったら true */
    /** ユニークの体が最後に進化した時（呼ばれた魂の条件。2026-12-27） */
    private static final Map<UUID, Long> LAST_EVOLVED = new HashMap<>();

    public static long lastEvolved(UUID entity) {
        return LAST_EVOLVED.getOrDefault(entity, Long.MIN_VALUE / 2);
    }

    static boolean evolve(ServerLevel level, UniqueRecord r) {
        r.ep = Math.min(EP_CAP, r.ep);
        boolean up = false;
        while (r.stage < 4 && r.ep >= STAGE_EP[r.stage + 1]) {
            r.stage++;
            up = true;
        }
        if (up && r.entity != null) {
            LAST_EVOLVED.put(r.entity, level.getGameTime());
        }
        learn(level, r);
        return up;
    }

    /** そのときに取っているはずのマスの数（模倣はしっかり、異形は浅く） */
    public static int nodeTarget(UniqueRecord r) {
        if (r.mimic) {
            return Math.min(28, 2 + 3 * (r.stage - 1) + (int) (Math.sqrt(r.ep) / 12));
        }
        return Math.min(8, 1 + 2 * (r.stage - 1));
    }

    static Optional<Job> job(ServerLevel level, ResourceLocation id) {
        return level.registryAccess().registry(RenatusRegistries.JOB).flatMap(reg -> reg.getOptional(id));
    }

    /** プレイヤーと同じ前提の決まりで、マスを1つずつ取っていく（技のあるマスを選びやすい） */
    static void learn(ServerLevel level, UniqueRecord r) {
        Optional<Job> jobOpt = job(level, r.job);
        if (jobOpt.isEmpty()) {
            return;
        }
        Job job = jobOpt.get();
        RandomSource random = level.getRandom();
        int target = nodeTarget(r);
        while (r.learned.size() < target) {
            Set<String> have = new HashSet<>(r.learned);
            List<String> candidates = new ArrayList<>();
            List<Integer> weights = new ArrayList<>();
            for (Map.Entry<String, JobNode> e : job.nodes().entrySet()) {
                if (have.contains(e.getKey())) {
                    continue;
                }
                if (!e.getValue().requirementsMet(job, r.job, id -> id.equals(r.job) ? have : Set.of())) {
                    continue;
                }
                candidates.add(e.getKey());
                weights.add(MobTechniques.get(r.job, e.getKey()) != null ? 4 : 1);
            }
            if (candidates.isEmpty()) {
                break;
            }
            int total = weights.stream().mapToInt(Integer::intValue).sum();
            int pick = random.nextInt(total);
            for (int i = 0; i < candidates.size(); i++) {
                pick -= weights.get(i);
                if (pick < 0) {
                    r.learned.add(candidates.get(i));
                    break;
                }
            }
        }
    }

    // ===================================================================
    // 種を置く
    // ===================================================================

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        // もう生まれていたチャンクでも、まだ判定していない区画なら判定する（ユニークができる前に歩いた所にも湧くように）
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) {
            return;
        }
        if (level.dimension() != Level.OVERWORLD && level.dimension() != Level.NETHER) {
            return;
        }
        int x = chunk.getPos().getMiddleBlockX();
        int z = chunk.getPos().getMiddleBlockZ();
        BlockPos probe = new BlockPos(x, 64, z);
        long region = regionOf(probe);
        UniqueLedger ledger = UniqueLedger.get(level);
        if (ledger.judged.contains(region)) {
            return;
        }
        ledger.judged.add(region);
        ledger.setDirty();
        if (ledger.records.size() >= DIMENSION_CAP || level.getRandom().nextDouble() > SEED_CHANCE) {
            return;
        }
        int y = level.dimension() == Level.NETHER ? 64 : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
        seed(level, new BlockPos(x, y, z), null, 0, true);
    }

    /**
     * 種を置く（台帳に新しい個体を載せる）。type が null なら、その世界に合う種類から重みで選ぶ。
     *
     * @param history 後から生まれた場所でも「昔からいた」ことにするか
     */
    public static UniqueRecord seed(ServerLevel level, BlockPos center, EntityType<?> type, int stage, boolean history) {
        return seed(level, center, type, stage, history, false);
    }

    /** @param debug コマンドで呼んだ個体（区画の個体と入れ替えない） */
    public static UniqueRecord seed(ServerLevel level, BlockPos center, EntityType<?> type, int stage, boolean history, boolean debug) {
        // スポーン地点のまわり（オーバーワールドでだけ）には湧かない。コマンドで置くときは除く
        if (!debug && level.dimension() == Level.OVERWORLD && distance(level, center) < SPAWN_SAFE_RADIUS) {
            return null;
        }
        RandomSource random = level.getRandom();
        boolean nether = level.dimension() == Level.NETHER;
        UniqueKind kind = null;
        if (type == null) {
            List<EntityType<?>> types = new ArrayList<>();
            List<Integer> weights = new ArrayList<>();
            for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
                UniqueKind k = UniqueKind.of(t);
                if (k != null && k.nether() == nether && k.weight() > 0 && !k.jobs().isEmpty()) {
                    types.add(t);
                    weights.add(k.weight());
                }
            }
            if (types.isEmpty()) {
                return null;
            }
            int pick = random.nextInt(weights.stream().mapToInt(Integer::intValue).sum());
            for (int i = 0; i < types.size(); i++) {
                pick -= weights.get(i);
                if (pick < 0) {
                    type = types.get(i);
                    break;
                }
            }
        }
        kind = UniqueKind.of(type);
        if (kind == null || kind.jobs().isEmpty()) {
            return null;
        }
        UniqueRecord r = new UniqueRecord();
        r.id = UUID.randomUUID();
        r.type = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        r.job = kind.jobs().get(random.nextInt(kind.jobs().size()));
        r.mimic = switch (kind.path()) {
            case "mimic" -> true;
            case "aberrant" -> false;
            default -> random.nextBoolean();
        };
        r.name = UniqueNames.make(random);
        r.center = center.immutable();
        r.region = debug ? random.nextLong() | (1L << 62) : regionOf(center);
        r.stage = stage > 0 ? Mth.clamp(stage, 1, 4) : initialStage(level, center, random);
        r.ep = STAGE_EP[r.stage];
        long day = level.getGameTime() / 24000;
        if (history) {
            r.ep += Math.min(day, 30) * dailyGrowth(level, r) * 0.5;
        }
        r.lastDay = day;
        evolve(level, r);
        UniqueLedger.get(level).put(r);
        return r;
    }

    // ===================================================================
    // 台帳の見回り（5秒に一度）：育てる・出す・次の個体
    // ===================================================================

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime() % 100 != 0) {
            return;
        }
        UniqueLedger ledger = UniqueLedger.get(level);
        if (ledger.records.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        long day = now / 24000;
        if (now % 600 == 0) {
            UniqueFeuds.loadedTick(level, ledger); // 食い合い（30秒ごと）
        }
        List<UniqueRecord> reborn = new ArrayList<>();
        for (UniqueRecord r : new ArrayList<>(ledger.records.values())) {
            if (!r.alive) {
                if (now >= r.respawnAt) {
                    reborn.add(r);
                }
                continue;
            }
            Entity entity = r.entity == null ? null : level.getEntity(r.entity);
            // 読み込まれていない間の成長（1日ごと。追いつくのは20日ぶんまで）
            if (day > r.lastDay) {
                if (entity == null) {
                    r.ep += Math.min(day - r.lastDay, 20) * dailyGrowth(level, r);
                    evolve(level, r);
                    UniqueFeuds.daily(level, ledger, r); // 誰もいない場所での食い合い（2027-01-02）
                }
                r.lastDay = day;
                ledger.setDirty();
            }
            if (entity != null) {
                MISSING.remove(r.id);
                continue;
            }
            if (!level.isLoaded(r.center) || level.getNearestPlayer(r.center.getX(), r.center.getY(), r.center.getZ(), 96, false) == null) {
                continue;
            }
            if (r.entity != null) {
                // 一度出た個体が、読み込まれているのに見つからない：1分待ってから出し直す
                int missing = MISSING.merge(r.id, 100, Integer::sum);
                if (missing < 1200) {
                    continue;
                }
                MISSING.remove(r.id);
            }
            // 最初のユニークが姿を現すのは、世界の三日目から（それまでは台帳の上で育つだけ）
            if (r.entity == null && level.getServer().overworld().getDayTime() / 24000L < FIRST_APPEAR_DAY) {
                continue;
            }
            // 前に生まれてしまった、スポーン地点のまわりの個体も姿を現さない
            if (r.entity == null && level.dimension() == Level.OVERWORLD && distance(level, r.center) < SPAWN_SAFE_RADIUS) {
                continue;
            }
            spawn(level, r);
        }
        for (UniqueRecord old : reborn) {
            // 倒された個体は、次を置く前に必ず台帳から外す（2026-12-31：区画の大きさを変えた前の個体は区画がずれていて、
            // 入れ替わらずに残り、5秒ごとに新しい個体が置かれ続けていた）
            ledger.remove(old);
            seed(level, old.center, null, 0, false);
        }
    }

    /** 実体を出す */
    public static Mob spawn(ServerLevel level, UniqueRecord r) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(r.type);
        BlockPos at = findStand(level, r.center);
        // 出し直すとき、前の実体の印を先に外す（入ってくる新しい実体が「古い実体」として弾かれないように）
        r.entity = null;
        Entity e = type.spawn(level, at, MobSpawnType.EVENT);
        if (!(e instanceof Mob mob)) {
            if (e != null) {
                e.discard();
            }
            return null;
        }
        r.entity = mob.getUUID();
        mob.getPersistentData().putUUID(TAG, r.id);
        mob.setPersistenceRequired();
        farStrength(mob);
        apply(mob, r, true);
        UniqueLedger.get(level).setDirty();
        return mob;
    }

    private static BlockPos findStand(ServerLevel level, BlockPos center) {
        for (int dy = 0; dy < 40; dy++) {
            for (int sign : new int[]{1, -1}) {
                BlockPos p = center.above(dy * sign);
                if (level.isInWorldBounds(p) && level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()
                        && level.getBlockState(p.below()).isSolid()) {
                    return p;
                }
            }
        }
        return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, center);
    }

    /** 段階・道・取ったマスを体に反映する */
    public static void apply(Mob mob, UniqueRecord r, boolean heal) {
        double hpMult = HP_MULT[r.stage] * (r.mimic ? 0.8 : 1.3);
        modifier(mob, Attributes.MAX_HEALTH, MOD_HP, hpMult - 1, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        modifier(mob, Attributes.ATTACK_DAMAGE, MOD_ATK, 2.0 * r.stage * (r.mimic ? 1 : 1.5), AttributeModifier.Operation.ADD_VALUE);
        modifier(mob, Attributes.ARMOR, MOD_ARMOR, 2.0 * r.stage, AttributeModifier.Operation.ADD_VALUE);
        modifier(mob, Attributes.KNOCKBACK_RESISTANCE, MOD_KB, Math.min(0.8, 0.2 * r.stage), AttributeModifier.Operation.ADD_VALUE);
        modifier(mob, Attributes.SCALE, MOD_SCALE, r.mimic ? 0 : 0.15 * r.stage, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        var physical = RenatusAttributes.RESISTANCES.get(ResistanceType.PHYSICAL);
        if (physical != null) {
            modifier(mob, physical, MOD_RES, r.mimic ? 0 : Math.max(0, r.stage - 1), AttributeModifier.Operation.ADD_VALUE);
        }
        // 育ちきったユニーク（4段目）だけが魂を持つ（1.0.69。壁は MobElements.specialWall で10まで）
        var soulRes = RenatusAttributes.RESISTANCES.get(ResistanceType.SOUL);
        var soulAtk = RenatusAttributes.ATTACK_POINTS.get(ResistanceType.SOUL);
        int soul = !r.mimic && r.stage >= 4 ? 8 : 0;
        if (soulRes != null) {
            modifier(mob, soulRes, id("unique_soul_res"), soul, AttributeModifier.Operation.ADD_VALUE);
        }
        if (soulAtk != null) {
            modifier(mob, soulAtk, id("unique_soul_atk"), soul, AttributeModifier.Operation.ADD_VALUE);
        }
        // 取ったマスのステータス（プレイヤーと同じ中身）
        Map<Holder<Attribute>, Double> sums = new HashMap<>();
        job((ServerLevel) mob.level(), r.job).ifPresent(job -> {
            for (String node : r.learned) {
                job.node(node).ifPresent(n -> n.attributes().forEach((attr, v) -> sums.merge(attr, v, Double::sum)));
            }
        });
        sums.forEach((attr, v) -> modifier(mob, attr, id(MOD_NODE + attr.unwrapKey().map(k -> k.location().getPath()).orElse("x")),
                v, AttributeModifier.Operation.ADD_VALUE));
        if (heal) {
            mob.setHealth(mob.getMaxHealth());
        } else if (mob.getHealth() > mob.getMaxHealth()) {
            mob.setHealth(mob.getMaxHealth());
        }
        ChatFormatting color = switch (r.stage) {
            case 1 -> ChatFormatting.WHITE;
            case 2 -> ChatFormatting.YELLOW;
            case 3 -> ChatFormatting.GOLD;
            default -> ChatFormatting.DARK_RED;
        };
        mob.setCustomName(Component.literal(r.name).withStyle(color));
        mob.setCustomNameVisible(false);
        sendGlow(mob, r);
    }

    /** 光る輪郭の段を、近くのプレイヤーへ（化けているユニークは光らない。2026-12-30） */
    static void sendGlow(Mob mob, UniqueRecord r) {
        if (mob.level() instanceof ServerLevel) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayersTrackingEntity(mob,
                    new io.github.seel110.network.HunterPayloads.UniqueGlow(mob.getId(), r.mimic ? 0 : r.stage));
        }
    }

    @SubscribeEvent
    public static void onStartTracking(net.neoforged.neoforge.event.entity.player.PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof Mob mob && isUnique(mob) && event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp
                && mob.level() instanceof ServerLevel level) {
            UniqueRecord r = UniqueLedger.get(level).records.get(mob.getPersistentData().getUUID(TAG));
            if (r != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                        new io.github.seel110.network.HunterPayloads.UniqueGlow(mob.getId(), r.mimic ? 0 : r.stage));
            }
        }
    }

    private static void modifier(Mob mob, Holder<Attribute> attr, ResourceLocation id, double amount, AttributeModifier.Operation op) {
        AttributeInstance inst = mob.getAttribute(attr);
        if (inst == null) {
            return;
        }
        inst.removeModifier(id);
        if (amount != 0) {
            inst.addPermanentModifier(new AttributeModifier(id, amount, op));
        }
    }

    public static Component title(ServerLevel level, UniqueRecord r) {
        Component job = Component.translatable("job." + r.job.getNamespace() + "." + r.job.getPath());
        return Component.literal(r.name + " ・ ").append(job).append("の" + BuiltInRegistries.ENTITY_TYPE.get(r.type).getDescription().getString())
                .append(" ・ " + (r.mimic ? "模倣" : "異形") + " ・ 第" + r.stage + "段階");
    }

    // ===================================================================
    // 実体の出入り・縄張り・ボスバー
    // ===================================================================

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !isUnique(event.getEntity()) || !(event.getEntity() instanceof Mob mob)) {
            return;
        }
        UniqueRecord r = UniqueLedger.get(level).records.get(mob.getPersistentData().getUUID(TAG));
        if (r == null || !r.alive || (r.entity != null && !r.entity.equals(mob.getUUID()))) {
            // 台帳にない・倒された・出し直した後の古い実体は消す
            event.setCanceled(true);
            return;
        }
        r.entity = mob.getUUID();
        mob.setPersistenceRequired();
        // 前からいた個体も、どこでも20000m相当の強さに（一度だけ）
        farStrength(mob);
        apply(mob, r, false);
    }

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level) || !isUnique(mob)) {
            return;
        }
        Optional<UniqueRecord> rec = record(mob);
        if (!mob.isDeadOrDying() && (rec.isEmpty() || !rec.get().alive || (rec.get().entity != null && !rec.get().entity.equals(mob.getUUID())))) {
            // 台帳にない・倒された・入れ替わった後のユニークの実体（上の不具合で残ったもの）は、静かに消す
            if (mob.tickCount % 20 == 0) {
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.SOUL, mob.getX(), mob.getY() + 1, mob.getZ(), 12, 0.4, 0.6, 0.4, 0.02);
                mob.discard();
            }
            return;
        }
        if (rec.isEmpty()) {
            return;
        }
        UniqueRecord r = rec.get();
        if (mob.tickCount % 5 == 0) {
            UniqueBrain.think(mob, r);
        }
        if (mob.tickCount % 20 == 0) {
            territory(level, mob, r);
            bossBar(level, mob, r);
            restWhenCalm(mob);
        }
    }

    /**
     * 縄張りの広さ：スポーン地点の近くほど狭い（2026-12-31 ちびちゃん：序盤は勝てないが避けられる）。
     * スポーン地点で8ブロック、5000mで元の広さ
     */
    public static int radius(ServerLevel level, UniqueRecord r) {
        double near = Mth.clamp(distance(level, r.center) / 5000.0, 0, 1);
        return (int) Math.round(8 + (r.radius() - 8) * near);
    }

    /** ユニークの強さは、どこにいても20000m相当（最大）（2026-12-31 ちびちゃん） */
    public static final double UNIQUE_DISTANCE = 20000;
    private static final String FAR_TAG = "renatus_unique_far";

    static void farStrength(Mob mob) {
        if (mob.getPersistentData().getBoolean(FAR_TAG)) {
            return;
        }
        mob.getPersistentData().putBoolean(FAR_TAG, true);
        mob.setData(io.github.seel110.monster.MobVariants.VIGOR, 0.0);
        io.github.seel110.monster.MobVariants.rollVigor(mob, UNIQUE_DISTANCE);
        io.github.seel110.monster.MobElements.roll(mob, UNIQUE_DISTANCE);
    }

    /** 戦っていない間（10秒、殴りも殴られもしていない）は、1秒に最大体力の2%ずつ戻る（2026-12-31 ちびちゃん） */
    public static final int CALM_TICKS = 200;
    public static final float CALM_HEAL = 0.02f;

    static void restWhenCalm(Mob mob) {
        int now = mob.tickCount;
        int lastHurt = mob.getLastHurtByMobTimestamp();
        int lastHit = mob.getLastHurtMobTimestamp();
        boolean calm = (lastHurt == 0 || now - lastHurt > CALM_TICKS) && (lastHit == 0 || now - lastHit > CALM_TICKS) && mob.getTarget() == null;
        if (calm && mob.getHealth() < mob.getMaxHealth()) {
            mob.heal(mob.getMaxHealth() * CALM_HEAL);
        }
    }

    private static void territory(ServerLevel level, Mob mob, UniqueRecord r) {
        int radius = radius(level, r);
        double homeDist = Math.sqrt(mob.blockPosition().distSqr(r.center));
        LivingEntity target = mob.getTarget();
        if (target != null && !UniqueFeuds.feuding(mob, target) && Math.sqrt(target.blockPosition().distSqr(r.center)) > radius * 2.5) {
            mob.setTarget(null);
            target = null;
        }
        if (target == null) {
            // 縄張りの中の、自分以外のすべての生き物を襲う（同じ種族でも。2026-12-25 ちびちゃん）。いちばん近いものから
            LivingEntity prey = null;
            double best = Double.MAX_VALUE;
            for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(Math.min(radius, 32)),
                    e -> isPrey(mob, e) && Math.sqrt(e.blockPosition().distSqr(r.center)) <= radius)) {
                double d = mob.distanceToSqr(e);
                if (d < best && mob.hasLineOfSight(e)) {
                    best = d;
                    prey = e;
                }
            }
            if (prey != null) {
                mob.setTarget(prey);
                return;
            }
            if (homeDist > radius) {
                mob.getNavigation().moveTo(r.center.getX() + 0.5, r.center.getY(), r.center.getZ() + 0.5, 1.0);
            } else if (mob.getRandom().nextInt(8) == 0 && mob.getNavigation().isDone()) {
                double a = mob.getRandom().nextDouble() * Math.PI * 2;
                double d = mob.getRandom().nextDouble() * radius * 0.7;
                mob.getNavigation().moveTo(r.center.getX() + Math.cos(a) * d, r.center.getY(), r.center.getZ() + Math.sin(a) * d, 0.8);
            }
        }
    }

    /** ユニークの獲物になるか：自分以外の生き物すべて（クリエイティブ・観戦中の人、防具立て、透明なものは除く） */
    static boolean isPrey(Mob self, LivingEntity e) {
        if (e == self || !e.isAlive() || e.isSpectator() || e.isInvisible() || e instanceof net.minecraft.world.entity.decoration.ArmorStand) {
            return false;
        }
        if (e instanceof Player p) {
            return !p.isCreative();
        }
        return true;
    }

    private static void bossBar(ServerLevel level, Mob mob, UniqueRecord r) {
        ServerBossEvent bar = BARS.computeIfAbsent(mob.getUUID(), k -> new ServerBossEvent(title(level, r),
                switch (r.stage) {
                    case 1 -> BossEvent.BossBarColor.WHITE;
                    case 2 -> BossEvent.BossBarColor.YELLOW;
                    case 3 -> BossEvent.BossBarColor.RED;
                    default -> BossEvent.BossBarColor.PURPLE;
                }, BossEvent.BossBarOverlay.NOTCHED_10));
        bar.setName(title(level, r));
        bar.setProgress(Mth.clamp(mob.getHealth() / mob.getMaxHealth(), 0, 1));
        Set<UUID> fighting = CONTRIBUTORS.getOrDefault(mob.getUUID(), Set.of());
        for (ServerPlayer p : level.players()) {
            boolean show = p.distanceTo(mob) < 40 && (mob.getTarget() == p || fighting.contains(p.getUUID()));
            if (show) {
                bar.addPlayer(p);
            } else {
                bar.removePlayer(p);
            }
        }
    }

    /**
     * ユニークは別の種類に変わらない（ゾンビが溺れてドラウンドに、など）。
     * 変わると名前だけ写った別の実体が残り、元の個体は「見つからない」扱いで出し直され、また溺れて増えていた。
     */
    @SubscribeEvent
    public static void onConvert(net.neoforged.neoforge.event.entity.living.LivingConversionEvent.Pre event) {
        if (isUnique(event.getEntity())) {
            event.setCanceled(true);
            event.setConversionTimer(1200);
        }
    }

    /** ユニークが世界から外れたら（読み込み外・消滅・出し直し・ワールド移動）、帯を閉じる */
    @SubscribeEvent
    public static void onLeave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide() && BARS.containsKey(event.getEntity().getUUID())) {
            closeBar(event.getEntity());
        }
    }

    /** 1秒ごと：持ち主のいなくなった帯と、別の世界へ移った・ログアウトした人を帯から外す */
    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (BARS.isEmpty() || event.getServer().getTickCount() % 20 != 0) {
            return;
        }
        for (UUID id : new ArrayList<>(BARS.keySet())) {
            Entity mob = null;
            for (ServerLevel level : event.getServer().getAllLevels()) {
                mob = level.getEntity(id);
                if (mob != null) {
                    break;
                }
            }
            ServerBossEvent bar = BARS.get(id);
            if (mob == null || !mob.isAlive() || mob.isRemoved()) {
                BARS.remove(id);
                bar.removeAllPlayers();
                continue;
            }
            for (ServerPlayer p : new ArrayList<>(bar.getPlayers())) {
                if (p.hasDisconnected() || p.isRemoved() || p.level() != mob.level() || p.distanceTo(mob) >= 40) {
                    bar.removePlayer(p);
                }
            }
        }
    }

    private static void closeBar(Entity mob) {
        ServerBossEvent bar = BARS.remove(mob.getUUID());
        if (bar != null) {
            bar.removeAllPlayers();
        }
    }

    // ===================================================================
    // 育つ（狩る）・倒される
    // ===================================================================

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        if (!isUnique(event.getEntity())) {
            return;
        }
        // 戦った人：本人の攻撃に加えて、使い魔・手下・飼い慣らした生き物の攻撃も持ち主の手柄（2026-12-27）
        net.minecraft.world.entity.Entity src = event.getSource().getEntity();
        UUID who = src instanceof ServerPlayer player ? player.getUUID() : src == null ? null : io.github.seel110.artifice.Barriers.masterOf(src);
        if (who != null) {
            CONTRIBUTORS.computeIfAbsent(event.getEntity().getUUID(), k -> new HashSet<>()).add(who);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (!(dead.level() instanceof ServerLevel level)) {
            return;
        }
        // ユニークが狩った：相手のEPの一部だけを蓄える（EPを増やさない）
        if (event.getSource().getEntity() instanceof Mob killer && isUnique(killer) && !isUnique(dead)) {
            record(killer).ifPresent(r -> {
                r.ep += Growth.epOf(dead) * Growth.EP_SHARE;
                boolean up = evolve(level, r);
                apply(killer, r, false);
                UniqueLedger.get(level).setDirty();
                if (up) {
                    level.players().stream().filter(p -> p.distanceTo(killer) < 48).forEach(p ->
                            p.sendSystemMessage(Component.literal("《" + r.name + "が進化した……第" + r.stage + "段階》").withStyle(ChatFormatting.DARK_RED)));
                }
            });
        }
        if (!isUnique(dead)) {
            return;
        }
        // ユニークがユニークを喰らった（2027-01-02）
        if (event.getSource().getEntity() instanceof Mob killer && isUnique(killer) && killer != dead) {
            Optional<UniqueRecord> w = record(killer), l = record(dead);
            if (w.isPresent() && l.isPresent()) {
                closeBar(dead);
                CONTRIBUTORS.remove(dead.getUUID());
                UniqueFeuds.resolve(level, UniqueLedger.get(level), w.get(), l.get(), killer);
                return;
            }
        }
        closeBar(dead);
        Set<UUID> ids = CONTRIBUTORS.remove(dead.getUUID());
        Map<UUID, ServerPlayer> players = new HashMap<>();
        if (ids != null) {
            for (UUID uuid : ids) {
                if (level.getServer().getPlayerList().getPlayer(uuid) instanceof ServerPlayer player) {
                    players.put(uuid, player);
                }
            }
        }
        if (event.getSource().getEntity() instanceof ServerPlayer killer) {
            players.put(killer.getUUID(), killer);
        } else if (event.getSource().getEntity() != null) {
            UUID master = io.github.seel110.artifice.Barriers.masterOf(event.getSource().getEntity());
            if (master != null && level.getServer().getPlayerList().getPlayer(master) instanceof ServerPlayer mp) {
                players.put(master, mp);
            }
        }
        Optional<UniqueRecord> rec = record(dead);
        if (rec.isEmpty()) {
            return;
        }
        UniqueRecord r = rec.get();
        r.alive = false;
        r.respawnAt = level.getGameTime() + RESPAWN_TICKS;
        UniqueLedger.get(level).setDirty();
        if (players.isEmpty()) {
            return;
        }
        // 蓄えたEPは、戦った人で分ける（増やさない）
        // ユニークを討ち取ったときは大きな糧：個体の糧の2倍を、人数の平方根で分ける（大勢でも一人あたりが減りすぎない）
        long share = Math.round(r.ep * UNIQUE_EP_BONUS / Math.sqrt(players.size()));
        SHARED.put(dead.getUUID(), new HashSet<>(players.keySet()));
        ResourceLocation bossId = id("unique/" + r.id);
        for (ServerPlayer player : players.values()) {
            player.sendSystemMessage(Component.literal("《ユニーク個体「" + r.name + "」を討ち取った》").withStyle(ChatFormatting.GOLD));
            Growth.addEp(player, share);
            Rank.awardUnique(player, bossId, r.stage, Component.literal(r.name));
            io.github.seel110.gift.GiftCounters.add(player, "unique_hunts", 1);
        }
    }

    @SubscribeEvent
    public static void onDrops(LivingDropsEvent event) {
        LivingEntity dead = event.getEntity();
        Optional<UniqueRecord> rec = record(dead);
        if (rec.isEmpty() || !(event.getSource().getEntity() instanceof Player)) {
            return;
        }
        float chance = switch (rec.get().stage) {
            case 1 -> 0.25f;
            case 2 -> 0.6f;
            default -> 1f;
        };
        if (dead.getRandom().nextFloat() < chance) {
            event.getDrops().add(new ItemEntity(dead.level(), dead.getX(), dead.getY(), dead.getZ(), Stones.makeFull(5)));
        }
    }
}
