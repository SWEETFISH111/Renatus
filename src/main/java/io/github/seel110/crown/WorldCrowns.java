package io.github.seel110.crown;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.condition.Requirement;
import io.github.seel110.crown.WorldCrownDefs.Def;
import io.github.seel110.crown.WorldCrownDefs.Kind;
import io.github.seel110.crown.WorldCrownDefs.Variant;
import io.github.seel110.gift.SoulGifts;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 世界の冠（2026-12-28 ちびちゃん）。
 * - 最初に条件を満たした一人が「真の冠」。二番目からは「写し」（同じ力の弱い版。王冠には変わらない）
 * - 目覚めには銘を刻む（いつ・どこで・どうして）。真の冠は世界じゅうに大きく、写しは小さく知らせる
 * - 簒奪：写しを持つ者が、PvP のできる世界で真の冠の持ち主を倒すと、真の冠が移る（倒された側は写しに）。
 *   移ってからゲーム内3日は守られる。真の冠の銘には、移るたびに持ち主の系譜が一行ずつ増える
 * - 記録の冠（内部の種類）：最低の線を越えた、いま記録がいちばんの者が持ち、記録を抜かれると移る。遊ぶ人にはただの冠
 * - 失った冠は、図鑑に銘の記録だけ残る
 * 持ち主の台帳・銘・記録は世界（オーバーワールド）の SavedData。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class WorldCrowns {

    /** 移ってから守られる時間（ゲーム内3日） */
    public static final long PROTECT_TICKS = 3 * 24000L;

    private WorldCrowns() {
    }

    /** いる人を探す（試しのときだけ差し替える） */
    static java.util.function.BiFunction<MinecraftServer, UUID, ServerPlayer> lookup =
            (server, uuid) -> server.getPlayerList().getPlayer(uuid);

    static java.util.function.Function<MinecraftServer, java.util.List<ServerPlayer>> players =
            server -> server.getPlayerList().getPlayers();

    private static ServerPlayer online(MinecraftServer server, UUID uuid) {
        return lookup.apply(server, uuid);
    }

    // ===== 台帳 =====

    public static final class Ledger extends SavedData {
        static final String NAME = "renatus_world_crowns";
        /** crowns: 冠 → {holder, holder_name, since, moved, high, hide, history[], copies{uuid:name}} */
        CompoundTag crowns = new CompoundTag();
        /** players: uuid → {冠 → {variant, ins, lost, why}} */
        CompoundTag players = new CompoundTag();
        /** records: 冠 → {uuid → 値} */
        CompoundTag records = new CompoundTag();
        /** rolling: 冠 → {uuid → {日 → 数}} */
        CompoundTag rolling = new CompoundTag();
        /** pending: uuid → {冠 → 形 or none}（いないあいだに変わった。入ったときに直す） */
        CompoundTag pending = new CompoundTag();

        static Ledger load(CompoundTag tag, HolderLookup.Provider registries) {
            Ledger l = new Ledger();
            l.crowns = tag.getCompound("crowns");
            l.players = tag.getCompound("players");
            l.records = tag.getCompound("records");
            l.rolling = tag.getCompound("rolling");
            l.pending = tag.getCompound("pending");
            return l;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.put("crowns", crowns);
            tag.put("players", players);
            tag.put("records", records);
            tag.put("rolling", rolling);
            tag.put("pending", pending);
            return tag;
        }

        public CompoundTag crown(String id) {
            if (!crowns.contains(id)) {
                crowns.put(id, new CompoundTag());
            }
            return crowns.getCompound(id);
        }

        public CompoundTag player(UUID uuid) {
            String k = uuid.toString();
            if (!players.contains(k)) {
                players.put(k, new CompoundTag());
            }
            return players.getCompound(k);
        }

        public Optional<UUID> holder(String id) {
            CompoundTag c = crown(id);
            return c.hasUUID("holder") ? Optional.of(c.getUUID("holder")) : Optional.empty();
        }
    }

    public static Ledger ledger(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Ledger::new, Ledger::load, null), Ledger.NAME);
    }

    private static long now(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    // ===== 問い合わせ =====

    /** 持っている形（なければ空） */
    public static Optional<Variant> variant(LivingEntity entity, String id) {
        var skills = Profiles.get(entity).skills();
        for (Variant v : new Variant[]{Variant.HIGH, Variant.TRUE, Variant.COPY}) {
            if (skills.contains(WorldCrownDefs.skillId(id, v))) {
                return Optional.of(v);
            }
        }
        return Optional.empty();
    }

    /** 効果の強さ：真の冠・王冠は1、写しは定義の倍率、持っていなければ0。冠の効果をコードで書くときはこれを掛ける */
    public static double strength(LivingEntity entity, String id) {
        Optional<Variant> v = variant(entity, id);
        if (v.isEmpty()) {
            return 0;
        }
        return v.get() == Variant.COPY ? WorldCrownDefs.def(id).map(Def::copyMultiplier).orElse(0.6) : 1.0;
    }

    /** 目覚めの条件を満たしているか（達成の冠） */
    public static boolean meets(ServerPlayer player, Def def) {
        if (def.condition().isEmpty()) {
            return false;
        }
        var c = def.condition().get();
        var soul = Profiles.get(player).soul();
        switch (c.type()) {
            case "job_mastery" -> {
                if (c.job().isEmpty()) {
                    return false;
                }
                var job = player.registryAccess().registry(RenatusRegistries.JOB).flatMap(r -> r.getOptional(c.job().get()));
                // 極めた＝その人生で取りきれるマスを全部取った（同時に選べないマスは片方でいい。2026-12-31）
                return job.isPresent() && !job.get().nodes().isEmpty()
                        && soul.learnedIn(c.job().get()).stream().filter(job.get().nodes()::containsKey).count() >= job.get().fullCount();
            }
            case "counter" -> {
                return soul.counter(c.key()) >= c.min();
            }
            default -> {
                return !c.requirements().isEmpty() && Requirement.testAll(c.requirements(), player);
            }
        }
    }

    // ===== 授ける・外す =====

    static String inscription(ServerPlayer player, String how) {
        ServerLevel level = player.serverLevel();
        long day = level.getDayTime() / 24000 + 1;
        String biome = level.getBiome(player.blockPosition()).unwrapKey().map(k -> k.location().toString()).orElse("minecraft:plains");
        return LocalDate.now() + "・この世界の" + day + "日目、%b{" + biome + "}で、" + how + "目覚めた――" + player.getGameProfile().getName();
    }

    private static void setSkill(ServerPlayer player, String id, Optional<Variant> to) {
        Profiles.update(player, p -> {
            var q = p;
            for (Variant v : Variant.values()) {
                q = q.withoutSkill(WorldCrownDefs.skillId(id, v));
            }
            return to.isPresent() ? q.withSkill(WorldCrownDefs.skillId(id, to.get())) : q;
        });
    }

    /** いない人の形を変える（入ったときに直す） */
    private static void setPending(Ledger l, UUID uuid, String id, Optional<Variant> to) {
        String k = uuid.toString();
        if (!l.pending.contains(k)) {
            l.pending.put(k, new CompoundTag());
        }
        l.pending.getCompound(k).putString(id, to.map(Enum::name).orElse("NONE"));
    }

    private static void applyVariant(MinecraftServer server, Ledger l, UUID uuid, String id, Optional<Variant> to) {
        ServerPlayer p = online(server, uuid);
        if (p != null) {
            setSkill(p, id, to);
        } else {
            setPending(l, uuid, id, to);
        }
        CompoundTag rec = l.player(uuid).getCompound(id);
        if (to.isPresent()) {
            rec.putString("variant", to.get().name());
            rec.putBoolean("lost", false);
            rec.remove("why");
        }
        l.player(uuid).put(id, rec);
    }

    /** 冠を失った：図鑑に銘の記録だけ残す */
    private static void markLost(MinecraftServer server, Ledger l, UUID uuid, String id, String why) {
        applyVariant(server, l, uuid, id, Optional.empty());
        CompoundTag rec = l.player(uuid).getCompound(id);
        rec.putBoolean("lost", true);
        rec.putString("why", LocalDate.now() + "・" + why);
        l.player(uuid).put(id, rec);
        ServerPlayer p = online(server, uuid);
        if (p != null) {
            p.sendSystemMessage(Component.literal("《" + why + "》").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        }
    }

    private static void addHistory(Ledger l, String id, String line) {
        CompoundTag c = l.crown(id);
        ListTag h = c.getList("history", Tag.TAG_STRING);
        h.add(StringTag.valueOf(line));
        c.put("history", h);
    }

    /** 真の冠に目覚める */
    public static void awakenTrue(ServerPlayer player, Def def, String how) {
        MinecraftServer server = player.server;
        Ledger l = ledger(server);
        CompoundTag c = l.crown(def.id());
        c.putUUID("holder", player.getUUID());
        c.putString("holder_name", player.getGameProfile().getName());
        c.putLong("since", now(server));
        c.putLong("moved", now(server));
        c.putBoolean("high", false);
        c.getCompound("copies").remove(player.getUUID().toString());
        String ins = inscription(player, how);
        addHistory(l, def.id(), ins);
        applyVariant(server, l, player.getUUID(), def.id(), Optional.of(Variant.TRUE));
        CompoundTag rec = l.player(player.getUUID()).getCompound(def.id());
        if (!rec.contains("ins")) {
            rec.putString("ins", ins);
        }
        l.player(player.getUUID()).put(def.id(), rec);
        l.setDirty();
        Component name = Component.literal(def.name()).withColor(Skill.Rarity.CROWN.color);
        player.sendSystemMessage(Component.literal("身の内で、世界にただ一つの冠が目覚めた――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY).append(name));
        server.getPlayerList().broadcastSystemMessage(Component.literal("《世界にただ一つの冠が、ひとりの者のもとに降りた――").withStyle(ChatFormatting.GOLD)
                .append(name).append(Component.literal("・" + player.getGameProfile().getName() + "》").withStyle(ChatFormatting.GOLD)), false);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.AMBIENT, 0.4f, 0.7f);
        }
        syncAll(server);
    }

    /**
     * 古い冠の台帳から移す（2026-12-28：不壊・烈火・掌握・真眼）。知らせは出さない。持っていた時から数え、王冠ならそのまま王冠。
     * もう誰かが真の冠を持っていれば何もしない
     */
    public static boolean migrateHolder(MinecraftServer server, String id, UUID uuid, String name, long since, boolean high) {
        Ledger l = ledger(server);
        if (l.holder(id).isPresent() || WorldCrownDefs.def(id).isEmpty()) {
            return false;
        }
        CompoundTag c = l.crown(id);
        c.putUUID("holder", uuid);
        c.putString("holder_name", name);
        c.putLong("since", since);
        c.putLong("moved", now(server) - PROTECT_TICKS);
        c.putBoolean("high", high);
        String ins = LocalDate.now() + "・この冠は、世界の冠の理が定まるより前から、" + name + "の身に宿っていた";
        addHistory(l, id, ins);
        applyVariant(server, l, uuid, id, Optional.of(high ? Variant.HIGH : Variant.TRUE));
        CompoundTag rec = l.player(uuid).getCompound(id);
        if (!rec.contains("ins")) {
            rec.putString("ins", ins);
        }
        l.player(uuid).put(id, rec);
        l.setDirty();
        syncAll(server);
        return true;
    }

    /** 写しに目覚める */
    public static void awakenCopy(ServerPlayer player, Def def, String how) {
        MinecraftServer server = player.server;
        Ledger l = ledger(server);
        CompoundTag c = l.crown(def.id());
        CompoundTag copies = c.getCompound("copies");
        copies.putString(player.getUUID().toString(), player.getGameProfile().getName());
        c.put("copies", copies);
        applyVariant(server, l, player.getUUID(), def.id(), Optional.of(Variant.COPY));
        CompoundTag rec = l.player(player.getUUID()).getCompound(def.id());
        rec.putString("ins", inscription(player, how) + "（写し）");
        l.player(player.getUUID()).put(def.id(), rec);
        l.setDirty();
        Component name = Component.literal(def.name() + "の写し").withColor(Skill.Rarity.CROWN_COPY.color);
        player.sendSystemMessage(Component.literal("世界にただ一つの冠の、写しが宿った――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY).append(name));
        player.sendSystemMessage(Component.literal("《真の冠は、別の者のもとにある。その者を打ち倒せば――》").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        server.getPlayerList().broadcastSystemMessage(Component.literal("《").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC)
                .append(Component.literal(def.name()).withColor(Skill.Rarity.CROWN_COPY.color))
                .append(Component.literal("の写しが、またひとつ目覚めた》").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC)), false);
        player.level().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 0.8f);
        syncAll(server);
    }

    /** 簒奪：写しの持ち主が、真の冠の持ち主を倒した。移ったら true */
    public static boolean usurp(ServerPlayer killer, ServerPlayer dead, String id) {
        MinecraftServer server = killer.server;
        Optional<Def> def = WorldCrownDefs.def(id);
        Ledger l = ledger(server);
        if (def.isEmpty() || !l.holder(id).map(dead.getUUID()::equals).orElse(false)
                || variant(killer, id).orElse(null) != Variant.COPY) {
            return false;
        }
        long left = l.crown(id).getLong("moved") + PROTECT_TICKS - now(server);
        if (left > 0) {
            killer.sendSystemMessage(Component.literal(String.format("《冠は移ったばかりで、まだ守られている（あとゲーム内 %.1f 日）》", left / 24000.0))
                    .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
            return false;
        }
        CompoundTag c = l.crown(id);
        CompoundTag copies = c.getCompound("copies");
        copies.remove(killer.getUUID().toString());
        copies.putString(dead.getUUID().toString(), dead.getGameProfile().getName());
        c.put("copies", copies);
        c.putUUID("holder", killer.getUUID());
        c.putString("holder_name", killer.getGameProfile().getName());
        c.putLong("since", now(server));
        c.putLong("moved", now(server));
        c.putBoolean("high", false);
        addHistory(l, id, LocalDate.now() + "・この世界の" + (killer.serverLevel().getDayTime() / 24000 + 1) + "日目、"
                + killer.getGameProfile().getName() + "が" + dead.getGameProfile().getName() + "を打ち倒し、冠を奪った");
        applyVariant(server, l, killer.getUUID(), id, Optional.of(Variant.TRUE));
        applyVariant(server, l, dead.getUUID(), id, Optional.of(Variant.COPY));
        l.setDirty();
        Component name = Component.literal(def.get().name()).withColor(Skill.Rarity.CROWN.color);
        killer.sendSystemMessage(Component.literal("打ち倒し、真の冠を奪い取った――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY).append(name));
        dead.sendSystemMessage(Component.literal("《打ち倒され、冠を奪われた。手に残ったのは、その写しだけ》").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        server.getPlayerList().broadcastSystemMessage(Component.literal("《簒奪――").withStyle(ChatFormatting.RED)
                .append(name).append(Component.literal("は、" + dead.getGameProfile().getName() + "から"
                        + killer.getGameProfile().getName() + "の手に移った》").withStyle(ChatFormatting.RED)), false);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.AMBIENT, 0.3f, 1.0f);
        }
        syncAll(server);
        return true;
    }

    /** 真の冠を手放させる（空きにする）。前の持ち主の図鑑には失った記録が残る */
    public static void release(MinecraftServer server, String id, String why) {
        Ledger l = ledger(server);
        Optional<UUID> h = l.holder(id);
        if (h.isEmpty()) {
            return;
        }
        CompoundTag c = l.crown(id);
        c.remove("holder");
        c.remove("holder_name");
        c.putBoolean("high", false);
        addHistory(l, id, LocalDate.now() + "・" + why);
        markLost(server, l, h.get(), id, why);
        l.setDirty();
        syncAll(server);
    }

    /** 写しを外す */
    public static void dropCopy(MinecraftServer server, UUID uuid, String id, String why) {
        Ledger l = ledger(server);
        l.crown(id).getCompound("copies").remove(uuid.toString());
        markLost(server, l, uuid, id, why);
        l.setDirty();
        syncAll(server);
    }

    /** 魂まで失った：冠も写しも離れる（図鑑には記録だけ） */
    public static void onSoulLost(ServerPlayer player) {
        for (Def def : WorldCrownDefs.all().values()) {
            Optional<Variant> v = variant(player, def.id());
            if (v.isEmpty()) {
                continue;
            }
            if (v.get() == Variant.COPY) {
                dropCopy(player.server, player.getUUID(), def.id(), "魂とともに、冠の写しは離れていった");
            } else {
                release(player.server, def.id(), "魂とともに、冠は離れていった");
            }
        }
    }

    // ===== 目覚め・王冠・記録を見る =====

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 100 != 0) {
            return;
        }
        Ledger l = ledger(server);
        long t = now(server);
        boolean changed = false;
        for (Def def : WorldCrownDefs.all().values()) {
            if (def.kind() == Kind.RECORD) {
                changed |= evaluateRecord(server, l, def);
                continue;
            }
            if (def.hidden()) {
                continue;
            }
            for (ServerPlayer p : players.apply(server)) {
                Optional<Variant> v = variant(p, def.id());
                boolean vacant = l.holder(def.id()).isEmpty();
                if (v.isPresent() && v.get() == Variant.COPY && vacant) {
                    // 真の冠が空いた：写しの持ち主が受け継ぐ
                    awakenTrue(p, def, "空いた玉座を受け継いで");
                    changed = true;
                } else if (v.isEmpty() && meets(p, def)) {
                    if (vacant) {
                        awakenTrue(p, def, howOf(def));
                    } else if (def.copies()) {
                        awakenCopy(p, def, howOf(def));
                    } else {
                        continue;
                    }
                    changed = true;
                }
            }
        }
        changed |= checkHigh(server, l);
        // 持ち主の秘匿（図鑑で名前を隠すか）
        for (Def def : WorldCrownDefs.all().values()) {
            l.holder(def.id()).map(u -> online(server, u)).ifPresent(p -> {
                boolean hide = io.github.seel110.stats.StatLimits.hides(p, "hide.crowns");
                if (l.crown(def.id()).getBoolean("hide") != hide) {
                    l.crown(def.id()).putBoolean("hide", hide);
                    l.setDirty();
                }
            });
        }
        if (changed) {
            l.setDirty();
        }
    }

    /** 王冠：持ち続け、使いこなした */
    static boolean checkHigh(MinecraftServer server, Ledger l) {
        long t = now(server);
        boolean changed = false;
        for (Def def : WorldCrownDefs.all().values()) {
            if (def.high().isEmpty()) {
                continue;
            }
            Optional<UUID> h = l.holder(def.id());
            ServerPlayer p = h.map(u -> online(server, u)).orElse(null);
            CompoundTag c = l.crown(def.id());
            var hi = def.high().get();
            if (p != null && !c.getBoolean("high") && t - c.getLong("since") >= hi.days() * 24000
                    && (hi.useKey().isEmpty() || Profiles.get(p).soul().counter(hi.useKey()) >= hi.useMin())) {
                c.putBoolean("high", true);
                applyVariant(server, l, p.getUUID(), def.id(), Optional.of(Variant.HIGH));
                addHistory(l, def.id(), LocalDate.now() + "・" + p.getGameProfile().getName() + "の冠が、王冠へと変わった");
                p.sendSystemMessage(Component.literal("冠が、さらに高みへと変わった――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY)
                        .append(WorldCrownDefs.name(WorldCrownDefs.skillId(def.id(), Variant.HIGH)).copy().withColor(Skill.Rarity.HIGH_CROWN.color)));
                changed = true;
            }
        }
        return changed;
    }

    private static String howOf(Def def) {
        if (def.kind() == Kind.RECORD) {
            return "世界の誰よりも深く記録を刻んで";
        }
        return def.condition().map(c -> switch (c.type()) {
            case "job_mastery" -> "ひとつの道を極め尽くして";
            case "counter" -> "積み重ねの果てに";
            default -> "条件を満たし";
        }).orElse("");
    }

    // ===== 記録の冠 =====

    private static long day(MinecraftServer server) {
        return server.overworld().getDayTime() / 24000;
    }

    /** 記録の窓の「今日」：現実の日（clock real）か、ゲーム内の日 */
    private static long day(MinecraftServer server, Def def) {
        return def.record().map(r -> r.realDays()).orElse(false) ? java.time.LocalDate.now().toEpochDay() : day(server);
    }

    /** 記録を数える（いまの値） */
    static double recordValue(MinecraftServer server, Ledger l, Def def, UUID uuid) {
        var r = def.record().orElse(null);
        if (r == null) {
            return 0;
        }
        if (r.tracker().startsWith("rolling")) {
            CompoundTag days = l.rolling.getCompound(def.id()).getCompound(uuid.toString());
            long today = day(server, def);
            double sum = 0;
            for (String k : days.getAllKeys()) {
                long d = Long.parseLong(k);
                if (today - d < r.days()) {
                    sum += days.getDouble(k);
                }
            }
            return sum;
        }
        return l.records.getCompound(def.id()).getDouble(uuid.toString());
    }

    /** 記録を伝える（ほかの仕組みからも使える。soul_counter はここで写す） */
    public static void report(MinecraftServer server, String id, UUID uuid, double value) {
        Ledger l = ledger(server);
        CompoundTag r = l.records.getCompound(id);
        r.putDouble(uuid.toString(), value);
        l.records.put(id, r);
        l.setDirty();
    }

    public static void addRolling(MinecraftServer server, String id, UUID uuid, double amount) {
        Ledger l = ledger(server);
        CompoundTag all = l.rolling.getCompound(id);
        CompoundTag days = all.getCompound(uuid.toString());
        Def def = WorldCrownDefs.def(id).orElse(null);
        String today = Long.toString(def == null ? day(server) : day(server, def));
        days.putDouble(today, days.getDouble(today) + amount);
        all.put(uuid.toString(), days);
        l.rolling.put(id, all);
        l.setDirty();
    }

    static boolean evaluateRecord(MinecraftServer server, Ledger l, Def def) {
        var r = def.record().orElse(null);
        if (r == null || def.hidden()) {
            return false;
        }
        if (r.tracker().equals("soul_counter")) {
            for (ServerPlayer p : players.apply(server)) {
                double v = Profiles.get(p).soul().counter(r.key());
                if (v > 0 && v != l.records.getCompound(def.id()).getDouble(p.getUUID().toString())) {
                    report(server, def.id(), p.getUUID(), v);
                }
            }
        } else if (r.tracker().startsWith("rolling")) {
            // 古い日を捨てる
            long today = day(server, def);
            CompoundTag all = l.rolling.getCompound(def.id());
            for (String u : all.getAllKeys()) {
                CompoundTag days = all.getCompound(u);
                for (String k : java.util.List.copyOf(days.getAllKeys())) {
                    if (today - Long.parseLong(k) >= r.days()) {
                        days.remove(k);
                    }
                }
            }
        }
        // いちばんの者
        java.util.Set<String> keys = new java.util.HashSet<>(l.records.getCompound(def.id()).getAllKeys());
        keys.addAll(l.rolling.getCompound(def.id()).getAllKeys());
        UUID best = null;
        double bestV = 0;
        for (String k : keys) {
            UUID u = UUID.fromString(k);
            double v = recordValue(server, l, def, u);
            if (v > bestV) {
                best = u;
                bestV = v;
            }
        }
        Optional<UUID> h = l.holder(def.id());
        double hv = h.map(u -> recordValue(server, l, def, u)).orElse(0.0);
        if (h.isPresent() && hv < r.min()) {
            release(server, def.id(), "記録が線を下回り、冠は去っていった");
            return true;
        }
        if (best == null || bestV < r.min()) {
            return false;
        }
        if (h.isPresent() && (h.get().equals(best) || bestV <= hv)) {
            return false;
        }
        ServerPlayer p = online(server, best);
        if (p == null) {
            return false; // 受け取るのは、いる人だけ（入ったときに見直す）
        }
        if (h.isPresent()) {
            UUID old = h.get();
            l.crown(def.id()).remove("holder");
            markLost(server, l, old, def.id(), "記録を越えられ、冠は次の者へ移った");
        }
        awakenTrue(p, def, howOf(def));
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        if (!(event.getSource().getEntity() instanceof ServerPlayer killer) || killer == event.getEntity()) {
            return;
        }
        MinecraftServer server = level.getServer();
        // 記録：倒した数（7日などの窓）
        for (Def def : WorldCrownDefs.all().values()) {
            if (def.kind() == Kind.RECORD && def.record().map(r -> r.tracker().equals("rolling_kills")).orElse(false)) {
                addRolling(server, def.id(), killer.getUUID(), 1);
            }
        }
        // 簒奪：PvP のできる世界で、写しの持ち主が真の冠の持ち主を倒した
        if (event.getEntity() instanceof ServerPlayer dead && server.isPvpAllowed()) {
            for (Def def : WorldCrownDefs.all().values()) {
                Optional<Variant> dv = variant(dead, def.id());
                if (dv.isPresent() && dv.get() != Variant.COPY) {
                    usurp(killer, dead, def.id());
                }
            }
        }
    }

    // ===== 体に効かせる・気配 =====

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) {
            return;
        }
        boolean any = false;
        boolean anyTrue = false;
        for (Def def : WorldCrownDefs.all().values()) {
            Optional<Variant> v = variant(player, def.id());
            applyMods(player, def, v);
            any |= v.isPresent();
            anyTrue |= v.isPresent() && v.get() != Variant.COPY;
        }
        if (!any) {
            return;
        }
        long t = player.serverLevel().getGameTime();
        int every = anyTrue ? 60 : 200;
        if ((t + player.getId() * 11L) % every < 20) {
            for (ServerPlayer viewer : player.serverLevel().players()) {
                if (viewer != player && viewer.distanceToSqr(player) <= 24 * 24) {
                    player.serverLevel().sendParticles(viewer, anyTrue ? ParticleTypes.WAX_OFF : ParticleTypes.WAX_ON, true,
                            player.getX(), player.getY() + 2.1, player.getZ(), anyTrue ? 3 : 1, 0.25, 0.05, 0.25, 0.0);
                }
            }
        }
    }

    private static void applyMods(ServerPlayer player, Def def, Optional<Variant> v) {
        // 王冠の力は「冠の力＋王冠の分」の並びなので、王冠の並びで全部を見て、いまの形にない分は外す
        var all = WorldCrownDefs.powerOf(def, Variant.HIGH).attributes();
        int active = v.map(x -> WorldCrownDefs.powerOf(def, x).attributes().size()).orElse(0);
        double mult = v.map(x -> x == Variant.COPY ? def.copyMultiplier() : 1.0).orElse(0.0);
        for (int i = 0; i < all.size(); i++) {
            var mod = all.get(i);
            var holder = net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.getHolder(mod.attributeId());
            AttributeInstance inst = holder.isEmpty() ? null : player.getAttribute(holder.get());
            if (inst == null) {
                continue;
            }
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "wcrown/" + def.id() + "_" + i);
            AttributeModifier cur = inst.getModifier(id);
            double amount = mod.amount() * mult;
            if (i < active && mult > 0) {
                if (cur == null || cur.amount() != amount) {
                    inst.removeModifier(id);
                    inst.addTransientModifier(new AttributeModifier(id, amount, mod.op()));
                }
            } else if (cur != null) {
                inst.removeModifier(id);
            }
        }
    }

    /** 見透の一行 */
    public static Component seethroughLine(LivingEntity target) {
        MutableComponent line = null;
        for (Def def : WorldCrownDefs.all().values()) {
            Optional<Variant> v = variant(target, def.id());
            if (v.isEmpty()) {
                continue;
            }
            if (line == null) {
                line = Component.literal("冠：").withStyle(ChatFormatting.GOLD);
            } else {
                line.append("・");
            }
            ResourceLocation sid = WorldCrownDefs.skillId(def.id(), v.get());
            line.append(WorldCrownDefs.name(sid).copy().withColor(Skills.get(sid).map(s -> s.rarity().color).orElse(0xFFB040)));
        }
        return line;
    }

    // ===== 入ったとき =====

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        Ledger l = ledger(player.server);
        String k = player.getUUID().toString();
        if (l.pending.contains(k)) {
            CompoundTag pend = l.pending.getCompound(k);
            for (String id : pend.getAllKeys()) {
                String v = pend.getString(id);
                setSkill(player, id, v.equals("NONE") ? Optional.empty() : Optional.of(Variant.valueOf(v)));
            }
            l.pending.remove(k);
            l.setDirty();
        }
        // 台帳と食い違う真の冠は写しに（写しのない冠なら外す）
        for (Def def : WorldCrownDefs.all().values()) {
            Optional<Variant> v = variant(player, def.id());
            if (v.isPresent() && v.get() != Variant.COPY && !l.holder(def.id()).map(player.getUUID()::equals).orElse(false)) {
                setSkill(player, def.id(), def.copies() ? Optional.of(Variant.COPY) : Optional.empty());
            }
        }
        sync(player);
    }

    // ===== 同期 =====

    /** クライアントに送るもの：自分の冠の記録（mine）と、世界の冠の今（world） */
    static CompoundTag snapshot(ServerPlayer viewer) {
        Ledger l = ledger(viewer.server);
        CompoundTag out = new CompoundTag();
        out.put("mine", l.player(viewer.getUUID()).copy());
        CompoundTag world = new CompoundTag();
        for (Def def : WorldCrownDefs.all().values()) {
            boolean mine = l.player(viewer.getUUID()).contains(def.id());
            if (def.hidden() && !mine) {
                continue;
            }
            CompoundTag c = l.crown(def.id());
            CompoundTag w = new CompoundTag();
            boolean hide = c.getBoolean("hide") && !l.holder(def.id()).map(viewer.getUUID()::equals).orElse(false);
            w.putString("holder", c.hasUUID("holder") ? (hide ? "？？？" : c.getString("holder_name")) : "");
            w.putBoolean("high", c.getBoolean("high"));
            w.putInt("copies", c.getCompound("copies").size());
            ListTag hist = c.getList("history", Tag.TAG_STRING).copy();
            if (hide) {
                hist = new ListTag();
                hist.add(StringTag.valueOf("（持ち主は、名を伏せている）"));
            }
            w.put("history", hist);
            world.put(def.id(), w);
        }
        out.put("world", world);
        return out;
    }

    public static void sync(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new Sync(snapshot(player)));
    }

    public static void syncAll(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            sync(p);
        }
    }

    /** クライアントの写し */
    public static CompoundTag CLIENT = new CompoundTag();

    public record Sync(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "world_crowns"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.COMPOUND_TAG, Sync::data, Sync::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(Sync payload) {
            CLIENT = payload.data();
        }
    }

    /** 図鑑を開いたときに、いまの世界の冠を頼む */
    public record Request() implements CustomPacketPayload {
        public static final Request INSTANCE = new Request();
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "world_crowns_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ===== コマンド =====

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_wcrown")
                .then(Commands.literal("list").executes(ctx -> {
                    Ledger l = ledger(ctx.getSource().getServer());
                    for (Def def : WorldCrownDefs.all().values()) {
                        CompoundTag c = l.crown(def.id());
                        ctx.getSource().sendSystemMessage(Component.literal(def.name() + "（" + def.id() + "）："
                                + (c.hasUUID("holder") ? c.getString("holder_name") + (c.getBoolean("high") ? "・王冠" : "") : "空き")
                                + "／写し " + c.getCompound("copies").size() + (def.hidden() ? "（隠し）" : "")));
                    }
                    return 1;
                }))
                .then(Commands.literal("grant").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                                    ServerPlayer p = EntityArgument.getPlayer(ctx, "player");
                                    Optional<Def> def = WorldCrownDefs.def(StringArgumentType.getString(ctx, "id"));
                                    if (def.isEmpty() || variant(p, def.get().id()).isPresent()) {
                                        return 0;
                                    }
                                    if (ledger(p.server).holder(def.get().id()).isEmpty()) {
                                        awakenTrue(p, def.get(), "世界の意志によって");
                                    } else {
                                        awakenCopy(p, def.get(), "世界の意志によって");
                                    }
                                    return 1;
                                }))))
                .then(Commands.literal("revoke").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("id", StringArgumentType.word()).executes(ctx -> {
                                    ServerPlayer p = EntityArgument.getPlayer(ctx, "player");
                                    String id = StringArgumentType.getString(ctx, "id");
                                    Optional<Variant> v = variant(p, id);
                                    if (v.isEmpty()) {
                                        return 0;
                                    }
                                    if (v.get() == Variant.COPY) {
                                        dropCopy(p.server, p.getUUID(), id, "冠の写しは、世界の意志で取り上げられた");
                                    } else {
                                        release(p.server, id, "冠は、世界の意志で取り上げられた");
                                    }
                                    return 1;
                                })))));
    }

    /** 自分の冠の記録（クライアント）：冠 → {variant, ins, lost, why} */
    public static Map<String, CompoundTag> clientMine() {
        Map<String, CompoundTag> out = new java.util.LinkedHashMap<>();
        CompoundTag mine = CLIENT.getCompound("mine");
        for (String k : mine.getAllKeys()) {
            out.put(k, mine.getCompound(k));
        }
        return out;
    }
}
