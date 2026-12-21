package io.github.seel110.medicine;

import io.github.seel110.Renatus;
import io.github.seel110.ailment.Ailments;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.util.Map;

/**
 * ボスの呪い（design/renatus-medicine.md「ボスの呪い」）。
 * - ボスは死に際に、近くにいたプレイヤーへ呪いを放つ。**実際の効果は何もない**（不気味さだけ。ちびちゃんの決定）
 * - 手帳に出るのはフレーバー文だけ。解き方も、次のボスとのつながりも書かない
 * - **次のボスを倒すと解ける**（エルダーガーディアン → ウォーデン → ウィザー → エンダードラゴン）。エンダードラゴンは呪いを放たない
 * - 医療を十分に伸ばして医療系のユニーク以上を持っていれば自分で解ける（ちびちゃんの決定。医療系のユニークができたらつなぐ）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class Curses {

    /** ボス → そのボスが放つ呪い */
    private static final Map<String, String> CURSE_OF = Map.of(
            "minecraft:elder_guardian", "curse_elder_guardian",
            "minecraft:warden", "curse_warden",
            "minecraft:wither", "curse_wither");

    /** ボス → そのボスを倒すと解ける呪い */
    private static final Map<String, String> LIFTED_BY = Map.of(
            "minecraft:warden", "curse_elder_guardian",
            "minecraft:wither", "curse_warden",
            "minecraft:ender_dragon", "curse_wither");

    private Curses() {
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Renatus.MODID, path);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity().level() instanceof ServerLevel level)) {
            return;
        }
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString();
        String lifted = LIFTED_BY.get(type);
        String curse = CURSE_OF.get(type);
        if (lifted == null && curse == null) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (player.distanceTo(event.getEntity()) > 96 || player.isSpectator()) {
                continue;
            }
            if (lifted != null && Ailments.has(player, id(lifted))) {
                Ailments.cure(player, id(lifted));
                player.sendSystemMessage(Component.literal("《まとわりついていた呪いが、ほどけていく……》").withStyle(ChatFormatting.LIGHT_PURPLE));
            }
            if (curse != null && Ailments.inflict(player, id(curse))) {
                io.github.seel110.medicine.Knowledges.update(player, k -> k.withNamed(id(curse)));
                player.sendSystemMessage(Component.empty().append(event.getEntity().getDisplayName())
                        .append(Component.literal("の断末魔が、魂に絡みついた")).withStyle(ChatFormatting.DARK_PURPLE));
            }
        }
    }
}
