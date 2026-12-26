package io.github.seel110.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.damage.DamageEvents;
import io.github.seel110.growth.EpLevels;
import io.github.seel110.growth.Growth;
import io.github.seel110.job.JobTree;
import io.github.seel110.race.Evolutions;
import io.github.seel110.race.RaceStats;
import io.github.seel110.network.RenatusNetwork;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.SkillEvents;
import io.github.seel110.skill.Skills;
import io.github.seel110.stats.Mana;
import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.profile.Profiles;
import io.github.seel110.race.RenatusRegistries;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * 開発用のデバッグコマンド。OP権限（レベル2）が必要。
 *
 * /renatus profile [player]        データを表示
 * /renatus race <id>               種族を設定
 * /renatus job <id>                職業を設定（条件を無視するデバッグ用。ふつうは技能ツリー画面の「職業を変える」から）
 * /renatus ep add <量>             EPを追加（レベルアップの通知も出る）
 * /renatus evolve <種族>           進化する（条件を満たしているときだけ）
 * /renatus allocate <ステータス> <ポイント>  振り分けポイントを使う（上位の種族だけ）
 * /renatus points add <量>         技能ポイントを追加
 * /renatus learn <技能>            今の職業の技能ツリーで技能を習得
 * /renatus mana use <量> / fill     魔素を消費する／満タンにする
 * /renatus debug damage            ダメージの内訳をチャットに出す（切り替え）
 * /renatus rank set <値>           格を設定
 * /renatus skill add <id>          技能を追加（定義のある技能は「世界の声」つき）
 * /renatus counter add <key> <量>  経験の記録を加える（例："damage_taken.physical"）
 * /renatus ailment add <id> [困難さ] 不調にする（耐性を無視）
 * /renatus ailment cure <id>       その不調を治す
 * /renatus ailment clear           不調をすべて消す
 * /renatus variant <id>           モブの上位種を目の前に呼び出す（確認用）
 * /renatus herb                    手に持った薬草の、このワールドでの性質を見る（デバッグ）
 * /renatus knowledge reset         手帳を白紙にする
 * /renatus_accept                 治療の申し出を受け入れる（チャットのボタンから。だれでも使える）
 * /renatus reincarnate             転生（肉体リセット・転生回数+1）→ 選択画面が開く
 * /renatus select                  選択画面を開く（種族が未選択のときだけ確定できる）
 * /renatus reset                   データを全消去
 */
@EventBusSubscriber(modid = Renatus.MODID)
public class RenatusCommands {

    private static final SimpleCommandExceptionType UNKNOWN_RACE =
            new SimpleCommandExceptionType(Component.literal("その種族は存在しません"));
    private static final SimpleCommandExceptionType UNKNOWN_JOB =
            new SimpleCommandExceptionType(Component.literal("その職業は存在しません"));

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // 治療の申し出を受け入れる（チャットのボタンから。だれでも使える）
        dispatcher.register(Commands.literal("renatus_rebirth")
                .then(Commands.literal("yes").executes(ctx -> io.github.seel110.death.DeathPenalty.rebirth(ctx.getSource().getPlayerOrException(), true) ? 1 : 0))
                .then(Commands.literal("no").executes(ctx -> io.github.seel110.death.DeathPenalty.rebirth(ctx.getSource().getPlayerOrException(), false) ? 1 : 0)));
        dispatcher.register(Commands.literal("renatus_revive_accept")
                .executes(ctx -> io.github.seel110.death.Resurrection.accept(ctx.getSource().getPlayerOrException()) ? 1 : 0));
        dispatcher.register(Commands.literal("renatus_accept")
                .executes(ctx -> io.github.seel110.medicine.Treatments.accept(ctx.getSource().getPlayerOrException()) ? 1 : 0));
        dispatcher.register(Commands.literal("renatus")
                .requires(source -> source.hasPermission(2))

                // 本当に倒す（魂の耐性・瀕死・踏みとどまりなどをくぐる。バニラの /kill は魂の耐性で減るため）
                .then(Commands.literal("kill")
                        .executes(ctx -> trueKill(ctx.getSource(), java.util.List.of(ctx.getSource().getEntityOrException())))
                        .then(Commands.argument("targets", EntityArgument.entities())
                                .executes(ctx -> trueKill(ctx.getSource(), EntityArgument.getEntities(ctx, "targets")))))

                .then(Commands.literal("profile")
                        .executes(ctx -> show(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("target", EntityArgument.player())
                                .executes(ctx -> show(ctx.getSource(), EntityArgument.getPlayer(ctx, "target")))))

                .then(Commands.literal("race")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.RACE).keySet(), builder))
                                .executes(ctx -> {
                                    ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
                                    if (!ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.RACE).containsKey(id)) {
                                        throw UNKNOWN_RACE.create();
                                    }
                                    int r = edit(ctx.getSource(), p -> p.withBody(p.body().withRace(id)),
                                            "種族を " + id + " にしました");
                                    // その姿として生まれ直す（体の技能・血や使い魔を選ぶボタン。このいのちの記録はゼロに戻る）
                                    if (ctx.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer self) {
                                        self.setData(io.github.seel110.profile.RenatusAttachments.EVO_BODY, io.github.seel110.race.EvoBody.EMPTY);
                                        io.github.seel110.race.RaceMechanics.onBorn(self, id);
                                        io.github.seel110.stats.RenatusStats.apply(self);
                                    }
                                    return r;
                                })))

                .then(Commands.literal("job")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.JOB).keySet(), builder))
                                .executes(ctx -> {
                                    ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
                                    if (!ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.JOB).containsKey(id)) {
                                        throw UNKNOWN_JOB.create();
                                    }
                                    return edit(ctx.getSource(), p -> p.withSoul(p.soul().withJob(id)),
                                            "職業を " + id + " にしました");
                                })))

                .then(Commands.literal("ep")
                        .then(Commands.literal("add")
                                .then(Commands.argument("amount", LongArgumentType.longArg(0))
                                        .executes(ctx -> {
                                            long amount = LongArgumentType.getLong(ctx, "amount");
                                            Growth.addEp(ctx.getSource().getPlayerOrException(), amount);
                                            return 1;
                                        }))))

                .then(Commands.literal("evolve")
                        .then(Commands.argument("target", ResourceLocationArgument.id())
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    ResourceLocation target = ResourceLocationArgument.getId(ctx, "target");
                                    if (!Evolutions.evolve(player, target)) {
                                        ctx.getSource().sendFailure(Component.literal("[Renatus] 進化できません（条件不足、または進化先にない）"));
                                        return 0;
                                    }
                                    return 1;
                                })))

                .then(Commands.literal("allocate")
                        .then(Commands.argument("attribute", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        RaceStats.getRace(ctx.getSource().getPlayerOrException())
                                                .map(race -> race.allocatable().keySet().stream()
                                                        .map(h -> h.unwrapKey().orElseThrow().location()).toList())
                                                .orElse(java.util.List.of()), builder))
                                .then(Commands.argument("points", IntegerArgumentType.integer(1))
                                        .executes(ctx -> {
                                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                                            ResourceLocation attribute = ResourceLocationArgument.getId(ctx, "attribute");
                                            int points = IntegerArgumentType.getInteger(ctx, "points");
                                            if (!Growth.allocate(player, attribute, points)) {
                                                ctx.getSource().sendFailure(Component.literal(
                                                        "[Renatus] 振り分けできません（ポイント不足、またはこの種族では振れないステータス）"));
                                                return 0;
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] " + attribute
                                                    + " に " + points + " ポイント振りました（残り " + Growth.freePoints(player) + "）"), false);
                                            return 1;
                                        }))))

                .then(Commands.literal("points")
                        .then(Commands.literal("add")
                                .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                                        .executes(ctx -> {
                                            int amount = IntegerArgumentType.getInteger(ctx, "amount");
                                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                                            if (Profiles.get(player).soul().job().isEmpty()) {
                                                ctx.getSource().sendFailure(Component.literal("[Renatus] 職業を選んでいません"));
                                                return 0;
                                            }
                                            return edit(ctx.getSource(), p -> {
                                                ResourceLocation job = p.soul().job().orElseThrow();
                                                return p.withSoul(p.soul().withSkillPoints(job, p.soul().skillPointsIn(job) + amount));
                                            }, "技能ポイントを " + amount + " 追加しました（今の職業）");
                                        }))))

                .then(Commands.literal("learn")
                        .then(Commands.argument("node", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    return SharedSuggestionProvider.suggest(
                                            JobTree.currentJob(player).map(job -> job.nodes().keySet()).orElse(java.util.Set.of()), builder);
                                })
                                .executes(ctx -> {
                                    String node = StringArgumentType.getString(ctx, "node");
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    JobTree.LearnResult result = JobTree.learn(player, node);
                                    if (result != JobTree.LearnResult.SUCCESS) {
                                        ctx.getSource().sendFailure(Component.literal("[Renatus] " + node + "：" + result.message));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] " + node + " を" + result.message), false);
                                    return 1;
                                })))

                .then(Commands.literal("mana")
                        .then(Commands.literal("use")
                                .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                                        .executes(ctx -> {
                                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                                            int amount = IntegerArgumentType.getInteger(ctx, "amount");
                                            if (!Mana.consume(player, amount)) {
                                                ctx.getSource().sendFailure(Component.literal("[Renatus] 魔素が足りません"));
                                                return 0;
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal(
                                                    "[Renatus] 魔素を " + amount + " 消費しました"), false);
                                            return 1;
                                        })))
                        .then(Commands.literal("fill")
                                .executes(ctx -> {
                                    Mana.fill(ctx.getSource().getPlayerOrException());
                                    ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] 魔素を満タンにしました"), false);
                                    return 1;
                                })))

                .then(Commands.literal("debug")
                        .then(Commands.literal("damage")
                                .executes(ctx -> {
                                    boolean on = DamageEvents.toggleDebug(ctx.getSource().getPlayerOrException());
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "[Renatus] ダメージの内訳表示：" + (on ? "オン" : "オフ")), false);
                                    return 1;
                                })))

                .then(Commands.literal("rank")
                        .then(Commands.literal("set")
                                .then(Commands.argument("value", IntegerArgumentType.integer(0))
                                        .executes(ctx -> {
                                            int value = IntegerArgumentType.getInteger(ctx, "value");
                                            return edit(ctx.getSource(), p -> p.withSoul(p.soul().withRank(value)),
                                                    "格を " + value + " にしました");
                                        }))))

                .then(Commands.literal("skill")
                        .then(Commands.literal("add")
                                .then(Commands.argument("id", ResourceLocationArgument.id())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                                Skills.all().stream().map(Skill::id).toList(), builder))
                                        .executes(ctx -> {
                                            ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
                                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                                            if (Skills.get(id).isPresent()) {
                                                SkillEvents.grant(player, Skills.get(id).get());
                                                return 1;
                                            }
                                            return edit(ctx.getSource(), p -> p.withSkill(id),
                                                    "技能 " + id + " を追加しました（効果の定義はまだありません）");
                                        }))))

                .then(Commands.literal("counter")
                        .then(Commands.literal("add")
                                .then(Commands.argument("key", StringArgumentType.string())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                                                .executes(ctx -> {
                                                    String key = StringArgumentType.getString(ctx, "key");
                                                    int amount = IntegerArgumentType.getInteger(ctx, "amount");
                                                    return edit(ctx.getSource(),
                                                            p -> p.withSoul(p.soul().withCounterAdded(key, amount)),
                                                            "記録 " + key + " に " + amount + " 加えました");
                                                })))))

                .then(Commands.literal("ailment")
                        .then(Commands.literal("add")
                                .then(Commands.argument("id", ResourceLocationArgument.id())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                                ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.AILMENT).keySet(), builder))
                                        .executes(ctx -> addAilment(ctx.getSource(), ResourceLocationArgument.getId(ctx, "id"), 0))
                                        .then(Commands.argument("difficulty", IntegerArgumentType.integer(1, 10))
                                                .executes(ctx -> addAilment(ctx.getSource(), ResourceLocationArgument.getId(ctx, "id"),
                                                        IntegerArgumentType.getInteger(ctx, "difficulty"))))))
                        .then(Commands.literal("cure")
                                .then(Commands.argument("id", ResourceLocationArgument.id())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                                ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.AILMENT).keySet(), builder))
                                        .executes(ctx -> {
                                            io.github.seel110.ailment.Ailments.cure(ctx.getSource().getPlayerOrException(),
                                                    ResourceLocationArgument.getId(ctx, "id"));
                                            ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] 治しました"), false);
                                            return 1;
                                        })))
                        .then(Commands.literal("clear")
                                .executes(ctx -> {
                                    io.github.seel110.ailment.Ailments.clear(ctx.getSource().getPlayerOrException());
                                    ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] 不調をすべて消しました"), false);
                                    return 1;
                                })))
                .then(Commands.literal("variant")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.MOB_VARIANT).keySet(), builder))
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
                                    var variant = ctx.getSource().registryAccess().registryOrThrow(RenatusRegistries.MOB_VARIANT).getOptional(id);
                                    if (variant.isEmpty()) {
                                        ctx.getSource().sendFailure(Component.literal("[Renatus] その上位種は存在しません"));
                                        return 0;
                                    }
                                    var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(variant.get().base());
                                    var entity = type.spawn(player.serverLevel(), player.blockPosition().relative(player.getDirection(), 3),
                                            net.minecraft.world.entity.MobSpawnType.COMMAND);
                                    if (entity instanceof net.minecraft.world.entity.Mob mob) {
                                        io.github.seel110.monster.MobVariants.become(mob, id, variant.get());
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] 上位種 " + id + " を呼び出しました"), false);
                                    return 1;
                                })))
                .then(Commands.literal("herb")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            net.minecraft.world.item.ItemStack held = player.getMainHandItem();
                            if (!io.github.seel110.medicine.HerbTable.isHerb(held)) {
                                ctx.getSource().sendFailure(Component.literal("[Renatus] 薬草を手に持ってください"));
                                return 0;
                            }
                            var profile = io.github.seel110.medicine.HerbTable.profile(player.level(), held.getItem());
                            StringBuilder text = new StringBuilder();
                            profile.properties().forEach((p, v) -> text.append(p.getSerializedName()).append(" ").append(v).append("  "));
                            profile.axes().forEach((e, v) -> text.append(e.getSerializedName()).append(v > 0 ? " +" : " ").append(v).append("  "));
                            ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] このワールドでの性質（デバッグ）：" + text), false);
                            return 1;
                        }))
                .then(Commands.literal("knowledge")
                        .then(Commands.literal("reset")
                                .executes(ctx -> {
                                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                                    player.setData(io.github.seel110.profile.RenatusAttachments.KNOWLEDGE, io.github.seel110.medicine.Knowledge.EMPTY);
                                    io.github.seel110.medicine.Knowledges.sync(player);
                                    ctx.getSource().sendSuccess(() -> Component.literal("[Renatus] 手帳を白紙にしました"), false);
                                    return 1;
                                })))


                .then(Commands.literal("reincarnate")
                        .executes(ctx -> {
                            int result = edit(ctx.getSource(), PlayerProfile::reincarnate,
                                    "転生しました（肉体リセット・魂は継続）");
                            RenatusNetwork.openSelection(ctx.getSource().getPlayerOrException());
                            return result;
                        }))

                .then(Commands.literal("select")
                        .executes(ctx -> {
                            RenatusNetwork.openSelection(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))

                .then(Commands.literal("reset")
                        .executes(ctx -> edit(ctx.getSource(), p -> PlayerProfile.EMPTY,
                                "Renatusのデータを全消去しました")))
        );
    }

    /** コマンドを実行したプレイヤーのprofileを書き換えて、結果を表示する */
    private static int edit(CommandSourceStack source,
                            java.util.function.UnaryOperator<PlayerProfile> change,
                            String message) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Profiles.update(player, change);
        source.sendSuccess(() -> Component.literal("[Renatus] " + message), false);
        return 1;
    }

    private static int show(CommandSourceStack source, ServerPlayer player) {
        PlayerProfile p = player.getData(RenatusAttachments.PROFILE);
        String text = "[Renatus] " + player.getName().getString() + " のデータ\n"
                + "― 肉体 ―\n"
                + "  種族: " + p.body().race().map(ResourceLocation::toString).orElse("（未選択）") + "\n"
                + "  レベル: " + Growth.level(player) + "（糧 " + p.body().ep() + " / 次のレベルまで "
                + (EpLevels.required(Growth.level(player) + 1) - p.body().ep()) + "）\n"
                + "  振り分けポイント: " + Growth.freePoints(player) + "\n"
                + "  魔素: " + String.format("%.1f", p.body().currentMana()) + " / " + String.format("%.1f", Mana.max(player))
                + "（毎秒 +" + String.format("%.1f", Mana.regen(player)) + "）\n"
                + "― 魂 ―\n"
                + "  職業: " + p.soul().job().map(ResourceLocation::toString).orElse("（未選択）") + "\n"
                + "  格: " + io.github.seel110.growth.Rank.of(player) + "（討伐 " + p.soul().rank() + "）\n"
                + "  転生回数: " + p.soul().reincarnations() + "\n"
                + "  撃破済みボス: " + p.soul().defeatedBosses().size() + "体\n"
                + "  熟練度: " + p.soul().job().map(id -> String.valueOf(p.soul().proficiencyIn(id))).orElse("-") + "\n"
                + "  技能ポイント: " + p.soul().job().map(id -> String.valueOf(p.soul().skillPointsIn(id))).orElse("-") + "\n"
                + "  習得済みの技能: " + p.soul().job().map(id -> p.soul().learnedIn(id).toString()).orElse("（なし）") + "\n"
                + "― 技能 ―\n"
                + "  " + (p.skills().isEmpty() ? "（なし）" : p.skills().stream()
                        .map(id -> Skills.get(id).map(sk -> "[" + sk.rarity().label + "]").orElse("") + id)
                        .collect(java.util.stream.Collectors.joining(", "))) + "\n"
                + "― 経験の記録 ―\n"
                + "  " + (p.soul().counters().isEmpty() ? "（なし）" : p.soul().counters().entrySet().stream()
                        .map(e -> e.getKey() + "=" + String.format("%.0f", e.getValue()))
                        .collect(java.util.stream.Collectors.joining(", ")));
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int addAilment(CommandSourceStack source, ResourceLocation id, int difficulty)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (source.registryAccess().registryOrThrow(RenatusRegistries.AILMENT).getOptional(id).isEmpty()) {
            source.sendFailure(Component.literal("[Renatus] その不調は存在しません"));
            return 0;
        }
        // デバッグ用：耐性を無視してかける
        io.github.seel110.profile.Profiles.update(player, p -> {
            var map = new java.util.HashMap<>(p.ailments());
            map.put(id, io.github.seel110.ailment.AilmentInstance.fresh(difficulty));
            return p.withAilments(map);
        });
        io.github.seel110.ailment.Ailments.definition(player, id).ifPresent(def ->
                io.github.seel110.medicine.Knowledges.update(player, k -> k.withSymptoms(id, def.symptoms(),
                        def.category() == io.github.seel110.ailment.AilmentCategory.INJURY)));
        source.sendSuccess(() -> Component.literal("[Renatus] 不調 " + id + " にしました"), false);
        return 1;
    }

    private static int trueKill(CommandSourceStack source, java.util.Collection<? extends net.minecraft.world.entity.Entity> targets) {
        int n = 0;
        for (var e : targets) {
            if (e instanceof net.minecraft.world.entity.LivingEntity living) {
                if (io.github.seel110.damage.TrueKill.kill(living)) {
                    n++;
                }
            } else {
                e.kill();
                n++;
            }
        }
        final int count = n;
        source.sendSuccess(() -> Component.literal("[Renatus] " + count + " 体を本当に倒しました"), true);
        return count;
    }
}
