package io.github.seel110.client;

import io.github.seel110.medicine.MedicineTableMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/**
 * 調合台の画面。今はテクスチャを使わず、枠をコードで描いている（装飾はいつか）。
 */
public class MedicineTableScreen extends AbstractContainerScreen<MedicineTableMenu> {

    public MedicineTableScreen(MedicineTableMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 166;
        inventoryLabelY = imageHeight - 94;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        graphics.fill(x, y, x + imageWidth, y + imageHeight, 0xFF2B2420);
        graphics.fill(x + 1, y + 1, x + imageWidth - 1, y + imageHeight - 1, 0xFF5A4636);
        for (Slot slot : menu.slots) {
            int sx = x + slot.x - 1;
            int sy = y + slot.y - 1;
            graphics.fill(sx, sy, sx + 18, sy + 18, 0xFF1E1813);
            graphics.fill(sx + 1, sy + 1, sx + 17, sy + 17, 0xFF8B7560);
        }
        graphics.drawString(font, "→", x + 108, y + 35, 0xFFE8D8B0, false);
        graphics.drawString(font, Component.literal("薬草"), x + 30, y + 61, 0xFFE8D8B0, false);
        graphics.drawString(font, Component.literal("溶かす"), x + 72, y + 52, 0xFFE8D8B0, false);
        graphics.drawString(font, Component.literal("水・蜂蜜・酒"), x + 64, y + 61, 0xFFB0A080, false);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, titleLabelX, titleLabelY, 0xFFE8D8B0, false);
        graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFFE8D8B0, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}
