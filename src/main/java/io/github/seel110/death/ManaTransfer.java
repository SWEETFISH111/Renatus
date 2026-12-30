package io.github.seel110.death;

import io.github.seel110.Renatus;
import io.github.seel110.RenatusAttributes;
import io.github.seel110.stats.Mana;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 魔素譲渡（design/renatus-medicine.md「魔素譲渡」）。誰でもできる。
 * - 何も持たずにしゃがみ、仲間を右クリックし続けると、魔素が少しずつ流れていく（1秒に約5）
 * - 流しているあいだは、渡す側も受け取る側も動けない
 * - 受け取れるのは渡した量の「魔素譲渡の効率」倍（そのままだと半分。魔素は人によって質が違い、なじむまでに失われる）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class ManaTransfer {

    /** 1回（右クリックの繰り返し1回 ≒ 4tick）で渡す量 */
    private static final double PER_PULSE = 1.0;

    private ManaTransfer() {
    }

    /**
     * 魔素譲渡の効率。魔力が高いほど、残りの取りこぼしが減る（2026-12-30 ちびちゃん）：
     * 効率＋(1−効率)×(1−1÷魔力)。魔力1でそのまま、魔力2で取りこぼしが半分、魔力4で4分の1
     */
    public static double efficiency(ServerPlayer player) {
        var instance = player.getAttribute(RenatusAttributes.MANA_TRANSFER);
        double e = instance == null ? 0.5 : instance.getValue();
        double m = io.github.seel110.skill.Skill.magicPower(player);
        if (m > 1) {
            e += (1 - e) * (1 - 1 / m);
        }
        return Math.max(0, Math.min(1, e));
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != InteractionHand.MAIN_HAND || !(event.getTarget() instanceof ServerPlayer receiver)
                || !(event.getEntity() instanceof ServerPlayer giver) || !giver.isShiftKeyDown()
                || !giver.getMainHandItem().isEmpty()) {
            return;
        }
        event.setCanceled(true);
        if (Mana.current(receiver) >= Mana.max(receiver)) {
            giver.displayClientMessage(Component.literal("相手の魔素は満ちている").withStyle(ChatFormatting.GRAY), true);
            return;
        }
        // 譲りの名手：一度に流せる量が倍になる
        double pulse = io.github.seel110.tree.Perks.priest(giver, "transfer_master") ? PER_PULSE * 2 : PER_PULSE;
        double amount = Math.min(pulse, Mana.current(giver));
        if (amount <= 0 || !Mana.consume(giver, amount)) {
            giver.displayClientMessage(Component.literal("渡せる魔素がない").withStyle(ChatFormatting.GRAY), true);
            return;
        }
        double received = amount * efficiency(giver);
        Mana.set(receiver, Mana.current(receiver) + received);
        io.github.seel110.gift.GiftCounters.add(giver, "mana_shared", amount);
        io.github.seel110.gift.GiftCounters.add(receiver, "mana_shared", received);
        // 流しているあいだは二人とも動けない
        for (ServerPlayer p : new ServerPlayer[]{giver, receiver}) {
            p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 12, 9, false, false));
        }
        Vec3 from = giver.position().add(0, 1.0, 0);
        Vec3 to = receiver.position().add(0, 1.0, 0);
        Vec3 d = to.subtract(from);
        giver.serverLevel().sendParticles(ParticleTypes.ENCHANT, to.x, to.y, to.z, 6, 0.3, 0.4, 0.3, 0.5);
        for (int i = 1; i <= 4; i++) {
            Vec3 p = from.add(d.scale(i / 5.0));
            giver.serverLevel().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0);
        }
        String text = String.format("魔素を渡しています（%.0f / %.0f）", Mana.current(receiver), Mana.max(receiver));
        giver.displayClientMessage(Component.literal(text).withStyle(ChatFormatting.AQUA), true);
        receiver.displayClientMessage(Component.empty().append(giver.getDisplayName()).append(" から魔素が流れ込んでくる")
                .withStyle(ChatFormatting.AQUA), true);
    }
}
