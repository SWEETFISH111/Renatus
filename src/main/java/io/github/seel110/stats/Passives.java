package io.github.seel110.stats;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.seel110.Renatus;
import io.github.seel110.priest.PriestEvents;
import io.github.seel110.race.RaceMechanics;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.List;
import java.util.function.Predicate;

/**
 * パッシブのオンオフ（2026-12-30 ちびちゃん：神官のオーラで町や牧場のモブまで弱るので、切れるように）。
 * ほかの生き物や世界に勝手に働くものだけ。自分だけの強化は切る必要がないので入れない。
 * LIMITS の "passive.&lt;id&gt;" に 1 が入っていれば切っている
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Passives {

    public record Entry(String id, String name, String desc, Predicate<Player> owns) {
        public String key() {
            return "passive." + id;
        }
    }

    public static final List<Entry> ALL = List.of(
            new Entry("priest_aura", "聖なるオーラ", "まわりの聖に弱いモブを焼き、弱らせて足を止める（仲間の呪いを弱める働きも止まる）",
                    PriestEvents::hasAura),
            new Entry("reiki", "鬼の霊気", "近接攻撃に、精神（追い込まれると魂）の一撃が上乗せされる",
                    p -> RaceMechanics.has(p, "reiki_touch")),
            new Entry("onibi", "鬼火の鎧", "体力が減ると、殴ってきた相手を鬼火で焼き返す",
                    p -> RaceMechanics.has(p, "onibi_armor")),
            new Entry("miasma", "病をうつす", "宿した病を、まわりの敵（澱みの場）や殴った相手（濁り）にうつす",
                    p -> RaceMechanics.has(p, "miasma") || RaceMechanics.has(p, "disease_host")),
            new Entry("earth_sense", "地の声", "地下に潜む敵を光らせ、鉱石の気配を知らせる",
                    p -> RaceMechanics.has(p, "earth_sense")),
            // 見え方だけ（2026-12-31）：切ると、自分の画面で舞の粒（誰の舞でも）を出さない。他人の画面はそのまま
            new Entry("dance_fx", "舞の粒", "舞の光や魂の粒（自分のも他人のも）を、自分の画面にだけ出すか。切っても他人の見え方は変わらない",
                    p -> true));

    private Passives() {
    }

    /** そのパッシブを切っているか */
    public static boolean off(Player player, String id) {
        return StatLimits.hides(player, "passive." + id);
    }

    public static Entry byId(String id) {
        return ALL.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
    }

    public static boolean isKey(String key) {
        return key.startsWith("passive.") && byId(key.substring(8)) != null;
    }

    /** サーバー：切り替えを受け取る（StatLimits.SetLimit から） */
    static void receive(ServerPlayer player, String key, boolean turnOff) {
        Entry e = byId(key.substring(8));
        StatLimits.setToggle(player, key, turnOff);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new StatLimits.Sync(key, turnOff ? 1.0 : 0.0));
        if (e != null && e.id().equals("dance_fx")) {
            player.displayClientMessage(Component.literal(turnOff ? "舞の粒を、自分の画面から隠した" : "舞の粒を、また見えるようにした"), true);
        } else if (e != null) {
            player.displayClientMessage(Component.literal(turnOff ? "…" + e.name() + "を、鎮めた" : "…" + e.name() + "を、解き放った"), true);
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("renatus_passive")
                .then(Commands.argument("id", StringArgumentType.word())
                        .suggests((c, b) -> {
                            ALL.forEach(e -> b.suggest(e.id()));
                            return b.buildFuture();
                        })
                        .then(Commands.literal("on").executes(c -> set(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"), false)))
                        .then(Commands.literal("off").executes(c -> set(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"), true)))));
    }

    private static int set(ServerPlayer player, String id, boolean turnOff) {
        if (byId(id) == null) {
            player.displayClientMessage(Component.literal("そのパッシブは知らない：" + id), false);
            return 0;
        }
        receive(player, "passive." + id, turnOff);
        return 1;
    }
}
