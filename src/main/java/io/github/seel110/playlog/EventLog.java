package io.github.seel110.playlog;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import io.github.seel110.Renatus;
import io.github.seel110.party.Party;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.Profiles;
import io.github.seel110.unique.Uniques;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 細かい出来事の記録（2026-12-27 ちびちゃん：性格まで分かるくらい細かく）。
 *
 * &lt;world&gt;/renatus_playlog/events/&lt;uuid&gt;/&lt;yyyy-MM-dd&gt;.jsonl に、1行に1つの出来事（JSON）を書き足していく。
 * 前の日のファイルは .jsonl.gz に縮める。書き込みは5秒ごとに別スレッドでまとめて行う。
 * チャットの中身は書かない（数だけ）。形の説明は Project の design/renatus-playlog-format.md。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class EventLog {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create();
    /** 書式の版（形を変えたら上げる） */
    public static final int FORMAT = 1;
    private static final ZoneId ZONE = ZoneId.systemDefault();
    /** 1日1人のファイルの上限。超えそうになったら、まず動きの見本を捨て、次にほとんどを捨てる */
    private static final long SOFT_CAP = 48L * 1024 * 1024;
    private static final long HARD_CAP = 64L * 1024 * 1024;
    private static final Set<String> ALWAYS = Set.of("death", "kill", "level", "gift", "race", "job", "evolve", "session_start", "session_end");

    private record Line(UUID uuid, String kind, String json) {
    }

    private static final ConcurrentLinkedQueue<Line> QUEUE = new ConcurrentLinkedQueue<>();
    private static ExecutorService writer;
    private static MinecraftServer server;
    private static long ticks;

    /** ひとり分の見回りの状態（保存しない） */
    private static final class Watch {
        final ArrayDeque<JsonObject> recent = new ArrayDeque<>();
        String race;
        String job;
        String craft;
        int level = -1;
        Set<ResourceLocation> skills;
        Map<String, Double> alloc = new HashMap<>();
        Set<UUID> party = new HashSet<>();
        boolean downed;
        Vec3 lastPos;
        // 10秒ごとの「何をしていたか」
        double dealt, taken, moved;
        int broken, placed, crafted, skillsUsed, kills;
        int chat;
        long sessionStart;
        // 直前の技能（ダメージに結びつける）
        String lastSkill;
        long lastSkillTick;
    }

    private static final Map<UUID, Watch> WATCH = new HashMap<>();
    /** 守る前のダメージ（入ってきた量） */
    private static final Map<LivingEntity, float[]> INCOMING = new WeakHashMap<>();

    private EventLog() {
    }

    // =====================================================================
    // 書き出しの土台
    // =====================================================================

    private static Watch watch(ServerPlayer player) {
        return WATCH.computeIfAbsent(player.getUUID(), u -> new Watch());
    }

    /** 出来事を1つ書く（その人の位置などを添える） */
    /** 遠出の節目（2026-12-31）：初めて 1000・2000・5000・10000・15000・20000m を超えた時を一行残す。エンドは数えない */
    static final int[] FAR_MILESTONES = {1000, 2000, 5000, 10000, 15000, 20000};

    static void farMilestone(ServerPlayer player) {
        if (player.level().dimension() == net.minecraft.world.level.Level.END) {
            return;
        }
        double d = io.github.seel110.monster.Danger.distance(player.serverLevel(), player.blockPosition());
        double best = io.github.seel110.profile.Profiles.get(player).soul().counter("playlog.far");
        for (int mark : FAR_MILESTONES) {
            if (d >= mark && best < mark) {
                JsonObject o = new JsonObject();
                o.addProperty("meters", mark);
                o.addProperty("exact", Math.round(d));
                emit(player, "far", o);
                final double m = mark;
                io.github.seel110.profile.Profiles.update(player, p -> p.withSoul(p.soul().withCounter("playlog.far", m)));
                best = mark;
            }
        }
    }

    public static void emit(ServerPlayer player, String kind, JsonObject data) {
        if (server == null) {
            return;
        }
        // 機械（Mekanism のデジタルマイナーなど）が持ち主の名前で動いた分は、本人の行動に混ぜない（2026-12-31）。
        // 偽のプレイヤー、または今その人がサーバーにいない（ログアウト中）ときの行動は書かない
        if (player instanceof net.neoforged.neoforge.common.util.FakePlayer
                || (!kind.startsWith("session") && server.getPlayerList().getPlayer(player.getUUID()) != player)) {
            return;
        }
        JsonObject o = new JsonObject();
        o.addProperty("v", FORMAT);
        o.addProperty("t", System.currentTimeMillis());
        o.addProperty("k", kind);
        o.addProperty("dim", player.level().dimension().location().toString());
        o.addProperty("x", Math.round(player.getX() * 10) / 10.0);
        o.addProperty("y", Math.round(player.getY() * 10) / 10.0);
        o.addProperty("z", Math.round(player.getZ() * 10) / 10.0);
        if (data != null) {
            for (var e : data.entrySet()) {
                o.add(e.getKey(), e.getValue());
            }
        }
        QUEUE.add(new Line(player.getUUID(), kind, GSON.toJson(o)));
        if (!"move".equals(kind) && !"activity".equals(kind)) {
            Watch w = watch(player);
            w.recent.addLast(o);
            long cut = System.currentTimeMillis() - 10_000;
            while (!w.recent.isEmpty() && w.recent.peekFirst().get("t").getAsLong() < cut) {
                w.recent.removeFirst();
            }
        }
    }

    public static Path folder(MinecraftServer server) {
        return PlayLog.folder(server).resolve("events");
    }

    private static void flush(boolean wait) {
        if (writer == null || server == null || QUEUE.isEmpty()) {
            return;
        }
        List<Line> batch = new ArrayList<>();
        Line l;
        while ((l = QUEUE.poll()) != null) {
            batch.add(l);
        }
        Path root = folder(server);
        String day = LocalDate.now(ZONE).toString();
        var task = writer.submit(() -> {
            Map<UUID, StringBuilder> per = new HashMap<>();
            Map<UUID, List<Line>> lines = new HashMap<>();
            for (Line line : batch) {
                lines.computeIfAbsent(line.uuid(), u -> new ArrayList<>()).add(line);
            }
            for (var e : lines.entrySet()) {
                try {
                    Path dir = root.resolve(e.getKey().toString());
                    Files.createDirectories(dir);
                    Path file = dir.resolve(day + ".jsonl");
                    long size = Files.exists(file) ? Files.size(file) : 0;
                    StringBuilder sb = per.computeIfAbsent(e.getKey(), u -> new StringBuilder());
                    for (Line line : e.getValue()) {
                        if (size > HARD_CAP && !ALWAYS.contains(line.kind())) {
                            continue;
                        }
                        if (size > SOFT_CAP && ("move".equals(line.kind()) || "activity".equals(line.kind()))) {
                            continue;
                        }
                        sb.append(line.json()).append('\n');
                        size += line.json().length() + 1;
                    }
                    Files.writeString(file, sb, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException ex) {
                    LOGGER.warn("[Renatus] 出来事の記録を書けませんでした: {}", ex.toString());
                }
            }
        });
        if (wait) {
            try {
                task.get(10, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
    }

    /** 今日より前の .jsonl を .jsonl.gz に縮める（別スレッド） */
    private static void compressOld() {
        if (writer == null || server == null) {
            return;
        }
        Path root = folder(server);
        String today = LocalDate.now(ZONE).toString();
        writer.submit(() -> {
            if (!Files.isDirectory(root)) {
                return;
            }
            try (DirectoryStream<Path> players = Files.newDirectoryStream(root)) {
                for (Path dir : players) {
                    if (!Files.isDirectory(dir)) {
                        continue;
                    }
                    try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.jsonl")) {
                        for (Path f : files) {
                            String name = f.getFileName().toString();
                            if (name.startsWith(today)) {
                                continue;
                            }
                            Path gz = f.resolveSibling(name + ".gz");
                            try (InputStream in = Files.newInputStream(f); OutputStream out = new GZIPOutputStream(Files.newOutputStream(gz))) {
                                in.transferTo(out);
                            }
                            Files.delete(f);
                        }
                    }
                }
            } catch (IOException ex) {
                LOGGER.warn("[Renatus] 古い出来事の記録を縮められませんでした: {}", ex.toString());
            }
        });
    }

    // =====================================================================
    // サーバーの始まりと終わり・毎tick
    // =====================================================================

    @SubscribeEvent
    public static void onStarted(ServerStartedEvent event) {
        server = event.getServer();
        WATCH.clear();
        QUEUE.clear();
        writer = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Renatus-EventLog");
            t.setDaemon(true);
            return t;
        });
        compressOld();
    }

    @SubscribeEvent
    public static void onStopping(ServerStoppingEvent event) {
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
            sessionEnd(p);
        }
        flush(true);
        if (writer != null) {
            writer.shutdown();
            try {
                writer.awaitTermination(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            writer = null;
        }
        server = null;
    }

    private static String lastDay = "";

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (server == null) {
            return;
        }
        ticks++;
        if (ticks % 40 == 0) {
            for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
                checkChanges(p);
            }
        }
        if (ticks % 200 == 0) {
            for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) {
                sample(p);
            }
        }
        if (ticks % 100 == 0) {
            flush(false);
            String day = LocalDate.now(ZONE).toString();
            if (!day.equals(lastDay)) {
                if (!lastDay.isEmpty()) {
                    compressOld();
                }
                lastDay = day;
            }
        }
    }

    // =====================================================================
    // 見回り：変わったことを見つける（2秒ごと）・動きと過ごし方（10秒ごと）
    // =====================================================================

    private static void checkChanges(ServerPlayer player) {
        Watch w = watch(player);
        PlayerProfile profile = Profiles.get(player);
        String race = profile.body().race().map(ResourceLocation::toString).orElse("none");
        if (w.race != null && !w.race.equals(race)) {
            JsonObject d = new JsonObject();
            d.addProperty("from", w.race);
            d.addProperty("to", race);
            emit(player, "race", d);
        }
        w.race = race;
        String job = profile.soul().job().map(ResourceLocation::toString).orElse("none");
        String craft = profile.soul().craft().map(ResourceLocation::toString).orElse("none");
        if (w.job != null && (!w.job.equals(job) || !w.craft.equals(craft))) {
            JsonObject d = new JsonObject();
            d.addProperty("job", job);
            d.addProperty("craft", craft);
            d.addProperty("from_job", w.job);
            d.addProperty("from_craft", w.craft);
            emit(player, "job", d);
        }
        w.job = job;
        w.craft = craft;
        int level = io.github.seel110.growth.Growth.level(player);
        if (w.level >= 0 && level != w.level) {
            JsonObject d = new JsonObject();
            d.addProperty("from", w.level);
            d.addProperty("to", level);
            d.addProperty("race", race);
            emit(player, "level", d);
        }
        w.level = level;
        Set<ResourceLocation> skills = new HashSet<>(profile.skills());
        if (w.skills != null) {
            for (ResourceLocation s : skills) {
                if (!w.skills.contains(s)) {
                    JsonObject d = new JsonObject();
                    d.addProperty("skill", s.toString());
                    d.addProperty("gift", s.getPath().startsWith("gift_") || s.getPath().startsWith("crown_"));
                    emit(player, "gift", d);
                }
            }
            for (ResourceLocation s : w.skills) {
                if (!skills.contains(s)) {
                    JsonObject d = new JsonObject();
                    d.addProperty("skill", s.toString());
                    emit(player, "skill_lost", d);
                }
            }
        }
        w.skills = skills;
        Map<String, Double> alloc = new HashMap<>();
        for (var e : profile.soul().counters().entrySet()) {
            if (e.getKey().startsWith("alloc.")) {
                alloc.put(e.getKey().substring(6), e.getValue());
            }
        }
        if (!w.alloc.isEmpty() || ticks > 200) {
            for (var e : alloc.entrySet()) {
                double before = w.alloc.getOrDefault(e.getKey(), 0.0);
                if (e.getValue() != before && w.skills != null) {
                    JsonObject d = new JsonObject();
                    d.addProperty("stat", e.getKey());
                    d.addProperty("from", before);
                    d.addProperty("to", e.getValue());
                    emit(player, "alloc", d);
                }
            }
        }
        w.alloc = alloc;
        Set<UUID> party = new HashSet<>();
        for (ServerPlayer m : Party.onlineMembers(player)) {
            if (m != player) {
                party.add(m.getUUID());
            }
        }
        if (!party.equals(w.party) && w.skills != null) {
            JsonObject d = new JsonObject();
            JsonArray names = new JsonArray();
            for (UUID u : party) {
                ServerPlayer m = player.server.getPlayerList().getPlayer(u);
                names.add(m != null ? m.getGameProfile().getName() : u.toString());
            }
            d.add("members", names);
            d.addProperty("joined", party.size() > w.party.size());
            emit(player, "party", d);
        }
        w.party = party;
        boolean downed = io.github.seel110.death.Downed.isDowned(player);
        if (downed && !w.downed) {
            JsonObject d = new JsonObject();
            d.add("context", recent(w));
            emit(player, "downed", d);
        }
        w.downed = downed;
    }

    private static void sample(ServerPlayer player) {
        Watch w = watch(player);
        Vec3 pos = player.position();
        double moved = w.lastPos == null || w.lastPos.distanceToSqr(pos) > 1e6 ? 0 : w.lastPos.distanceTo(pos);
        w.lastPos = pos;
        w.moved += moved;
        JsonObject m = new JsonObject();
        m.addProperty("speed", Math.round(moved / 10.0 * 100) / 100.0);
        m.addProperty("biome", player.level().getBiome(player.blockPosition()).unwrapKey().map(k -> k.location().toString()).orElse("?"));
        m.addProperty("light", player.level().getMaxLocalRawBrightness(player.blockPosition()));
        m.addProperty("sprint", player.isSprinting());
        m.addProperty("crouch", player.isShiftKeyDown());
        m.addProperty("fly", player.getAbilities().flying || player.isFallFlying());
        m.addProperty("swim", player.isSwimming() || player.isInWater());
        m.addProperty("hp", Math.round(player.getHealth() * 10) / 10.0);
        m.addProperty("mana", Math.round(io.github.seel110.stats.Mana.current(player)));
        m.addProperty("food", player.getFoodData().getFoodLevel());
        m.addProperty("party", w.party.size());
        m.addProperty("near_players", player.serverLevel().getEntitiesOfClass(Player.class, player.getBoundingBox().inflate(32), p -> p != player).size());
        emit(player, "move", m);
        farMilestone(player);

        // この10秒に何をしていたか（いちばん多かったもの）
        String act;
        if (w.dealt + w.taken > 0 || w.kills > 0) {
            act = "fighting";
        } else if (w.broken >= 5 && w.broken >= w.placed) {
            act = "mining";
        } else if (w.placed >= 3) {
            act = "building";
        } else if (w.crafted > 0) {
            act = "crafting";
        } else if (moved > 25) {
            act = "exploring";
        } else if (moved > 3 || w.skillsUsed > 0) {
            act = "around";
        } else {
            act = "idle";
        }
        JsonObject a = new JsonObject();
        a.addProperty("act", act);
        a.addProperty("dealt", Math.round(w.dealt * 10) / 10.0);
        a.addProperty("taken", Math.round(w.taken * 10) / 10.0);
        a.addProperty("broken", w.broken);
        a.addProperty("placed", w.placed);
        a.addProperty("crafted", w.crafted);
        a.addProperty("skills", w.skillsUsed);
        a.addProperty("kills", w.kills);
        a.addProperty("moved", Math.round(moved));
        emit(player, "activity", a);
        PlayLog.count(player, "activity_seconds", act, 10);
        w.dealt = w.taken = w.moved = 0;
        w.broken = w.placed = w.crafted = w.skillsUsed = w.kills = 0;
    }

    private static JsonArray recent(Watch w) {
        JsonArray arr = new JsonArray();
        for (JsonObject o : w.recent) {
            arr.add(o.deepCopy());
        }
        return arr;
    }

    // =====================================================================
    // 出来事
    // =====================================================================

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            Watch w = watch(p);
            w.sessionStart = System.currentTimeMillis();
            w.chat = 0;
            JsonObject d = new JsonObject();
            d.addProperty("name", p.getGameProfile().getName());
            emit(p, "session_start", d);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            sessionEnd(p);
            WATCH.remove(p.getUUID());
        }
    }

    private static void sessionEnd(ServerPlayer p) {
        Watch w = watch(p);
        JsonObject d = new JsonObject();
        d.addProperty("minutes", Math.round((System.currentTimeMillis() - w.sessionStart) / 60000.0));
        d.addProperty("chat_messages", w.chat);
        emit(p, "session_end", d);
    }

    /** チャットは中身を書かない。数だけ */
    @SubscribeEvent
    public static void onChat(ServerChatEvent event) {
        watch(event.getPlayer()).chat++;
        PlayLog.count(event.getPlayer(), "chat", "messages", 1);
    }

    /** 技能を使った（PlayLog.skillUsed から） */
    static void skill(ServerPlayer player, ResourceLocation skill, boolean magical) {
        Watch w = watch(player);
        w.skillsUsed++;
        w.lastSkill = skill.toString();
        w.lastSkillTick = ticks;
        JsonObject d = new JsonObject();
        d.addProperty("skill", skill.toString());
        d.addProperty("magic", magical);
        if (magical) {
            d.addProperty("element", io.github.seel110.magic.Elements.current(player).id);
        }
        d.addProperty("mana", Math.round(io.github.seel110.stats.Mana.current(player) * 10) / 10.0);
        d.addProperty("hp", Math.round(player.getHealth() * 10) / 10.0);
        d.addProperty("crouch", player.isShiftKeyDown());
        io.github.seel110.skill.Skills.lookedAt(player, 32).ifPresent(t -> d.add("target", who(t, player)));
        d.addProperty("yaw", Math.round(player.getYRot()));
        d.addProperty("pitch", Math.round(player.getXRot()));
        emit(player, "skill", d);
    }

    /** 立ち直らせた（Downed から） */
    public static void revived(ServerPlayer helper, LivingEntity target) {
        JsonObject d = new JsonObject();
        d.add("target", who(target, helper));
        emit(helper, "revive", d);
        if (target instanceof ServerPlayer tp) {
            JsonObject e = new JsonObject();
            e.add("by", who(helper, tp));
            emit(tp, "revived", e);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onIncoming(LivingIncomingDamageEvent event) {
        if (!event.getEntity().level().isClientSide()) {
            INCOMING.put(event.getEntity(), new float[]{event.getAmount(), event.getEntity().getHealth()});
        }
    }

    @SubscribeEvent
    public static void onDamaged(LivingDamageEvent.Post event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide() || server == null) {
            return;
        }
        DamageSource source = event.getSource();
        Entity attackerEntity = source.getEntity();
        ServerPlayer attacker = attackerEntity instanceof ServerPlayer sp ? sp : null;
        UUID master = attackerEntity != null ? io.github.seel110.artifice.Barriers.masterOf(attackerEntity) : null;
        ServerPlayer owner = attacker == null && master != null ? server.getPlayerList().getPlayer(master) : null;
        if (!(victim instanceof ServerPlayer) && attacker == null && owner == null) {
            return;
        }
        float[] in = INCOMING.remove(victim);
        float incoming = in != null ? in[0] : event.getOriginalDamage();
        float dealt = event.getNewDamage();
        float hpBefore = in != null ? in[1] : victim.getHealth() + dealt;
        JsonObject d = new JsonObject();
        d.addProperty("type", source.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse(source.getMsgId()));
        d.addProperty("raw", round(incoming));
        d.addProperty("before_armor", round(event.getOriginalDamage()));
        d.addProperty("amount", round(dealt));
        d.addProperty("hp_before", round(hpBefore));
        d.addProperty("hp_after", round(victim.getHealth()));
        d.addProperty("max_hp", round(victim.getMaxHealth()));
        if (source.getDirectEntity() != null && source.getDirectEntity() != attackerEntity) {
            d.addProperty("via", BuiltInRegistries.ENTITY_TYPE.getKey(source.getDirectEntity().getType()).toString());
        }
        if (victim instanceof ServerPlayer vp) {
            Watch w = watch(vp);
            w.taken += dealt;
            JsonObject e = d.deepCopy();
            if (attackerEntity != null) {
                e.add("from", who(attackerEntity, vp));
                e.addProperty("dist", round(attackerEntity.distanceTo(vp)));
            }
            e.addProperty("blocking", vp.isBlocking());
            e.addProperty("light", vp.level().getMaxLocalRawBrightness(vp.blockPosition()));
            e.addProperty("biome", vp.level().getBiome(vp.blockPosition()).unwrapKey().map(k -> k.location().toString()).orElse("?"));
            e.addProperty("allies_near", alliesNear(vp));
            emit(vp, "hurt", e);
        }
        ServerPlayer by = attacker != null ? attacker : owner;
        if (by != null && by != victim) {
            Watch w = watch(by);
            w.dealt += dealt;
            JsonObject e = d.deepCopy();
            e.add("to", who(victim, by));
            e.addProperty("dist", round(victim.distanceTo(by)));
            e.addProperty("held", BuiltInRegistries.ITEM.getKey(by.getMainHandItem().getItem()).toString());
            if (owner != null) {
                e.addProperty("by_minion", BuiltInRegistries.ENTITY_TYPE.getKey(attackerEntity.getType()).toString());
            }
            if (w.lastSkill != null && ticks - w.lastSkillTick <= 60) {
                e.addProperty("skill", w.lastSkill);
            }
            e.addProperty("allies_near", alliesNear(by));
            e.addProperty("y_diff", round(by.getY() - victim.getY()));
            emit(by, "hit", e);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide() || server == null) {
            return;
        }
        DamageSource source = event.getSource();
        String type = source.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse(source.getMsgId());
        if (victim instanceof ServerPlayer vp) {
            JsonObject d = new JsonObject();
            d.addProperty("type", type);
            if (source.getEntity() != null) {
                d.add("by", who(source.getEntity(), vp));
            }
            d.addProperty("level", io.github.seel110.growth.Growth.level(vp));
            d.add("context", recent(watch(vp)));
            emit(vp, "death", d);
        }
        Entity killerEntity = source.getEntity();
        ServerPlayer killer = killerEntity instanceof ServerPlayer sp ? sp : null;
        if (killer == null && killerEntity != null) {
            UUID master = io.github.seel110.artifice.Barriers.masterOf(killerEntity);
            killer = master != null ? server.getPlayerList().getPlayer(master) : null;
        }
        if (killer != null && killer != victim) {
            watch(killer).kills++;
            JsonObject d = new JsonObject();
            d.addProperty("type", type);
            d.add("target", who(victim, killer));
            d.addProperty("held", BuiltInRegistries.ITEM.getKey(killer.getMainHandItem().getItem()).toString());
            d.addProperty("hp", round(killer.getHealth()));
            d.addProperty("allies_near", alliesNear(killer));
            emit(killer, "kill", d);
        }
    }

    @SubscribeEvent
    public static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer p) {
            watch(p).broken++;
            JsonObject d = new JsonObject();
            d.addProperty("block", BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString());
            d.addProperty("tool", BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
            emit(p, "break", d);
        }
    }

    @SubscribeEvent
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            watch(p).placed++;
            JsonObject d = new JsonObject();
            d.addProperty("block", BuiltInRegistries.BLOCK.getKey(event.getPlacedBlock().getBlock()).toString());
            emit(p, "place", d);
        }
    }

    @SubscribeEvent
    public static void onCraft(PlayerEvent.ItemCraftedEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && !event.getCrafting().isEmpty()) {
            watch(p).crafted++;
            JsonObject d = item(event.getCrafting());
            d.addProperty("craft_job", Profiles.get(p).soul().craft().map(ResourceLocation::toString).orElse("none"));
            emit(p, "craft", d);
        }
    }

    @SubscribeEvent
    public static void onSmelt(PlayerEvent.ItemSmeltedEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && !event.getSmelting().isEmpty()) {
            emit(p, "smelt", item(event.getSmelting()));
        }
    }

    @SubscribeEvent
    public static void onEat(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            JsonObject d = item(event.getItem());
            d.addProperty("food", event.getItem().has(net.minecraft.core.component.DataComponents.FOOD));
            d.addProperty("hunger", p.getFoodData().getFoodLevel());
            emit(p, "use_finish", d);
        }
    }

    private static final Map<UUID, Long> LAST_USE = new HashMap<>();

    @SubscribeEvent
    public static void onUse(PlayerInteractEvent.RightClickItem event) {
        if (event.getEntity() instanceof ServerPlayer p && !event.getItemStack().isEmpty()) {
            Long last = LAST_USE.get(p.getUUID());
            if (last != null && ticks - last < 20) {
                return;
            }
            LAST_USE.put(p.getUUID(), ticks);
            emit(p, "use", item(event.getItemStack()));
        }
    }

    @SubscribeEvent
    public static void onUseBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer p && event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND) {
            Long last = LAST_USE.get(p.getUUID());
            if (last != null && ticks - last < 20) {
                return;
            }
            LAST_USE.put(p.getUUID(), ticks);
            BlockPos pos = event.getPos();
            JsonObject d = new JsonObject();
            d.addProperty("block", BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(pos).getBlock()).toString());
            d.addProperty("held", BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
            d.addProperty("offhand", BuiltInRegistries.ITEM.getKey(p.getOffhandItem().getItem()).toString());
            d.addProperty("crouch", p.isShiftKeyDown());
            emit(p, "use_block", d);
        }
    }

    /** 投げた品に投げた人を覚えさせる（ほかの人が拾ったら「渡した」） */
    @SubscribeEvent
    public static void onToss(ItemTossEvent event) {
        if (event.getPlayer() instanceof ServerPlayer p) {
            event.getEntity().getPersistentData().putUUID("renatus_tossed_by", p.getUUID());
            emit(p, "toss", item(event.getEntity().getItem()));
        }
    }

    @SubscribeEvent
    public static void onPickup(ItemEntityPickupEvent.Post event) {
        if (!(event.getPlayer() instanceof ServerPlayer p)) {
            return;
        }
        ItemEntity entity = event.getItemEntity();
        var tag = entity.getPersistentData();
        if (!tag.hasUUID("renatus_tossed_by") || tag.getUUID("renatus_tossed_by").equals(p.getUUID())) {
            return;
        }
        ServerPlayer giver = p.server.getPlayerList().getPlayer(tag.getUUID("renatus_tossed_by"));
        JsonObject d = item(event.getOriginalStack());
        d.addProperty("from", giver != null ? giver.getGameProfile().getName() : tag.getUUID("renatus_tossed_by").toString());
        emit(p, "received", d);
        if (giver != null) {
            JsonObject g = item(event.getOriginalStack());
            g.addProperty("to", p.getGameProfile().getName());
            emit(giver, "gave", g);
        }
    }

    // =====================================================================
    // 小物
    // =====================================================================

    private static double round(double v) {
        if (!Double.isFinite(v)) {
            return v;
        }
        return Math.round(v * 100) / 100.0;
    }

    private static JsonObject item(ItemStack stack) {
        JsonObject d = new JsonObject();
        d.addProperty("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        d.addProperty("count", stack.getCount());
        return d;
    }

    private static int alliesNear(ServerPlayer player) {
        int n = 0;
        for (ServerPlayer m : Party.onlineMembers(player)) {
            if (m != player && m.level() == player.level() && m.distanceToSqr(player) < 24 * 24) {
                n++;
            }
        }
        return n;
    }

    /** 相手のこと（種類・名前・プレイヤーならUUID・ユニーク・上位種の段・体力） */
    private static JsonObject who(Entity e, ServerPlayer viewer) {
        JsonObject o = new JsonObject();
        o.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
        o.addProperty("name", e.getName().getString());
        if (e instanceof ServerPlayer p) {
            o.addProperty("uuid", p.getUUID().toString());
            o.addProperty("party", Party.sameParty(viewer.getUUID(), p.getUUID()));
        }
        if (e instanceof LivingEntity le) {
            if (Uniques.isUnique(le)) {
                o.addProperty("unique", true);
            }
            io.github.seel110.monster.MobVariants.idOf(le).ifPresent(id -> o.addProperty("variant", id.toString()));
            io.github.seel110.monster.MobVariants.of(le).ifPresent(v -> o.addProperty("tier", v.tier()));
            o.addProperty("hp", round(le.getHealth()));
        }
        UUID master = io.github.seel110.artifice.Barriers.masterOf(e);
        if (master != null) {
            o.addProperty("owner", master.toString());
        }
        return o;
    }

    // =====================================================================
    // 書き出し（zipにまとめて送れるように）
    // =====================================================================

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus")
                .then(Commands.literal("playlog").requires(s -> s.hasPermission(2))
                        .then(Commands.literal("export")
                                .executes(ctx -> export(ctx.getSource(), 0))
                                .then(Commands.argument("days", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 365))
                                        .executes(ctx -> export(ctx.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "days")))))));
    }

    /**
     * まとめて zip にする：summary.json・ひとりずつの集計・出来事の記録（最近 days 日。0 なら全部）。
     * &lt;world&gt;/renatus_playlog/exports/renatus_playlog_&lt;日時&gt;.zip
     */
    private static int export(net.minecraft.commands.CommandSourceStack src, int days) {
        MinecraftServer s = src.getServer();
        PlayLog.writeAll(s, true);
        flush(true);
        if (writer == null) {
            src.sendFailure(Component.literal("書き出しの準備ができていません"));
            return 0;
        }
        Path root = PlayLog.folder(s);
        LocalDate from = days <= 0 ? LocalDate.MIN : LocalDate.now(ZONE).minusDays(days - 1L);
        String stamp = LocalDateTime.now(ZONE).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path zip = root.resolve("exports").resolve("renatus_playlog_" + stamp + ".zip");
        writer.submit(() -> {
            int files = 0;
            try {
                Files.createDirectories(zip.getParent());
                try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
                    try (DirectoryStream<Path> top = Files.newDirectoryStream(root, "*.json")) {
                        for (Path f : top) {
                            out.putNextEntry(new ZipEntry(f.getFileName().toString()));
                            Files.copy(f, out);
                            out.closeEntry();
                            files++;
                        }
                    }
                    Path ev = root.resolve("events");
                    if (Files.isDirectory(ev)) {
                        try (DirectoryStream<Path> players = Files.newDirectoryStream(ev)) {
                            for (Path dir : players) {
                                if (!Files.isDirectory(dir)) {
                                    continue;
                                }
                                try (DirectoryStream<Path> list = Files.newDirectoryStream(dir)) {
                                    for (Path f : list) {
                                        String name = f.getFileName().toString();
                                        LocalDate date;
                                        try {
                                            date = LocalDate.parse(name.substring(0, 10));
                                        } catch (Exception ex) {
                                            continue;
                                        }
                                        if (date.isBefore(from)) {
                                            continue;
                                        }
                                        out.putNextEntry(new ZipEntry("events/" + dir.getFileName() + "/" + name));
                                        Files.copy(f, out);
                                        out.closeEntry();
                                        files++;
                                    }
                                }
                            }
                        }
                    }
                }
                int n = files;
                s.execute(() -> src.sendSuccess(() -> Component.literal("プレイログをまとめました（" + n + "ファイル）：" + zip.toAbsolutePath().normalize()), true));
            } catch (IOException ex) {
                s.execute(() -> src.sendFailure(Component.literal("まとめられませんでした：" + ex)));
            }
        });
        return 1;
    }

    /** テスト用：今日のファイルの行を読む（gzも） */
    static List<String> readDay(MinecraftServer s, UUID uuid, LocalDate day) throws IOException {
        Path dir = folder(s).resolve(uuid.toString());
        Path plain = dir.resolve(day + ".jsonl");
        if (Files.exists(plain)) {
            return Files.readAllLines(plain);
        }
        Path gz = dir.resolve(day + ".jsonl.gz");
        if (Files.exists(gz)) {
            try (InputStream in = new GZIPInputStream(Files.newInputStream(gz))) {
                return List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n"));
            }
        }
        return List.of();
    }
}
