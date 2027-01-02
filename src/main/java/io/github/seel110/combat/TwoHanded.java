package io.github.seel110.combat;

import io.github.seel110.Renatus;
import io.github.seel110.smith.GearTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 大剣は両手持ち（2027-01-02 ちびちゃん：剣の上位互換になっていた）。
 * 利き手に大剣を持っているあいだ、左手の盾・道具・食べ物などは使えない（置く・構える・食べる・投げる）
 */
@EventBusSubscriber(modid = Renatus.MODID)
public final class TwoHanded {

    private TwoHanded() {
    }

    public static boolean holdsTwoHanded(LivingEntity entity) {
        return GearTypes.weapon(entity.getMainHandItem()) == GearTypes.Weapon.GREATSWORD;
    }

    private static void tell(Player player) {
        if (!player.level().isClientSide && player.tickCount % 20 == 0) {
            player.displayClientMessage(Component.literal("大剣は両手で握る。左手は使えない"), true);
        }
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (event.getHand() == InteractionHand.OFF_HAND && holdsTwoHanded(event.getEntity())) {
            event.setCanceled(true);
            tell(event.getEntity());
        }
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() == InteractionHand.OFF_HAND && holdsTwoHanded(event.getEntity())
                && !event.getEntity().getOffhandItem().isEmpty()) {
            event.setUseItem(TriState.FALSE);
        }
    }

    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() == InteractionHand.OFF_HAND && holdsTwoHanded(event.getEntity())
                && !event.getEntity().getOffhandItem().isEmpty()) {
            event.setCanceled(true);
        }
    }

    /** 盾を構えたまま大剣に持ち替えた、などもここで止める */
    @SubscribeEvent
    public static void onUseStart(LivingEntityUseItemEvent.Start event) {
        LivingEntity e = event.getEntity();
        if (holdsTwoHanded(e) && e.getUsedItemHand() == InteractionHand.OFF_HAND) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseTick(LivingEntityUseItemEvent.Tick event) {
        LivingEntity e = event.getEntity();
        if (holdsTwoHanded(e) && e.getUsedItemHand() == InteractionHand.OFF_HAND) {
            e.stopUsingItem();
        }
    }
}
