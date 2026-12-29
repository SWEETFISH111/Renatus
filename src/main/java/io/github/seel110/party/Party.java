package io.github.seel110.party;

import com.mojang.brigadier.CommandDispatcher;
import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Renatusのパーティ（design/renatus-party.md）。マイクラのチーム機能は使わない。
 *
 * - 誘って、受けてもらう。最初の一人がリーダー（抜けると次の人に移る）。リーダーは外せる
 * - 世界に保存する（サーバーを再起動しても解散しない。ログアウトしている人も仲間のまま）
 * - 仲間どうしの攻撃（ふつうの攻撃・矢・技能）は当たらない。リーダーがパーティごとに切り替えられる（初めは当たらない）
 * - 仲間が倒したモブの糧を、近くの仲間が少し分けてもらえる（Growth）
 * - 使い道：結界の通過の「仲間」、付与・祝福などの対象、範囲の技の味方判定
 *
 * コマンド（誰でも使える）：/party invite|accept|decline|leave|kick|list|friendlyfire
 * 画面：O キー（PartyScreen）。左上か右に仲間の様子（PartyHud）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Party {

    /** 一つのパーティ。members の最初がリーダー */
    public static final class Group {
        final LinkedHashSet<UUID> members = new LinkedHashSet<>();
        boolean friendlyFire;

        public UUID leader() {
            return members.iterator().next();
        }

        public List<UUID> members() {
            return List.copyOf(members);
        }

        public boolean friendlyFire() {
            return friendlyFire;
        }
    }

    /** プレイヤー → 所属するパーティ（同じパーティのメンバーは同じ Group を共有する） */
    private static final Map<UUID, Group> PARTIES = new HashMap<>();
    /** 誘われている人 → 誘った人 */
    private static final Map<UUID, UUID> INVITES = new HashMap<>();
    /** 名前の控え（ログアウトしている仲間の名前を出すため。保存する） */
    private static final Map<UUID, String> NAMES = new HashMap<>();
    private static MinecraftServer server;

    /** 仲間が倒したモブの糧を、近くの仲間が分けてもらう割合（倒した人は減らない）と距離（仮） */
    public static final double EP_SHARE = 0.3;
    public static final double EP_SHARE_RANGE = 48;

    private Party() {
    }

    // =====================================================================
    // 読む
    // =====================================================================

    public static Optional<Group> group(UUID player) {
        return Optional.ofNullable(PARTIES.get(player));
    }

    public static Set<UUID> members(UUID player) {
        Group g = PARTIES.get(player);
        return g == null ? Set.of(player) : Set.copyOf(g.members);
    }

    /** 同じパーティか（自分自身も仲間に入る） */
    public static boolean sameParty(UUID a, UUID b) {
        if (a.equals(b)) {
            return true;
        }
        Group g = PARTIES.get(a);
        return g != null && g.members.contains(b);
    }

    /**
     * 味方か：自分・同じパーティのプレイヤー・自分や仲間が飼っている動物。
     * 範囲の技はこれに当たらない。
     */
    public static boolean isAlly(Entity self, Entity other) {
        if (other == self) {
            return true;
        }
        if (other instanceof Player player) {
            return sameParty(self.getUUID(), player.getUUID());
        }
        if (other instanceof OwnableEntity owned && owned.getOwnerUUID() != null) {
            return sameParty(self.getUUID(), owned.getOwnerUUID());
        }
        return false;
    }

    public static List<ServerPlayer> onlineMembers(ServerPlayer player) {
        List<ServerPlayer> list = new ArrayList<>();
        MinecraftServer srv = player.getServer();
        if (srv == null) {
            return list;
        }
        for (UUID id : members(player.getUUID())) {
            ServerPlayer member = srv.getPlayerList().getPlayer(id);
            if (member != null) {
                list.add(member);
            }
        }
        return list;
    }

    public static Optional<UUID> inviter(UUID player) {
        return Optional.ofNullable(INVITES.get(player));
    }

    public static String nameOf(UUID id) {
        if (server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) {
                return p.getGameProfile().getName();
            }
        }
        return NAMES.getOrDefault(id, "？");
    }

    // =====================================================================
    // 変える
    // =====================================================================

    static void invite(ServerPlayer from, ServerPlayer to) {
        if (from == to) {
            from.sendSystemMessage(Component.literal("自分は誘えません").withStyle(ChatFormatting.GRAY));
            return;
        }
        if (sameParty(from.getUUID(), to.getUUID())) {
            from.sendSystemMessage(Component.literal("すでに仲間です").withStyle(ChatFormatting.GRAY));
            return;
        }
        INVITES.put(to.getUUID(), from.getUUID());
        from.sendSystemMessage(Component.literal("《").append(to.getDisplayName()).append(" をパーティに誘った》").withStyle(ChatFormatting.AQUA));
        Component accept = Component.literal("［参加する］").withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/party accept"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("パーティに参加する"))));
        Component decline = Component.literal("［断る］").withStyle(Style.EMPTY.withColor(ChatFormatting.GRAY)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/party decline")));
        to.sendSystemMessage(Component.literal("《").append(from.getDisplayName()).append(" からパーティに誘われた》 ")
                .withStyle(ChatFormatting.AQUA).append(accept).append(" ").append(decline));
    }

    static void accept(ServerPlayer player) {
        UUID inviter = INVITES.remove(player.getUUID());
        MinecraftServer srv = player.getServer();
        ServerPlayer from = inviter == null || srv == null ? null : srv.getPlayerList().getPlayer(inviter);
        if (inviter == null) {
            player.sendSystemMessage(Component.literal("誘いがありません").withStyle(ChatFormatting.GRAY));
            return;
        }
        leaveQuietly(player.getUUID());
        Group group = PARTIES.computeIfAbsent(inviter, k -> {
            Group g = new Group();
            g.members.add(inviter);
            return g;
        });
        group.members.add(player.getUUID());
        PARTIES.put(player.getUUID(), group);
        if (from != null) {
            remember(from);
        }
        remember(player);
        dirty();
        for (ServerPlayer member : onlineMembers(player)) {
            member.sendSystemMessage(Component.literal("《").append(player.getDisplayName()).append(" がパーティに加わった》")
                    .withStyle(ChatFormatting.AQUA));
        }
    }

    static void decline(ServerPlayer player) {
        UUID inviter = INVITES.remove(player.getUUID());
        if (inviter == null) {
            player.sendSystemMessage(Component.literal("誘いがありません").withStyle(ChatFormatting.GRAY));
            return;
        }
        player.sendSystemMessage(Component.literal("誘いを断った").withStyle(ChatFormatting.GRAY));
        ServerPlayer from = player.getServer() == null ? null : player.getServer().getPlayerList().getPlayer(inviter);
        if (from != null) {
            from.sendSystemMessage(Component.empty().append(player.getDisplayName()).append(" が誘いを断った").withStyle(ChatFormatting.GRAY));
        }
    }

    private static void leaveQuietly(UUID id) {
        Group group = PARTIES.remove(id);
        if (group != null) {
            group.members.remove(id);
            if (group.members.size() <= 1) {
                for (UUID rest : group.members) {
                    PARTIES.remove(rest);
                }
                group.members.clear();
            }
            dirty();
        }
    }

    static void leave(ServerPlayer player) {
        Group group = PARTIES.get(player.getUUID());
        if (group == null) {
            player.sendSystemMessage(Component.literal("パーティに入っていません").withStyle(ChatFormatting.GRAY));
            return;
        }
        List<ServerPlayer> before = onlineMembers(player);
        boolean wasLeader = group.leader().equals(player.getUUID());
        leaveQuietly(player.getUUID());
        for (ServerPlayer member : before) {
            member.sendSystemMessage(Component.literal("《").append(player.getDisplayName()).append(" がパーティを抜けた》")
                    .withStyle(ChatFormatting.AQUA));
            if (wasLeader && !group.members.isEmpty() && member.getUUID().equals(group.leader())) {
                member.sendSystemMessage(Component.literal("《あなたがパーティのリーダーになった》").withStyle(ChatFormatting.AQUA));
            }
        }
    }

    static void kick(ServerPlayer leader, UUID target) {
        Group group = PARTIES.get(leader.getUUID());
        if (group == null || !group.leader().equals(leader.getUUID())) {
            leader.sendSystemMessage(Component.literal("外せるのはリーダーだけです").withStyle(ChatFormatting.GRAY));
            return;
        }
        if (target.equals(leader.getUUID()) || !group.members.contains(target)) {
            return;
        }
        List<ServerPlayer> before = onlineMembers(leader);
        String name = nameOf(target);
        leaveQuietly(target);
        for (ServerPlayer member : before) {
            member.sendSystemMessage(Component.literal("《" + name + " がパーティから外された》").withStyle(ChatFormatting.AQUA));
        }
    }

    static void setFriendlyFire(ServerPlayer leader, boolean on) {
        Group group = PARTIES.get(leader.getUUID());
        if (group == null || !group.leader().equals(leader.getUUID())) {
            leader.sendSystemMessage(Component.literal("切り替えられるのはリーダーだけです").withStyle(ChatFormatting.GRAY));
            return;
        }
        group.friendlyFire = on;
        dirty();
        for (ServerPlayer member : onlineMembers(leader)) {
            member.sendSystemMessage(Component.literal(on ? "《仲間への攻撃が当たるようになった》" : "《仲間への攻撃が当たらなくなった》")
                    .withStyle(ChatFormatting.AQUA));
        }
    }

    private static void list(ServerPlayer player) {
        Group group = PARTIES.get(player.getUUID());
        if (group == null) {
            player.sendSystemMessage(Component.literal("パーティに入っていません（/party invite <名前> か O キーの画面で誘える）").withStyle(ChatFormatting.GRAY));
            return;
        }
        var text = Component.literal("仲間：").withStyle(ChatFormatting.AQUA);
        int i = 0;
        for (UUID id : group.members) {
            boolean online = server != null && server.getPlayerList().getPlayer(id) != null;
            text.append(i++ == 0 ? Component.empty() : Component.literal("、"))
                    .append(Component.literal(nameOf(id) + (id.equals(group.leader()) ? "（リーダー）" : "") + (online ? "" : "（オフライン）"))
                            .withStyle(online ? ChatFormatting.WHITE : ChatFormatting.GRAY));
        }
        text.append(Component.literal(group.friendlyFire ? "　仲間への攻撃：当たる" : "　仲間への攻撃：当たらない").withStyle(ChatFormatting.GRAY));
        player.sendSystemMessage(text);
    }

    private static void remember(ServerPlayer player) {
        NAMES.put(player.getUUID(), player.getGameProfile().getName());
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("party")
                .then(Commands.literal("invite").then(Commands.argument("player", EntityArgument.player())
                        .executes(ctx -> {
                            invite(ctx.getSource().getPlayerOrException(), EntityArgument.getPlayer(ctx, "player"));
                            return 1;
                        })))
                .then(Commands.literal("accept").executes(ctx -> {
                    accept(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("decline").executes(ctx -> {
                    decline(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("leave").executes(ctx -> {
                    leave(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("kick").then(Commands.argument("player", EntityArgument.player())
                        .executes(ctx -> {
                            kick(ctx.getSource().getPlayerOrException(), EntityArgument.getPlayer(ctx, "player").getUUID());
                            return 1;
                        })))
                .then(Commands.literal("friendlyfire")
                        .then(Commands.literal("on").executes(ctx -> {
                            setFriendlyFire(ctx.getSource().getPlayerOrException(), true);
                            return 1;
                        }))
                        .then(Commands.literal("off").executes(ctx -> {
                            setFriendlyFire(ctx.getSource().getPlayerOrException(), false);
                            return 1;
                        })))
                .then(Commands.literal("list").executes(ctx -> {
                    list(ctx.getSource().getPlayerOrException());
                    return 1;
                })));
    }

    // =====================================================================
    // 仲間への攻撃
    // =====================================================================

    /** 攻撃した人（飼っている動物なら飼い主） */
    private static Optional<UUID> attackerOf(Entity source) {
        if (source instanceof Player player) {
            return Optional.of(player.getUUID());
        }
        if (source instanceof OwnableEntity owned && owned.getOwnerUUID() != null) {
            return Optional.of(owned.getOwnerUUID());
        }
        return Optional.empty();
    }

    /** 守られる人（飼っている動物なら飼い主） */
    private static Optional<UUID> victimOf(LivingEntity victim) {
        if (victim instanceof Player player) {
            return Optional.of(player.getUUID());
        }
        if (victim instanceof OwnableEntity owned && owned.getOwnerUUID() != null) {
            return Optional.of(owned.getOwnerUUID());
        }
        return Optional.empty();
    }

    /** 仲間どうしの攻撃を止める（瀕死のとどめより先に） */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        Entity source = event.getSource().getEntity();
        if (source == null || source == event.getEntity()) {
            return;
        }
        Optional<UUID> a = attackerOf(source);
        Optional<UUID> v = victimOf(event.getEntity());
        if (a.isEmpty() || v.isEmpty() || a.get().equals(v.get())) {
            return;
        }
        Group group = PARTIES.get(a.get());
        if (group != null && !group.friendlyFire && group.members.contains(v.get())) {
            event.setCanceled(true);
        }
    }

    // =====================================================================
    // 保存（世界ごと）
    // =====================================================================

    public static final class Data extends SavedData {
        private static final String NAME = "renatus_parties";

        static Data get(MinecraftServer srv) {
            ServerLevel overworld = srv.overworld();
            return overworld.getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), NAME);
        }

        static Data load(CompoundTag tag, HolderLookup.Provider provider) {
            PARTIES.clear();
            NAMES.clear();
            ListTag list = tag.getList("parties", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag p = list.getCompound(i);
                Group g = new Group();
                g.friendlyFire = p.getBoolean("friendly_fire");
                ListTag members = p.getList("members", Tag.TAG_INT_ARRAY);
                for (Tag m : members) {
                    g.members.add(NbtUtils.loadUUID(m));
                }
                if (g.members.size() >= 2) {
                    for (UUID id : g.members) {
                        PARTIES.put(id, g);
                    }
                }
            }
            CompoundTag names = tag.getCompound("names");
            for (String key : names.getAllKeys()) {
                try {
                    NAMES.put(UUID.fromString(key), names.getString(key));
                } catch (IllegalArgumentException ignored) {
                    // 壊れた名前の控えは捨てる
                }
            }
            return new Data();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
            ListTag list = new ListTag();
            Set<Group> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (Group g : PARTIES.values()) {
                if (!seen.add(g) || g.members.size() < 2) {
                    continue;
                }
                CompoundTag p = new CompoundTag();
                p.putBoolean("friendly_fire", g.friendlyFire);
                ListTag members = new ListTag();
                for (UUID id : g.members) {
                    members.add(NbtUtils.createUUID(id));
                }
                p.put("members", members);
                list.add(p);
            }
            tag.put("parties", list);
            CompoundTag names = new CompoundTag();
            for (Group g : seen) {
                for (UUID id : g.members) {
                    String name = NAMES.get(id);
                    if (name != null) {
                        names.putString(id.toString(), name);
                    }
                }
            }
            tag.put("names", names);
            return tag;
        }
    }

    private static void dirty() {
        if (server != null) {
            Data.get(server).setDirty();
        }
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        server = event.getServer();
        PARTIES.clear();
        NAMES.clear();
        Data.get(server); // 読み込む（なければ空）
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        server = null;
        PARTIES.clear();
        INVITES.clear();
        NAMES.clear();
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && PARTIES.containsKey(player.getUUID())) {
            remember(player);
            dirty();
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        INVITES.remove(event.getEntity().getUUID());
        INVITES.values().removeIf(id -> id.equals(event.getEntity().getUUID()));
    }

    /** 10tickごとに、みんなへパーティの様子を送る（自分のパーティの分だけ） */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 10 != 0) {
            return;
        }
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            PartyPayloads.sendState(player);
        }
    }

    /** テスト用・コマンド用：二人を同じパーティにする（誘いを通さない） */
    public static void join(ServerPlayer leader, ServerPlayer member) {
        INVITES.put(member.getUUID(), leader.getUUID());
        accept(member);
    }
}
