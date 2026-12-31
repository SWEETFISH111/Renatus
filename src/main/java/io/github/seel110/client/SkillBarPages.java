package io.github.seel110.client;

import io.github.seel110.Renatus;
import io.github.seel110.profile.PlayerProfile;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;

/**
 * 技能バーのページ（プリセット）の切り替え（2026-12-25。ちびちゃんの希望）。
 *
 * - 「情報を見る」キー（初期設定：左Alt。操作設定で変えられる）を押しながら 1〜7 でそのページへ、
 *   押しながらホイールで順に送る。押しているあいだ、ホットバーは動かない
 * - 技能キーを押している（詠唱・溜め・長押しの）あいだは切り替えない
 * - どのページかはこのパソコンだけが覚えている（サーバーには、押した枠を「ページ×4＋枠」で送る）。
 *   クールダウンは技能ごとなので、ページを変えても縮まない
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class SkillBarPages {

    private static int page;
    /** 切り替えたときに、ページの番号を大きく出す残りtick */
    private static int flash;

    private SkillBarPages() {
    }

    public static int page() {
        return page;
    }

    public static int flash() {
        return flash;
    }

    /** そのページの枠 i の通し番号 */
    public static int absolute(int slot) {
        return page * PlayerProfile.SKILL_BAR_SIZE + slot;
    }

    private static boolean modifierDown(Minecraft minecraft) {
        return minecraft.player != null && minecraft.screen == null && RenatusKeys.INFO.isDown();
    }

    public static void select(int newPage) {
        if (RenatusKeys.anySkillHeld()) {
            return; // 詠唱・溜め・長押しのあいだは切り替えない
        }
        int p = Math.floorMod(newPage, PlayerProfile.SKILL_BAR_PAGES);
        if (p != page) {
            page = p;
            Minecraft.getInstance().player.playSound(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK.value(), 0.3f, 1.6f);
        }
        flash = 30;
    }

    /** 左Alt＋1〜7：ホットバーより先にクリックを受け取って、ページを変える（ホットバーは動かない） */
    @SubscribeEvent
    public static void onTickPre(ClientTickEvent.Pre event) {
        if (flash > 0) {
            flash--;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (!modifierDown(minecraft)) {
            return;
        }
        var hotbar = minecraft.options.keyHotbarSlots;
        for (int i = 0; i < Math.min(PlayerProfile.SKILL_BAR_PAGES, hotbar.length); i++) {
            boolean pressed = false;
            while (hotbar[i].consumeClick()) {
                pressed = true;
            }
            if (pressed) {
                select(i);
            }
        }
    }

    /** 左Alt＋ホイール：ページを順に送る（ホットバーは動かない） */
    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        // 杖の記憶の切り替え（2026-12-31）：しゃがみ＋ホイール
        if (minecraft.player != null && minecraft.screen == null && minecraft.player.isShiftKeyDown() && event.getScrollDeltaY() != 0
                && minecraft.player.getMainHandItem().getItem() instanceof io.github.seel110.item.StaffItem
                && io.github.seel110.item.StaffMemory.slots(minecraft.player.getMainHandItem()) > 1) {
            event.setCanceled(true);
            minecraft.player.connection.sendCommand("renatus_staff cycle " + (event.getScrollDeltaY() > 0 ? -1 : 1));
            return;
        }
        if (!modifierDown(minecraft) || event.getScrollDeltaY() == 0) {
            return;
        }
        event.setCanceled(true);
        select(page + (event.getScrollDeltaY() > 0 ? -1 : 1));
    }
}
