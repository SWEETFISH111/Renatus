package io.github.seel110.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.seel110.Renatus;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import io.github.seel110.network.SkillPayloads;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Renatusのキー操作。キーは「設定 → 操作設定」から変えられる。
 */
@EventBusSubscriber(modid = Renatus.MODID, value = Dist.CLIENT)
public final class RenatusKeys {

    public static final String CATEGORY = "key.categories.renatus";

    /** 技能ツリー画面を開く（初期設定：K） */
    public static final KeyMapping OPEN_SKILL_TREE = new KeyMapping(
            "key.renatus.open_skill_tree", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY);

    /** ステータス画面（レベル・振り分け・進化）を開く（初期設定：J） */
    public static final KeyMapping OPEN_STATUS = new KeyMapping(
            "key.renatus.open_status", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);

    /** 魔法保存：準備完了の魔法をストックする／ストックした魔法を即座に発動する（初期設定：R） */
    /** 瀕死のときに諦める */
    public static final KeyMapping GIVE_UP = new KeyMapping(
            "key.renatus.give_up", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY);

    /** パーティの画面（初期設定：O。P はマイクラの「ソーシャル」と重なるので避けた） */
    public static final KeyMapping OPEN_PARTY = new KeyMapping(
            "key.renatus.open_party", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, CATEGORY);

    /** 手帳（Note） */
    public static final KeyMapping OPEN_NOTEBOOK = new KeyMapping(
            "key.renatus.open_notebook", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY);

    /** 属性のリング（押しているあいだ。しゃがみながらで通過のリング）（初期設定：B） */
    public static final KeyMapping ELEMENT_RING = new KeyMapping(
            "key.renatus.element_ring", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY);

    /** 情報を見る（押しているあいだ、「キーを押しているとき」の表示が出る）（初期設定：左Alt） */
    public static final KeyMapping INFO = new KeyMapping(
            "key.renatus.info", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, CATEGORY);

    /** 手加減の切り替え（初期設定：割り当てなし） */
    public static final KeyMapping TOGGLE_RESTRAINT = new KeyMapping(
            "key.renatus.toggle_restraint", KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, CATEGORY);

    /** 図鑑（2026-12-28。初めはどのキーにもつけない） */
    public static final KeyMapping OPEN_CODEX = new KeyMapping(
            "key.renatus.open_codex", KeyConflictContext.IN_GAME, InputConstants.UNKNOWN, CATEGORY);
    public static final KeyMapping STOCK = new KeyMapping(
            "key.renatus.stock", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, CATEGORY);

    /** 技能バーの1〜4枠目を使う（初期設定：Z・X・C・V） */
    public static final KeyMapping[] SKILL_SLOTS = {
            new KeyMapping("key.renatus.skill_1", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, CATEGORY),
            new KeyMapping("key.renatus.skill_2", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_X, CATEGORY),
            new KeyMapping("key.renatus.skill_3", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, CATEGORY),
            new KeyMapping("key.renatus.skill_4", KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, CATEGORY),
    };

    /** 前のtickで技能キーを押していたか */
    private static final boolean[] SKILL_HELD = new boolean[4];
    /** 押したときに送った枠の通し番号（離すときも同じ枠を送る） */
    private static final int[] SKILL_PRESSED = new int[4];

    /** 技能キーのどれかを押しているか（ページの切り替えを止める） */
    public static boolean anySkillHeld() {
        for (boolean held : SKILL_HELD) {
            if (held) {
                return true;
            }
        }
        return false;
    }

    private RenatusKeys() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN_SKILL_TREE);
        event.register(OPEN_STATUS);
        event.register(OPEN_NOTEBOOK);
        event.register(OPEN_PARTY);
        event.register(GIVE_UP);
        event.register(STOCK);
        event.register(ELEMENT_RING);
        event.register(INFO);
        event.register(TOGGLE_RESTRAINT);
        event.register(OPEN_CODEX);
        for (KeyMapping key : SKILL_SLOTS) {
            event.register(key);
        }
    }

    /** 精霊術師の技能を使ったら、場の力の表示を2秒だけ見せる */
    private static void peekForSkill(Minecraft minecraft, int slot) {
        var skill = minecraft.player.getData(io.github.seel110.profile.RenatusAttachments.PROFILE)
                .skillInSlot(slot).flatMap(io.github.seel110.skill.Skills::get);
        if (skill.isPresent() && skill.get().getClass().getEnclosingClass() == io.github.seel110.spirit.SpiritSkills.class) {
            HudSettings.peek(HudSettings.Element.FIELD, 40);
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (OPEN_SKILL_TREE.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new SkillTreeScreen());
            }
        }
        while (OPEN_STATUS.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new StatusScreen());
            }
        }
        while (GIVE_UP.consumeClick()) {
            if (DownedHud.isDowned()) {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(io.github.seel110.death.DeathPayloads.GiveUp.INSTANCE);
            }
        }
        while (OPEN_PARTY.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new PartyScreen());
            }
        }
        while (OPEN_NOTEBOOK.consumeClick()) {
            if (Minecraft.getInstance().screen == null) {
                Minecraft.getInstance().setScreen(new NotebookScreen());
            }
        }
        while (TOGGLE_RESTRAINT.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                boolean next = !io.github.seel110.stats.Restraint.on(minecraft.player);
                PacketDistributor.sendToServer(new io.github.seel110.stats.StatLimits.SetLimit(io.github.seel110.stats.Restraint.ON, next ? 1.0 : 0.0));
            }
        }
        while (OPEN_CODEX.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                minecraft.setScreen(new CodexScreen(null));
            }
        }
        while (STOCK.consumeClick()) {
            if (minecraft.player != null && minecraft.screen == null) {
                PacketDistributor.sendToServer(SkillPayloads.StockKey.INSTANCE);
            }
        }
        // 技能キー：押した瞬間に UseSkill、離した瞬間に ReleaseSkill を送る（詠唱は長押し、離すと発射）
        for (int i = 0; i < SKILL_SLOTS.length; i++) {
            while (SKILL_SLOTS[i].consumeClick()) {
                // 押した回数は isDown の変化で見るので、たまったクリックは捨てる
            }
            boolean down = minecraft.player != null && minecraft.screen == null && SKILL_SLOTS[i].isDown();
            if (down && !SKILL_HELD[i]) {
                SKILL_PRESSED[i] = SkillBarPages.absolute(i);
                PacketDistributor.sendToServer(new SkillPayloads.ClientAim(ClientAimPicker.pick(minecraft)));
                PacketDistributor.sendToServer(new SkillPayloads.UseSkill(SKILL_PRESSED[i]));
                peekForSkill(minecraft, SKILL_PRESSED[i]);
            } else if (!down && SKILL_HELD[i] && minecraft.player != null) {
                PacketDistributor.sendToServer(new SkillPayloads.ClientAim(ClientAimPicker.pick(minecraft)));
                PacketDistributor.sendToServer(new SkillPayloads.ReleaseSkill(SKILL_PRESSED[i]));
            }
            SKILL_HELD[i] = down;
        }
    }
}
