package io.github.seel110.playlog;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import io.github.seel110.Renatus;
import io.github.seel110.party.Party;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.Evo;
import io.github.seel110.race.EvoBody;
import io.github.seel110.unique.Uniques;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 遊びの記録（プレイログ）。ひとりひとりの実際の遊び方から、その人だけの「大きな異能」を設計するための材料。
 *
 * - サーバー側だけで動く。集計はメモリ上で行い、10分ごと・ログアウト時・サーバー停止時に
 *   &lt;world&gt;/renatus_playlog/&lt;uuid&gt;.json と summary.json へ書き出す（JSONの組み立てはサーバースレッド、書き込みは別スレッド）。
 * - 記録するのは遊びのデータだけ。チャットやIPアドレスは記録しない。
 * - 参加したとき一度だけ、灰色の小さな文字で「開発のために遊びの統計を記録している」と伝える。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PlayLog {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int WRITE_INTERVAL_TICKS = 20 * 60 * 10;
    /** 長くなりがちな一覧（作ったもの・食べたもの・壊した/置いたブロック）は上位だけ書き出す */
    private static final int TOP_N = 50;

    private static final Map<UUID, Record> RECORDS = new HashMap<>();
    private static ExecutorService writer;
    private static long ticks;

    private PlayLog() {
    }

    /** ひとり分の記録。数えるものはすべて「分類 → 鍵 → 数」で持つ */
    static final class Record {
        String name = "";
        String firstSeen = "";
        String lastSeen = "";
        int sessions;
        boolean notified;
        final Map<String, Map<String, Double>> stats = new LinkedHashMap<>();
        /** 種族の移り変わり（"from -> to"）の順番どおりの記録 */
        final List<String> raceHistory = new ArrayList<>();
        // 毎秒の見回りで変化を見つけるための前回の値（保存しない）
        String lastRace;
        boolean wasDowned;
        /** 最後にオンラインだったときの魂・体の状態（オフラインの人の書き出しに使う） */
        JsonObject lastSnapshot;

        void add(String category, String key, double amount) {
            stats.computeIfAbsent(category, k -> new HashMap<>()).merge(key, amount, Double::sum);
        }
    }

    // ---- 他の仕組みから呼ぶ入り口 ----

    /** 技能を使った（発動に成功した） */
    public static void skillUsed(ServerPlayer player, ResourceLocation skill, boolean magical) {
        Record r = record(player);
        r.add("skill_uses", skill.toString(), 1);
        EventLog.skill(player, skill, magical);
        if (magical) {
            r.add("elements_used", io.github.seel110.magic.Elements.current(player).id, 1);
        }
    }

    /** 汎用：分類と鍵を指定して数える */
    public static void count(LivingEntity entity, String category, String key, double amount) {
        if (entity instanceof ServerPlayer player) {
            record(player).add(category, key, amount);
        }
    }

    private static Record record(ServerPlayer player) {
        Record r = RECORDS.computeIfAbsent(player.getUUID(), u -> new Record());
        r.name = player.getGameProfile().getName();
        return r;
    }

    // ---- 出来事 ----

    @SubscribeEvent
    public static void onStarted(ServerStartedEvent event) {
        RECORDS.clear();
        ticks = 0;
        writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread t = new Thread(runnable, "Renatus PlayLog writer");
            t.setDaemon(true);
            return t;
        });
        Path dir = folder(event.getServer());
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : files) {
                    String stem = file.getFileName().toString().replace(".json", "");
                    try {
                        UUID uuid = UUID.fromString(stem);
                        RECORDS.put(uuid, read(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject()));
                    } catch (IllegalArgumentException | IllegalStateException | IOException e) {
                        if (!stem.equals("summary")) {
                            LOGGER.warn("Renatus playlog: could not read {}", file, e);
                        }
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("Renatus playlog: could not list {}", dir, e);
            }
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Record r = record(player);
        r.sessions++;
        String now = Instant.now().toString();
        if (r.firstSeen.isEmpty()) {
            r.firstSeen = now;
        }
        r.lastSeen = now;
        r.lastRace = null;
        r.wasDowned = false;
        if (!r.notified) {
            r.notified = true;
            player.sendSystemMessage(Component.literal("このサーバーでは、Modの開発のために遊びの統計（チャット・IPは含みません）を記録しています。")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            Record r = record(player);
            r.lastSeen = Instant.now().toString();
            r.lastSnapshot = snapshot(player);
            writeAll(player.getServer(), false);
        }
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        writeAll(event.getServer(), true);
        if (writer != null) {
            writer.shutdown();
            try {
                writer.awaitTermination(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            writer = null;
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        ticks++;
        MinecraftServer server = event.getServer();
        if (ticks % 20 == 0) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                everySecond(player);
            }
        }
        if (ticks % WRITE_INTERVAL_TICKS == 0) {
            writeAll(server, false);
        }
    }

    /** 毎秒：どこで・何として・誰と遊んでいるかを1秒ぶん数える */
    static void everySecond(ServerPlayer player) {
        Record r = record(player);
        r.add("time", "total_seconds", 1);
        r.add("dimension_seconds", player.level().dimension().location().toString(), 1);
        player.level().getBiome(player.blockPosition()).unwrapKey()
                .ifPresent(key -> r.add("biome_seconds", key.location().toString(), 1));
        boolean party = Party.onlineMembers(player).size() > 1;
        r.add("time", party ? "party_seconds" : "solo_seconds", 1);

        PlayerProfile profile = Profiles.get(player);
        profile.soul().job().ifPresent(job -> r.add("job_seconds", job.toString(), 1));
        profile.soul().craft().ifPresent(job -> r.add("craft_job_seconds", job.toString(), 1));
        String race = profile.body().race().map(ResourceLocation::toString).orElse("none");
        r.add("race_seconds", race, 1);
        if (r.lastRace != null && !r.lastRace.equals(race)) {
            r.raceHistory.add(r.lastRace + " -> " + race);
            r.add("race_changes", r.lastRace + " -> " + race, 1);
        }
        r.lastRace = race;

        boolean downed = io.github.seel110.death.Downed.isDowned(player);
        if (downed && !r.wasDowned) {
            r.add("downed", "times_downed", 1);
        }
        r.wasDowned = downed;
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        DamageSource source = event.getSource();
        String type = damageType(source);
        double dmg = io.github.seel110.damage.DamageSanity.record(victim, event.getNewDamage());
        if (victim instanceof ServerPlayer player) {
            Record r = record(player);
            r.add("damage_taken_by_type", type, dmg);
            if (source.getEntity() != null) {
                r.add("damage_taken_from", entityId(source.getEntity()), dmg);
            }
        }
        if (source.getEntity() instanceof ServerPlayer attacker && attacker != victim) {
            Record r = record(attacker);
            r.add("damage_dealt_by_type", type, dmg);
            if (Uniques.isUnique(victim)) {
                r.add("uniques_damage", uniqueKey(victim), dmg);
            }
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        DamageSource source = event.getSource();
        if (victim instanceof ServerPlayer player) {
            Record r = record(player);
            r.add("deaths", "total", 1);
            r.add("death_causes", damageType(source), 1);
            if (source.getEntity() != null) {
                r.add("killed_by", entityId(source.getEntity()), 1);
            }
            if (source.getEntity() instanceof ServerPlayer && source.getEntity() != player) {
                r.add("pvp", "deaths", 1);
            }
        }
        if (source.getEntity() instanceof ServerPlayer killer && killer != victim) {
            Record r = record(killer);
            r.add("kills", entityId(victim), 1);
            if (victim instanceof ServerPlayer) {
                r.add("pvp", "kills", 1);
            }
            if (Uniques.isUnique(victim)) {
                r.add("uniques_killed", uniqueKey(victim), 1);
            }
        }
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            record(player).add("blocks_broken", BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString(), 1);
        }
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            record(player).add("blocks_placed", BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).toString(), 1);
        }
    }

    @SubscribeEvent
    public static void onCraft(PlayerEvent.ItemCraftedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.getCrafting().isEmpty()) {
            ItemStack stack = event.getCrafting();
            Record r = record(player);
            r.add("items_crafted", itemId(stack), stack.getCount());
            String craftJob = Profiles.get(player).soul().craft().map(ResourceLocation::toString).orElse("none");
            r.add("crafts_by_craft_job", craftJob, stack.getCount());
        }
    }

    @SubscribeEvent
    public static void onEat(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer player
                && event.getItem().has(net.minecraft.core.component.DataComponents.FOOD)) {
            record(player).add("foods_eaten", itemId(event.getItem()), 1);
        }
    }

    // ---- コマンド ----

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus")
                .then(Commands.literal("playlog").requires(s -> s.hasPermission(2))
                        .then(Commands.literal("dump").executes(ctx -> {
                            CommandSourceStack src = ctx.getSource();
                            int n = writeAll(src.getServer(), true);
                            src.sendSuccess(() -> Component.literal("プレイログを書き出しました（" + n + "人ぶん）：" + folder(src.getServer())), true);
                            return n;
                        }))
                        .then(Commands.literal("path").executes(ctx -> {
                            CommandSourceStack src = ctx.getSource();
                            src.sendSuccess(() -> Component.literal(folder(src.getServer()).toAbsolutePath().normalize().toString()), false);
                            return 1;
                        }))));
    }

    // ---- 書き出し ----

    public static Path folder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("renatus_playlog");
    }

    /**
     * 全員分を書き出す。JSONはここ（サーバースレッド）で文字列にしてから、ファイルへの書き込みだけを別スレッドに任せる。
     * sync のときはこの場で書き込みまで済ませる（サーバー停止時・dump）。
     */
    static int writeAll(MinecraftServer server, boolean sync) {
        Path dir = folder(server);
        Map<Path, String> out = new LinkedHashMap<>();
        JsonObject summary = new JsonObject();
        summary.addProperty("written_at", Instant.now().toString());
        JsonObject players = new JsonObject();
        for (Map.Entry<UUID, Record> e : RECORDS.entrySet()) {
            ServerPlayer online = server.getPlayerList().getPlayer(e.getKey());
            JsonObject json = toJson(e.getKey(), e.getValue(), online);
            out.put(dir.resolve(e.getKey() + ".json"), GSON.toJson(json));
            players.add(e.getKey().toString(), summaryOf(e.getValue()));
        }
        summary.addProperty("player_count", RECORDS.size());
        summary.add("players", players);
        out.put(dir.resolve("summary.json"), GSON.toJson(summary));

        Runnable task = () -> {
            try {
                Files.createDirectories(dir);
                for (Map.Entry<Path, String> f : out.entrySet()) {
                    Path tmp = f.getKey().resolveSibling(f.getKey().getFileName() + ".tmp");
                    Files.writeString(tmp, f.getValue(), StandardCharsets.UTF_8);
                    Files.move(tmp, f.getKey(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                }
            } catch (IOException ex) {
                LOGGER.warn("Renatus playlog: write failed", ex);
            }
        };
        if (sync || writer == null || writer.isShutdown()) {
            task.run();
        } else {
            writer.execute(task);
        }
        return RECORDS.size();
    }

    private static JsonObject toJson(UUID uuid, Record r, ServerPlayer online) {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", uuid.toString());
        json.addProperty("name", r.name);
        json.addProperty("first_seen", r.firstSeen);
        json.addProperty("last_seen", r.lastSeen);
        json.addProperty("sessions", r.sessions);
        json.addProperty("notified", r.notified);
        JsonObject stats = new JsonObject();
        for (Map.Entry<String, Map<String, Double>> cat : r.stats.entrySet()) {
            boolean longList = cat.getKey().equals("items_crafted") || cat.getKey().equals("foods_eaten")
                    || cat.getKey().startsWith("blocks_");
            stats.add(cat.getKey(), sorted(cat.getValue(), longList ? TOP_N : Integer.MAX_VALUE));
        }
        json.add("stats", stats);
        JsonArray history = new JsonArray();
        r.raceHistory.forEach(history::add);
        json.add("race_history", history);
        // オンラインのときだけ取れる、魂と体の今の状態（オフラインなら前回書き出した値を残す）
        if (online != null) {
            r.lastSnapshot = snapshot(online);
        }
        if (r.lastSnapshot != null) {
            json.add("snapshot", r.lastSnapshot);
        }
        return json;
    }

    /** 魂・体のいまの記録（既存の経験カウンター、習得ノード、熟練度、進化の体）と、バニラの移動距離 */
    private static JsonObject snapshot(ServerPlayer player) {
        PlayerProfile p = Profiles.get(player);
        JsonObject s = new JsonObject();
        s.addProperty("job", p.soul().job().map(ResourceLocation::toString).orElse(""));
        s.addProperty("craft_job", p.soul().craft().map(ResourceLocation::toString).orElse(""));
        s.addProperty("race", p.body().race().map(ResourceLocation::toString).orElse(""));
        s.addProperty("rank", p.soul().rank());
        s.addProperty("reincarnations", p.soul().reincarnations());
        s.addProperty("ep", p.body().ep());
        s.addProperty("cracks", p.body().cracks());
        s.add("soul_counters", sorted(p.soul().counters(), Integer.MAX_VALUE));
        JsonObject learned = new JsonObject();
        p.soul().learned().forEach((job, nodes) -> {
            JsonArray a = new JsonArray();
            nodes.stream().sorted().forEach(a::add);
            learned.add(job.toString(), a);
        });
        s.add("nodes_learned", learned);
        JsonObject prof = new JsonObject();
        p.soul().proficiency().forEach((job, v) -> prof.addProperty(job.toString(), v));
        s.add("proficiency", prof);
        JsonArray discovered = new JsonArray();
        p.soul().discovered().forEach(id -> discovered.add(id.toString()));
        s.add("jobs_discovered", discovered);
        JsonArray bosses = new JsonArray();
        p.soul().defeatedBosses().forEach(id -> bosses.add(id.toString()));
        s.add("defeated_bosses", bosses);
        JsonArray skills = new JsonArray();
        p.skills().forEach(id -> skills.add(id.toString()));
        s.add("skills_owned", skills);
        JsonObject alloc = new JsonObject();
        p.body().allocated().forEach((id, v) -> alloc.addProperty(id.toString(), v));
        s.add("stats_allocated", alloc);
        EvoBody evo = Evo.body(player);
        JsonObject evoJson = new JsonObject();
        JsonObject meta = new JsonObject();
        evo.meta().forEach(meta::addProperty);
        evoJson.add("meta", meta);
        Map<String, Double> carried = new HashMap<>();
        evo.carried().forEach((id, v) -> carried.put(id.toString(), v));
        evoJson.add("carried", sorted(carried, Integer.MAX_VALUE));
        evoJson.add("nums", sorted(evo.nums(), Integer.MAX_VALUE));
        s.add("evolution_body", evoJson);

        JsonObject dist = new JsonObject();
        distance(player, dist, "walk", Stats.WALK_ONE_CM);
        distance(player, dist, "sprint", Stats.SPRINT_ONE_CM);
        distance(player, dist, "crouch", Stats.CROUCH_ONE_CM);
        distance(player, dist, "swim", Stats.SWIM_ONE_CM);
        distance(player, dist, "walk_on_water", Stats.WALK_ON_WATER_ONE_CM);
        distance(player, dist, "walk_under_water", Stats.WALK_UNDER_WATER_ONE_CM);
        distance(player, dist, "climb", Stats.CLIMB_ONE_CM);
        distance(player, dist, "fall", Stats.FALL_ONE_CM);
        distance(player, dist, "fly", Stats.FLY_ONE_CM);
        distance(player, dist, "elytra", Stats.AVIATE_ONE_CM);
        distance(player, dist, "boat", Stats.BOAT_ONE_CM);
        distance(player, dist, "horse", Stats.HORSE_ONE_CM);
        distance(player, dist, "minecart", Stats.MINECART_ONE_CM);
        distance(player, dist, "pig", Stats.PIG_ONE_CM);
        distance(player, dist, "strider", Stats.STRIDER_ONE_CM);
        s.add("distance_m", dist);
        return s;
    }

    private static void distance(ServerPlayer player, JsonObject out, String name, ResourceLocation stat) {
        int cm = player.getStats().getValue(Stats.CUSTOM.get(stat));
        if (cm > 0) {
            out.addProperty(name, Math.round(cm / 100.0));
        }
    }

    private static JsonObject summaryOf(Record r) {
        JsonObject s = new JsonObject();
        s.addProperty("name", r.name);
        s.addProperty("last_seen", r.lastSeen);
        s.addProperty("sessions", r.sessions);
        Map<String, Double> time = r.stats.getOrDefault("time", Map.of());
        s.addProperty("play_minutes", Math.round(time.getOrDefault("total_seconds", 0.0) / 60.0));
        s.addProperty("party_minutes", Math.round(time.getOrDefault("party_seconds", 0.0) / 60.0));
        s.addProperty("deaths", Math.round(r.stats.getOrDefault("deaths", Map.of()).getOrDefault("total", 0.0)));
        s.addProperty("kills", Math.round(r.stats.getOrDefault("kills", Map.of()).values().stream().mapToDouble(Double::doubleValue).sum()));
        s.add("top_skills", sorted(r.stats.getOrDefault("skill_uses", Map.of()), 5));
        s.add("top_races", sorted(r.stats.getOrDefault("race_seconds", Map.of()), 3));
        s.add("top_jobs", sorted(r.stats.getOrDefault("job_seconds", Map.of()), 3));
        s.add("top_biomes", sorted(r.stats.getOrDefault("biome_seconds", Map.of()), 5));
        s.add("top_kills", sorted(r.stats.getOrDefault("kills", Map.of()), 5));
        return s;
    }

    private static JsonObject sorted(Map<String, Double> map, int limit) {
        JsonObject o = new JsonObject();
        map.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .forEach(e -> {
                    double v = e.getValue();
                    if (v == Math.rint(v) && Math.abs(v) < 1e15) {
                        o.addProperty(e.getKey(), (long) v);
                    } else {
                        o.addProperty(e.getKey(), Math.round(v * 100.0) / 100.0);
                    }
                });
        return o;
    }

    private static Record read(JsonObject json) {
        Record r = new Record();
        r.name = str(json, "name");
        r.firstSeen = str(json, "first_seen");
        r.lastSeen = str(json, "last_seen");
        r.sessions = json.has("sessions") ? json.get("sessions").getAsInt() : 0;
        r.notified = json.has("notified") && json.get("notified").getAsBoolean();
        if (json.has("stats")) {
            for (Map.Entry<String, JsonElement> cat : json.getAsJsonObject("stats").entrySet()) {
                for (Map.Entry<String, JsonElement> e : cat.getValue().getAsJsonObject().entrySet()) {
                    r.add(cat.getKey(), e.getKey(), e.getValue().getAsDouble());
                }
            }
        }
        if (json.has("race_history")) {
            json.getAsJsonArray("race_history").forEach(e -> r.raceHistory.add(e.getAsString()));
        }
        if (json.has("snapshot")) {
            r.lastSnapshot = json.getAsJsonObject("snapshot");
        }
        return r;
    }

    private static String str(JsonObject json, String key) {
        return json.has(key) ? json.get(key).getAsString() : "";
    }

    private static String damageType(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse(source.getMsgId());
    }

    private static String entityId(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    private static String uniqueKey(LivingEntity entity) {
        return Uniques.record(entity).map(rec -> entityId(entity) + " " + entity.getName().getString())
                .orElse(entityId(entity));
    }

    private static String itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }
}
