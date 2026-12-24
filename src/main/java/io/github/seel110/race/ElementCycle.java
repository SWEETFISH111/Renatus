package io.github.seel110.race;

import io.github.seel110.magic.Elements;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;

import java.util.List;

/** 大魔女の「五彩の巡り」：違う属性の魔法を順に当てていくと力が巡り、五つそろうと次の一発がとても強い */
public final class ElementCycle {
    private ElementCycle() {
    }

    static float onMagic(ServerPlayer player, DamageSource source, float amount) {
        EvoBody body = Evo.body(player);
        if (body.meta("cycle_ready").equals("on")) {
            Evo.update(player, b -> b.withMeta("cycle_ready", "").withMeta("cycle", ""));
            player.displayClientMessage(Component.literal("《五彩の巡り》"), true);
            return amount * 2.5f;
        }
        String element = Elements.current(player).id;
        List<String> seen = RaceMechanics.list(body.meta("cycle"));
        if (!seen.isEmpty() && seen.get(seen.size() - 1).equals(element)) {
            return amount;
        }
        if (seen.contains(element)) {
            seen.clear();
        }
        seen.add(element);
        if (seen.size() >= 5) {
            Evo.update(player, b -> b.withMeta("cycle", "").withMeta("cycle_ready", "on"));
            player.displayClientMessage(Component.literal("五つの力が巡った。次の一発に込められる"), true);
        } else {
            String joined = String.join(",", seen);
            Evo.update(player, b -> b.withMeta("cycle", joined));
        }
        return amount;
    }
}
