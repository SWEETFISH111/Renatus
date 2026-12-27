package io.github.seel110.tree;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** マスを習得したときに、職業ごとの仕組みに知らせる */
public final class TreeEvents {

    private TreeEvents() {
    }

    /** マスを覚えたときのひとこと（鍛冶師・魔道具師） */
    static String hintFor(String job, String node) {
        return switch (job + "/" + node) {
            case "blacksmith/forging" -> "ふつうの作業台で武器を作ると、腕と素材で質が決まる";
            case "blacksmith/armor_forging" -> "作業台で防具を作ると質が決まる。鍛冶台で防具の一点打ちもできる";
            case "blacksmith/shield_forging" -> "作業台で盾を作ると質が決まる。鍛冶台で盾の一点打ちもできる";
            case "blacksmith/one_off" -> "利き手に打つ品、反対の手に素材を持って鍛冶台を右クリック→「一点打ち」→光る瞬間に5回叩く";
            case "blacksmith/stone_voice" -> "素材を見るだけで、良質かどうかと性質が分かる";
            case "blacksmith/rare_ore_eye" -> "鉱石から良質な素材が8%で出る。一点打ちに使うと質+1";
            case "blacksmith/ultimate_blade", "blacksmith/unbreakable_armor" -> "段4以上の素材（上位種の素材・核の石・ネザライトなど）を反対の手に、一点打ちで5回とも間合いどおりに叩く";
            case "blacksmith/sharpen" -> "刃物を持って、しゃがんで砥石を右クリックしても研げる";
            case "blacksmith/reforge" -> "鍛冶台で、品に溜まった経験を解き放って質を上げる（利き手に品、反対の手に素材）";
            case "blacksmith/will_awaken" -> "利き手の武器に技能を使うと持ち主を覚える。しゃがんで使うと手放す";
            case "artificer/engrave" -> "利き手に品、反対の手に魔素の入った魔石を持って「刻印」→チャットのボタンで選ぶ";
            case "artificer/infuse_stone" -> "利き手の魔石に自分の魔素を込める";
            case "artificer/device_making" -> "魔石を持って技能を使うと、作れる魔道具がチャットに並ぶ";
            case "artificer/draw_circle" -> "反対の手の魔石で陣を描く。チャットで灯りか育ちを選ぶ";
            case "artificer/great_barrier" -> "反対の手に魔石を持って使うと、足もとに結界の核が置かれる。核を右クリックで魔素・力・半径、しゃがんで叩くと拾える";
            case "artificer/decipher" -> "見ている品・陣の刻印が分かる。しゃがんで使うと、自分の刻んだ刻印を消せる";
            default -> null;
        };
    }

    public static void onLearned(LivingEntity entity, ResourceLocation jobId, String nodeId) {
        if (!(entity instanceof ServerPlayer player)) {
            return;
        }
        // 魔道具師の大結界：境目見をただでつける
        if (jobId.equals(Perks.ARTIFICER)) {
            io.github.seel110.artifice.ArtificeSkills.grantSight(player);
        }
        // 魔術師と、魔術師から続く上位職：7マスごとに属性を得る
        io.github.seel110.magic.Elements.onLearned(player);
        // 鍛冶師・魔道具師：迷いやすいマスを覚えたら、使い方をひとこと（一度だけ。2026-12-27）
        String hint = hintFor(jobId.getPath(), nodeId);
        if (hint != null) {
            String key = "hint." + jobId.getPath() + "." + nodeId;
            var soul = io.github.seel110.profile.Profiles.get(player).soul();
            if (soul.counter(key) <= 0) {
                io.github.seel110.profile.Profiles.update(player, p -> p.withSoul(p.soul().withCounter(key, 1)));
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal("《使い方》" + hint)
                        .withStyle(net.minecraft.ChatFormatting.AQUA)
                        .append(net.minecraft.network.chat.Component.literal("　［詳しく］").withStyle(net.minecraft.network.chat.Style.EMPTY
                                .withColor(net.minecraft.ChatFormatting.YELLOW)
                                .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND,
                                        "/renatus_guide " + jobId.getPath())))));
            }
        }
        // 医師の先端：生と死の境
        if (jobId.equals(Perks.DOCTOR) && nodeId.equals("threshold")) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "《生と死の境が見えた。この先に、魂を癒やす術と、死から呼び戻す術がある》").withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
        }
    }
}
