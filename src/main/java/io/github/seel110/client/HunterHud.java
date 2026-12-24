package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.network.HunterPayloads;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import java.util.HashMap;
import java.util.Map;

/**
 * 狩人の勘（照準の下に、一撃のダメージの見込み）と、自分の画面だけで相手を光らせる仕組み（獲物の印・騎士の挑発）。
 * 光らせるのは、クライアントのスコアボードに色つきのチームを作って入れる（サーバーやほかの人には影響しない）。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class HunterHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "hunter_hud");

    private static HunterPayloads.Preview preview;
    private static long previewAt;

    private record Glow(int color, long until) {
    }

    private static final Map<Integer, Glow> GLOWS = new HashMap<>();

    private HunterHud() {
    }

    public static void preview(HunterPayloads.Preview payload) {
        preview = payload.entity() < 0 ? null : payload;
        previewAt = now();
    }

    public static void highlight(HunterPayloads.Highlight payload) {
        if (payload.ticks() <= 0) {
            Glow old = GLOWS.remove(payload.entity());
            if (old != null) {
                clear(payload.entity());
            }
        } else {
            GLOWS.put(payload.entity(), new Glow(payload.color(), now() + payload.ticks()));
        }
    }

    private static long now() {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime();
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ID, HunterHud::render);
    }

    private static void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (preview == null || minecraft.options.hideGui || now() - previewAt > 20 || !HudSettings.shows(HudSettings.Element.HUNTER_SENSE)) {
            return;
        }
        int cx = graphics.guiWidth() / 2;
        int cy = graphics.guiHeight() / 2;
        String text;
        if (preview.hidden()) {
            text = "？？？";
        } else if (preview.head() > preview.body() + 0.05f) {
            text = String.format("%.1f  頭 %.1f", preview.body(), preview.head());
        } else {
            text = String.format("%.1f", preview.body());
        }
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(cx, cy + 10, 0);
        pose.scale(0.75f, 0.75f, 1f);
        graphics.drawCenteredString(minecraft.font, text, 0, 0, preview.hidden() ? 0xFFB0B0B0 : 0xFFF0E0A0);
        pose.popPose();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            GLOWS.clear();
            return;
        }
        long now = now();
        var it = GLOWS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (entry.getValue().until() < now) {
                clear(entry.getKey());
                it.remove();
                continue;
            }
            Entity entity = minecraft.level.getEntity(entry.getKey());
            if (entity != null) {
                entity.setGlowingTag(true);
                PlayerTeam team = team(minecraft.level.getScoreboard(), entry.getValue().color());
                if (entity.getTeam() != team) {
                    minecraft.level.getScoreboard().addPlayerToTeam(entity.getScoreboardName(), team);
                }
            }
        }
    }

    private static void clear(int entityId) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        Entity entity = minecraft.level.getEntity(entityId);
        if (entity != null) {
            entity.setGlowingTag(false);
            if (entity.getTeam() instanceof PlayerTeam team && team.getName().startsWith("renatus_hl_")) {
                minecraft.level.getScoreboard().removePlayerFromTeam(entity.getScoreboardName(), team);
            }
        }
    }

    private static PlayerTeam team(Scoreboard scoreboard, int color) {
        ChatFormatting format = ChatFormatting.getById(color);
        if (format == null) {
            format = ChatFormatting.RED;
        }
        String name = "renatus_hl_" + format.getName();
        PlayerTeam team = scoreboard.getPlayerTeam(name);
        if (team == null) {
            team = scoreboard.addPlayerTeam(name);
            team.setColor(format);
        }
        return team;
    }

    /** 気配消しの透明：しゃがんで透明なプレイヤーは、防具や持ち物ごと見えなくする */
    @SubscribeEvent
    public static void onRenderPlayer(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        if (player.isInvisible() && player.isCrouching() && player != Minecraft.getInstance().player) {
            event.setCanceled(true);
        }
    }
}
