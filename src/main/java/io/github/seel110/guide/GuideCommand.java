package io.github.seel110.guide;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.List;

/**
 * 迷いやすい生産職の手順をチャットで（2026-12-27 ちびちゃん：鍛冶師・魔道具師は迷いやすい）。
 * /renatus_guide blacksmith ・ /renatus_guide artificer。詳しくは技能ツリー画面の［手引き］（assets/renatus/guide/09・10）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class GuideCommand {

    private GuideCommand() {
    }

    static final List<String> BLACKSMITH = List.of(
            "1. 鉱石を掘る。良質な素材が出ることがある（珍鉱の目で8%）。石の声で性質が見える。上位種は段4の素材を落とす",
            "2. 量産：鍛造・甲冑打ち・盾打ちのマスを取って、ふつうの作業台で作る。腕と素材で質が決まる",
            "3. 一点打ち：利き手に打つ品、反対の手に素材を持って鍛冶台を右クリック →「一点打ち」→ 光る瞬間に5回叩く",
            "4. 極の一振り・不壊の鎧：完成形のマス＋段4以上の素材で、5回とも間合いどおりに叩く",
            "5. 研ぐ：刃物を持ってしゃがんで砥石を右クリック。直す：金床で、質と段に合う素材を使う",
            "6. 育てる：使って経験を溜め、鍛冶台で打ち直す。目覚めで性質が一つ増える",
            "打った武器は持ち主の攻撃力を割合で伸ばす（並+5%〜極+25%）");

    static final List<String> ARTIFICER = List.of(
            "1. 魔石を集める（モンスターが落とす。落ちた魔石は魔素が満タン）。魔素込めで込め直せる",
            "2. 刻印：利き手に品、反対の手に魔石を持って「刻印」→ チャットのボタンで選ぶ。読み解き（しゃがみ）で自分の刻印を消せる",
            "3. 魔道具：魔石を持って「魔道具作り」→ チャットの一覧から選ぶ。尽きたら魔石を持ってしゃがんで使うと込め直せる",
            "4. 陣：反対の手の魔石で陣を描く（灯り・育ち・集魔・転移）",
            "5. 大結界：反対の手に魔石を持って使うと、足もとに結界の核が置かれ、球の結界が広がる",
            "6. 結界の核：素手で右クリック＝魔素を注ぐ（長押し）／しゃがんで素手＝魔石の枠／ほかの品＝力・半径・解く／張った人がしゃがんで叩く＝拾う");

    static final List<String> COOK = List.of(
            "1. 調理台に食材を持って右クリックで並べ（6つまで）、素手で右クリックで料理する（「調理」のマス）",
            "2. 型：器を入れる＝スープ、肉＝肉のメイン、魚＝魚のメイン、小麦・パン＝パン、植物だけ＝サラダ",
            "3. 甘・辛・酸・旨のうち一番強い味で特性が決まる。苦は効き目を長くする",
            "4. スープ＝便利（掘る・温まる・速さ・夜目）、パン＝満腹、肉＝戦い、魚＝魔素と水、サラダ＝病に強く",
            "アンデッドはふつうの料理を食べられない（生の肉と魚だけ）");

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_guide")
                .executes(ctx -> {
                    ctx.getSource().sendSystemMessage(Component.literal("/renatus_guide blacksmith（鍛冶師） ・ artificer（魔道具師） ・ cook（料理人）").withStyle(ChatFormatting.GRAY));
                    return 1;
                })
                .then(Commands.argument("job", StringArgumentType.word())
                        .suggests((c, b) -> b.suggest("blacksmith").suggest("artificer").suggest("cook").buildFuture())
                        .executes(ctx -> show(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "job")))));
    }

    static int show(ServerPlayer player, String job) {
        List<String> lines = switch (job) {
            case "blacksmith" -> BLACKSMITH;
            case "artificer" -> ARTIFICER;
            case "cook" -> COOK;
            default -> null;
        };
        if (lines == null) {
            player.sendSystemMessage(Component.literal("手引きがあるのは blacksmith（鍛冶師）・artificer（魔道具師）・cook（料理人）").withStyle(ChatFormatting.GRAY));
            return 0;
        }
        player.sendSystemMessage(Component.literal("── " + (job.equals("blacksmith") ? "鍛冶師" : job.equals("cook") ? "料理人" : "魔道具師") + "の手順 ──").withStyle(ChatFormatting.GOLD));
        for (String line : lines) {
            player.sendSystemMessage(Component.literal(line).withStyle(ChatFormatting.AQUA));
        }
        player.sendSystemMessage(Component.literal("詳しくは技能ツリー画面の［手引き］").withStyle(ChatFormatting.GRAY));
        return 1;
    }
}
