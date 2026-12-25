package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.network.FamiliarPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 使い魔の目（クライアント）：見る目を使い魔に移し、移動の入力を使い魔へ送る。魔女の体は動かさない。
 * 戻るのはサーバーの合図（-1）か、使い魔が見えなくなったとき。ログアウトでも必ず戻す。
 * 画面を揺らしたり歪めたりはしない。まわりに薄い紫のふちだけ。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class FamiliarControlClient {

    private FamiliarControlClient() {
    }

    private static final ResourceLocation LAYER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "familiar_control");

    /** 動かしている使い魔のID（-1＝動かしていない） */
    private static int entityId = -1;
    /** 使い魔が見つかるのを待っている残りtick */
    private static int waiting;
    private static float forward;
    private static float strafe;
    private static boolean jump;
    private static boolean sneak;

    public static boolean active() {
        return entityId >= 0;
    }

    public static void control(int id) {
        Minecraft mc = Minecraft.getInstance();
        if (id < 0) {
            restore();
            return;
        }
        entityId = id;
        waiting = 40;
        attach(mc);
    }

    private static void attach(Minecraft mc) {
        if (mc.level == null) {
            return;
        }
        Entity e = mc.level.getEntity(entityId);
        if (e != null) {
            mc.setCameraEntity(e);
            waiting = 0;
        }
    }

    private static void restore() {
        Minecraft mc = Minecraft.getInstance();
        entityId = -1;
        forward = 0;
        strafe = 0;
        jump = false;
        sneak = false;
        if (mc.player != null) {
            mc.setCameraEntity(mc.player);
        }
    }

    /** 移動の入力を受け取って、魔女の体には渡さない */
    @SubscribeEvent
    public static void onInput(MovementInputUpdateEvent event) {
        if (!active()) {
            return;
        }
        var input = event.getInput();
        forward = input.forwardImpulse;
        strafe = input.leftImpulse;
        jump = input.jumping;
        sneak = input.shiftKeyDown;
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
        input.jumping = false;
        input.shiftKeyDown = false;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!active()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            restore();
            return;
        }
        Entity e = mc.level.getEntity(entityId);
        if (e == null || e.isRemoved()) {
            if (waiting > 0) {
                waiting--;
                return;
            }
            restore();
            return;
        }
        if (mc.getCameraEntity() != e) {
            mc.setCameraEntity(e);
        }
        mc.player.setSprinting(false);
        PacketDistributor.sendToServer(new FamiliarPayloads.Input(forward, strafe, jump, sneak,
                mc.player.getYRot(), mc.player.getXRot()));
    }

    /** 見る向きは、自分のマウスの向きのまま（なめらかに） */
    @SubscribeEvent
    public static void onCamera(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        if (active() && mc.player != null && mc.getCameraEntity() != mc.player) {
            event.setYaw(mc.player.getViewYRot((float) event.getPartialTick()));
            event.setPitch(mc.player.getViewXRot((float) event.getPartialTick()));
        }
    }

    /** 動かしているあいだは、殴る・使う・拾うをしない（偵察だけ） */
    @SubscribeEvent
    public static void onInteract(InputEvent.InteractionKeyMappingTriggered event) {
        if (active()) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        entityId = -1;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.setCameraEntity(mc.player);
        }
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(LAYER, FamiliarControlClient::render);
    }

    /** 薄い紫のふち（揺れも歪みもない） */
    private static void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
        if (!active()) {
            return;
        }
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();
        int band = Math.max(12, Math.min(w, h) / 10);
        for (int i = 0; i < band; i++) {
            int alpha = (int) (70 * (1 - i / (double) band));
            int color = (alpha << 24) | 0x502060;
            graphics.fill(i, i, w - i, i + 1, color);
            graphics.fill(i, h - i - 1, w - i, h - i, color);
            graphics.fill(i, i + 1, i + 1, h - i - 1, color);
            graphics.fill(w - i - 1, i + 1, w - i, h - i - 1, color);
        }
        graphics.drawCenteredString(Minecraft.getInstance().font,
                net.minecraft.network.chat.Component.literal("使い魔の目（もう一度で戻る）"), w / 2, 8, 0xD0A0FF);
    }
}
