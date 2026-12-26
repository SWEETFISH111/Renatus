package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.network.FamiliarPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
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
    /** 離れられる距離と、1秒あたりの魔素（サーバーから） */
    private static float maxDistance = 64f;
    private static float manaPerSecond = 2f;

    public static boolean active() {
        return entityId >= 0;
    }

    public static void control(int id, float max, float mana) {
        Minecraft mc = Minecraft.getInstance();
        if (max > 0) {
            maxDistance = max;
            manaPerSecond = mana;
        }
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
        boundary(mc, e);
        PacketDistributor.sendToServer(new FamiliarPayloads.Input(forward, strafe, jump, sneak,
                mc.player.getYRot(), mc.player.getXRot()));
    }

    /** 体からの距離 */
    private static double distance(Minecraft mc, Entity familiar) {
        return familiar.position().distanceTo(mc.player.position());
    }

    /**
     * 限界の目印（自分の画面だけ）：限界の輪のうち使い魔の近く（12ブロック以内）だけを、薄い光の粒で描く。
     * 近づくと壁のように見える。魔女の体の上にも小さな目印
     */
    private static void boundary(Minecraft mc, Entity familiar) {
        var level = mc.level;
        long t = level.getGameTime();
        Vec3 body = mc.player.position();
        if (t % 10 == 0) {
            level.addParticle(net.minecraft.core.particles.ParticleTypes.END_ROD, body.x, body.y + mc.player.getBbHeight() + 0.6, body.z, 0, 0.01, 0);
        }
        double d = distance(mc, familiar);
        if (d < maxDistance - 12 || t % 3 != 0) {
            return;
        }
        double fy = familiar.getY() + familiar.getBbHeight() * 0.5;
        double angle = Math.atan2(familiar.getZ() - body.z, familiar.getX() - body.x);
        // 輪の上で、使い魔から12ブロック以内に入るぶんの角度
        double span = Math.min(Math.PI, 12.0 / maxDistance);
        int steps = 24;
        float strength = (float) Math.min(1, (d - (maxDistance - 12)) / 12.0);
        var dust = new net.minecraft.core.particles.DustParticleOptions(
                new org.joml.Vector3f(0.75f, 0.45f + 0.3f * (1 - strength), 1.0f), 0.6f + 0.6f * strength);
        for (int i = 0; i <= steps; i++) {
            double a = angle - span + 2 * span * i / steps;
            double x = body.x + Math.cos(a) * maxDistance;
            double z = body.z + Math.sin(a) * maxDistance;
            for (int k = -1; k <= 1; k++) {
                level.addParticle(dust, x, fy + k * 1.2, z, 0, 0, 0);
            }
        }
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
        Minecraft mc = Minecraft.getInstance();
        var font = mc.font;
        graphics.drawCenteredString(font,
                net.minecraft.network.chat.Component.literal("使い魔の目（もう一度で戻る）"), w / 2, 8, 0xD0A0FF);
        Entity e = mc.level == null ? null : mc.level.getEntity(entityId);
        if (e == null || mc.player == null) {
            return;
        }
        // 限界までの距離の帯：75%で黄、90%で赤
        double d = distance(mc, e);
        double ratio = Math.min(1, d / maxDistance);
        int barColor = ratio >= 0.9 ? 0xFFE04040 : ratio >= 0.75 ? 0xFFE0C040 : 0xFFB080FF;
        int bw = 120;
        int bx = w / 2 - bw / 2;
        int by = 22;
        graphics.fill(bx - 1, by - 1, bx + bw + 1, by + 6, 0xA0000000);
        graphics.fill(bx, by, bx + (int) (bw * ratio), by + 5, barColor);
        String text = String.format("使い魔 %d / %d　魔素 %.0f/秒", (int) d, (int) maxDistance, manaPerSecond);
        graphics.drawCenteredString(font, net.minecraft.network.chat.Component.literal(text), w / 2, by + 9, barColor & 0xFFFFFF);
        if (ratio >= 0.9) {
            // 端のほのかな赤み（揺れも歪みもない）
            int edge = Math.max(10, Math.min(w, h) / 12);
            for (int i = 0; i < edge; i++) {
                int alpha = (int) (60 * (ratio - 0.9) / 0.1 * (1 - i / (double) edge));
                int color = (Math.max(0, Math.min(255, alpha)) << 24) | 0xA02020;
                graphics.fill(i, i, w - i, i + 1, color);
                graphics.fill(i, h - i - 1, w - i, h - i, color);
                graphics.fill(i, i + 1, i + 1, h - i - 1, color);
                graphics.fill(w - i - 1, i + 1, w - i, h - i - 1, color);
            }
            graphics.drawCenteredString(font, net.minecraft.network.chat.Component.literal("これ以上は離れられない"),
                    w / 2, by + 21, 0xFF8080);
        }
    }
}
