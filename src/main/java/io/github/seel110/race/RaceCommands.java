package io.github.seel110.race;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 種族まわりのコマンド。チャットのボタンやステータス画面から呼ぶ。
 * - /renatus_race choose 〇〇 〇〇：血・使い魔・志・命の記憶を選ぶ
 * - /renatus_race rebirth：自分から転生する（確かめのボタンが出る。押すと /renatus_race rebirth confirm）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class RaceCommands {
    private RaceCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_race")
                .then(Commands.literal("choose")
                        .then(Commands.argument("key", StringArgumentType.word())
                                .then(Commands.argument("value", StringArgumentType.word())
                                        .executes(ctx -> RaceMechanics.choose(ctx.getSource().getPlayerOrException(),
                                                StringArgumentType.getString(ctx, "key"), StringArgumentType.getString(ctx, "value")) ? 1 : 0))))
                .then(Commands.literal("rebirth")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            player.sendSystemMessage(Component.literal("《この人生を終えて、転生しますか？》 ").withStyle(ChatFormatting.GOLD)
                                    .append(Component.literal("[転生する]").withStyle(Style.EMPTY.withColor(ChatFormatting.RED)
                                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/renatus_race rebirth confirm")))));
                            player.sendSystemMessage(Component.literal("道の途中で転生すると、到達の印はもらえません。肉体（種族・レベル・肉体の技能）は失われ、魂（職業・格・印）は残ります。")
                                    .withStyle(ChatFormatting.GRAY));
                            return 1;
                        })
                        .then(Commands.literal("confirm").executes(ctx -> {
                            rebirth(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))));
    }

    public static void rebirth(ServerPlayer player) {
        // 自分から転生するのは寝床の近くだけ（ちびちゃんの決定。死んだあとの転生はどこでも）
        if (!io.github.seel110.gift.HomeRule.nearHome(player)) {
            player.sendSystemMessage(io.github.seel110.gift.HomeRule.refusal("自分から転生する"));
            return;
        }
        if (Possession.possessing(player)) {
            Possession.release(player, "", false);
        }
        if (Broom.flying(player)) {
            Broom.stop(player, "");
        }
        for (Mob m : Minions.of(player, null)) {
            m.discard();
        }
        // 肉体の技能を外す
        RaceMechanics.race(player).ifPresent(race -> io.github.seel110.profile.Profiles.update(player, p -> {
            var updated = p;
            for (var skill : race.skills()) {
                updated = updated.withoutSkill(skill);
            }
            return updated;
        }));
        Evolutions.voluntaryRebirth(player);
    }
}
