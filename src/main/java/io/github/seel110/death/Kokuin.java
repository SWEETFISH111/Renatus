package io.github.seel110.death;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.profile.Profiles;
import io.github.seel110.profile.SoulData;
import io.github.seel110.race.PastForms;
import io.github.seel110.race.Race;
import io.github.seel110.race.RenatusRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 刻印＝到達の印（1.0.51 ちびちゃん）。系統の果て（道の終点）にたどり着くと魂に刻まれる印（Evo.grantMark の "mark.&lt;道&gt;"）を、使えるようにする。
 * - 使える数 ＝ 刻まれた印の合計 − 使った数（"marks.spent"）。使っても、印の格（Rank）や印でもらえる振り分けポイントは減らない（そちらは刻まれた合計で数える）
 * - 使い道：失った姿を一つ取り戻す（1つ）／一つの属性の守りの壁を7まで開ける（2つ。属性ごとに一度。光・闇・空間・魂は不可）
 * - 刻印が足りないときは、還魂の灯（とても高価な儀式の品）で姿を取り戻せる
 * - 使い道はあとから足せる（spend を呼ぶ）
 *
 * 魂の数え値："marks.spent"（使った数）、"markwall.&lt;属性ID&gt;" = 1（印で開けた守りの壁）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Kokuin {

    public static final String SPENT = "marks.spent";
    public static final String WALL = "markwall.";
    public static final int COST_RESTORE = 1;
    public static final int COST_WALL = 2;
    private static final long WINDOW = 200L;
    /** 確かめ待ち：プレイヤー → （使い道|対象, 時刻） */
    private static final Map<UUID, Map.Entry<String, Long>> PENDING = new HashMap<>();

    private Kokuin() {
    }

    /** 刻まれた印の合計（晩成は2） */
    public static double earned(SoulData soul) {
        return soul.counters().entrySet().stream().filter(e -> e.getKey().startsWith("mark."))
                .mapToDouble(Map.Entry::getValue).sum();
    }

    /** 使える刻印の数 */
    public static int count(SoulData soul) {
        return Math.max(0, (int) Math.floor(earned(soul) - soul.counter(SPENT) + 1e-6));
    }

    public static int count(LivingEntity entity) {
        return count(Profiles.get(entity).soul());
    }

    /** 歩き切った道（"mark." の道の名前） */
    public static java.util.List<String> walkedPaths(SoulData soul) {
        java.util.List<String> out = new java.util.ArrayList<>();
        soul.counters().forEach((k, v) -> {
            if (k.startsWith("mark.") && v > 0) {
                out.add(k.substring(5) + (v >= 2 ? "（晩成）" : ""));
            }
        });
        java.util.Collections.sort(out);
        return out;
    }

    /** 刻印を使う。足りなければ false */
    public static boolean spend(ServerPlayer player, int amount) {
        if (count(player) < amount) {
            return false;
        }
        Profiles.update(player, p -> p.withSoul(p.soul().withCounterAdded(SPENT, amount)));
        return true;
    }

    /** 印で守りの壁を開けられる属性（もとの属性と状態異常。光・闇・空間・魂は不可） */
    public static boolean wallAllowed(io.github.seel110.resistance.ResistanceType type) {
        return type.minTier() == 0;
    }

    /** 印で開けた守りの壁があるか（7まで。ほかの鍵とは重ならない） */
    public static boolean wallOpened(LivingEntity entity, io.github.seel110.resistance.ResistanceType type) {
        return entity.hasData(io.github.seel110.profile.RenatusAttachments.PROFILE)
                && Profiles.get(entity).soul().counter(WALL + type.id()) > 0;
    }

    // ===== 使う（チャットのボタン → 確かめ → 実行） =====

    private static MutableComponent button(String label, String command, String hover) {
        return Component.literal(label).withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    /** /renatus_kokuin：刻印の数と使い道の一覧 */
    public static void menu(ServerPlayer player) {
        SoulData soul = Profiles.get(player).soul();
        player.sendSystemMessage(Component.literal("《刻印（到達の印）：使える " + count(soul) + "（刻まれた " + trim(earned(soul)) + "・使った "
                + trim(soul.counter(SPENT)) + "）。使っても印の格は下がらない》").withStyle(ChatFormatting.GOLD));
        var lost = FormLoss.lost(soul);
        if (!lost.isEmpty()) {
            player.sendSystemMessage(Component.literal("失った姿を取り戻す（刻印" + COST_RESTORE + "）").withStyle(ChatFormatting.YELLOW));
            for (ResourceLocation id : lost) {
                player.sendSystemMessage(Component.literal("・").append(FormLoss.name(id))
                        .append(button(" [取り戻す] ", "/renatus_kokuin kokuin " + id, "この姿をLv1から選べるように戻す")));
            }
        }
        player.sendSystemMessage(Component.literal("守りの壁を開ける（刻印" + COST_WALL + "・属性ごとに一度・7まで）").withStyle(ChatFormatting.YELLOW));
        MutableComponent row = Component.literal("");
        int n = 0;
        for (var type : io.github.seel110.resistance.ResistanceType.values()) {
            if (!wallAllowed(type) || soul.counter(WALL + type.id()) > 0) {
                continue;
            }
            row.append(button("[" + type.id() + "] ", "/renatus_kokuin wall " + type.id(), type.id() + " の守りの壁を7まで開ける"));
            if (++n % 6 == 0) {
                player.sendSystemMessage(row);
                row = Component.literal("");
            }
        }
        if (n % 6 != 0) {
            player.sendSystemMessage(row);
        }
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((int) v) : String.format("%.1f", v);
    }

    /** 還魂の灯：失った姿の一覧と、取り戻すボタン */
    public static void offerLamp(ServerPlayer player) {
        var lost = FormLoss.lost(Profiles.get(player).soul());
        if (lost.isEmpty()) {
            player.sendSystemMessage(Component.literal("《失った姿はない》").withStyle(ChatFormatting.GRAY));
            return;
        }
        player.sendSystemMessage(Component.literal("《還魂の灯を灯して、失った姿を一つ取り戻せる》").withStyle(ChatFormatting.GOLD));
        for (ResourceLocation id : lost) {
            player.sendSystemMessage(Component.literal("・").append(FormLoss.name(id))
                    .append(button(" [取り戻す] ", "/renatus_kokuin lamp " + id, "この姿をLv1から選べるように戻す")));
        }
    }

    /** 1回目は確かめ、10秒以内の2回目で行う。true＝行ってよい */
    private static boolean confirm(ServerPlayer player, String key, Component what, String command) {
        long now = player.serverLevel().getGameTime();
        Map.Entry<String, Long> pending = PENDING.get(player.getUUID());
        if (pending == null || !pending.getKey().equals(key) || now - pending.getValue() > WINDOW) {
            PENDING.put(player.getUUID(), Map.entry(key, now));
            player.sendSystemMessage(Component.literal("《").append(what).append("。10秒以内にもう一度押す》 ").withStyle(ChatFormatting.YELLOW)
                    .append(Component.literal("[本当に行う]").withStyle(Style.EMPTY.withColor(ChatFormatting.GOLD)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)))));
            return false;
        }
        PENDING.remove(player.getUUID());
        return true;
    }

    /** 失った姿を取り戻す。way = "kokuin"（刻印1つ）か "lamp"（手に持った還魂の灯） */
    public static int choose(ServerPlayer player, String way, String raceText) {
        ResourceLocation id = ResourceLocation.tryParse(raceText);
        if (id == null || !FormLoss.isLost(player, id)) {
            player.sendSystemMessage(Component.literal("《その姿は失われていない》").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        boolean kokuin = way.equals("kokuin");
        if (kokuin && count(player) < COST_RESTORE) {
            player.sendSystemMessage(Component.literal("《刻印が足りない。還魂の灯でも取り戻せる》").withStyle(ChatFormatting.RED));
            return 0;
        }
        if (!kokuin && lampHand(player) == null) {
            player.sendSystemMessage(Component.literal("《還魂の灯を手に持っていない》").withStyle(ChatFormatting.RED));
            return 0;
        }
        Component what = Component.literal("「").append(FormLoss.name(id)).append("」を取り戻す（"
                + (kokuin ? "刻印を" + COST_RESTORE + "つ使う" : "還魂の灯を燃やす") + "）");
        if (!confirm(player, way + "|" + id, what, "/renatus_kokuin " + way + " " + id)) {
            return 1;
        }
        if (kokuin) {
            if (!spend(player, COST_RESTORE)) {
                return 0;
            }
        } else {
            InteractionHand hand = lampHand(player);
            if (hand == null) {
                return 0;
            }
            if (!player.getAbilities().instabuild) {
                player.getItemInHand(hand).shrink(1);
            }
        }
        FormLoss.restore(player, id);
        player.serverLevel().sendParticles(ParticleTypes.SOUL, player.getX(), player.getY() + 1, player.getZ(), 40, 0.5, 0.8, 0.5, 0.03);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.0f, 1.3f);
        player.sendSystemMessage(Component.literal("《こぼれ落ちた「").withStyle(ChatFormatting.LIGHT_PURPLE)
                .append(FormLoss.name(id)).append("」の姿が、魂に還ってきた。次の転生で、Lv1から選べる》"));
        return 1;
    }

    /** 刻印2つで、一つの属性の守りの壁を7まで開ける */
    public static int openWall(ServerPlayer player, String typeText) {
        io.github.seel110.resistance.ResistanceType type = null;
        for (var t : io.github.seel110.resistance.ResistanceType.values()) {
            if (t.id().equals(typeText)) {
                type = t;
            }
        }
        if (type == null || !wallAllowed(type)) {
            player.sendSystemMessage(Component.literal("《その属性の壁は、印では開けられない》").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        if (Profiles.get(player).soul().counter(WALL + type.id()) > 0) {
            player.sendSystemMessage(Component.literal("《その壁は、もう印で開けてある》").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        if (count(player) < COST_WALL) {
            player.sendSystemMessage(Component.literal("《刻印が足りない（" + COST_WALL + "つ要る）》").withStyle(ChatFormatting.RED));
            return 0;
        }
        if (!confirm(player, "wall|" + type.id(), Component.literal(type.id() + " の守りの壁を7まで開ける（刻印を" + COST_WALL + "つ使う）"),
                "/renatus_kokuin wall " + type.id())) {
            return 1;
        }
        if (!spend(player, COST_WALL)) {
            return 0;
        }
        final String key = WALL + type.id();
        Profiles.update(player, p -> p.withSoul(p.soul().withCounter(key, 1)));
        io.github.seel110.stats.RenatusStats.apply(player);
        player.serverLevel().sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY() + 1, player.getZ(), 60, 0.6, 1.0, 0.6, 0.5);
        player.sendSystemMessage(Component.literal("《刻んだ印が熱を帯び、" + type.id() + " の守りの壁がひとつ向こうへ開いた（7まで）》")
                .withStyle(ChatFormatting.LIGHT_PURPLE));
        return 1;
    }

    private static InteractionHand lampHand(ServerPlayer player) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.is(DeathItems.SOUL_LAMP.get())) {
                return hand;
            }
        }
        return null;
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("renatus_kokuin")
                .executes(ctx -> {
                    menu(ctx.getSource().getPlayerOrException());
                    return 1;
                })
                .then(Commands.literal("kokuin").then(Commands.argument("race", StringArgumentType.greedyString())
                        .executes(ctx -> choose(ctx.getSource().getPlayerOrException(), "kokuin", StringArgumentType.getString(ctx, "race")))))
                .then(Commands.literal("lamp").then(Commands.argument("race", StringArgumentType.greedyString())
                        .executes(ctx -> choose(ctx.getSource().getPlayerOrException(), "lamp", StringArgumentType.getString(ctx, "race")))))
                .then(Commands.literal("wall").then(Commands.argument("type", StringArgumentType.word())
                        .executes(ctx -> openWall(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "type"))))));
    }
}
