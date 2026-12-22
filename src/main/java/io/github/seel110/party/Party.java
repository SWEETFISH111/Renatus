package io.github.seel110.party;

import com.mojang.brigadier.CommandDispatcher;
import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Renatusの軽いパーティ（ちびちゃん「bが必要」）。誘って、受けてもらう。マイクラのチーム機能は使わない。
 *
 * 使い道：結界の通過の「仲間」、付与・祝福などの対象、PvPの味方判定（範囲の技が仲間に当たらない）。
 *
 * コマンド（誰でも使える）：
 * /party invite <プレイヤー>　誘う（相手のチャットに「参加する」ボタンが出る）
 * /party accept　　　　　　　誘いを受ける
 * /party leave　　　　　　　 抜ける
 * /party list　　　　　　　　仲間を見る
 *
 * サーバーのメモリにだけ持つ（サーバーを再起動すると解散する）。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Party {

    /** プレイヤー → 所属するパーティ（メンバーの集合。同じパーティのメンバーは同じ Set を共有する） */
    private static final Map<UUID, Set<UUID>> PARTIES = new HashMap<>();
    /** 誘われている人 → 誘った人 */
    private static final Map<UUID, UUID> INVITES = new HashMap<>();

    private Party() {
    }

    public static Set<UUID> members(UUID player) {
        Set<UUID> party = PARTIES.get(player);
        return party == null ? Set.of(player) : Set.copyOf(party);
    }

    /** 同じパーティか（自分自身も仲間に入る） */
    public static boolean sameParty(UUID a, UUID b) {
        if (a.equals(b)) {
            return true;
        }
        Set<UUID> party = PARTIES.get(a);
        return party != null && party.contains(b);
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
        MinecraftServer server = player.getServer();
        if (server == null) {
            return list;
        }
        for (UUID id : members(player.getUUID())) {
            ServerPlayer member = server.getPlayerList().getPlayer(id);
            if (member != null) {
                list.add(member);
            }
        }
        return list;
    }

    private static void invite(ServerPlayer from, ServerPlayer to) {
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
        Component button = Component.literal("［参加する］").withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/party accept"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("パーティに参加する"))));
        to.sendSystemMessage(Component.literal("《").append(from.getDisplayName()).append(" からパーティに誘われた》 ")
                .withStyle(ChatFormatting.AQUA).append(button));
    }

    private static void accept(ServerPlayer player) {
        UUID inviter = INVITES.remove(player.getUUID());
        MinecraftServer server = player.getServer();
        ServerPlayer from = inviter == null || server == null ? null : server.getPlayerList().getPlayer(inviter);
        if (from == null) {
            player.sendSystemMessage(Component.literal("誘いがありません").withStyle(ChatFormatting.GRAY));
            return;
        }
        leaveQuietly(player.getUUID());
        Set<UUID> party = PARTIES.computeIfAbsent(inviter, k -> {
            Set<UUID> set = new LinkedHashSet<>();
            set.add(inviter);
            return set;
        });
        party.add(player.getUUID());
        PARTIES.put(player.getUUID(), party);
        for (ServerPlayer member : onlineMembers(player)) {
            member.sendSystemMessage(Component.literal("《").append(player.getDisplayName()).append(" がパーティに加わった》")
                    .withStyle(ChatFormatting.AQUA));
        }
    }

    private static void leaveQuietly(UUID id) {
        Set<UUID> party = PARTIES.remove(id);
        if (party != null) {
            party.remove(id);
            if (party.size() <= 1) {
                for (UUID rest : party) {
                    PARTIES.remove(rest);
                }
            }
        }
    }

    private static void leave(ServerPlayer player) {
        List<ServerPlayer> before = onlineMembers(player);
        if (before.size() <= 1) {
            player.sendSystemMessage(Component.literal("パーティに入っていません").withStyle(ChatFormatting.GRAY));
            return;
        }
        leaveQuietly(player.getUUID());
        for (ServerPlayer member : before) {
            member.sendSystemMessage(Component.literal("《").append(player.getDisplayName()).append(" がパーティを抜けた》")
                    .withStyle(ChatFormatting.AQUA));
        }
    }

    private static void list(ServerPlayer player) {
        List<ServerPlayer> online = onlineMembers(player);
        if (members(player.getUUID()).size() <= 1) {
            player.sendSystemMessage(Component.literal("パーティに入っていません（/party invite <名前> で誘える）").withStyle(ChatFormatting.GRAY));
            return;
        }
        var text = Component.literal("仲間：").withStyle(ChatFormatting.AQUA);
        for (int i = 0; i < online.size(); i++) {
            text.append(i == 0 ? Component.empty() : Component.literal("、")).append(online.get(i).getDisplayName());
        }
        player.sendSystemMessage(text);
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
                .then(Commands.literal("leave").executes(ctx -> {
                    leave(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                .then(Commands.literal("list").executes(ctx -> {
                    list(ctx.getSource().getPlayerOrException());
                    return 1;
                })));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        INVITES.remove(event.getEntity().getUUID());
    }

    public static Optional<UUID> inviter(UUID player) {
        return Optional.ofNullable(INVITES.get(player));
    }
}
