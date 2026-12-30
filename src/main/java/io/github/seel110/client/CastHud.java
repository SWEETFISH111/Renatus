package io.github.seel110.client;

import io.github.seel110.Renatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/**
 * 詠唱中、画面中央（照準の下）に詠唱バーと技能名を出す。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class CastHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "cast_bar");

    private static ResourceLocation skill;
    private static long startAt;
    private static long finishAt;
    private static boolean ready;
    private static float bonus;

    private CastHud() {
    }

    /** CastPayload を受け取ったとき（ticks が0なら終了） */
    public static void onCast(ResourceLocation skillId, int ticks, float overchargeBonus) {
        Minecraft minecraft = Minecraft.getInstance();
        long now = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        if (ticks == io.github.seel110.network.CastPayload.READY) {
            if (skill == null || !skill.equals(skillId)) {
                // 詠唱0の魔法：いきなり準備完了から始まる（2026-12-30）
                skill = skillId;
                startAt = now;
                finishAt = now;
            }
            ready = true;
            bonus = overchargeBonus;
            return;
        }
        bonus = 0;
        if (ticks <= 0) {
            skill = null;
            ready = false;
            return;
        }
        skill = skillId;
        startAt = now;
        finishAt = now + ticks;
        ready = false;
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, ID, CastHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        renderStock(graphics, minecraft);
        if (skill == null || minecraft.level == null || minecraft.options.hideGui || !HudSettings.shows(HudSettings.Element.CAST)) {
            return;
        }
        float now = minecraft.level.getGameTime() + deltaTracker.getGameTimeDeltaPartialTick(false);
        float progress = ready ? 1f : Math.min(1f, (now - startAt) / Math.max(1f, finishAt - startAt));

        int width = 80;
        int left = graphics.guiWidth() / 2 - width / 2;
        int top = graphics.guiHeight() / 2 + 14;
        graphics.fill(left - 1, top - 1, left + width + 1, top + 4, 0xFF000000);
        // 準備完了なら点滅させて「離すと発射」を知らせる。過剰充填が安全圏を超えたら赤（暴発の危険）
        boolean danger = ready && bonus > 0 && minecraft.player != null
                && !io.github.seel110.gift.Crowns.holds(minecraft.player, "mana_mastery")
                && bonus > io.github.seel110.skill.SkillActions.safeOvercharge(minecraft.player);
        boolean blink = ready && (minecraft.level.getGameTime() / 4) % 2 == 0;
        int color = danger ? (blink ? 0xFFFF3030 : 0xFFAA0000) : ready ? (blink ? 0xFFFFFFFF : 0xFFFFD080) : 0xFFB98CFF;
        graphics.fill(left, top, left + Math.round(width * progress), top + 3, color);
        Component name = Component.translatable("skill." + skill.getNamespace() + "." + skill.getPath());
        graphics.drawCenteredString(minecraft.font,
                ready ? Component.literal("準備完了：").append(name)
                        .append(readyHint(minecraft, bonus, danger))
                        : Component.literal("詠唱中：").append(name),
                graphics.guiWidth() / 2, top + 6, danger ? 0xFF6060 : ready ? 0xFFD080 : 0xE0D0FF);
    }

    /** 準備完了の添え書き。過剰充填を知っていれば「しゃがむと注ぐ」を知らせる（2026-12-27：しゃがんでいるあいだだけ注ぐ） */
    private static String readyHint(Minecraft minecraft, float bonus, boolean danger) {
        boolean knows = minecraft.player != null && minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.PROFILE)
                .skills().contains(io.github.seel110.skill.Skills.OVERCHARGE.id());
        boolean pouring = knows && minecraft.player.isShiftKeyDown();
        if (bonus > 0) {
            return String.format("（威力 +%d%%%s%s）", Math.round(bonus * 100),
                    pouring ? "・注ぎ込み中" : "・保持中", pouring && danger ? "・暴発の危険" : "");
        }
        return knows ? (pouring ? "（注ぎ込み中）" : "（離して発射・しゃがむと注ぐ）") : "（離して発射）";
    }

    /** ストックしている魔法を、技能バーの上に表示する */
    private static void renderStock(GuiGraphics graphics, Minecraft minecraft) {
        ResourceLocation stocked = ClientSkillState.stock();
        if (stocked == null || minecraft.options.hideGui || !HudSettings.shows(HudSettings.Element.CAST)) {
            return;
        }
        Component text = Component.literal("ストック：")
                .append(Component.translatable("skill." + stocked.getNamespace() + "." + stocked.getPath()))
                .append("［").append(RenatusKeys.STOCK.getTranslatedKeyMessage()).append("］");
        int right = graphics.guiWidth() / 2 - 91 - 8;
        graphics.drawString(minecraft.font, text, right - minecraft.font.width(text), graphics.guiHeight() - 34, 0xFFD080);
    }
}
