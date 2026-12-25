package io.github.seel110.client;

import com.mojang.authlib.GameProfile;
import io.github.seel110.Renatus;
import io.github.seel110.network.PossessionPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 亡霊の乗っ取り（クライアント）：乗っ取っているプレイヤーを、体（モブや、ほかの人の姿）として描く。
 * 本人の画面には、体の耐久のバーと、取り憑きの進みを出す。取り憑かれている側には警告を出す。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class PossessionClient {

    private static final ResourceLocation LAYER = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "possession_hud");

    /** プレイヤーのエンティティID → 描く体 */
    private static final Map<Integer, LivingEntity> BODIES = new HashMap<>();

    private static PossessionPayloads.Body body;

    private PossessionClient() {
    }

    public static void morph(PossessionPayloads.Morph payload) {
        if (payload.kind().isEmpty()) {
            BODIES.remove(payload.player());
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        LivingEntity entity = null;
        if (payload.kind().equals("minecraft:player")) {
            UUID id;
            try {
                id = UUID.fromString(payload.profile());
            } catch (IllegalArgumentException e) {
                id = UUID.randomUUID();
            }
            entity = new RemotePlayer(level, new GameProfile(id, payload.name()));
        } else {
            Entity created = BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse(payload.kind()))
                    .map(t -> t.create(level)).orElse(null);
            if (created instanceof LivingEntity living) {
                try {
                    var tag = payload.nbt().copy();
                    tag.remove("UUID");
                    tag.remove("Pos");
                    tag.remove("Motion");
                    tag.remove("Rotation");
                    living.load(tag);
                } catch (RuntimeException ignored) {
                    // 見た目だけなので、読めない部分は無視する
                }
                living.setCustomName(null);
                living.setCustomNameVisible(false);
                living.setInvisible(false);
                entity = living;
            }
        }
        if (entity != null) {
            BODIES.put(payload.player(), entity);
        }
    }

    /** 乗っ取っている体の中身（ステータス画面用）。乗っ取っていなければ空 */
    private static net.minecraft.nbt.CompoundTag bodyStats = new net.minecraft.nbt.CompoundTag();

    public static void bodyStats(net.minecraft.nbt.CompoundTag stats) {
        bodyStats = stats == null ? new net.minecraft.nbt.CompoundTag() : stats;
    }

    public static net.minecraft.nbt.CompoundTag bodyStats() {
        return bodyStats;
    }

    /** 体の耐久（今の値と最大。HUDの帯と同じもの）。なければ null */
    public static float[] bodyDurability() {
        return body == null || body.max() <= 0 ? null : new float[]{body.hp(), body.max()};
    }

    public static void body(PossessionPayloads.Body payload) {
        body = payload.max() <= 0 && payload.contest() <= 0 ? null : payload;
    }

    /** 乗っ取っている人を、体の姿で描く */
    @SubscribeEvent
    public static void onRenderPlayer(RenderPlayerEvent.Pre event) {
        LivingEntity shell = BODIES.get(event.getEntity().getId());
        if (shell == null) {
            return;
        }
        event.setCanceled(true);
        Player player = event.getEntity();
        float partial = event.getPartialTick();
        float yaw = net.minecraft.util.Mth.rotLerp(partial, player.yRotO, player.getYRot());
        var dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        var renderer = dispatcher.getRenderer(shell);
        event.getPoseStack().pushPose();
        renderer.render(shell, yaw, partial, event.getPoseStack(), event.getMultiBufferSource(), event.getPackedLight());
        event.getPoseStack().popPose();
    }

    /** 体の動き（向き・歩き・振り）を、乗っ取っている人に合わせる */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            BODIES.clear();
            body = null;
            return;
        }
        var it = BODIES.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Entity e = level.getEntity(entry.getKey());
            if (!(e instanceof Player player)) {
                continue; // 見えていないだけかもしれないので、消さずに置いておく
            }
            LivingEntity shell = entry.getValue();
            shell.xo = player.xo;
            shell.yo = player.yo;
            shell.zo = player.zo;
            shell.xOld = player.xOld;
            shell.yOld = player.yOld;
            shell.zOld = player.zOld;
            shell.setPos(player.getX(), player.getY(), player.getZ());
            shell.yRotO = player.yRotO;
            shell.setYRot(player.getYRot());
            shell.xRotO = player.xRotO;
            shell.setXRot(player.getXRot());
            shell.yBodyRotO = player.yBodyRotO;
            shell.yBodyRot = player.yBodyRot;
            shell.yHeadRotO = player.yHeadRotO;
            shell.yHeadRot = player.yHeadRot;
            shell.setOnGround(player.onGround());
            shell.tickCount = player.tickCount;
            shell.walkAnimation.update(player.walkAnimation.speed(), 1.0f);
            shell.swinging = player.swinging;
            shell.swingTime = player.swingTime;
            shell.oAttackAnim = player.oAttackAnim;
            shell.attackAnim = player.attackAnim;
            shell.hurtTime = player.hurtTime;
            if (shell instanceof Player shellPlayer) {
                shellPlayer.setPose(player.getPose());
                shellPlayer.setShiftKeyDown(player.isShiftKeyDown());
            }
            if (shell instanceof Mob || shell instanceof Player) {
                shell.setItemSlot(EquipmentSlot.MAINHAND, player.getMainHandItem());
                shell.setItemSlot(EquipmentSlot.OFFHAND, player.getOffhandItem());
            }
        }
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, LAYER, PossessionClient::render);
    }

    private static void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (body == null || minecraft.options.hideGui || minecraft.player == null) {
            return;
        }
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        var font = minecraft.font;
        if (body.victim()) {
            // 取り憑かれている側：画面のふちを紫に、真ん中に警告
            int alpha = (int) (60 + 120 * body.contest());
            int color = (alpha << 24) | 0x3A0050;
            graphics.fill(0, 0, width, 6, color);
            graphics.fill(0, height - 6, width, height, color);
            graphics.fill(0, 0, 6, height, color);
            graphics.fill(width - 6, 0, width, height, color);
            graphics.drawCenteredString(font, "何かに取り憑かれている……", width / 2, height / 2 - 30, 0xFFD080FF);
            return;
        }
        int barWidth = 80;
        int x = width / 2 - barWidth / 2;
        int y = height - 62;
        if (body.max() > 0) {
            float ratio = Math.max(0, Math.min(1, body.hp() / body.max()));
            graphics.fill(x - 1, y - 1, x + barWidth + 1, y + 5, 0xC0000000);
            graphics.fill(x, y, x + (int) (barWidth * ratio), y + 4, 0xFF9FA8C8);
            String text = body.label() + "  " + String.format("%.0f / %.0f", body.hp(), body.max());
            graphics.drawCenteredString(font, text, width / 2, y - 10, 0xFFC8D0F0);
        }
        if (body.contest() > 0) {
            int cy = height / 2 + 14;
            graphics.fill(width / 2 - 30, cy, width / 2 + 30, cy + 3, 0x80000000);
            graphics.fill(width / 2 - 30, cy, width / 2 - 30 + (int) (60 * body.contest()), cy + 3, 0xFFB070FF);
            graphics.drawCenteredString(font, "取り憑いている……", width / 2, cy + 6, 0xFFB070FF);
        }
    }
}
