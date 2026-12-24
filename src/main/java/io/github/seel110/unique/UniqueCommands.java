package io.github.seel110.unique;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import io.github.seel110.Renatus;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Comparator;
import java.util.stream.Collectors;

/** 確かめる用：/renatus unique spawn <種類> [段階] ・ list ・ locate */
@EventBusSubscriber(modid = Renatus.MODID)
public final class UniqueCommands {

    private UniqueCommands() {
    }

    @SubscribeEvent
    public static void onRegister(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus").requires(s -> s.hasPermission(2))
                .then(Commands.literal("unique")
                        .then(Commands.literal("spawn")
                                .then(Commands.argument("type", ResourceLocationArgument.id())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggestResource(
                                                BuiltInRegistries.ENTITY_TYPE.keySet().stream()
                                                        .filter(id -> UniqueKind.of(BuiltInRegistries.ENTITY_TYPE.get(id)) != null), b))
                                        .executes(ctx -> spawn(ctx, 0))
                                        .then(Commands.argument("stage", IntegerArgumentType.integer(1, 4))
                                                .executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "stage"))))))
                        .then(Commands.literal("list").executes(UniqueCommands::list))
                        .then(Commands.literal("locate").executes(UniqueCommands::locate))));
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx, int stage) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "type");
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id);
        if (UniqueKind.of(type) == null) {
            ctx.getSource().sendFailure(Component.literal("[Renatus] その種類はユニークになれません"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        BlockPos at = player.blockPosition().relative(player.getDirection(), 4);
        UniqueRecord r = Uniques.seed(level, at, type, stage, false, true);
        if (r == null) {
            ctx.getSource().sendFailure(Component.literal("[Renatus] 呼び出せませんでした"));
            return 0;
        }
        Mob mob = Uniques.spawn(level, r);
        ctx.getSource().sendSuccess(() -> Uniques.title(level, r).copy().append("（マス" + r.learned.size() + "：" + r.learned + "）"), false);
        return mob == null ? 0 : 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        ServerLevel level = ctx.getSource().getLevel();
        UniqueLedger ledger = UniqueLedger.get(level);
        ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] この世界のユニーク：" + ledger.records.size() + "体（判定した区画 " + ledger.judged.size() + "）"), false);
        ledger.records.values().stream().limit(20).forEach(r -> ctx.getSource().sendSuccess(() -> Uniques.title(level, r).copy()
                .append(String.format("  (%d, %d, %d) EP%.0f %s", r.center.getX(), r.center.getY(), r.center.getZ(), r.ep, r.alive ? "" : "【倒された】")), false));
        return ledger.records.size();
    }

    private static int locate(CommandContext<CommandSourceStack> ctx) {
        ServerLevel level = ctx.getSource().getLevel();
        BlockPos here = BlockPos.containing(ctx.getSource().getPosition());
        var nearest = UniqueLedger.get(level).records.values().stream().filter(r -> r.alive)
                .min(Comparator.comparingDouble(r -> r.center.distSqr(here)));
        if (nearest.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("[Renatus] 近くにユニークはいません"));
            return 0;
        }
        UniqueRecord r = nearest.get();
        int d = (int) Math.sqrt(r.center.distSqr(here));
        ctx.getSource().sendSuccess(() -> Uniques.title(level, r).copy()
                .append(String.format("  (%d, %d, %d) 約%dブロック", r.center.getX(), r.center.getY(), r.center.getZ(), d)), false);
        return 1;
    }

    @SuppressWarnings("unused")
    private static String learnedList(UniqueRecord r) {
        return r.learned.stream().collect(Collectors.joining(", "));
    }
}
