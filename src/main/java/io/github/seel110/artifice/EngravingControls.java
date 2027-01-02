package io.github.seel110.artifice;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 刻印のオンオフと、蓄えから受け取る（2027-01-02。design/renatus-engravings-v2.md）
 * - /renatus_engrave：利き手の品の刻印を並べ、[入れる]/[切る] を押して切り替える
 * - 刻印のある武器を利き手に、しゃがんで右クリック：刻印の蓄えの25%を自分の魔素へ（1秒に1回。0.5秒鈍る）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class EngravingControls {

    private static final Map<UUID, Long> LAST = new HashMap<>();

    private EngravingControls() {
    }

    static void show(ServerPlayer player) {
        ItemStack stack = player.getMainHandItem();
        List<Engraving> list = Engravings.list(stack);
        if (list.isEmpty()) {
            player.displayClientMessage(Component.literal("利き手の品に刻印がない"), true);
            return;
        }
        player.sendSystemMessage(Component.literal("―― " + stack.getHoverName().getString() + " の刻印 ――").withStyle(ChatFormatting.GOLD));
        for (int i = 0; i < list.size(); i++) {
            Engraving e = list.get(i);
            MutableComponent line = Component.literal(" " + Engravings.label(e.element()) + "・強さ" + e.strength() + "　蓄え" + e.mana() + "/" + e.max() + " ");
            String cmd = "/renatus_engrave toggle " + (i + 1);
            line.append(Component.literal(e.off() ? "[入れる]" : "[切る]").withStyle(st -> st.withColor(e.off() ? ChatFormatting.GREEN : ChatFormatting.RED)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(e.off() ? "動かす（魔素を食う）" : "止める（魔素を食わない）")))));
            player.sendSystemMessage(line);
        }
    }

    static int toggle(ServerPlayer player, int index) {
        ItemStack stack = player.getMainHandItem();
        List<Engraving> list = new ArrayList<>(Engravings.list(stack));
        if (index < 1 || index > list.size()) {
            return 0;
        }
        Engraving e = list.get(index - 1);
        list.set(index - 1, e.withOff(!e.off()));
        Engravings.set(stack, list);
        player.displayClientMessage(Component.literal(Engravings.label(e.element()) + "を" + (e.off() ? "入れた" : "切った")), true);
        show(player);
        return 1;
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_engrave")
                .executes(ctx -> {
                    show(ctx.getSource().getPlayerOrException());
                    return 1;
                })
                .then(Commands.literal("toggle").then(Commands.argument("index", IntegerArgumentType.integer(1, 5))
                        .executes(ctx -> toggle(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "index"))))));
    }

    @SubscribeEvent
    public static void onRightClick(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.getHand() != InteractionHand.MAIN_HAND || !player.isShiftKeyDown()) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (!Engravings.isWeapon(stack) || stack.getItem() instanceof io.github.seel110.item.StaffItem) {
            return;
        }
        List<Engraving> list = new ArrayList<>(Engravings.list(stack));
        int total = list.stream().mapToInt(Engraving::mana).sum();
        if (total <= 1) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        if (now - LAST.getOrDefault(player.getUUID(), -100L) < 20) {
            return;
        }
        double room = Mana.max(player) - Mana.current(player);
        int want = (int) Math.min(room, Math.ceil(total * 0.25));
        if (want <= 0) {
            player.displayClientMessage(Component.literal("魔素はもう満ちている"), true);
            return;
        }
        LAST.put(player.getUUID(), now);
        int got = 0;
        // 蓄えの多い刻印から順に取る（1は残して、動き続けられるように）
        list.sort((a, b) -> b.mana() - a.mana());
        List<Engraving> original = Engravings.list(stack);
        List<Engraving> next = new ArrayList<>(original);
        for (Engraving e : list) {
            if (got >= want) {
                break;
            }
            int idx = next.indexOf(e);
            int take = Math.min(want - got, Math.max(0, e.mana() - 1));
            if (idx >= 0 && take > 0) {
                next.set(idx, e.withMana(e.mana() - take));
                got += take;
            }
        }
        if (got <= 0) {
            return;
        }
        Engravings.set(stack, next);
        Mana.set(player, Mana.current(player) + got);
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 10, 1, false, false, false));
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.6f, 1.2f);
        player.displayClientMessage(Component.literal("刻印の蓄えから魔素を受け取った（+" + got + "）"), true);
        event.setCanceled(true);
    }
}
