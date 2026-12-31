package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import io.github.seel110.profile.RenatusAttachments;
import io.github.seel110.skill.Skill;
import io.github.seel110.skill.Skills;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import java.util.Optional;

/**
 * ホットバーの左に技能バー（4枠）を出す。
 * 枠には技能名の頭文字・キー・クールダウン（暗くなる）を表示。魔素が足りないときは赤みがかる。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class SkillHud {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Renatus.MODID, "skill_bar");

    public static final int SLOT = 20;
    public static final int GAP = 2;

    private SkillHud() {
    }

    @SubscribeEvent
    public static void onRegisterLayers(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.HOTBAR, ID, SkillHud::render);
    }

    private static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.options.hideGui || player.isSpectator() || !HudSettings.shows(HudSettings.Element.SKILL_BAR)) {
            return;
        }
        PlayerProfile profile = player.getData(RenatusAttachments.PROFILE);
        double mana = profile.body().currentMana();

        int total = PlayerProfile.SKILL_BAR_SIZE * (SLOT + GAP) - GAP;
        int left = graphics.guiWidth() / 2 - 91 - 8 - total;
        int top = graphics.guiHeight() - SLOT - 1;

        for (int i = 0; i < PlayerProfile.SKILL_BAR_SIZE; i++) {
            int x = left + i * (SLOT + GAP);
            Optional<Skill> skill = profile.skillInSlot(SkillBarPages.absolute(i)).flatMap(Skills::get);
            float cooldown = skill.map(s -> ClientSkillState.cooldownProgress(s.id())).orElse(0f);
            boolean lackMana = skill.map(s -> mana < s.manaCost()).orElse(false);
            Component key = RenatusKeys.SKILL_SLOTS[i].getTranslatedKeyMessage();
            drawSlot(graphics, minecraft.font, x, top, skill, cooldown, lackMana, key);
        }
        // 今のページ（左Alt＋1〜7／ホイールで切り替え）。切り替えた直後は大きく出す
        int page = SkillBarPages.page() + 1;
        graphics.pose().pushPose();
        graphics.pose().translate(left - 9, top + 1, 0);
        graphics.pose().scale(0.75f, 0.75f, 1f);
        graphics.drawString(minecraft.font, String.valueOf(page), 0, 0, 0xFFD080);
        graphics.drawString(minecraft.font, "/" + PlayerProfile.SKILL_BAR_PAGES, 0, 10, 0x909090);
        graphics.pose().popPose();
        if (SkillBarPages.flash() > 0) {
            int alpha = Math.min(255, SkillBarPages.flash() * 16);
            graphics.drawCenteredString(minecraft.font, Component.literal("技能バー " + page),
                    left + total / 2, top - 12, (alpha << 24) | 0xFFD080);
        }
    }

    /** 技能枠1つを描く（技能ツリー画面の技能バー編集でも使う） */
    public static void drawSlot(GuiGraphics graphics, Font font, int x, int y, Optional<Skill> skill,
                                float cooldown, boolean lackMana, Component keyLabel) {
        graphics.fill(x - 1, y - 1, x + SLOT + 1, y + SLOT + 1, 0xFF000000);
        graphics.fill(x, y, x + SLOT, y + SLOT, lackMana ? 0xFF4A2020 : 0xFF2A2A3A);
        if (skill.isPresent()) {
            String name = Component.translatable("skill." + skill.get().id().getNamespace() + "." + skill.get().id().getPath()).getString();
            String initial = shortLabel(skill.get().id(), name);
            graphics.drawCenteredString(font, Component.literal(initial), x + SLOT / 2, y + 6, 0xFFFFFF);
            if (cooldown > 0) {
                int shade = Math.round(SLOT * cooldown);
                graphics.fill(x, y + SLOT - shade, x + SLOT, y + SLOT, 0xAA000000);
            }
        }
        if (keyLabel != null) {
            graphics.pose().pushPose();
            graphics.pose().translate(x + 1, y + 1, 0);
            graphics.pose().scale(0.5f, 0.5f, 1f);
            graphics.drawString(font, keyLabel, 0, 0, 0xFFD080);
            graphics.pose().popPose();
        }
    }

    /**
     * 枠に出す2文字（2026-12-31）：「精霊の声」「精霊の技」のように頭がそろう名前で見分けがつくよう、
     * 「の」があればその後ろを使う。lang に skill.<ns>.<id>.short があればそれを優先
     */
    static String shortLabel(net.minecraft.resources.ResourceLocation id, String name) {
        String key = "skill." + id.getNamespace() + "." + id.getPath() + ".short";
        if (net.minecraft.client.resources.language.I18n.exists(key)) {
            return net.minecraft.client.resources.language.I18n.get(key);
        }
        if (name.isEmpty()) {
            return "?";
        }
        int no = name.lastIndexOf('の');
        String body = no >= 0 && no < name.length() - 1 ? name.substring(no + 1) : name;
        return body.substring(0, Math.min(2, body.length()));
    }
}
