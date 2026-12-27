package io.github.seel110.gift;

import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.skill.Skills;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * その人だけの魂の異能（2026-12-27）。遊んでくれた一人ひとりの記録と本人の願いから作る、その人のための魂の異能。
 * - 誰に何を授けるかは、ここの既定（DEFAULTS）と世界の記録（/renatus_personal grant で足したもの）で決まる。入ったときに授ける
 * - いつも灯っていて、魂の器の枠を使わない（SoulGifts.isLit / litCount）
 * - 足し方は design/renatus-personal-gifts.md
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class PersonalGifts {

    /** その人だけの魂の異能の id（soul_gifts.json の id） */
    public static final Set<String> KEYS = Set.of(NineLivesDance.KEY);

    /** 既定：メルキア（MELKIA001）に九生の舞 */
    private static final Map<UUID, String> DEFAULTS = Map.of(
            UUID.fromString("7ecd7387-c24d-4623-92f2-b058a85c9f89"), NineLivesDance.KEY);

    private PersonalGifts() {
    }

    public static boolean isPersonal(String key) {
        return KEYS.contains(key);
    }

    /** 世界の記録：プレイヤー → 魂の異能の id（"" は既定を取り消した印） */
    public static class Store extends SavedData {
        final Map<UUID, String> map = new HashMap<>();

        static Store get(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Store::new, Store::load, null), "renatus_personal_gifts");
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            map.forEach((k, v) -> tag.putString(k.toString(), v));
            return tag;
        }

        static Store load(CompoundTag tag, HolderLookup.Provider registries) {
            Store s = new Store();
            for (String k : tag.getAllKeys()) {
                s.map.put(UUID.fromString(k), tag.getString(k));
            }
            return s;
        }
    }

    static String assigned(ServerPlayer player) {
        Store store = Store.get(player.server);
        String v = store.map.get(player.getUUID());
        if (v != null) {
            return v;
        }
        return DEFAULTS.getOrDefault(player.getUUID(), "");
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        String key = assigned(player);
        if (key.isEmpty() || SoulGifts.def(key).isEmpty()) {
            return;
        }
        ResourceLocation id = Skills.id(SoulGifts.SOUL_PREFIX + key);
        if (!Profiles.get(player).skills().contains(id) && !Profiles.get(player).skills().contains(Skills.id(SoulGifts.ROOT_PREFIX + key))) {
            SoulGifts.grant(player, key);
            player.sendSystemMessage(Component.literal("《魂の奥で、あなただけの力が目を覚ました――").withStyle(ChatFormatting.LIGHT_PURPLE)
                    .append(SoulGifts.name(id).copy().withStyle(ChatFormatting.LIGHT_PURPLE)).append(Component.literal("》").withStyle(ChatFormatting.LIGHT_PURPLE)));
            if (NineLivesDance.KEY.equals(key)) {
                NineLivesDance.status(player);
            }
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        var dispatcher = event.getDispatcher();
        dispatcher.register(net.minecraft.commands.Commands.literal("renatus_personal")
                // OP：その人だけの魂の異能を授ける・取り上げる（世界に覚えさせる。次に入ったときにも授け直す）
                .then(net.minecraft.commands.Commands.literal("grant").requires(src -> src.hasPermission(2))
                        .then(net.minecraft.commands.Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .then(net.minecraft.commands.Commands.argument("id", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .suggests((ctx, b) -> {
                                            KEYS.forEach(b::suggest);
                                            return b.buildFuture();
                                        })
                                        .executes(ctx -> {
                                            ServerPlayer target = net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player");
                                            String id = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "id");
                                            if (!isPersonal(id)) {
                                                ctx.getSource().sendFailure(Component.literal("その人だけの魂の異能ではない：" + id));
                                                return 0;
                                            }
                                            Store store = Store.get(target.server);
                                            store.map.put(target.getUUID(), id);
                                            store.setDirty();
                                            SoulGifts.grant(target, id);
                                            ctx.getSource().sendSuccess(() -> Component.literal("授けた：" + target.getName().getString() + " ← " + id), true);
                                            return 1;
                                        }))))
                .then(net.minecraft.commands.Commands.literal("revoke").requires(src -> src.hasPermission(2))
                        .then(net.minecraft.commands.Commands.argument("player", net.minecraft.commands.arguments.EntityArgument.player())
                                .executes(ctx -> {
                                    ServerPlayer target = net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player");
                                    String key = assigned(target);
                                    Store store = Store.get(target.server);
                                    store.map.put(target.getUUID(), "");
                                    store.setDirty();
                                    if (!key.isEmpty()) {
                                        ResourceLocation id = Skills.id(SoulGifts.SOUL_PREFIX + key);
                                        Profiles.update(target, p -> p.withoutSkill(id).withoutSkill(Skills.id(SoulGifts.ROOT_PREFIX + key)));
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("取り上げた：" + target.getName().getString() + "（" + key + "）"), true);
                                    return 1;
                                })))
                // 本人：九生の舞の魂のばらまきを付ける・外す、ようすを見る
                .then(net.minecraft.commands.Commands.literal("souls")
                        .then(net.minecraft.commands.Commands.literal("on").executes(ctx -> {
                            NineLivesDance.setScatter(ctx.getSource().getPlayerOrException(), true);
                            return 1;
                        }))
                        .then(net.minecraft.commands.Commands.literal("off").executes(ctx -> {
                            NineLivesDance.setScatter(ctx.getSource().getPlayerOrException(), false);
                            return 1;
                        })))
                .then(net.minecraft.commands.Commands.literal("status").executes(ctx -> {
                    NineLivesDance.status(ctx.getSource().getPlayerOrException());
                    return 1;
                })));
    }

    /** 押すと切り替えるボタン */
    static Component button(String label, String command, ChatFormatting color) {
        return Component.literal(label).withStyle(Style.EMPTY.withColor(color).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)));
    }
}
