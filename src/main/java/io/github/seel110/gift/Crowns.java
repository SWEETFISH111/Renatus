package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.condition.Requirement;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillAcquisition;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 冠：一つの世界に一つだけの異能（design/renatus-abilities.md）。一人が持てる冠は一つまで。
 * 持ち主の台帳は世界（オーバーワールド）の SavedData に置く。
 *
 * 流動（ちびちゃん：全部入れる）
 * 1. 持ち主が魂まで失うと離れる
 * 2. 持ち主がゲーム内で30日遊んでいないと離れる（サーバーが動いているあいだに数える）
 * 3. 挑戦を宣言し、決闘のあいだに挑戦者が自分の手でとどめを刺すと移る（正面から打ち勝ったときだけ）
 * 4. 持ち主が自分から託す（相手が受け入れたら移る）
 *
 * 王冠（ちびちゃん：長く持ち続け、その力を使いこなした者）：持って20日（仮）＋冠ごとの使った回数（仮）で一段上に変わる
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Crowns {

    /** 冠の鍵 → 技能の id のパス。並び順がそのまま一覧の順 */
    public static final Map<String, String> CROWNS = new LinkedHashMap<>();
    /** 王冠に変わるのに要る「使った量」（経験の記録 crown_use.〇〇。仮） */
    public static final Map<String, Double> HIGH_USE = new HashMap<>();

    static {
        crown("horde", 1000);        // まだ作っていない
        crown("curse_source", 1000); // まだ作っていない
        crown("harvest", 1000);      // まだ作っていない
    }

    private static void crown(String key, double use) {
        CROWNS.put(key, key);
        HIGH_USE.put(key, use);
    }

    /** 王冠に変わるのに要る、持ち続けた日数（仮） */
    public static final long HIGH_DAYS = 20;
    /** 遊んでいないと冠が離れる日数 */
    public static final long IDLE_DAYS = 30;
    /** 挑戦の決闘が続く時間（10分） */
    public static final int DUEL_TICKS = 12000;

    private record Duel(UUID challenger, UUID holder, String crown, long until) {
    }

    private static final Map<UUID, Duel> DUELS = new HashMap<>();
    /** 託す申し出：受け取る人 → (託す人, 冠) */
    private static final Map<UUID, Map.Entry<UUID, String>> OFFERS = new HashMap<>();
    /** 瀕死にさせた相手（持ち主 → 瀕死にした人） */
    private static final Map<UUID, UUID> DOWNED_BY = new HashMap<>();

    private Crowns() {
    }

    // ===== 台帳 =====

    public static final class Ledger extends SavedData {
        private static final String NAME = "renatus_crowns";

        public record Entry(UUID holder, String name, long since, long lastSeen, boolean high) {
        }

        public final Map<String, Entry> holders = new HashMap<>();
        /** 世界で一人だけの称号：称号 → 持ち主 */
        final Map<String, UUID> firsts = new HashMap<>();
        /** 冠が離れた持ち主（ログインしたときに技能を外す）：UUID → 冠 */
        final Map<UUID, String> revoked = new HashMap<>();

        static Ledger load(CompoundTag tag, HolderLookup.Provider registries) {
            Ledger ledger = new Ledger();
            CompoundTag h = tag.getCompound("holders");
            for (String key : h.getAllKeys()) {
                CompoundTag e = h.getCompound(key);
                ledger.holders.put(key, new Entry(e.getUUID("holder"), e.getString("name"), e.getLong("since"), e.getLong("seen"), e.getBoolean("high")));
            }
            CompoundTag f = tag.getCompound("firsts");
            for (String key : f.getAllKeys()) {
                ledger.firsts.put(key, f.getUUID(key));
            }
            CompoundTag r = tag.getCompound("revoked");
            for (String key : r.getAllKeys()) {
                ledger.revoked.put(UUID.fromString(key), r.getString(key));
            }
            return ledger;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            CompoundTag h = new CompoundTag();
            holders.forEach((key, e) -> {
                CompoundTag t = new CompoundTag();
                t.putUUID("holder", e.holder());
                t.putString("name", e.name());
                t.putLong("since", e.since());
                t.putLong("seen", e.lastSeen());
                t.putBoolean("high", e.high());
                h.put(key, t);
            });
            tag.put("holders", h);
            CompoundTag f = new CompoundTag();
            firsts.forEach(f::putUUID);
            tag.put("firsts", f);
            CompoundTag r = new CompoundTag();
            revoked.forEach((id, key) -> r.putString(id.toString(), key));
            tag.put("revoked", r);
            return tag;
        }
    }

    public static Ledger ledger(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(Ledger::new, Ledger::load, null), Ledger.NAME);
    }

    private static long now(MinecraftServer server) {
        return server.overworld().getGameTime();
    }

    // ===== 問い合わせ =====

    public static ResourceLocation skillId(String key) {
        return Skills.id(CROWNS.getOrDefault(key, key));
    }

    public static Optional<String> keyOf(ResourceLocation skill) {
        if (!skill.getNamespace().equals(Renatus.MODID)) {
            return Optional.empty();
        }
        return CROWNS.containsKey(skill.getPath()) ? Optional.of(skill.getPath()) : Optional.empty();
    }

    /**
     * 世界の冠の仕組みへ移した冠（2026-12-28：不壊・烈火・掌握・真眼。真の冠・写し・王冠は crown/WorldCrowns）。
     * 古い呼び出し（holds・isHigh）は、そのまま新しい仕組みに問い合わせる
     */
    public static final java.util.Set<String> MIGRATED = java.util.Set.of("bulwark", "flame_lord", "mana_mastery", "true_eye",
            "skywalk", "instant", "resurrection");

    /** この冠を持っているか（台帳で排他にしてあるので、技能を持っていればよい）。移した冠は、真の冠・王冠・写しのどれか */
    public static boolean holds(LivingEntity entity, String key) {
        if (MIGRATED.contains(key)) {
            return io.github.seel110.crown.WorldCrowns.variant(entity, key).isPresent();
        }
        return Profiles.get(entity).skills().contains(skillId(key));
    }

    /** 移した冠の強さ（真・王冠1、写しは倍率、なし0）。古い冠は持っていれば1 */
    public static double strength(LivingEntity entity, String key) {
        if (MIGRATED.contains(key)) {
            return io.github.seel110.crown.WorldCrowns.strength(entity, key);
        }
        return holds(entity, key) ? 1.0 : 0.0;
    }

    /** 移した冠の持ち主を古い台帳から取り出す（一度だけ。新しい台帳へ移すため） */
    public static Map<String, Ledger.Entry> takeMigrated(MinecraftServer server) {
        Ledger ledger = ledger(server);
        Map<String, Ledger.Entry> out = new HashMap<>();
        for (String key : MIGRATED) {
            Ledger.Entry e = ledger.holders.remove(key);
            if (e != null) {
                out.put(key, e);
            }
        }
        ledger.revoked.values().removeIf(MIGRATED::contains);
        if (!out.isEmpty()) {
            ledger.setDirty();
        }
        return out;
    }

    /** 持っている冠（なければ空） */
    public static Optional<String> crownOf(LivingEntity entity) {
        for (String key : CROWNS.keySet()) {
            if (holds(entity, key)) {
                return Optional.of(key);
            }
        }
        return Optional.empty();
    }

    /** 王冠に変わっているか */
    public static boolean isHigh(LivingEntity entity, String key) {
        if (MIGRATED.contains(key)) {
            return io.github.seel110.crown.WorldCrowns.variant(entity, key)
                    .filter(v -> v == io.github.seel110.crown.WorldCrownDefs.Variant.HIGH).isPresent();
        }
        if (!holds(entity, key)) {
            return false;
        }
        if (!(entity instanceof ServerPlayer player)) {
            return Profiles.get(entity).soul().counter("crown_high." + key) > 0;
        }
        Ledger.Entry e = ledger(player.server).holders.get(key);
        return e != null && e.holder().equals(player.getUUID()) && e.high();
    }

    /** この冠に目覚められるか：誰も持っておらず、自分もほかの冠を持っていない */
    public static boolean canAwaken(ServerPlayer player, ResourceLocation skill) {
        Optional<String> key = keyOf(skill);
        if (key.isEmpty()) {
            return true;
        }
        if (crownOf(player).isPresent()) {
            return false;
        }
        Ledger.Entry e = ledger(player.server).holders.get(key.get());
        return e == null || e.holder().equals(player.getUUID());
    }

    /** 冠に目覚めたとき：台帳に名を書く */
    public static void claim(ServerPlayer player, ResourceLocation skill) {
        keyOf(skill).ifPresent(key -> {
            Ledger ledger = ledger(player.server);
            long t = now(player.server);
            ledger.holders.put(key, new Ledger.Entry(player.getUUID(), player.getGameProfile().getName(), t, t, false));
            ledger.revoked.remove(player.getUUID());
            ledger.setDirty();
            Titles.onCrown(player, false);
        });
    }

    /** 目覚めの条件（skill_acquisition）を満たしているか */
    public static boolean meetsConditions(ServerPlayer player, String key) {
        ResourceLocation skill = skillId(key);
        var registry = player.registryAccess().registry(RenatusRegistries.SKILL_ACQUISITION);
        if (registry.isEmpty()) {
            return false;
        }
        for (SkillAcquisition acquisition : registry.get()) {
            if (acquisition.skill().equals(skill)) {
                return Requirement.testAll(acquisition.requirements(), player);
            }
        }
        return false;
    }

    // ===== 冠を外す・移す =====

    private static void strip(ServerPlayer player, String key, Component why) {
        Profiles.update(player, p -> p.withoutSkill(skillId(key)).withSoul(p.soul().withCounter("crown_high." + key, 0)));
        player.sendSystemMessage(why.copy().withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    /** 冠が持ち主から離れる（誰でもまた目覚められるようになる） */
    public static void release(MinecraftServer server, String key, Component why) {
        Ledger ledger = ledger(server);
        Ledger.Entry e = ledger.holders.remove(key);
        if (e == null) {
            return;
        }
        ServerPlayer holder = server.getPlayerList().getPlayer(e.holder());
        if (holder != null) {
            strip(holder, key, why);
        } else {
            ledger.revoked.put(e.holder(), key);
        }
        ledger.setDirty();
    }

    /** 冠を別の人へ移す（奪う・託す） */
    public static boolean transfer(ServerPlayer from, ServerPlayer to, String key, Component fromText, Component toText) {
        if (!holds(from, key) || crownOf(to).isPresent()) {
            return false;
        }
        Ledger ledger = ledger(from.server);
        strip(from, key, fromText);
        Profiles.update(to, p -> p.withSkill(skillId(key)));
        long t = now(from.server);
        ledger.holders.put(key, new Ledger.Entry(to.getUUID(), to.getGameProfile().getName(), t, t, false));
        ledger.setDirty();
        Skill skill = Skills.get(skillId(key)).orElse(null);
        Component name = Component.translatable("skill.renatus." + key).withColor(skill != null ? skill.rarity().color : 0xFFB040);
        to.sendSystemMessage(toText.copy().withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY).append(name));
        to.level().playSound(null, to.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.0f, 0.6f);
        Titles.onCrown(to, false);
        return true;
    }

    /** 魂まで失った：冠は離れる */
    public static void onSoulLost(ServerPlayer player) {
        crownOf(player).ifPresent(key -> release(player.server, key,
                Component.literal("魂とともに、冠は離れていった")));
    }

    // ===== 託す =====

    public static boolean offer(ServerPlayer from, ServerPlayer to) {
        Optional<String> key = crownOf(from);
        if (key.isEmpty() || from == to) {
            from.sendSystemMessage(Component.literal("託せる冠を持っていない"));
            return false;
        }
        if (crownOf(to).isPresent()) {
            from.sendSystemMessage(Component.literal("相手はもう冠を持っている"));
            return false;
        }
        OFFERS.put(to.getUUID(), Map.entry(from.getUUID(), key.get()));
        from.sendSystemMessage(Component.literal("冠を託そうとしている――相手の返事を待つ").withStyle(ChatFormatting.GOLD));
        to.sendSystemMessage(Component.empty().append(from.getDisplayName()).append(" が、")
                .append(Component.translatable("skill.renatus." + key.get())).append(" をあなたに託そうとしている。")
                .append(Component.literal("[受け取る]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/renatus_crown accept")))));
        return true;
    }

    public static boolean accept(ServerPlayer to) {
        var offer = OFFERS.remove(to.getUUID());
        if (offer == null) {
            to.sendSystemMessage(Component.literal("託された冠はない"));
            return false;
        }
        ServerPlayer from = to.server.getPlayerList().getPlayer(offer.getKey());
        if (from == null) {
            to.sendSystemMessage(Component.literal("託そうとした人がいない"));
            return false;
        }
        return transfer(from, to, offer.getValue(), Component.literal("冠を託した"), Component.literal("託された冠が、身に宿った――"));
    }

    // ===== 挑戦 =====

    public static boolean challenge(ServerPlayer challenger, ServerPlayer holder) {
        Optional<String> key = crownOf(holder);
        if (key.isEmpty()) {
            challenger.sendSystemMessage(Component.literal("相手は冠を持っていない"));
            return false;
        }
        if (challenger == holder || crownOf(challenger).isPresent()) {
            challenger.sendSystemMessage(Component.literal("冠を持つ者は、ほかの冠に挑めない"));
            return false;
        }
        if (!meetsConditions(challenger, key.get())) {
            challenger.sendSystemMessage(Component.literal("この冠に挑むには、まだ力が足りない（目覚めの条件を満たしていない）"));
            return false;
        }
        long until = challenger.serverLevel().getGameTime() + DUEL_TICKS;
        Duel duel = new Duel(challenger.getUUID(), holder.getUUID(), key.get(), until);
        DUELS.put(challenger.getUUID(), duel);
        Component crown = Component.translatable("skill.renatus." + key.get()).withStyle(ChatFormatting.GOLD);
        challenger.sendSystemMessage(Component.literal("《挑戦》").append(holder.getDisplayName()).append(" の ").append(crown)
                .append(" に挑んだ。10分のうちに、自分の手で打ち勝て").withStyle(ChatFormatting.RED));
        holder.sendSystemMessage(Component.literal("《挑戦》").append(challenger.getDisplayName()).append(" が、あなたの ").append(crown)
                .append(" に挑んできた（10分）").withStyle(ChatFormatting.RED));
        holder.level().playSound(null, holder.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 0.6f, 1.0f);
        return true;
    }

    private static Optional<Duel> duel(UUID challenger, UUID holder, long now) {
        Duel d = DUELS.get(challenger);
        if (d == null || !d.holder().equals(holder) || d.until() < now) {
            return Optional.empty();
        }
        return Optional.of(d);
    }

    /** 瀕死になったとき：誰に倒されたかを覚えておく（ほかの人が倒した相手へのとどめでは冠は移らない） */
    public static void onDowned(ServerPlayer player, DamageSource source) {
        if (source.getEntity() instanceof ServerPlayer by) {
            DOWNED_BY.put(player.getUUID(), by.getUUID());
        } else {
            DOWNED_BY.put(player.getUUID(), new UUID(0, 0));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer dead) || event.isCanceled()) {
            return;
        }
        long now = dead.serverLevel().getGameTime();
        // 挑戦者が倒れたら、決闘は終わり
        Duel own = DUELS.remove(dead.getUUID());
        if (own != null) {
            ServerPlayer holder = dead.server.getPlayerList().getPlayer(own.holder());
            if (holder != null) {
                holder.sendSystemMessage(Component.literal("《挑戦》挑戦者は倒れた。冠は守られた").withStyle(ChatFormatting.GOLD));
            }
        }
        UUID downedBy = DOWNED_BY.remove(dead.getUUID());
        if (!(event.getSource().getEntity() instanceof ServerPlayer killer) || killer == dead) {
            return;
        }
        Optional<String> key = crownOf(dead);
        if (key.isEmpty()) {
            return;
        }
        GiftCounters.add(killer, "crown_holder_kills", 1);
        Optional<Duel> duel = duel(killer.getUUID(), dead.getUUID(), now);
        if (duel.isEmpty() || !duel.get().crown().equals(key.get())) {
            return; // 挑戦を宣言していない不意打ちでは移らない
        }
        if (downedBy != null && !downedBy.equals(killer.getUUID())) {
            return; // ほかの人が倒した相手へのとどめでは移らない
        }
        DUELS.remove(killer.getUUID());
        if (!meetsConditions(killer, key.get())) {
            return;
        }
        transfer(dead, killer, key.get(), Component.literal("正面から打ち負かされ、冠が奪われた"),
                Component.literal("正面から打ち勝ち、冠を奪った――"));
    }

    // ===== 時間 =====

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 200 != 0) {
            return;
        }
        Ledger ledger = ledger(server);
        long t = now(server);
        DUELS.values().removeIf(d -> d.until() < t);
        for (var entry : List.copyOf(ledger.holders.entrySet())) {
            String key = entry.getKey();
            Ledger.Entry e = entry.getValue();
            ServerPlayer holder = server.getPlayerList().getPlayer(e.holder());
            if (holder != null) {
                ledger.holders.put(key, new Ledger.Entry(e.holder(), e.name(), e.since(), t, e.high()));
                ledger.setDirty();
                // 王冠：長く持ち続け、その力を使いこなした
                if (!e.high() && t - e.since() >= HIGH_DAYS * 24000
                        && Profiles.get(holder).soul().counter("crown_use." + key) >= HIGH_USE.getOrDefault(key, 1e9)) {
                    ledger.holders.put(key, new Ledger.Entry(e.holder(), e.name(), e.since(), t, true));
                    Profiles.update(holder, p -> p.withSoul(p.soul().withCounter("crown_high." + key, 1)));
                    holder.sendSystemMessage(Component.literal("冠が、さらに高みへと変わった――").withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY)
                            .append(Component.translatable("crown.renatus.high." + key).withColor(Skill.Rarity.HIGH_CROWN.color)));
                    holder.level().playSound(null, holder.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 0.8f);
                    Titles.onCrown(holder, true);
                }
            } else if (t - e.lastSeen() >= IDLE_DAYS * 24000) {
                release(server, key, Component.literal("長く離れているあいだに、冠は去っていった"));
            }
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 1.0.4 の境越えの魂の異能を、通常の異能に置き換える（2026-12-27）
        Gifts.migrateWallGifts(player);
        Ledger ledger = ledger(player.server);
        String revoked = ledger.revoked.remove(player.getUUID());
        if (revoked != null) {
            ledger.setDirty();
        }
        boolean kept = false;
        for (String key : CROWNS.keySet()) {
            if (!holds(player, key)) {
                continue;
            }
            Ledger.Entry e = ledger.holders.get(key);
            if (e == null && !kept) {
                // 台帳ができる前に目覚めた冠：誰も持っていなければ、そのまま名を書く
                long t = now(player.server);
                ledger.holders.put(key, new Ledger.Entry(player.getUUID(), player.getGameProfile().getName(), t, t, false));
                ledger.setDirty();
                kept = true;
            } else if (e != null && e.holder().equals(player.getUUID()) && !kept) {
                kept = true;
            } else {
                strip(player, key, Component.literal("冠は、もうあなたのもとにない"));
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        OFFERS.remove(event.getEntity().getUUID());
    }

    /** 冠の持ち主の一覧（コマンド用） */
    public static Map<String, String> holderNames(MinecraftServer server) {
        Map<String, String> out = new LinkedHashMap<>();
        Ledger ledger = ledger(server);
        for (String key : CROWNS.keySet()) {
            Ledger.Entry e = ledger.holders.get(key);
            out.put(key, e == null ? "（空き）" : e.name() + (e.high() ? "（王冠）" : ""));
        }
        return out;
    }

    /** 一人だけの称号：まだ誰も持っていなければ自分のものにする。持てたら true */
    public static boolean claimFirst(ServerPlayer player, String title) {
        Ledger ledger = ledger(player.server);
        UUID current = ledger.firsts.get(title);
        if (current != null) {
            return current.equals(player.getUUID());
        }
        ledger.firsts.put(title, player.getUUID());
        ledger.setDirty();
        return true;
    }

    public static ServerLevel overworld(MinecraftServer server) {
        return server.overworld();
    }
}
