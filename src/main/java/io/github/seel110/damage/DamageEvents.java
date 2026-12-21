package io.github.seel110.damage;

import io.github.seel110.Renatus;
import io.github.seel110.skill.SkillPower;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * すべての生き物が受けるダメージに、耐性・攻撃点の計算を当てる。プレイヤーとモブを区別しない。
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class DamageEvents {

    /** 耐性で防げないダメージ（/kill、奈落、飢餓、溺れ） */
    public static final TagKey<DamageType> BYPASSES_RESISTANCE =
            TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "bypasses_resistance"));

    /** /renatus debug damage で、受けた・与えたダメージの内訳をチャットに出すプレイヤー */
    private static final Set<UUID> DEBUG = new HashSet<>();

    private DamageEvents() {
    }

    public static boolean toggleDebug(ServerPlayer player) {
        if (!DEBUG.remove(player.getUUID())) {
            DEBUG.add(player.getUUID());
            return true;
        }
        return false;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide() || event.getSource().is(BYPASSES_RESISTANCE)) {
            return;
        }
        // 魔法系スキルで撃ったもの（火球など）は、撃ったときの魔力を威力に掛ける
        double power = SkillPower.of(event.getSource().getDirectEntity());
        if (power != 1.0) {
            event.setAmount((float) (event.getAmount() * power));
        }
        float before = event.getAmount();
        DamageCalculator.Result result = DamageCalculator.compute(target, event.getSource(), before);
        event.setAmount(result.amount());

        if (!DEBUG.isEmpty()) {
            String header = String.format("[Renatus] %s が %s：%.1f → %.1f",
                    target.getName().getString(), event.getSource().getMsgId(), before, result.amount());
            for (ServerPlayer player : target.level().getServer().getPlayerList().getPlayers()) {
                boolean involved = player == target || player == event.getSource().getEntity();
                if (involved && DEBUG.contains(player.getUUID())) {
                    player.sendSystemMessage(Component.literal(header));
                    for (String line : result.breakdown()) {
                        player.sendSystemMessage(Component.literal("  " + line));
                    }
                }
            }
        }
    }
}
