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

    /** 画面を開く：利き手・反対の手・防具の刻印（「品の番号|刻印の番号|名前|強さ|蓄え|上限|切ってあるか」） */
    public record Open(List<String> rows, int store) implements net.minecraft.network.protocol.common.custom.CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "engrave_open"));
        public static final net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf, Open> STREAM_CODEC = net.minecraft.network.codec.StreamCodec.composite(
                net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.apply(net.minecraft.network.codec.ByteBufCodecs.list()), Open::rows,
                net.minecraft.network.codec.ByteBufCodecs.VAR_INT, Open::store, Open::new);

        @Override
        public Type<? extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> type() {
            return TYPE;
        }
    }

    static final net.minecraft.world.entity.EquipmentSlot[] SLOTS = {
            net.minecraft.world.entity.EquipmentSlot.MAINHAND, net.minecraft.world.entity.EquipmentSlot.OFFHAND,
            net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
            net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET};

    static void show(ServerPlayer player) {
        List<String> rows = new ArrayList<>();
        for (int s = 0; s < SLOTS.length; s++) {
            ItemStack stack = player.getItemBySlot(SLOTS[s]);
            List<Engraving> list = Engravings.list(stack);
            for (int i = 0; i < list.size(); i++) {
                Engraving e = list.get(i);
                rows.add(s + "|" + i + "|" + stack.getHoverName().getString() + "：" + Engravings.label(e.element()) + "|" + e.strength()
                        + "|" + e.mana() + "|" + e.max() + "|" + (e.off() ? 1 : 0));
            }
        }
        int store = Engravings.list(player.getMainHandItem()).stream().mapToInt(Engraving::mana).sum();
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new Open(rows, store));
    }

    static int toggle(ServerPlayer player, int slot, int index) {
        if (slot < 0 || slot >= SLOTS.length) {
            return 0;
        }
        ItemStack stack = player.getItemBySlot(SLOTS[slot]);
        List<Engraving> list = new ArrayList<>(Engravings.list(stack));
        if (index < 0 || index >= list.size()) {
            return 0;
        }
        Engraving e = list.get(index);
        list.set(index, e.withOff(!e.off()));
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
                .then(Commands.literal("toggle").then(Commands.argument("slot", IntegerArgumentType.integer(0, 5))
                        .then(Commands.argument("index", IntegerArgumentType.integer(0, 9))
                                .executes(ctx -> toggle(ctx.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(ctx, "slot"),
                                        IntegerArgumentType.getInteger(ctx, "index"))))))
                .then(Commands.literal("take").executes(ctx -> {
                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                    take(p);
                    show(p);
                    return 1;
                })));
    }

    /**
     * しゃがんで右クリック（2027-01-02）
     * - 刻印のある品を反対の手に：刻印の画面（盾はしゃがんで構えるので除く）
     * - 刻印のある武器を利き手に：その場で蓄えの25%を受け取る（戦いの最中の予備の魔素）
     */
    @SubscribeEvent
    public static void onRightClick(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isShiftKeyDown()) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (Engravings.list(stack).isEmpty() || stack.getItem() instanceof io.github.seel110.item.StaffItem
                || stack.getItem() instanceof net.minecraft.world.item.ShieldItem) {
            return;
        }
        if (event.getHand() == InteractionHand.OFF_HAND) {
            show(player);
            event.setCanceled(true);
        } else if (Engravings.isWeapon(stack)) {
            take(player);
            event.setCanceled(true);
        }
    }

    /** 利き手の品の刻印の蓄えから、25%を自分へ（1秒に1回。0.5秒鈍る） */
    static void take(ServerPlayer player) {
        ItemStack stack = player.getMainHandItem();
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
        list.sort((a, b) -> b.mana() - a.mana());
        List<Engraving> next = new ArrayList<>(Engravings.list(stack));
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
    }
}
